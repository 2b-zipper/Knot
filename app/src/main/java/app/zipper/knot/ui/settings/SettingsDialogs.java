package app.zipper.knot.ui.settings;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.Window;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.ui.LineBottomSheets;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

final class SettingsDialogs {

  static final float DIM_DARK = 0.65f;
  static final float DIM_LIGHT = 0.45f;
  static final int RIPPLE_ON_ACCENT = 0x33FFFFFF;
  private static final int RIPPLE_DARK = 0x26FFFFFF;
  private static final int RIPPLE_LIGHT = 0x1F000000;

  private SettingsDialogs() {}

  static void showConfirm(
      Context ctx,
      String title,
      String message,
      String positiveLabel,
      String negativeLabel,
      boolean destructive,
      Runnable onPositive,
      Runnable onNegative) {
    showConfirm(
        ctx,
        title,
        message,
        positiveLabel,
        negativeLabel,
        destructive,
        onPositive,
        onNegative,
        null);
  }

  static void showConfirm(
      Context ctx,
      String title,
      String message,
      String positiveLabel,
      String negativeLabel,
      boolean destructive,
      Runnable onPositive,
      Runnable onNegative,
      Runnable onCancel) {
    if (showNativeConfirm(
        ctx,
        title,
        message,
        positiveLabel,
        negativeLabel,
        destructive,
        onPositive,
        onNegative,
        onCancel)) {
      return;
    }

    AlertDialog.Builder builder =
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setMessage(message)
            .setPositiveButton(positiveLabel, clickListener(onPositive));
    if (title != null && !title.isEmpty()) builder.setTitle(title);
    if (negativeLabel != null && !negativeLabel.isEmpty()) {
      builder.setNegativeButton(negativeLabel, clickListener(onNegative));
    }
    AlertDialog dialog = builder.show();
    if (onCancel != null) dialog.setOnCancelListener(d -> onCancel.run());
    LineTheme.applyDialogColors(dialog, ctx);
    if (destructive && dialog.getButton(DialogInterface.BUTTON_POSITIVE) != null) {
      dialog.getButton(DialogInterface.BUTTON_POSITIVE).setTextColor(dangerColor(ctx));
    }
  }

  private static boolean showNativeConfirm(
      Context ctx,
      String title,
      String message,
      String positiveLabel,
      String negativeLabel,
      boolean destructive,
      Runnable onPositive,
      Runnable onNegative,
      Runnable onCancel) {
    Activity activity = SettingsViews.activityOf(ctx);
    LineVersion.Config cfg = LineVersion.get();
    if (activity == null || cfg == null) return false;

    LineVersion.Config.CommonDialog dlg = cfg.commonDialog;
    if (anyEmpty(
        dlg.builderClass,
        dlg.fieldTitle,
        dlg.fieldMessage,
        dlg.fieldPositiveText,
        dlg.fieldPositiveListener,
        dlg.fieldNegativeText,
        dlg.fieldNegativeListener,
        dlg.methodShow)) {
      return false;
    }

    boolean hasTitle = title != null && !title.isEmpty();
    boolean hasNegative = negativeLabel != null && !negativeLabel.isEmpty();
    try {
      Class<?> builderCls = Reflect.findClass(dlg.builderClass, activity.getClassLoader());
      Object builder = Reflect.newInstance(builderCls, activity);

      if (hasTitle) Reflect.setObjectField(builder, dlg.fieldTitle, title);
      Reflect.setObjectField(builder, dlg.fieldMessage, message);
      Reflect.setObjectField(builder, dlg.fieldPositiveText, positiveLabel);
      Reflect.setObjectField(builder, dlg.fieldPositiveListener, clickListener(onPositive));
      if (hasNegative) {
        Reflect.setObjectField(builder, dlg.fieldNegativeText, negativeLabel);
        Reflect.setObjectField(builder, dlg.fieldNegativeListener, clickListener(onNegative));
      }

      Object shown = Reflect.callMethod(builder, dlg.methodShow);
      if (shown instanceof Dialog) {
        Dialog nativeDialog = (Dialog) shown;
        if (!styleNativeConfirm(nativeDialog, activity, hasTitle, hasNegative, destructive)) {
          return false;
        }
        if (onCancel != null) nativeDialog.setOnCancelListener(d -> onCancel.run());
        return true;
      }
      if (onCancel != null) {
        Knot.log("Knot: Native confirm dialog did not return Dialog; onCancel skipped");
      }
      return true;
    } catch (Throwable t) {
      Knot.log("Knot: Native confirm dialog failed: " + t);
      return false;
    }
  }

  private static DialogInterface.OnClickListener clickListener(Runnable action) {
    return (d, w) -> {
      if (action != null) action.run();
    };
  }

  private static boolean styleNativeConfirm(
      Dialog dialog, Context ctx, boolean hasTitle, boolean hasNegative, boolean destructive) {
    View bg = findLineView(dialog, ctx, "common_dialog_background");
    View contentsBg = findLineView(dialog, ctx, "common_dialog_contents_bg");
    View titleView = findLineView(dialog, ctx, "common_dialog_title_text");
    View msgView = findLineView(dialog, ctx, "common_dialog_content_text");
    View cancelBtn = findLineView(dialog, ctx, "common_dialog_cancel_btn");
    View okBtn = findLineView(dialog, ctx, "common_dialog_ok_btn");

    if (bg == null
        || !(msgView instanceof TextView)
        || !(okBtn instanceof TextView)
        || (hasTitle && !(titleView instanceof TextView))
        || (hasNegative && !(cancelBtn instanceof TextView))) {
      try {
        dialog.dismiss();
      } catch (Throwable ignored) {
      }
      return false;
    }

    Window window = dialog.getWindow();
    if (window != null) {
      window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
      window.setDimAmount(LineTheme.isDark(ctx) ? DIM_DARK : DIM_LIGHT);
    }

    bg.setBackground(
        roundedRect(
            LineTheme.backgroundColor(ctx),
            dp(ctx, 14),
            dialogBorderColor(ctx),
            Math.max(1, dp(ctx, 1))));
    if (contentsBg != null) contentsBg.setBackground(null);

    if (titleView instanceof TextView) {
      ((TextView) titleView).setTextColor(LineTheme.primaryTextColor(ctx));
    }
    ((TextView) msgView).setTextColor(LineTheme.secondaryTextColor(ctx));

    int ripple = rippleColor(ctx);
    float btnRadius = dp(ctx, 8);
    if (cancelBtn instanceof TextView) {
      ((TextView) cancelBtn).setTextColor(LineTheme.primaryTextColor(ctx));
      cancelBtn.setBackground(rippleDrawable(ripple, null, btnRadius));
    }
    ((TextView) okBtn).setTextColor(destructive ? dangerColor(ctx) : LineTheme.accentGreen(ctx));
    okBtn.setBackground(rippleDrawable(ripple, null, btnRadius));
    return true;
  }

  private static View findLineView(Dialog dialog, Context ctx, String idName) {
    int id = resId(ctx, idName, "id");
    return id != 0 ? dialog.findViewById(id) : null;
  }

  static void showSingleChoice(
      Context ctx, String title, String[] labels, int selectedIndex, IntConsumer onSelect) {
    Context sheetCtx = sheetContext(ctx);
    LineVersion.Config cfg = LineVersion.get();
    Object radioType = cfg != null ? SettingsViews.switchRadioType(sheetCtx, cfg) : null;
    if (radioType != null
        && SettingsBottomSheet.show(
            sheetCtx,
            title,
            labels.length,
            (inflater, parent, i, dismiss) -> {
              View row =
                  SettingsBottomSheet.createChoiceRow(
                      inflater,
                      parent,
                      sheetCtx,
                      cfg,
                      radioType,
                      labels[i],
                      i == selectedIndex,
                      i < labels.length - 1);
              if (row == null) return null;
              row.setOnClickListener(
                  v -> {
                    dismiss.run();
                    onSelect.accept(i);
                  });
              return row;
            },
            null)) {
      return;
    }

    LineTheme.applyDialogColors(
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setTitle(title)
            .setSingleChoiceItems(
                labels,
                selectedIndex,
                (d, which) -> {
                  d.dismiss();
                  onSelect.accept(which);
                })
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        ctx);
  }

  static void showMultiChoice(
      Context ctx,
      String title,
      String[] labels,
      boolean[] initialChecked,
      Consumer<boolean[]> onConfirm) {
    boolean[] checked = initialChecked.clone();
    Context sheetCtx = sheetContext(ctx);
    LineVersion.Config cfg = LineVersion.get();
    Object toggleType = cfg != null ? SettingsViews.switchToggleType(sheetCtx, cfg) : null;
    if (toggleType != null
        && SettingsBottomSheet.show(
            sheetCtx,
            title,
            labels.length,
            (inflater, parent, i, dismiss) -> {
              View row =
                  SettingsBottomSheet.createChoiceRow(
                      inflater,
                      parent,
                      sheetCtx,
                      cfg,
                      toggleType,
                      labels[i],
                      checked[i],
                      i < labels.length - 1);
              if (row == null) return null;
              row.setOnClickListener(
                  v -> {
                    boolean next = !checked[i];
                    try {
                      Reflect.callMethod(row, cfg.settings.methodSetChecked, next);
                      checked[i] = next;
                    } catch (Throwable ignored) {
                    }
                  });
              return row;
            },
            dismiss ->
                SettingsBottomSheet.createMultiChoiceFooter(
                    sheetCtx,
                    dismiss,
                    () -> {
                      dismiss.run();
                      onConfirm.accept(checked);
                    }))) {
      return;
    }

    LineTheme.applyDialogColors(
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setTitle(title)
            .setMultiChoiceItems(
                labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton(
                ModuleResources.get(R.string.common_ok), (d, w) -> onConfirm.accept(checked))
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        ctx);
  }

  static void showActions(
      Context ctx,
      String title,
      String[] labels,
      boolean[] destructiveFlags,
      IntConsumer onSelect) {
    Context sheetCtx = sheetContext(ctx);
    if (LineVersion.get() != null
        && SettingsBottomSheet.show(
            sheetCtx,
            title,
            labels.length,
            (inflater, parent, i, dismiss) -> {
              View row = LineTheme.createTextRow(sheetCtx);
              if (row == null) return null;
              LineTheme.setRowTitle(row, labels[i]);
              LineTheme.setRowArrowVisible(row, false);
              LineTheme.setRowDividerVisible(row, i < labels.length - 1);
              if (destructiveFlags != null && i < destructiveFlags.length && destructiveFlags[i]) {
                LineTheme.setRowTitleColor(row, dangerColor(sheetCtx));
              }
              SettingsBottomSheet.clearRowBackground(row, sheetCtx);
              SettingsBottomSheet.compactRowDivider(row, sheetCtx);
              row.setOnClickListener(
                  v -> {
                    dismiss.run();
                    onSelect.accept(i);
                  });
              return row;
            },
            null)) {
      return;
    }

    LineTheme.applyDialogColors(
        new AlertDialog.Builder(ctx, LineTheme.dialogTheme(ctx))
            .setTitle(title)
            .setItems(labels, (d, which) -> onSelect.accept(which))
            .setNegativeButton(ModuleResources.get(R.string.settings_cancel), null)
            .show(),
        ctx);
  }

  static void showCustomSheet(
      Context ctx,
      String title,
      String confirmLabel,
      Function<Context, View> contentFactory,
      Runnable onConfirm) {
    Context sheetCtx = sheetContext(ctx);
    View content = contentFactory.apply(sheetCtx);
    if (content == null) return;
    SettingsBottomSheet.showContent(
        sheetCtx,
        title,
        content,
        dismiss ->
            SettingsBottomSheet.createActionFooter(
                sheetCtx,
                confirmLabel,
                dismiss,
                () -> {
                  dismiss.run();
                  onConfirm.run();
                }));
  }

  static int dialogBorderColor(Context ctx) {
    return LineTheme.isDark(ctx) ? 0x22FFFFFF : 0;
  }

  static int dialogDividerColor(Context ctx) {
    return LineTheme.isDark(ctx) ? 0x1AFFFFFF : 0x14000000;
  }

  static int dangerColor(Context ctx) {
    return LineTheme.isDark(ctx) ? 0xFFFF5252 : 0xFFD93025;
  }

  static GradientDrawable roundedRect(
      int fillColor, float radiusPx, int strokeColor, int strokePx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fillColor);
    if (radiusPx > 0) d.setCornerRadius(radiusPx);
    if (strokeColor != 0 && strokePx > 0) d.setStroke(strokePx, strokeColor);
    return d;
  }

  static int rippleColor(Context ctx) {
    return LineTheme.isDark(ctx) ? RIPPLE_DARK : RIPPLE_LIGHT;
  }

  // LINE's non-Material Activity theme resolves selectableItemBackground to a legacy orange
  // selector.
  static Drawable rippleDrawable(int rippleColor, Drawable content, float radiusPx) {
    Drawable mask =
        radiusPx > 0 ? roundedRect(Color.WHITE, radiusPx, 0, 0) : new ColorDrawable(Color.WHITE);
    return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
  }

  static int resId(Context ctx, String name, String defType) {
    return ctx.getResources().getIdentifier(name, defType, LineBottomSheets.LINE_PKG);
  }

  private static Context sheetContext(Context ctx) {
    Activity activity = SettingsViews.activityOf(ctx);
    return activity != null ? activity : ctx;
  }

  private static boolean anyEmpty(String... values) {
    for (String v : values) {
      if (v == null || v.isEmpty()) return true;
    }
    return false;
  }
}
