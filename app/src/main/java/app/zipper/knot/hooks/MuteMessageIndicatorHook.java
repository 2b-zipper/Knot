package app.zipper.knot.hooks;

import app.zipper.knot.KnotConfig;
import app.zipper.knot.R;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.ModuleResources;
import app.zipper.knot.utils.TimestampBadges;
import java.util.Map;

public class MuteMessageIndicatorHook extends MessageIndicatorHook<Boolean> {

  private static final int BOUND_MSG_ID_TAG = 0x7f7a0016;
  private static final int ICON_COLOR = 0xFFF59E0B;
  private static final String ICON_DRAWABLE = "bell_off";

  @Override
  protected boolean isEnabled(KnotConfig config) {
    return config.showMuteMessage.enabled;
  }

  @Override
  protected TimestampBadges.Slot slot() {
    return TimestampBadges.Slot.MUTE;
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
  protected Boolean absentValue() {
    return Boolean.FALSE;
  }

  @Override
  protected boolean shouldShow(Boolean value) {
    return Boolean.TRUE.equals(value);
  }

  @Override
  protected String formatToast(Boolean value) {
    return ModuleResources.get(R.string.mute_message_toast);
  }

  @Override
  protected long preloadChat(String chatId, Map<String, Boolean> targetCache) {
    LineDBUtils.ChatMuteMessages data = LineDBUtils.loadChatMuteMessages(chatId);
    if (data == null) return 0L;
    for (String id : data.muteMessageIds) targetCache.put(id, Boolean.TRUE);
    return data.maxServerId;
  }

  @Override
  protected Boolean resolveSingle(String msgId) {
    return LineDBUtils.isMuteMessage(msgId);
  }
}
