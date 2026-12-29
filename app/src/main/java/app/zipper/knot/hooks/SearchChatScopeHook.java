package app.zipper.knot.hooks;

import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.SearchResultLayout;
import java.util.List;

// LINE's MessageDataLoader loads matchedMessageIdList without checking chat_id,
// so stale FTS entries can surface messages from other chats.
public class SearchChatScopeHook implements BaseHook {

  private static final int LOCAL_FALLBACK_LIMIT = 500;

  @Override
  public void hook(KnotConfig options, LoadParam lpparam) throws Throwable {
    BackupRestoreHook.runPendingFtsRebuildIfNeeded(Knot.currentApplication(), lpparam.classLoader);

    LineVersion.Config config = LineVersion.get();
    if (config == null || config.chat.searchResultClass.isEmpty()) return;

    try {
      SearchResultLayout layout = SearchResultLayout.of(config.chat, lpparam.classLoader);
      Knot.module
          .hook(layout.constructor)
          .intercept(
              chain -> {
                Object[] args = chain.getArgs().toArray();
                if (filterByChatId(args, layout, lpparam.classLoader)) return chain.proceed(args);
                return chain.proceed();
              });
    } catch (Throwable t) {
      Knot.log("Knot: SearchChatScopeHook error: " + t);
    }
  }

  @SuppressWarnings("unchecked")
  private static boolean filterByChatId(
      Object[] args, SearchResultLayout layout, ClassLoader classLoader) {
    try {
      if (SearchByMemberHook.isCreatingResult()) return false;
      if (!(args[layout.chatId] instanceof String) || !(args[layout.idList] instanceof List<?>)) {
        return false;
      }

      String chatId = (String) args[layout.chatId];
      List<?> rawIds = (List<?>) args[layout.idList];
      if (chatId.isEmpty()) return false;

      if (rawIds.isEmpty()) {
        if (!(args[layout.keyword] instanceof String)) return false;
        String keyword = (String) args[layout.keyword];
        if (!hasAtLeastTwoMeaningfulChars(keyword)) return false;

        String senderMid = SearchByMemberHook.getActiveFilterMid(chatId);
        List<Long> fallbackIds =
            LineDBUtils.fetchLocalLikeMatchIds(chatId, keyword, senderMid, LOCAL_FALLBACK_LIMIT);
        if (fallbackIds == null || fallbackIds.isEmpty()) return false;

        BackupRestoreHook.triggerFtsRebuildOnce(Knot.currentApplication(), classLoader);
        args[layout.idList] = fallbackIds;
        args[layout.count] = fallbackIds.size();
        Knot.log(
            "Knot: SearchChatScopeHook served "
                + fallbackIds.size()
                + " local fallback match(es) for "
                + chatId);
        return true;
      }

      for (Object item : rawIds) {
        if (item != null && !(item instanceof Long)) return false;
      }

      List<Long> ids = (List<Long>) rawIds;
      List<Long> filtered = LineDBUtils.filterLocalIdsByChat(chatId, ids);
      if (filtered == null || filtered.size() == ids.size()) return false;

      args[layout.idList] = filtered;
      args[layout.count] = filtered.size();
      Knot.log(
          "Knot: SearchChatScopeHook dropped "
              + (ids.size() - filtered.size())
              + " cross-chat message(s) for "
              + chatId);
      return true;
    } catch (Throwable t) {
      Knot.log("Knot: SearchChatScopeHook filter error: " + t);
      return false;
    }
  }

  private static boolean hasAtLeastTwoMeaningfulChars(String str) {
    if (str == null) return false;
    int count = 0;
    for (int i = 0; i < str.length(); ) {
      int cp = str.codePointAt(i);
      i += Character.charCount(cp);
      if (Character.isWhitespace(cp)
          || Character.isSpaceChar(cp)
          || Character.isISOControl(cp)
          || Character.getType(cp) == Character.FORMAT) {
        continue;
      }
      if (++count >= 2) return true;
    }
    return false;
  }
}
