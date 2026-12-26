package app.zipper.knot.hooks;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.view.View;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.ModuleResources;
import app.zipper.knot.utils.TimestampBadges;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ScheduledMessageIndicatorHook implements BaseHook {

  private static final int BOUND_MSG_ID_TAG = 0x7f7a0012;
  private static final int INDICATOR_DP = 14;
  private static final int ICON_COLOR = 0xFF2563EB;
  private static final String ICON_DRAWABLE = "clock_scheduled";
  private static final String TIME_FMT = "yyyy/MM/dd HH:mm:ss";

  // 0 = not scheduled, -1 = scheduled time unknown, >0 = scheduled-creation time (ms).
  private static final Map<String, Long> cache = new ConcurrentHashMap<>();
  private static final Set<String> preloadedChats = ConcurrentHashMap.newKeySet();
  private static final Map<String, Long> chatMaxServerId = new ConcurrentHashMap<>();
  private static final ExecutorService executor =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-ScheduledMsg");
            t.setDaemon(true);
            return t;
          });

  private static volatile Bitmap cachedIcon;
  private static volatile int cachedIconPx;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.showScheduledMessage.enabled) return;
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.unsend.chatMessageViewHolderClass.isEmpty()) return;

    Knot.hookAll(
        Reflect.findClass(cfg.unsend.chatMessageViewHolderClass, lpparam.classLoader),
        cfg.unsend.methodBind,
        chain -> {
          Object result = chain.proceed();
          try {
            handleBind(chain, cfg);
          } catch (Throwable t) {
            Knot.log("Knot: ScheduledMessageIndicatorHook bind error: " + t);
          }
          return result;
        });
  }

  private static void handleBind(XposedInterface.Chain chain, LineVersion.Config cfg) {
    Object viewData = chain.getArg(cfg.unsend.methodBindIndex);
    if (viewData == null) return;
    Object commonData = Reflect.callMethod(viewData, cfg.unsend.methodGetCommonData);
    if (commonData == null) return;

    View root = (View) Reflect.callMethod(chain.getThisObject(), cfg.unsend.methodGetItemView);
    if (root == null) return;
    TextView tsView = root.findViewById(cfg.res.idTimestamp);
    if (tsView == null) return;
    TimestampBadges.setBubbleOnRight(
        tsView, TimestampBadges.resolveBubbleOnRight(commonData, cfg, tsView));

    String msgId = messageId(commonData, cfg);
    tsView.setTag(BOUND_MSG_ID_TAG, msgId);
    if (msgId == null) {
      clearBadge(tsView);
      return;
    }

    Long cached = cache.get(msgId);
    if (cached != null) {
      if (cached == 0L) clearBadge(tsView);
      else applyBadge(tsView, msgId, cached);
      return;
    }

    clearBadge(tsView);
    String chatId = chatId(commonData, cfg);
    if (chatId != null && preloadedChats.add(chatId)) {
      executor.execute(() -> preloadChat(chatId));
    }
    WeakReference<TextView> ref = new WeakReference<>(tsView);
    executor.execute(() -> lookupAndApply(chatId, msgId, ref));
  }

  private static void preloadChat(String chatId) {
    LineDBUtils.ChatScheduledMessages data = LineDBUtils.loadChatScheduledMessages(chatId);
    if (data == null) return;
    cache.putAll(data.scheduledTimes);
    chatMaxServerId.put(chatId, data.maxServerId);
  }

  private static void lookupAndApply(String chatId, String msgId, WeakReference<TextView> ref) {
    Long value = cache.get(msgId);
    if (value == null) {
      long maxId = chatId != null ? chatMaxServerId.getOrDefault(chatId, 0L) : 0L;
      if (maxId > 0L && parseLong(msgId) <= maxId) {
        cache.put(msgId, 0L);
        return;
      }
      Long resolved = LineDBUtils.resolveScheduledTimeMs(msgId);
      value = resolved != null ? resolved : 0L;
      cache.put(msgId, value);
    }
    if (value == 0L) return;
    TextView tsView = ref.get();
    if (tsView != null) applyBadge(tsView, msgId, value);
  }

  private static void applyBadge(TextView tsView, String msgId, long scheduledTimeMs) {
    Context context = tsView.getContext();
    int sizePx = dp(context, INDICATOR_DP);
    Bitmap icon = resolveIcon(sizePx);
    if (icon == null) return;
    BitmapDrawable drawable = new BitmapDrawable(tsView.getResources(), icon);
    drawable.setBounds(0, 0, sizePx, sizePx);
    String toast = formatToast(scheduledTimeMs);
    tsView.post(
        () -> {
          if (!msgId.equals(tsView.getTag(BOUND_MSG_ID_TAG))) return;
          TimestampBadges.set(tsView, TimestampBadges.Slot.SCHEDULED, drawable, toast);
        });
  }

  private static void clearBadge(TextView tsView) {
    tsView.post(() -> TimestampBadges.clear(tsView, TimestampBadges.Slot.SCHEDULED));
  }

  private static String formatToast(long scheduledTimeMs) {
    if (scheduledTimeMs > 0L) {
      String formatted =
          new SimpleDateFormat(TIME_FMT, Locale.getDefault()).format(new Date(scheduledTimeMs));
      return ModuleResources.get(R.string.scheduled_message_toast, formatted);
    }
    return ModuleResources.get(R.string.scheduled_message_toast_unknown);
  }

  private static Bitmap resolveIcon(int sizePx) {
    Bitmap icon = cachedIcon;
    if (icon != null && cachedIconPx == sizePx) return icon;
    Bitmap built = TimestampBadges.tintIcon(ICON_DRAWABLE, sizePx, ICON_COLOR);
    if (built == null) return null;
    cachedIconPx = sizePx;
    cachedIcon = built;
    return built;
  }

  private static String messageId(Object commonData, LineVersion.Config cfg) {
    String msgId = null;
    try {
      Object val = Reflect.getObjectField(commonData, cfg.unsend.chatMessageIdField);
      if (val instanceof String) msgId = (String) val;
    } catch (Throwable ignored) {
    }
    if (msgId == null || msgId.isEmpty()) {
      try {
        if (!cfg.unsend.chatMessageServerIdLongField.isEmpty()) {
          long idLong = Reflect.getLongField(commonData, cfg.unsend.chatMessageServerIdLongField);
          if (idLong > 0L) msgId = String.valueOf(idLong);
        }
      } catch (Throwable ignored) {
      }
    }
    return msgId == null || msgId.isEmpty() ? null : msgId;
  }

  private static String chatId(Object commonData, LineVersion.Config cfg) {
    String field = cfg.messageEditHistory.menuMessageChatIdField;
    if (field == null || field.isEmpty()) return null;
    try {
      Object val = Reflect.getObjectField(commonData, field);
      return val instanceof String && !((String) val).isEmpty() ? (String) val : null;
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static long parseLong(String s) {
    if (s == null || s.isEmpty()) return 0L;
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      return 0L;
    }
  }
}
