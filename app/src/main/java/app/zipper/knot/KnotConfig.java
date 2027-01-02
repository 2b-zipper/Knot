package app.zipper.knot;

import app.zipper.knot.hooks.FcmFixHook;
import app.zipper.knot.hooks.ReactionNotification;
import app.zipper.knot.utils.ModuleResources;
import java.util.ArrayList;
import java.util.List;

public class KnotConfig {

  public enum Category {
    PRIVACY(R.string.cat_privacy),
    CHAT(R.string.cat_chat),
    DISPLAY(R.string.cat_display),
    NOTIFICATION(R.string.cat_notification),
    SYSTEM(R.string.cat_system),
    BACKUP(R.string.cat_backup),
    OTHER(R.string.cat_other);

    public final int labelRes;

    Category(int labelRes) {
      this.labelRes = labelRes;
    }

    public String label() {
      return ModuleResources.get(labelRes);
    }
  }

  public static final class Item {
    public final String key;
    public final int labelRes;
    public final int descriptionRes;
    private final boolean defaultEnabled;
    private boolean defaultEnabledRootless;
    public volatile boolean enabled;
    public String defaultValue = "";
    public volatile String value = "";
    public final Category category;
    public final int sectionRes;
    public String disabledWhenEnabledKey;
    public String requiredEnabledKey;
    public boolean immediate;
    public boolean fileBacked;

    Item(String key, int labelRes, int descRes, boolean def, Category cat, int sectionRes) {
      this.key = key;
      this.labelRes = labelRes;
      this.descriptionRes = descRes;
      this.defaultEnabled = def;
      this.enabled = def;
      this.category = cat;
      this.sectionRes = sectionRes;
    }

    Item requires(String key) {
      this.requiredEnabledKey = key;
      return this;
    }

    Item enabledByDefaultWhenRootless() {
      this.defaultEnabledRootless = true;
      return this;
    }

    Item immediate() {
      this.immediate = true;
      return this;
    }

    Item fileBacked() {
      this.fileBacked = true;
      return this;
    }

    Item defaultValue(String value) {
      this.defaultValue = value != null ? value : "";
      this.value = this.defaultValue;
      return this;
    }

    // Resolved lazily: the framework is unknown while the config is built
    public boolean defaultEnabled() {
      return defaultEnabled || (defaultEnabledRootless && Knot.isRootless());
    }

    public String label() {
      return ModuleResources.get(labelRes);
    }

    public String description() {
      return descriptionRes == 0 ? "" : ModuleResources.get(descriptionRes);
    }

    public String section() {
      return sectionRes == 0 ? "" : ModuleResources.get(sectionRes);
    }
  }

  public static final class Group {
    public final int labelRes;
    public final int descriptionRes;
    public final Item[] items;

    Group(int labelRes, int descriptionRes, Item... items) {
      this.labelRes = labelRes;
      this.descriptionRes = descriptionRes;
      this.items = items;
    }

    public String label() {
      return ModuleResources.get(labelRes);
    }

    public String description() {
      return ModuleResources.get(descriptionRes);
    }

    public boolean contains(Item item) {
      for (Item i : items) {
        if (i == item) return true;
      }
      return false;
    }
  }

  private final List<Item> _reg = new ArrayList<>();

  private Item item(String key, int label, int desc, boolean def, Category cat, int sec) {
    Item i = new Item(key, label, desc, def, cat, sec);
    _reg.add(i);
    return i;
  }

  private Item item(
      String key,
      int label,
      int desc,
      boolean def,
      Category cat,
      int sec,
      String disabledWhenEnabledKey) {
    Item i = item(key, label, desc, def, cat, sec);
    i.disabledWhenEnabledKey = disabledWhenEnabledKey;
    return i;
  }

  // @formatter:off
  public final Item preventMarkAsRead             = item("prevent_mark_as_read",             R.string.opt_prevent_mark_as_read_label,             R.string.opt_prevent_mark_as_read_desc,             false, Category.PRIVACY,      R.string.sec_privacy_read);
  public final Item recordReadHistory             = item("record_read_history",              R.string.opt_record_read_history_label,              R.string.opt_record_read_history_desc,              false, Category.PRIVACY,      R.string.sec_privacy_read);
  public final Item markReadUpTo                  = item("mark_read_up_to",                  R.string.opt_mark_read_up_to_label,                  R.string.opt_mark_read_up_to_desc,                  false, Category.PRIVACY,      R.string.sec_privacy_read);
  public final Item enableScrollPreview           = item("enable_scroll_preview",            R.string.opt_enable_scroll_preview_label,            R.string.opt_enable_scroll_preview_desc,            false, Category.PRIVACY,      R.string.sec_privacy_chat_list);
  public final Item classicChatListMenu           = item("classic_chat_list_menu",           R.string.opt_classic_chat_list_menu_label,           R.string.opt_classic_chat_list_menu_desc,           false, Category.PRIVACY,      R.string.sec_privacy_chat_list, "enable_scroll_preview");
  public final Item permanentHideChat             = item("permanent_hide_chat",              R.string.opt_permanent_hide_chat_label,              R.string.opt_permanent_hide_chat_desc,              false, Category.PRIVACY,      R.string.sec_privacy_chat_list);
  public final Item preventUnsendMessage          = item("prevent_unsend_message",           R.string.opt_prevent_unsend_message_label,           R.string.opt_prevent_unsend_message_desc,           false, Category.PRIVACY,      R.string.sec_privacy_message).immediate();
  public final Item spoofVersionUnsendOnly        = item("spoof_version_unsend_only",        R.string.opt_spoof_version_unsend_only_label,        R.string.opt_spoof_version_unsend_only_desc,        false, Category.PRIVACY,      R.string.sec_privacy_message);
  public final Item showEditHistory               = item("show_edit_history",                R.string.opt_show_edit_history_label,                R.string.opt_show_edit_history_desc,                false, Category.PRIVACY,      R.string.sec_privacy_message);
  public final Item showScheduledMessage          = item("show_scheduled_message",           R.string.opt_show_scheduled_message_label,           R.string.opt_show_scheduled_message_desc,           false, Category.PRIVACY,      R.string.sec_privacy_message);
  public final Item showMuteMessage               = item("show_mute_message",                R.string.opt_show_mute_message_label,                R.string.opt_show_mute_message_desc,                false, Category.PRIVACY,      R.string.sec_privacy_message);
  public final Item showProfileTimestamps         = item("show_profile_timestamps",          R.string.opt_show_profile_timestamps_label,          R.string.opt_show_profile_timestamps_desc,          false, Category.PRIVACY,      R.string.sec_privacy_profile_friends);
  public final Item preventPremiumBlock           = item("prevent_premium_block",            R.string.opt_prevent_premium_block_label,            R.string.opt_prevent_premium_block_desc,            false, Category.PRIVACY,      R.string.sec_privacy_profile_friends);
  public final Item enableMuteMessage             = item("enable_mute_message",              R.string.opt_enable_mute_message_label,              R.string.opt_enable_mute_message_desc,              false, Category.CHAT,         R.string.sec_chat_send);
  public final Item highQualityPhoto              = item("high_quality_photo",               R.string.opt_high_quality_photo_label,               R.string.opt_high_quality_photo_desc,               false, Category.CHAT,         R.string.sec_chat_send);
  public final Item longVideo                     = item("long_video",                       R.string.opt_long_video_label,                       R.string.opt_long_video_desc,                       false, Category.CHAT,         R.string.sec_chat_send);
  public final Item useDefaultCamera              = item("use_default_camera",               R.string.opt_use_default_camera_label,               R.string.opt_use_default_camera_desc,               false, Category.CHAT,         R.string.sec_chat_camera);
  public final Item muteCameraShutter             = item("mute_camera_shutter",              R.string.opt_mute_camera_shutter_label,              R.string.opt_mute_camera_shutter_desc,              false, Category.CHAT,         R.string.sec_chat_camera, "use_default_camera");
  public final Item searchByMember                = item("search_by_member",                 R.string.opt_search_by_member_label,                 R.string.opt_search_by_member_desc,                 false, Category.CHAT,         R.string.sec_chat_search);
  public final Item searchMin1Char                = item("search_min_1_char",                R.string.opt_search_min_1_char_label,                R.string.opt_search_min_1_char_desc,                false, Category.CHAT,         R.string.sec_chat_search);
  public final Item keywordAssistInSearchBar      = item("keyword_assist_in_search_bar",     R.string.opt_keyword_assist_in_search_bar_label,     R.string.opt_keyword_assist_in_search_bar_desc,     false, Category.CHAT,         R.string.sec_chat_search);
  public final Item keywordAssistLypPath          = item("keyword_assist_lyp_path",          R.string.opt_keyword_assist_lyp_path_label,          R.string.opt_keyword_assist_lyp_path_desc,          false, Category.CHAT,         R.string.sec_chat_search);
  public final Item showSecondsInChatTime         = item("show_seconds_in_chat_time",        R.string.opt_show_seconds_in_chat_time_label,        R.string.opt_show_seconds_in_chat_time_desc,        false, Category.CHAT,         R.string.sec_chat_room);
  public final Item selectAllInEditMode           = item("select_all_in_edit_mode",          R.string.opt_select_all_in_edit_mode_label,          R.string.opt_select_all_in_edit_mode_desc,          false, Category.CHAT,         R.string.sec_chat_room);
  public final Item openUrlInDefaultBrowser       = item("open_url_in_default_browser",      R.string.opt_open_url_in_default_browser_label,      R.string.opt_open_url_in_default_browser_desc,      false, Category.CHAT,         R.string.sec_chat_room);
  public final Item removeAds                     = item("remove_ads",                       R.string.opt_remove_ads_label,                       R.string.opt_remove_ads_desc,                       false, Category.DISPLAY,      R.string.sec_ads_home);
  public final Item removeHomeRecommendations     = item("remove_home_recommendations",      R.string.opt_remove_home_recommendations_label,      R.string.opt_remove_home_recommendations_desc,      false, Category.DISPLAY,      R.string.sec_ads_home);
  public final Item removeHomeServices            = item("remove_home_services",             R.string.opt_remove_home_services_label,             R.string.opt_remove_home_services_desc,             false, Category.DISPLAY,      R.string.sec_ads_home);
  public final Item homeTabType                   = item("home_tab_type",                    R.string.opt_home_tab_type_label,                    R.string.opt_home_tab_type_desc,                    false, Category.DISPLAY,      R.string.sec_ads_home);
  public final Item removeTabNews                 = item("remove_tab_news",                  R.string.tab_news,                                   0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeTabMini                 = item("remove_tab_mini",                  R.string.tab_mini,                                   0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeTabCommerce             = item("remove_tab_commerce",              R.string.tab_commerce,                               0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeTabWallet               = item("remove_tab_wallet",                R.string.tab_wallet,                                 0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeTabOpenChat             = item("remove_tab_open_chat",             R.string.tab_open_chat,                              0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeOpenChatRecommendations = item("remove_open_chat_recommendations", R.string.opt_remove_open_chat_recommendations_label, R.string.opt_remove_open_chat_recommendations_desc, false, Category.DISPLAY,      R.string.sec_tabs_header, "remove_tab_open_chat");
  public final Item hideTabText                   = item("hide_tab_text",                    R.string.opt_hide_tab_text_label,                    R.string.opt_hide_tab_text_desc,                    false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item extendTabClickArea            = item("extend_tab_click_area",            R.string.opt_extend_tab_click_area_label,            R.string.opt_extend_tab_click_area_desc,            false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeAiFriendsButton         = item("remove_ai_friends_button",         R.string.header_btn_ai_friends,                      0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeOpenChatButton          = item("remove_open_chat_button",          R.string.header_btn_open_chat,                       0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeCalendarButton          = item("remove_calendar_button",           R.string.header_btn_calendar,                        0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeAlbumButton             = item("remove_album_button",              R.string.header_btn_album,                           0,                                                  false, Category.DISPLAY,      R.string.sec_tabs_header);
  public final Item removeSearchBarAgentIButton   = item("remove_search_bar_agent_i_button", R.string.opt_remove_search_bar_agent_i_button_label, R.string.opt_remove_search_bar_agent_i_button_desc, false, Category.DISPLAY,      R.string.sec_ai);
  public final Item hideAiIconPermanently         = item("hide_ai_icon_permanently",         R.string.opt_hide_ai_icon_permanently_label,         R.string.opt_hide_ai_icon_permanently_desc,         false, Category.DISPLAY,      R.string.sec_ai);
  public final Item useCustomFont                 = item("use_custom_font",                  R.string.opt_use_custom_font_label,                  R.string.opt_use_custom_font_desc,                  false, Category.DISPLAY,      R.string.sec_font);
  public final Item customFontPath                = item("custom_font_path",                 R.string.opt_custom_font_path_label,                 R.string.opt_custom_font_path_desc,                 false, Category.DISPLAY,      R.string.sec_font).fileBacked();
  public final Item changeAppIcon                 = item("change_app_icon",                  R.string.opt_change_app_icon_label,                  R.string.opt_change_app_icon_desc,                  false, Category.DISPLAY,      R.string.sec_app_icon);
  public final Item appIconName                   = item("app_icon_name",                    R.string.opt_app_icon_name_label,                    R.string.opt_app_icon_name_desc,                    false, Category.DISPLAY,      R.string.sec_app_icon).requires("change_app_icon");
  public final Item useAmoledTheme                = item("use_amoled_theme",                 R.string.opt_use_amoled_theme_label,                 R.string.opt_use_amoled_theme_desc,                 false, Category.DISPLAY,      R.string.sec_theme);
  public final Item forceDarkModeUi               = item("force_dark_mode_ui",               R.string.opt_force_dark_mode_ui_label,               R.string.opt_force_dark_mode_ui_desc,               false, Category.DISPLAY,      R.string.sec_theme, "use_amoled_theme");
  public final Item showThemeOnSubDevice          = item("show_theme_on_sub_device",         R.string.opt_show_theme_on_sub_device_label,         R.string.opt_show_theme_on_sub_device_desc,         false, Category.DISPLAY,      R.string.sec_theme);
  public final Item reactionNotification          = item("reaction_notification",            R.string.opt_reaction_notification_label,            R.string.opt_reaction_notification_desc,            false, Category.NOTIFICATION, R.string.sec_notification_message);
  public final Item reactionNotificationTarget    = item("reaction_notification_target",     R.string.opt_reaction_notification_target_label,     R.string.opt_reaction_notification_target_desc,     false, Category.NOTIFICATION, R.string.sec_notification_message).requires("reaction_notification").defaultValue(ReactionNotification.TARGET_ALL).immediate();
  public final Item stackMessageNotifications     = item("stack_message_notifications",      R.string.opt_stack_message_notifications_label,      R.string.opt_stack_message_notifications_desc,      false, Category.NOTIFICATION, R.string.sec_notification_message);
  public final Item notificationMediaPreview      = item("notification_media_preview",       R.string.opt_notification_media_preview_label,       R.string.opt_notification_media_preview_desc,       false, Category.NOTIFICATION, R.string.sec_notification_message);
  public final Item removeNotificationMuteButton  = item("remove_notification_mute_button",  R.string.opt_remove_notification_mute_button_label,  R.string.opt_remove_notification_mute_button_desc,  false, Category.NOTIFICATION, R.string.sec_notification_message);
  public final Item notificationMarkAsRead        = item("notification_mark_as_read",        R.string.opt_notification_mark_as_read_label,        R.string.opt_notification_mark_as_read_desc,        false, Category.NOTIFICATION, R.string.sec_notification_message);
  public final Item experimentalFcmFix            = item("experimental_fcm_fix",             R.string.opt_experimental_fcm_fix_label,             R.string.opt_experimental_fcm_fix_desc,             false, Category.NOTIFICATION, R.string.sec_notification_delivery).enabledByDefaultWhenRootless();
  public final Item fcmFixMode                    = item("fcm_fix_mode",                     R.string.opt_fcm_fix_mode_label,                     R.string.opt_fcm_fix_mode_desc,                     false, Category.NOTIFICATION, R.string.sec_notification_delivery).requires("experimental_fcm_fix").defaultValue(FcmFixHook.MODE_FIS);
  public final Item fcmForceRegistration          = item("fcm_force_registration",           R.string.opt_fcm_force_registration_label,           R.string.opt_fcm_force_registration_desc,           false, Category.NOTIFICATION, R.string.sec_notification_delivery).requires("experimental_fcm_fix");
  public final Item lineForegroundKeepAlive       = item("line_foreground_keep_alive",       R.string.opt_line_foreground_keep_alive_label,       R.string.opt_line_foreground_keep_alive_desc,       false, Category.NOTIFICATION, R.string.sec_notification_delivery).immediate();
  public final Item disableCustomRingback         = item("disable_custom_ringback",          R.string.opt_disable_custom_ringback_label,          R.string.opt_disable_custom_ringback_desc,          false, Category.NOTIFICATION, R.string.sec_call);
  public final Item useCustomRingtone             = item("use_custom_ringtone",              R.string.opt_use_custom_ringtone_label,              R.string.opt_use_custom_ringtone_desc,              false, Category.NOTIFICATION, R.string.sec_call);
  public final Item customRingtonePath            = item("custom_ringtone_path",             R.string.opt_custom_ringtone_path_label,             R.string.opt_custom_ringtone_path_desc,             false, Category.NOTIFICATION, R.string.sec_call).fileBacked();
  public final Item silentCallRecording           = item("silent_call_recording",            R.string.opt_silent_call_recording_label,            R.string.opt_silent_call_recording_desc,            false, Category.NOTIFICATION, R.string.sec_call);
  public final Item disableIncomingCallInCall     = item("disable_incoming_call_in_call",    R.string.opt_disable_incoming_call_in_call_label,    R.string.opt_disable_incoming_call_in_call_desc,    false, Category.NOTIFICATION, R.string.sec_call);
  public final Item fixSignatureMismatch          = item("fix_signature_mismatch",           R.string.opt_fix_signature_mismatch_label,           R.string.opt_fix_signature_mismatch_desc,           true,  Category.SYSTEM,       0);
  public final Item fixDowngradeCrash             = item("fix_downgrade_crash",              R.string.opt_fix_downgrade_crash_label,              R.string.opt_fix_downgrade_crash_desc,              true,  Category.SYSTEM,       0);
  public final Item debugMenu                     = item("debug_menu",                       R.string.opt_debug_menu_label,                       R.string.opt_debug_menu_desc,                       true,  Category.SYSTEM,       0).immediate();
  // @formatter:on

  public final Item[] items = _reg.toArray(new Item[0]);

  public final Group hiddenTabs =
      new Group(
          R.string.opt_hide_tabs_label,
          R.string.opt_hide_tabs_desc,
          removeTabNews,
          removeTabMini,
          removeTabCommerce,
          removeTabWallet,
          removeTabOpenChat);
  public final Group hiddenHeaderButtons =
      new Group(
          R.string.opt_hide_header_buttons_label,
          R.string.opt_hide_header_buttons_desc,
          removeAiFriendsButton,
          removeOpenChatButton,
          removeCalendarButton,
          removeAlbumButton);
  public final Group[] groups = {hiddenTabs, hiddenHeaderButtons};

  public Group groupOf(Item item) {
    for (Group g : groups) {
      if (g.contains(item)) return g;
    }
    return null;
  }

  public Item find(String key) {
    for (Item i : items) {
      if (i.key.equals(key)) return i;
    }
    return null;
  }

  public boolean isBlocked(Item item) {
    if (item.disabledWhenEnabledKey != null) {
      Item blocker = find(item.disabledWhenEnabledKey);
      if (blocker != null && blocker.enabled) return true;
    }
    if (item.requiredEnabledKey != null) {
      Item req = find(item.requiredEnabledKey);
      if (req != null && !req.enabled) return true;
    }
    return false;
  }

  public boolean isEffective(Item item) {
    return item.enabled && !isBlocked(item);
  }
}
