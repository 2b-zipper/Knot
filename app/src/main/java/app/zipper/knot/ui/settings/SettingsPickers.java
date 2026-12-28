package app.zipper.knot.ui.settings;

import android.content.Context;
import android.widget.Toast;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.hooks.FcmFixHook;
import app.zipper.knot.hooks.HomeTabTypeHook;
import app.zipper.knot.hooks.ReactionNotification;
import app.zipper.knot.mapping.Mappings;
import app.zipper.knot.utils.ModuleResources;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SettingsPickers {

  private SettingsPickers() {}

  static boolean ensureStorageReady(Context ctx) {
    SettingsStore.StorageState state = SettingsStore.storageState();
    if (state == SettingsStore.StorageState.READY) return true;
    toast(
        ctx,
        ModuleResources.get(
            state == SettingsStore.StorageState.PERMISSION_LOST
                ? R.string.desc_path_permission_lost
                : R.string.settings_path_picker_hint));
    return false;
  }

  static void toast(Context ctx, String message) {
    Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show();
  }

  static void confirmReset(KnotSettingsDialog dialog) {
    SettingsDialogs.showConfirm(
        dialog.dialogContext(),
        ModuleResources.get(R.string.settings_reset),
        ModuleResources.get(R.string.settings_reset_confirm),
        ModuleResources.get(R.string.settings_reset_ok),
        ModuleResources.get(R.string.settings_cancel),
        true,
        () -> {
          SettingsStore.reset();
          SettingsStore.load(Main.options);
          ModuleResources.invalidate();
          dialog.onConfigChanged();
        },
        null);
  }

  static void confirmMappingReset(Context ctx, KnotSettingsDialog dialog) {
    SettingsDialogs.showConfirm(
        dialog.dialogContext(),
        ModuleResources.get(R.string.opt_reset_mappings_label),
        ModuleResources.get(R.string.opt_reset_mappings_confirm),
        ModuleResources.get(R.string.settings_reset_ok),
        ModuleResources.get(R.string.settings_cancel),
        true,
        () -> {
          Mappings.reset(ctx);
          dialog.onMappingsReset();
        },
        null);
  }

  static void openFileActions(
      KnotSettingsDialog dialog, String title, Runnable pick, Runnable clear) {
    String[] actions = {
      ModuleResources.get(R.string.file_choose_other), ModuleResources.get(R.string.file_clear)
    };
    SettingsDialogs.showActions(
        dialog.dialogContext(),
        title,
        actions,
        new boolean[] {false, true},
        which -> (which == 0 ? pick : clear).run());
  }

  static String languageLabel() {
    String tag = ModuleResources.language();
    return tag.isEmpty()
        ? ModuleResources.get(R.string.language_system)
        : ModuleResources.displayName(tag);
  }

  static void openLanguagePicker(Context ctx, KnotSettingsDialog dialog) {
    if (!ensureStorageReady(ctx)) return;
    List<String> values = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    values.add(ModuleResources.LANGUAGE_SYSTEM);
    labels.add(ModuleResources.get(R.string.language_system));
    for (String tag : ModuleResources.SUPPORTED_LANGUAGES) {
      values.add(tag);
      labels.add(ModuleResources.displayName(tag));
    }

    SettingsDialogs.showSingleChoice(
        dialog.dialogContext(),
        ModuleResources.get(R.string.opt_language_label),
        labels.toArray(new String[0]),
        Math.max(values.indexOf(ModuleResources.language()), 0),
        which -> {
          if (!ModuleResources.setLanguage(values.get(which))) {
            toast(ctx, ModuleResources.get(R.string.settings_save_failed));
            return;
          }
          dialog.onLanguageChanged();
        });
  }

  static String fcmFixModeLabel() {
    return ModuleResources.get(
        FcmFixHook.MODE_LEGY.equals(fcmFixMode())
            ? R.string.fcm_fix_mode_legy
            : R.string.fcm_fix_mode_fis);
  }

  static void openFcmFixModePicker(Context ctx, KnotSettingsDialog dialog, KnotConfig.Item item) {
    if (!ensureStorageReady(ctx)) return;
    List<String> values = new ArrayList<>();
    values.add(FcmFixHook.MODE_LEGY);
    values.add(FcmFixHook.MODE_FIS);

    String[] labels = {
      ModuleResources.get(R.string.fcm_fix_mode_legy),
      ModuleResources.get(R.string.fcm_fix_mode_fis)
    };

    showChoicePicker(ctx, dialog, item, values, labels, fcmFixMode());
  }

  static String reactionTargetLabel() {
    return ModuleResources.get(
        ReactionNotification.TARGET_OWN.equals(reactionTarget())
            ? R.string.reaction_notif_target_own
            : R.string.reaction_notif_target_all);
  }

  static void openReactionTargetPicker(
      Context ctx, KnotSettingsDialog dialog, KnotConfig.Item item) {
    if (!ensureStorageReady(ctx)) return;
    List<String> values = new ArrayList<>();
    values.add(ReactionNotification.TARGET_ALL);
    values.add(ReactionNotification.TARGET_OWN);

    String[] labels = {
      ModuleResources.get(R.string.reaction_notif_target_all),
      ModuleResources.get(R.string.reaction_notif_target_own)
    };

    showChoicePicker(ctx, dialog, item, values, labels, reactionTarget());
  }

  static String homeTabTypeLabel(KnotConfig.Item item) {
    String homeType = SettingsStore.getString(item.key, item.defaultValue);
    return homeType.isEmpty() ? ModuleResources.get(R.string.home_type_default) : homeType;
  }

  static void openHomeTypePicker(Context ctx, KnotSettingsDialog dialog, KnotConfig.Item item) {
    if (!ensureStorageReady(ctx)) return;
    List<String> values = new ArrayList<>();
    values.add("");
    values.addAll(HomeTabTypeHook.availableHomeTypes(ctx.getClassLoader()));

    String[] labels = values.toArray(new String[0]);
    labels[0] = ModuleResources.get(R.string.home_type_default);

    showChoicePicker(ctx, dialog, item, values, labels, SettingsStore.getString(item.key, ""));
  }

  static String groupSummary(KnotConfig.Group group) {
    StringBuilder sb = new StringBuilder();
    for (KnotConfig.Item item : group.items) {
      if (!SettingsStore.get(item.key, item.enabled)) continue;
      if (sb.length() > 0) sb.append(", ");
      sb.append(item.label());
    }
    return sb.toString();
  }

  static void openGroupPicker(Context ctx, KnotSettingsDialog dialog, KnotConfig.Group group) {
    if (!ensureStorageReady(ctx)) return;
    KnotConfig.Item[] items = group.items;
    String[] labels = new String[items.length];
    boolean[] initial = new boolean[items.length];
    for (int i = 0; i < items.length; i++) {
      labels[i] = items[i].label();
      initial[i] = SettingsStore.get(items[i].key, items[i].enabled);
    }

    SettingsDialogs.showMultiChoice(
        dialog.dialogContext(),
        group.label(),
        labels,
        initial,
        selected -> {
          Map<String, Object> updates = new LinkedHashMap<>();
          for (int i = 0; i < items.length; i++) {
            if (selected[i] != initial[i]) updates.put(items[i].key, selected[i]);
          }
          if (updates.isEmpty()) return;
          if (!saveItems(updates)) {
            toast(ctx, ModuleResources.get(R.string.settings_save_failed));
            return;
          }
          dialog.onConfigChanged();
        });
  }

  static void confirmFcmRegistration(Context ctx, KnotSettingsDialog dialog) {
    SettingsDialogs.showConfirm(
        dialog.dialogContext(),
        ModuleResources.get(R.string.opt_fcm_force_registration_label),
        ModuleResources.get(R.string.fcm_force_registration_confirm),
        ModuleResources.get(R.string.fcm_force_registration_ok),
        ModuleResources.get(R.string.settings_cancel),
        false,
        () -> forceFcmRegistration(ctx),
        null);
  }

  private static void forceFcmRegistration(Context ctx) {
    toast(
        ctx,
        FcmFixHook.requestFcmTokenRefresh(ctx.getClassLoader())
            ? ModuleResources.get(R.string.fcm_force_registration_started)
            : ModuleResources.get(R.string.fcm_force_registration_failed));
  }

  private static String fcmFixMode() {
    KnotConfig.Item item = Main.options.fcmFixMode;
    return SettingsStore.getString(item.key, item.defaultValue);
  }

  private static String reactionTarget() {
    KnotConfig.Item item = Main.options.reactionNotificationTarget;
    return SettingsStore.getString(item.key, item.defaultValue);
  }

  private static void showChoicePicker(
      Context ctx,
      KnotSettingsDialog dialog,
      KnotConfig.Item item,
      List<String> values,
      String[] labels,
      String current) {
    SettingsDialogs.showSingleChoice(
        dialog.dialogContext(),
        item.label(),
        labels,
        Math.max(values.indexOf(current), 0),
        which -> {
          String selected = values.get(which);
          if (selected.equals(current)) return;
          if (!saveItem(item.key, selected)) {
            toast(ctx, ModuleResources.get(R.string.settings_save_failed));
            return;
          }
          dialog.onConfigChanged();
        });
  }

  private static boolean saveItem(String key, String value) {
    if (!SettingsStore.save(key, value)) return false;
    KnotConfig.Item registered = Main.options.find(key);
    if (registered != null) registered.value = value;
    return true;
  }

  private static boolean saveItems(Map<String, Object> updates) {
    if (!SettingsStore.saveAll(updates)) return false;
    for (Map.Entry<String, Object> entry : updates.entrySet()) {
      KnotConfig.Item registered = Main.options.find(entry.getKey());
      if (registered == null) continue;
      Object val = entry.getValue();
      if (val instanceof Boolean) registered.enabled = (Boolean) val;
      else if (val instanceof String) registered.value = (String) val;
    }
    return true;
  }
}
