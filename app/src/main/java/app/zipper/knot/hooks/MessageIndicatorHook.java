package app.zipper.knot.hooks;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Reflect;
import app.zipper.knot.utils.TimestampBadges;
import io.github.libxposed.api.XposedInterface;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

abstract class MessageIndicatorHook<T> implements BaseHook {

  private static final int INDICATOR_DP = 14;
  private static final int MAX_CACHE_SIZE = 4096;
  private static final ExecutorService executor =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-MsgIndicator");
            t.setDaemon(true);
            return t;
          });

  private final Map<String, T> positiveCache = new ConcurrentHashMap<>();
  private final Set<String> absentCache =
      Collections.newSetFromMap(
          Collections.synchronizedMap(
              new LinkedHashMap<String, Boolean>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                  return size() > MAX_CACHE_SIZE;
                }
              }));
  private final Set<String> preloadedChats = ConcurrentHashMap.newKeySet();
  private final Map<String, Long> chatMaxServerId = new ConcurrentHashMap<>();
  private volatile Bitmap cachedIcon;
  private volatile int cachedIconPx;

  protected abstract boolean isEnabled(KnotConfig config);

  protected abstract TimestampBadges.Slot slot();

  protected abstract int boundTagId();

  protected abstract String iconDrawable();

  protected abstract int iconColor();

  protected abstract T absentValue();

  protected abstract boolean shouldShow(T value);

  protected abstract String formatToast(T value);

  protected abstract long preloadChat(String chatId, Map<String, T> targetCache);

  protected abstract T resolveSingle(String msgId);

  @Override
  public final void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!isEnabled(config)) return;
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
            Knot.log("Knot: " + getClass().getSimpleName() + " bind error: " + t);
          }
          return result;
        });
  }

  private void handleBind(XposedInterface.Chain chain, LineVersion.Config cfg) {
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
    tsView.setTag(boundTagId(), msgId);
    if (msgId == null) {
      clearBadge(tsView);
      return;
    }

    T positive = positiveCache.get(msgId);
    if (positive != null) {
      if (shouldShow(positive)) applyBadge(tsView, msgId, positive);
      else clearBadge(tsView);
      return;
    }
    if (absentCache.contains(msgId)) {
      clearBadge(tsView);
      return;
    }

    clearBadge(tsView);
    String chatId = chatId(commonData, cfg);
    if (chatId != null && preloadedChats.add(chatId)) {
      executor.execute(
          () -> {
            long maxId = preloadChat(chatId, positiveCache);
            if (maxId > 0L) chatMaxServerId.put(chatId, maxId);
          });
    }
    WeakReference<TextView> ref = new WeakReference<>(tsView);
    executor.execute(() -> lookupAndApply(chatId, msgId, ref));
  }

  private void lookupAndApply(String chatId, String msgId, WeakReference<TextView> ref) {
    T value = positiveCache.get(msgId);
    if (value == null) {
      if (absentCache.contains(msgId)) return;
      long maxId = chatId != null ? chatMaxServerId.getOrDefault(chatId, 0L) : 0L;
      if (maxId > 0L && parseLong(msgId) <= maxId) {
        absentCache.add(msgId);
        return;
      }
      T resolved = resolveSingle(msgId);
      if (resolved != null && shouldShow(resolved)) {
        value = resolved;
        positiveCache.put(msgId, value);
      } else {
        absentCache.add(msgId);
        return;
      }
    }
    if (!shouldShow(value)) return;
    TextView tsView = ref.get();
    if (tsView != null) applyBadge(tsView, msgId, value);
  }

  private void applyBadge(TextView tsView, String msgId, T value) {
    Context context = tsView.getContext();
    int sizePx = dp(context, INDICATOR_DP);
    Bitmap icon = resolveIcon(sizePx);
    if (icon == null) return;
    BitmapDrawable drawable = new BitmapDrawable(tsView.getResources(), icon);
    drawable.setBounds(0, 0, sizePx, sizePx);
    String toast = formatToast(value);
    int tagId = boundTagId();
    TimestampBadges.Slot targetSlot = slot();
    tsView.post(
        () -> {
          if (!msgId.equals(tsView.getTag(tagId))) return;
          TimestampBadges.set(tsView, targetSlot, drawable, toast);
        });
  }

  private void clearBadge(TextView tsView) {
    TimestampBadges.Slot targetSlot = slot();
    if (Looper.myLooper() == Looper.getMainLooper()) {
      TimestampBadges.clear(tsView, targetSlot);
      return;
    }
    tsView.post(() -> TimestampBadges.clear(tsView, targetSlot));
  }

  private Bitmap resolveIcon(int sizePx) {
    Bitmap icon = cachedIcon;
    if (icon != null && cachedIconPx == sizePx) return icon;
    Bitmap built = TimestampBadges.tintIcon(iconDrawable(), sizePx, iconColor());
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
