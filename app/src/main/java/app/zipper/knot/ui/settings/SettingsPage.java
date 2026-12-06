package app.zipper.knot.ui.settings;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.hooks.BackupRestoreHook;
import app.zipper.knot.hooks.FcmFixHook;
import app.zipper.knot.hooks.HomeTabTypeHook;
import app.zipper.knot.hooks.ReactionNotification;
import app.zipper.knot.mapping.Mappings;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class SettingsPage {

  private static final KnotConfig.Category[] DISPLAY_CATEGORIES = {
    KnotConfig.Category.PRIVACY,
    KnotConfig.Category.CHAT,
    KnotConfig.Category.DISPLAY,
    KnotConfig.Category.NOTIFICATION,
    KnotConfig.Category.SYSTEM
  };

  private static volatile Object toggleType = null;
  private static volatile Object statusEnum = null;

  private final Context ctx;
  private final KnotSettingsDialog dialog;
  private final LinearLayout list;

  private SettingsPage(Context ctx, KnotSettingsDialog dialog) {
    this.ctx = ctx;
    this.dialog = dialog;
    this.list = new LinearLayout(ctx);
  }

  public static View build(Context ctx, KnotSettingsDialog dialog, KnotConfig.Category category) {
    return new SettingsPage(ctx, dialog).render(category, false);
  }

  public static View buildAllCategories(Context ctx, KnotSettingsDialog dialog) {
    return new SettingsPage(ctx, dialog).render(null, true);
  }

  public static void filter(View pageRoot, String query) {
    ViewGroup list;
    if (pageRoot instanceof ScrollView) {
      list = (ViewGroup) ((ScrollView) pageRoot).getChildAt(0);
    } else if (pageRoot instanceof ViewGroup) {
      list = (ViewGroup) pageRoot;
    } else {
      return;
    }
    if (list == null) return;

    boolean isSearching = !query.isEmpty();
    View lastHeader = null;
    int itemsInCurrentSection = 0;

    for (int i = 0; i < list.getChildCount(); i++) {
      View child = list.getChildAt(i);
      Object tag = child.getTag();

      if (SettingsViews.TAG_SECTION_HEADER.equals(tag)) {
        if (lastHeader != null) {
          lastHeader.setVisibility(
              itemsInCurrentSection > 0 || !isSearching ? View.VISIBLE : View.GONE);
        }
        lastHeader = child;
        itemsInCurrentSection = 0;
        continue;
      }

      if (!isSearching) {
        child.setVisibility(View.VISIBLE);
        continue;
      }

      if (tag instanceof String) {
        boolean matches = ((String) tag).contains(query);
        child.setVisibility(matches ? View.VISIBLE : View.GONE);
        if (matches) itemsInCurrentSection++;
      }
    }

    if (lastHeader != null) {
      lastHeader.setVisibility(
          itemsInCurrentSection > 0 || !isSearching ? View.VISIBLE : View.GONE);
    }
  }

  private View render(KnotConfig.Category category, boolean expandAll) {
    int bgColor = LineTheme.backgroundColor(ctx);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setBackgroundColor(bgColor);
    list.setPadding(0, 0, 0, dp(ctx, 64));

    if (category != null) {
      addCategoryItems(category);
    } else {
      addStorageSection();

      if (expandAll) {
        for (KnotConfig.Category cat : DISPLAY_CATEGORIES) {
          sectionHeader(cat.label());
          addCategoryItems(cat);
        }
      } else {
        sectionHeader(ModuleResources.get(R.string.settings_title));
        for (KnotConfig.Category cat : DISPLAY_CATEGORIES) {
          row().title(cat.label()).onClick(v -> dialog.openCategory(ctx, cat)).add();
        }
      }

      addBackupSection();
      addOtherSection();
    }

    ScrollView scroller = new ScrollView(ctx);
    scroller.setBackgroundColor(bgColor);
    scroller.addView(list);
    return scroller;
  }

  private SettingsViews.Row row() {
    return SettingsViews.row(ctx, list);
  }

  private void sectionHeader(String text) {
    SettingsViews.sectionHeader(ctx, list, text);
  }

  private void addStorageSection() {
    sectionHeader(ModuleResources.get(R.string.cat_storage));

    SettingsStore.StorageState state = SettingsStore.storageState();
    String activePath = SettingsStore.getSettingsDir();
    boolean permissionLost = state == SettingsStore.StorageState.PERMISSION_LOST;
    String description =
        ModuleResources.get(
            permissionLost ? R.string.desc_path_permission_lost : R.string.desc_path_row);
    row()
        .title(
            activePath == null
                ? ModuleResources.get(R.string.settings_path_picker_hint)
                : activePath)
        .description(description)
        .titleColor(
            state == SettingsStore.StorageState.READY ? LineTheme.accentGreen(ctx) : Color.RED)
        .searchTag(SettingsViews.searchTag(ModuleResources.get(R.string.cat_storage), description))
        .onClick(v -> SettingsFilePickers.openFolderPicker(ctx))
        .add();
  }

  private void addBackupSection() {
    sectionHeader(ModuleResources.get(R.string.cat_backup));

    row()
        .title(ModuleResources.get(R.string.opt_backup_label))
        .description(ModuleResources.get(R.string.opt_backup_desc))
        .onClick(v -> BackupRestoreHook.runBackup(ctx))
        .add();

    row()
        .title(ModuleResources.get(R.string.opt_restore_label))
        .description(ModuleResources.get(R.string.opt_restore_desc))
        .onClick(v -> SettingsFilePickers.openRestorePicker(ctx))
        .add();
  }

  private void addOtherSection() {
    sectionHeader(ModuleResources.get(R.string.cat_other));

    row()
        .title(ModuleResources.get(R.string.opt_language_label))
        .description(ModuleResources.get(R.string.opt_language_desc))
        .value(languageLabel())
        .onClick(v -> openLanguagePicker())
        .add();

    row()
        .title(ModuleResources.get(R.string.opt_restart_label))
        .description(ModuleResources.get(R.string.opt_restart_desc))
        .noArrow()
        .onClick(v -> dialog.promptRestart())
        .add();

    row()
        .title(ModuleResources.get(R.string.opt_reset_mappings_label))
        .description(ModuleResources.get(R.string.opt_reset_mappings_desc))
        .noArrow()
        .onClick(v -> confirmMappingReset())
        .add();

    row()
        .title(ModuleResources.get(R.string.opt_about_label))
        .description(ModuleResources.get(R.string.opt_about_desc))
        .onClick(v -> dialog.openAbout(ctx))
        .add();

    row()
        .title(ModuleResources.get(R.string.settings_reset))
        .description(ModuleResources.get(R.string.desc_reset_row))
        .titleColor(Color.RED)
        .noArrow()
        .onClick(v -> confirmReset())
        .add();
  }

  private void confirmReset() {
    Context dialogCtx = dialog.dialogContext();
    LineTheme.applyDialogColors(
        new AlertDialog.Builder(dialogCtx, LineTheme.dialogTheme(dialogCtx))
            .setTitle(ModuleResources.get(R.string.settings_reset))
            .setMessage(ModuleResources.get(R.string.settings_reset_confirm))
            .setPositiveButton(
                ModuleResources.get(R.string.settings_reset_ok),
                (d, w) -> {
                  SettingsStore.reset();
                  SettingsStore.load(Main.options);
                  ModuleResources.invalidate();
                  dialog.onConfigChanged();
                })
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        dialogCtx);
  }

  private void confirmMappingReset() {
    Context dialogCtx = dialog.dialogContext();
    LineTheme.applyDialogColors(
        new AlertDialog.Builder(dialogCtx, LineTheme.dialogTheme(dialogCtx))
            .setTitle(ModuleResources.get(R.string.opt_reset_mappings_label))
            .setMessage(ModuleResources.get(R.string.opt_reset_mappings_confirm))
            .setPositiveButton(
                ModuleResources.get(R.string.settings_reset_ok),
                (d, w) -> {
                  Mappings.reset(ctx);
                  dialog.onMappingsReset();
                })
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        dialogCtx);
  }

  private void addCategoryItems(KnotConfig.Category category) {
    int lastSectionRes = 0;
    for (KnotConfig.Item item : Main.options.items) {
      if (item.category != category) continue;
      if (item.sectionRes != 0 && item.sectionRes != lastSectionRes) {
        sectionHeader(item.section());
        lastSectionRes = item.sectionRes;
      }
      addItemRow(item);
    }
  }

  private void addItemRow(KnotConfig.Item item) {
    try {
      KnotConfig.Group group = Main.options.groupOf(item);
      if (group != null) {
        if (item == group.items[0]) addGroupRow(group);
        return;
      }
      switch (item.key) {
        case "custom_font_path":
          String fontName = SettingsFilePickers.currentFontName();
          addFileRow(
              item,
              fontName,
              styledFontName(item.value, fontName),
              () -> SettingsFilePickers.openFontPicker(ctx),
              () -> SettingsFilePickers.clearFont(ctx));
          break;
        case "custom_ringtone_path":
          addFileRow(
              item,
              SettingsFilePickers.currentRingtoneName(),
              () -> SettingsFilePickers.openRingtonePicker(ctx),
              () -> SettingsFilePickers.clearRingtone(ctx));
          break;
        case "home_tab_type":
          String homeType = SettingsStore.getString(item.key, "");
          addPickerRow(
              item,
              homeType.isEmpty() ? ModuleResources.get(R.string.home_type_default) : homeType,
              v -> openHomeTypePicker(item));
          break;
        case "fcm_fix_mode":
          addPickerRow(item, fcmFixModeLabel(), v -> openFcmFixModePicker(item));
          break;
        case "reaction_notification_target":
          addPickerRow(item, reactionTargetLabel(), v -> openReactionTargetPicker(item));
          break;
        case "fcm_force_registration":
          addPickerRow(item, v -> forceFcmRegistration());
          break;
        default:
          addToggleRow(item);
      }
    } catch (Throwable ignored) {
    }
  }

  private void addPickerRow(KnotConfig.Item item, View.OnClickListener onClick) {
    addPickerRow(item, null, onClick);
  }

  private void addFileRow(KnotConfig.Item item, String fileName, Runnable pick, Runnable clear) {
    addFileRow(item, fileName, fileName, pick, clear);
  }

  private void addFileRow(
      KnotConfig.Item item,
      String fileName,
      CharSequence displayValue,
      Runnable pick,
      Runnable clear) {
    boolean selected = new File(item.value).isFile();
    addPickerRow(
        item,
        selected ? displayValue : "",
        v -> {
          if (!selected) {
            pick.run();
          } else {
            openFileActions(fileName.isEmpty() ? item.label() : fileName, pick, clear);
          }
        });
  }

  private static CharSequence styledFontName(String path, String name) {
    if (name == null || name.isEmpty()) return "";
    Typeface typeface = SettingsFilePickers.currentFontTypeface(path);
    if (typeface == null) return name;
    SpannableString span = new SpannableString(name);
    span.setSpan(
        new MetricAffectingSpan() {
          @Override
          public void updateDrawState(TextPaint paint) {
            paint.setTypeface(typeface);
          }

          @Override
          public void updateMeasureState(TextPaint paint) {
            paint.setTypeface(typeface);
          }
        },
        0,
        name.length(),
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return span;
  }

  private void openFileActions(String title, Runnable pick, Runnable clear) {
    String[] actions = {
      ModuleResources.get(R.string.file_choose_other), ModuleResources.get(R.string.file_clear)
    };
    LineTheme.applyDialogColors(
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setTitle(title)
            .setItems(actions, (d, which) -> (which == 0 ? pick : clear).run())
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        ctx);
  }

  private void addPickerRow(
      KnotConfig.Item item, CharSequence value, View.OnClickListener onClick) {
    View row =
        row()
            .title(item.label())
            .description(item.description())
            .value(value)
            .divider()
            .onClick(
                v -> {
                  if (!isDisabled(item)) onClick.onClick(v);
                })
            .add();
    if (row == null || !hasDependency(item)) return;
    Runnable refreshState = () -> row.setAlpha(isDisabled(item) ? 0.5f : 1.0f);
    dialog.addStateRefresher(refreshState);
    refreshState.run();
  }

  private static boolean hasDependency(KnotConfig.Item item) {
    return item.disabledWhenEnabledKey != null || item.requiredEnabledKey != null;
  }

  private static boolean isDisabled(KnotConfig.Item item) {
    if (item.disabledWhenEnabledKey != null && isEnabled(item.disabledWhenEnabledKey)) {
      return true;
    }
    return item.requiredEnabledKey != null && !isEnabled(item.requiredEnabledKey);
  }

  private static boolean isEnabled(String key) {
    KnotConfig.Item item = Main.options.find(key);
    return SettingsStore.get(key, item != null && item.defaultEnabled());
  }

  private void addToggleRow(KnotConfig.Item item) {
    LineVersion.Config cfg = LineVersion.get();
    View row = LayoutInflater.from(ctx).inflate(cfg.res.layoutCheckbox, list, false);

    Reflect.callMethod(row, cfg.settings.methodSetTitleText, item.label());
    Reflect.callMethod(row, cfg.settings.methodSetDescription, item.description(), null, null);

    cacheToggleConstants(cfg);
    if (toggleType != null) Reflect.callMethod(row, cfg.settings.methodSetItemType, toggleType);
    if (statusEnum != null) Reflect.callMethod(row, cfg.settings.methodSetSyncStatus, statusEnum);

    Reflect.callMethod(
        row, cfg.settings.methodSetChecked, SettingsStore.get(item.key, item.enabled));
    Reflect.callMethod(row, cfg.settings.methodSetDividerVisible, true);

    Runnable refreshState = () -> applyDisabledState(row, item, cfg);
    dialog.addStateRefresher(refreshState);
    refreshState.run();

    row.setOnClickListener(v -> toggleItem(row, item, cfg));
    row.setTag(SettingsViews.searchTag(item.label(), item.description()));
    list.addView(row);
  }

  private void cacheToggleConstants(LineVersion.Config cfg) {
    if (toggleType != null && statusEnum != null) return;
    try {
      View probe = LayoutInflater.from(ctx).inflate(cfg.res.layoutCheckbox, null, false);
      for (Method m : probe.getClass().getMethods()) {
        if (m.getParameterCount() != 1) continue;
        Class<?> p = m.getParameterTypes()[0];
        if (!p.isEnum()) continue;
        if ("setItemType".equals(m.getName())) {
          for (Object c : p.getEnumConstants()) if ("TOGGLE".equals(c.toString())) toggleType = c;
        } else if ("setSyncStatus".equals(m.getName())) {
          for (Object c : p.getEnumConstants()) if ("SUCCESS".equals(c.toString())) statusEnum = c;
        }
      }
    } catch (Throwable ignored) {
    }
  }

  private void applyDisabledState(View row, KnotConfig.Item item, LineVersion.Config cfg) {
    if (!hasDependency(item)) return;
    boolean isDisabled = isDisabled(item);
    row.setAlpha(isDisabled ? 0.5f : 1.0f);
    if (!isDisabled) return;

    Reflect.callMethod(row, cfg.settings.methodSetChecked, false);
    if (!isEnabled(item.key)) return;
    saveItem(item.key, false);
  }

  private void toggleItem(View row, KnotConfig.Item item, LineVersion.Config cfg) {
    if (isDisabled(item)) {
      Reflect.callMethod(row, cfg.settings.methodSetChecked, false);
      return;
    }
    boolean newState = !SettingsStore.get(item.key, item.enabled);
    Reflect.callMethod(row, cfg.settings.methodSetChecked, newState);
    saveItem(item.key, newState);
    dialog.onItemToggled();
  }

  private static void saveItem(String key, boolean enabled) {
    SettingsStore.save(key, enabled);
    KnotConfig.Item registered = Main.options.find(key);
    if (registered != null) registered.enabled = enabled;
  }

  static void saveItem(String key, String value) {
    SettingsStore.save(key, value);
    KnotConfig.Item registered = Main.options.find(key);
    if (registered != null) registered.value = value;
  }

  private void forceFcmRegistration() {
    toast(
        FcmFixHook.requestFcmTokenRefresh(ctx.getClassLoader())
            ? ModuleResources.get(R.string.fcm_force_registration_started)
            : ModuleResources.get(R.string.fcm_force_registration_failed));
  }

  private void toast(String message) {
    Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show();
  }

  private static String languageLabel() {
    String tag = ModuleResources.language();
    return tag.isEmpty()
        ? ModuleResources.get(R.string.language_system)
        : ModuleResources.displayName(tag);
  }

  private void openLanguagePicker() {
    List<String> values = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    values.add(ModuleResources.LANGUAGE_SYSTEM);
    labels.add(ModuleResources.get(R.string.language_system));
    for (String tag : ModuleResources.SUPPORTED_LANGUAGES) {
      values.add(tag);
      labels.add(ModuleResources.displayName(tag));
    }

    Context dialogCtx = dialog.dialogContext();
    LineTheme.applyDialogColors(
        new AlertDialog.Builder(dialogCtx, LineTheme.dialogTheme(dialogCtx))
            .setTitle(ModuleResources.get(R.string.opt_language_label))
            .setSingleChoiceItems(
                labels.toArray(new String[0]),
                Math.max(values.indexOf(ModuleResources.language()), 0),
                (d, which) -> {
                  ModuleResources.setLanguage(values.get(which));
                  d.dismiss();
                  dialog.onLanguageChanged();
                })
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        dialogCtx);
  }

  private static String fcmFixMode() {
    return SettingsStore.getString("fcm_fix_mode", FcmFixHook.MODE_FIS);
  }

  private static String fcmFixModeLabel() {
    return ModuleResources.get(
        FcmFixHook.MODE_LEGY.equals(fcmFixMode())
            ? R.string.fcm_fix_mode_legy
            : R.string.fcm_fix_mode_fis);
  }

  private void openFcmFixModePicker(KnotConfig.Item item) {
    List<String> values = new ArrayList<>();
    values.add(FcmFixHook.MODE_LEGY);
    values.add(FcmFixHook.MODE_FIS);

    String[] labels = {
      ModuleResources.get(R.string.fcm_fix_mode_legy),
      ModuleResources.get(R.string.fcm_fix_mode_fis)
    };

    showChoicePicker(item, values, labels, fcmFixMode());
  }

  private static String reactionTarget() {
    return SettingsStore.getString("reaction_notification_target", ReactionNotification.TARGET_ALL);
  }

  private static String reactionTargetLabel() {
    return ModuleResources.get(
        ReactionNotification.TARGET_OWN.equals(reactionTarget())
            ? R.string.reaction_notif_target_own
            : R.string.reaction_notif_target_all);
  }

  private void openReactionTargetPicker(KnotConfig.Item item) {
    List<String> values = new ArrayList<>();
    values.add(ReactionNotification.TARGET_ALL);
    values.add(ReactionNotification.TARGET_OWN);

    String[] labels = {
      ModuleResources.get(R.string.reaction_notif_target_all),
      ModuleResources.get(R.string.reaction_notif_target_own)
    };

    showChoicePicker(item, values, labels, reactionTarget());
  }

  private void openHomeTypePicker(KnotConfig.Item item) {
    List<String> values = new ArrayList<>();
    values.add("");
    values.addAll(HomeTabTypeHook.availableHomeTypes(ctx.getClassLoader()));

    String[] labels = values.toArray(new String[0]);
    labels[0] = ModuleResources.get(R.string.home_type_default);

    showChoicePicker(item, values, labels, SettingsStore.getString(item.key, ""));
  }

  private void addGroupRow(KnotConfig.Group group) {
    String title = group.label();
    String desc = group.description();
    row()
        .title(title)
        .description(desc)
        .value(groupSummary(group))
        .divider()
        .searchTag(groupSearchTag(group, title, desc))
        .onClick(v -> openGroupPicker(group))
        .add();
  }

  private static String groupSummary(KnotConfig.Group group) {
    StringBuilder sb = new StringBuilder();
    for (KnotConfig.Item item : group.items) {
      if (!SettingsStore.get(item.key, item.enabled)) continue;
      if (sb.length() > 0) sb.append(", ");
      sb.append(item.label());
    }
    return sb.toString();
  }

  private static String groupSearchTag(KnotConfig.Group group, String title, String desc) {
    StringBuilder sb = new StringBuilder(title);
    if (desc != null && !desc.isEmpty()) sb.append(' ').append(desc);
    for (KnotConfig.Item item : group.items) {
      sb.append(' ').append(item.label());
    }
    return sb.toString().toLowerCase();
  }

  private void openGroupPicker(KnotConfig.Group group) {
    KnotConfig.Item[] items = group.items;
    String[] labels = new String[items.length];
    boolean[] checked = new boolean[items.length];
    boolean[] initial = new boolean[items.length];
    for (int i = 0; i < items.length; i++) {
      labels[i] = items[i].label();
      checked[i] = SettingsStore.get(items[i].key, items[i].enabled);
      initial[i] = checked[i];
    }

    LineTheme.applyDialogColors(
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setTitle(group.label())
            .setMultiChoiceItems(
                labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton(
                ModuleResources.get(R.string.common_ok),
                (d, w) -> {
                  boolean changed = false;
                  for (int i = 0; i < items.length; i++) {
                    if (checked[i] == initial[i]) continue;
                    saveItem(items[i].key, checked[i]);
                    changed = true;
                  }
                  if (changed) dialog.onConfigChanged();
                })
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        ctx);
  }

  private void showChoicePicker(
      KnotConfig.Item item, List<String> values, String[] labels, String current) {
    LineTheme.applyDialogColors(
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setTitle(item.label())
            .setSingleChoiceItems(
                labels,
                Math.max(values.indexOf(current), 0),
                (d, which) -> {
                  String selected = values.get(which);
                  d.dismiss();
                  if (selected.equals(current)) return;
                  saveItem(item.key, selected);
                  dialog.onConfigChanged();
                })
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        ctx);
  }
}
