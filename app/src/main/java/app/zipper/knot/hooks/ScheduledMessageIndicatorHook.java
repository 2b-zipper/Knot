package app.zipper.knot.hooks;

import app.zipper.knot.KnotConfig;
import app.zipper.knot.R;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.ModuleResources;
import app.zipper.knot.utils.TimestampBadges;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

public class ScheduledMessageIndicatorHook extends MessageIndicatorHook<Long> {

  private static final int BOUND_MSG_ID_TAG = 0x7f7a0012;
  private static final int ICON_COLOR = 0xFF2563EB;
  private static final String ICON_DRAWABLE = "clock_scheduled";
  private static final String TIME_FMT = "yyyy/MM/dd HH:mm:ss";

  @Override
  protected boolean isEnabled(KnotConfig config) {
    return config.showScheduledMessage.enabled;
  }

  @Override
  protected TimestampBadges.Slot slot() {
    return TimestampBadges.Slot.SCHEDULED;
  }

  @Override
  protected int boundTagId() {
    return BOUND_MSG_ID_TAG;
  }

  @Override
  protected String iconDrawable() {
    return ICON_DRAWABLE;
  }

  @Override
  protected int iconColor() {
    return ICON_COLOR;
  }

  @Override
  protected Long absentValue() {
    return 0L;
  }

  @Override
  protected boolean shouldShow(Long value) {
    return value != 0L;
  }

  @Override
  protected String formatToast(Long scheduledTimeMs) {
    if (scheduledTimeMs > 0L) {
      String formatted =
          new SimpleDateFormat(TIME_FMT, Locale.getDefault()).format(new Date(scheduledTimeMs));
      return ModuleResources.get(R.string.scheduled_message_toast, formatted);
    }
    return ModuleResources.get(R.string.scheduled_message_toast_unknown);
  }

  @Override
  protected long preloadChat(String chatId, Map<String, Long> targetCache) {
    LineDBUtils.ChatScheduledMessages data = LineDBUtils.loadChatScheduledMessages(chatId);
    if (data == null) return 0L;
    targetCache.putAll(data.scheduledTimes);
    return data.maxServerId;
  }

  @Override
  protected Long resolveSingle(String msgId) {
    return LineDBUtils.resolveScheduledTimeMs(msgId);
  }
}
