package app.zipper.knot.ui.settings;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.MetricAffectingSpan;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.hooks.BackupRestoreHook;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.io.File;
import java.util.Locale;

public final class SettingsPage {

  private static final String TAG_EMPTY_STATE = "search_empty_state";

  private static final KnotConfig.Category[] DISPLAY_CATEGORIES = {
    KnotConfig.Category.PRIVACY,
    KnotConfig.Category.CHAT,
    KnotConfig.Category.DISPLAY,
    KnotConfig.Category.NOTIFICATION,
    KnotConfig.Category.SYSTEM
  };

  private final Context ctx;
  private final KnotSettingsDialog dialog;
  private final LinearLayout list;
  private String[] searchTokens;
  private String pendingHeader;
  private int matchedCount;

  private SettingsPage(Context ctx, KnotSettingsDialog dialog) {
    this.ctx = ctx;
    this.dialog = dialog;
    this.list = new LinearLayout(ctx);
  }

  public static View build(Context ctx, KnotSettingsDialog dialog, KnotConfig.Category category) {
    return new SettingsPage(ctx, dialog).render(category, null);
  }

  public static View buildSearch(Context ctx, KnotSettingsDialog dialog, String query) {
    return new SettingsPage(ctx, dialog).render(null, query);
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

    String[] tokens = parseTokens(query);
    boolean isSearching = tokens != null;
    View lastHeader = null;
    View emptyView = null;
    int itemsInCurrentSection = 0;
    int totalMatches = 0;

    for (int i = 0; i < list.getChildCount(); i++) {
      View child = list.getChildAt(i);
      Object tag = child.getTag();

      if (TAG_EMPTY_STATE.equals(tag)) {
        emptyView = child;
        continue;
      }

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
        boolean matches = matchesAll((String) tag, tokens);
        child.setVisibility(matches ? View.VISIBLE : View.GONE);
        if (matches) {
          itemsInCurrentSection++;
          totalMatches++;
        }
      }
    }

    if (lastHeader != null) {
      lastHeader.setVisibility(
          itemsInCurrentSection > 0 || !isSearching ? View.VISIBLE : View.GONE);
    }
    if (emptyView != null) {
      emptyView.setVisibility(isSearching && totalMatches == 0 ? View.VISIBLE : View.GONE);
    }
  }

  private static String[] parseTokens(String query) {
    String trimmed = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
    return trimmed.isEmpty() ? null : trimmed.split("\\s+");
  }

  private static boolean matchesAll(String text, String[] tokens) {
    for (String token : tokens) {
      if (!text.contains(token)) return false;
    }
    return true;
  }

  private View render(KnotConfig.Category category, String searchQuery) {
    int bgColor = LineTheme.backgroundColor(ctx);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setBackgroundColor(bgColor);
    SettingsViews.padBottomForSystemBars(list, dp(ctx, 24));
    searchTokens = parseTokens(searchQuery);
    pendingHeader = null;
    matchedCount = 0;

    if (category != null) {
      addCategoryItems(category);
    } else {
      addStorageSection();

      if (searchTokens != null) {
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

    TextView empty = buildEmptySearchView();
    if (searchTokens != null && matchedCount == 0) empty.setVisibility(View.VISIBLE);
    list.addView(empty);

    ScrollView scroller = new ScrollView(ctx);
    scroller.setBackgroundColor(bgColor);
    scroller.addView(list);
    return scroller;
  }

  private TextView buildEmptySearchView() {
    TextView empty = new TextView(ctx);
    empty.setTag(TAG_EMPTY_STATE);
    empty.setText(ModuleResources.get(R.string.settings_search_empty));
    empty.setTextColor(LineTheme.secondaryTextColor(ctx));
    empty.setTextSize(14);
    empty.setGravity(Gravity.CENTER);
    empty.setPadding(dp(ctx, 24), dp(ctx, 48), dp(ctx, 24), dp(ctx, 48));
    empty.setVisibility(View.GONE);
    return empty;
  }

  private SettingsViews.Row row() {
    return SettingsViews.row(ctx, list);
  }

  private void sectionHeader(String text) {
    if (searchTokens != null) {
      pendingHeader = text;
    } else {
      SettingsViews.sectionHeader(ctx, list, text);
    }
  }

  private void flushPendingHeader() {
    if (pendingHeader == null) return;
    SettingsViews.sectionHeader(ctx, list, pendingHeader);
    pendingHeader = null;
  }

  private boolean acceptRow(String searchTag) {
    if (searchTokens != null && (searchTag == null || !matchesAll(searchTag, searchTokens))) {
      return false;
    }
    flushPendingHeader();
    matchedCount++;
    return true;
  }

  private void addStorageSection() {
    sectionHeader(ModuleResources.get(R.string.cat_storage));

    SettingsStore.StorageState state = SettingsStore.storageState();
    String activePath = SettingsStore.getSettingsDir();
    boolean permissionLost = state == SettingsStore.StorageState.PERMISSION_LOST;
    String description =
        ModuleResources.get(
            permissionLost ? R.string.desc_path_permission_lost : R.string.desc_path_row);
    String searchTag =
        SettingsViews.searchTag(ModuleResources.get(R.string.cat_storage), description);
    if (!acceptRow(searchTag)) return;
    row()
        .title(
            activePath == null
                ? ModuleResources.get(R.string.settings_path_picker_hint)
                : activePath)
        .description(description)
        .titleColor(
            state == SettingsStore.StorageState.READY
                ? LineTheme.accentGreen(ctx)
                : SettingsDialogs.dangerColor(ctx))
        .searchTag(searchTag)
        .onClick(v -> SettingsFilePickers.openFolderPicker(ctx))
        .add();
  }

  private void addBackupSection() {
    sectionHeader(KnotConfig.Category.BACKUP.label());

    SettingsViews.Row backupRow = acceptedRow(R.string.opt_backup_label, R.string.opt_backup_desc);
    if (backupRow != null) {
      backupRow
          .onClick(
              v -> {
                if (!SettingsPickers.ensureStorageReady(ctx)) return;
                BackupRestoreHook.runBackup(ctx);
              })
          .add();
    }

    SettingsViews.Row restoreRow =
        acceptedRow(R.string.opt_restore_label, R.string.opt_restore_desc);
    if (restoreRow != null) {
      restoreRow.onClick(v -> SettingsFilePickers.openRestorePicker(ctx)).add();
    }
  }

  private SettingsViews.Row acceptedRow(int titleRes, int descRes) {
    String title = ModuleResources.get(titleRes);
    String desc = ModuleResources.get(descRes);
    String tag = SettingsViews.searchTag(title, desc);
    return acceptRow(tag) ? row().title(title).description(desc).searchTag(tag) : null;
  }

  private void addOtherSection() {
    sectionHeader(KnotConfig.Category.OTHER.label());

    SettingsViews.Row lang = acceptedRow(R.string.opt_language_label, R.string.opt_language_desc);
    if (lang != null) {
      lang.value(SettingsPickers.languageLabel())
          .onClick(v -> SettingsPickers.openLanguagePicker(ctx, dialog))
          .add();
    }

    SettingsViews.Row restart = acceptedRow(R.string.opt_restart_label, R.string.opt_restart_desc);
    if (restart != null) restart.noArrow().onClick(v -> dialog.promptRestart()).add();

    SettingsViews.Row resetMaps =
        acceptedRow(R.string.opt_reset_mappings_label, R.string.opt_reset_mappings_desc);
    if (resetMaps != null) {
      resetMaps.noArrow().onClick(v -> SettingsPickers.confirmMappingReset(ctx, dialog)).add();
    }

    SettingsViews.Row about = acceptedRow(R.string.opt_about_label, R.string.opt_about_desc);
    if (about != null) about.onClick(v -> dialog.openAbout(ctx)).add();

    SettingsViews.Row reset = acceptedRow(R.string.settings_reset, R.string.desc_reset_row);
    if (reset != null) {
      reset
          .titleColor(SettingsDialogs.dangerColor(ctx))
          .noArrow()
          .onClick(v -> SettingsPickers.confirmReset(dialog))
          .add();
    }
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
        if (item != group.items[0]) return;
        String title = group.label();
        String desc = group.description();
        String tag = groupSearchTag(group, title, desc);
        if (!acceptRow(tag)) return;
        addGroupRow(group, title, desc, tag);
        return;
      }
      if (!acceptRow(SettingsViews.searchTag(item.label(), item.description()))) return;
      if (item == Main.options.customFontPath) {
        String fontName = SettingsFilePickers.currentFontName();
        String fontPath = SettingsStore.getString(item.key, item.defaultValue);
        addFileRow(
            item,
            fontPath,
            fontName,
            styledFontName(fontPath, fontName),
            () -> SettingsFilePickers.openFontPicker(ctx),
            () -> SettingsFilePickers.clearFont(ctx));
      } else if (item == Main.options.customRingtonePath) {
        addFileRow(
            item,
            SettingsFilePickers.currentRingtoneName(),
            () -> SettingsFilePickers.openRingtonePicker(ctx),
            () -> SettingsFilePickers.clearRingtone(ctx));
      } else if (item == Main.options.homeTabType) {
        addPickerRow(
            item,
            SettingsPickers.homeTabTypeLabel(item),
            v -> SettingsPickers.openHomeTypePicker(ctx, dialog, item));
      } else if (item == Main.options.appIconName) {
        addPickerRow(
            item,
            SettingsPickers.appIconLabel(item),
            v -> SettingsPickers.openAppIconPicker(ctx, dialog, item));
      } else if (item == Main.options.fcmFixMode) {
        addPickerRow(
            item,
            SettingsPickers.fcmFixModeLabel(),
            v -> SettingsPickers.openFcmFixModePicker(ctx, dialog, item));
      } else if (item == Main.options.reactionNotificationTarget) {
        addPickerRow(
            item,
            SettingsPickers.reactionTargetLabel(),
            v -> SettingsPickers.openReactionTargetPicker(ctx, dialog, item));
      } else if (item == Main.options.fcmForceRegistration) {
        addActionRow(item, v -> SettingsPickers.confirmFcmRegistration(ctx, dialog));
      } else {
        addToggleRow(item);
      }
    } catch (Throwable t) {
      Knot.log("Knot: Failed to build settings row for " + item.key + ": " + t);
    }
  }

  private void addActionRow(KnotConfig.Item item, View.OnClickListener onClick) {
    addItemRow(item, null, false, onClick);
  }

  private void addFileRow(KnotConfig.Item item, String fileName, Runnable pick, Runnable clear) {
    String path = SettingsStore.getString(item.key, item.defaultValue);
    addFileRow(item, path, fileName, fileName, pick, clear);
  }

  private void addFileRow(
      KnotConfig.Item item,
      String path,
      String fileName,
      CharSequence displayValue,
      Runnable pick,
      Runnable clear) {
    boolean selected = path != null && !path.isEmpty() && new File(path).isFile();
    addPickerRow(
        item,
        selected ? displayValue : "",
        v -> {
          if (!SettingsPickers.ensureStorageReady(ctx)) return;
          if (!selected) {
            pick.run();
          } else {
            SettingsPickers.openFileActions(
                dialog, fileName.isEmpty() ? item.label() : fileName, pick, clear);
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

  private void addPickerRow(
      KnotConfig.Item item, CharSequence value, View.OnClickListener onClick) {
    addItemRow(item, value, true, onClick);
  }

  private void addItemRow(
      KnotConfig.Item item, CharSequence value, boolean showArrow, View.OnClickListener onClick) {
    SettingsViews.Row builder =
        row()
            .title(item.label())
            .description(item.description())
            .value(value)
            .divider()
            .onClick(
                v -> {
                  if (!isDisabled(item)) onClick.onClick(v);
                });
    if (!showArrow) builder.noArrow();
    View row = builder.add();
    if (row == null || !hasDependency(item)) return;
    Runnable refreshState = () -> row.setAlpha(isDisabled(item) ? 0.5f : 1.0f);
    dialog.addStateRefresher(refreshState);
    refreshState.run();
  }

  private static boolean hasDependency(KnotConfig.Item item) {
    return item.disabledWhenEnabledKey != null || item.requiredEnabledKey != null;
  }

  static boolean isDisabled(KnotConfig.Item item) {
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

    Object toggleType = SettingsViews.switchToggleType(ctx, cfg);
    Object statusEnum = SettingsViews.switchSyncSuccess(ctx, cfg);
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

  private void applyDisabledState(View row, KnotConfig.Item item, LineVersion.Config cfg) {
    if (!hasDependency(item)) return;
    boolean disabled = isDisabled(item);
    row.setAlpha(disabled ? 0.5f : 1.0f);
    boolean checked = !disabled && SettingsStore.get(item.key, item.enabled);
    Reflect.callMethod(row, cfg.settings.methodSetChecked, checked);
  }

  private void toggleItem(View row, KnotConfig.Item item, LineVersion.Config cfg) {
    if (isDisabled(item)) {
      Reflect.callMethod(row, cfg.settings.methodSetChecked, false);
      return;
    }
    if (!SettingsPickers.ensureStorageReady(ctx)) {
      Reflect.callMethod(
          row, cfg.settings.methodSetChecked, SettingsStore.get(item.key, item.enabled));
      return;
    }
    boolean newState = !SettingsStore.get(item.key, item.enabled);
    if (!saveItem(item.key, newState)) {
      Reflect.callMethod(row, cfg.settings.methodSetChecked, !newState);
      SettingsPickers.toast(ctx, ModuleResources.get(R.string.settings_save_failed));
      return;
    }
    Reflect.callMethod(row, cfg.settings.methodSetChecked, newState);
    dialog.onItemToggled();
  }

  private static boolean saveItem(String key, boolean enabled) {
    if (!SettingsStore.save(key, enabled)) return false;
    KnotConfig.Item registered = Main.options.find(key);
    if (registered != null) registered.enabled = enabled;
    return true;
  }

  private void addGroupRow(KnotConfig.Group group, String title, String desc, String searchTag) {
    row()
        .title(title)
        .description(desc)
        .value(SettingsPickers.groupSummary(group))
        .divider()
        .searchTag(searchTag)
        .onClick(v -> SettingsPickers.openGroupPicker(ctx, dialog, group))
        .add();
  }

  private static String groupSearchTag(KnotConfig.Group group, String title, String desc) {
    StringBuilder sb = new StringBuilder(title);
    if (desc != null && !desc.isEmpty()) sb.append(' ').append(desc);
    for (KnotConfig.Item item : group.items) {
      sb.append(' ').append(item.label());
    }
    return sb.toString().toLowerCase(Locale.ROOT);
  }
}
