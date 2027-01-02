package app.zipper.knot.ui.settings;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.ui.LineBottomSheets;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.util.function.Function;

final class SettingsBottomSheet {

  private static final int STATE_EXPANDED = 3;
  private static final float SHEET_MAX_HEIGHT_RATIO = 0.58f;

  @FunctionalInterface
  interface RowFactory {
    View create(LayoutInflater inflater, LinearLayout parent, int index, Runnable dismiss);
  }

  private SettingsBottomSheet() {}

  static boolean show(
      Context ctx,
      String title,
      int count,
      RowFactory rowFactory,
      Function<Runnable, View> footerFactory) {
    LinearLayout list = new LinearLayout(ctx);
    list.setOrientation(LinearLayout.VERTICAL);

    Dialog[] sheetRef = new Dialog[1];
    Runnable dismiss =
        () -> {
          if (sheetRef[0] != null) sheetRef[0].dismiss();
        };

    LayoutInflater inflater = LayoutInflater.from(ctx);
    for (int i = 0; i < count; i++) {
      View row = rowFactory.create(inflater, list, i, dismiss);
      if (row == null) return false;
      list.addView(row);
    }

    Dialog sheet = LineBottomSheets.createDialog(ctx);
    sheetRef[0] = sheet;
    View footer = footerFactory != null ? footerFactory.apply(dismiss) : null;
    present(sheet, ctx, title, list, footer);
    return true;
  }

  static void showContent(
      Context ctx, String title, View content, Function<Runnable, View> footerFactory) {
    Dialog sheet = LineBottomSheets.createDialog(ctx);
    Runnable dismiss = sheet::dismiss;
    View footer = footerFactory != null ? footerFactory.apply(dismiss) : null;
    present(sheet, ctx, title, content, footer);
  }

  static View createChoiceRow(
      LayoutInflater inflater,
      LinearLayout parent,
      Context ctx,
      LineVersion.Config cfg,
      Object itemType,
      String label,
      boolean checked,
      boolean divider) {
    try {
      View row = inflater.inflate(cfg.res.layoutCheckbox, parent, false);
      Reflect.callMethod(row, cfg.settings.methodSetTitleText, label);
      SettingsViews.applyVisibility(row, cfg.res.idDesc, View.GONE);
      Reflect.callMethod(row, cfg.settings.methodSetItemType, itemType);
      Object syncSuccess = SettingsViews.switchSyncSuccess(ctx, cfg);
      if (syncSuccess != null) {
        Reflect.callMethod(row, cfg.settings.methodSetSyncStatus, syncSuccess);
      }
      Reflect.callMethod(row, cfg.settings.methodSetChecked, checked);
      Reflect.callMethod(row, cfg.settings.methodSetDividerVisible, divider);
      clearRowBackground(row, ctx);
      compactRowDivider(row, ctx);
      return row;
    } catch (Throwable t) {
      Knot.log("Knot: Failed to create choice row: " + t);
      return null;
    }
  }

  static View createMultiChoiceFooter(Context ctx, Runnable onCancel, Runnable onConfirm) {
    return createActionFooter(ctx, ModuleResources.get(R.string.common_ok), onCancel, onConfirm);
  }

  static View createActionFooter(
      Context ctx, String confirmLabel, Runnable onCancel, Runnable onConfirm) {
    LinearLayout bar = new LinearLayout(ctx);
    bar.setOrientation(LinearLayout.VERTICAL);
    bar.addView(
        horizontalDivider(ctx),
        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

    LinearLayout row = new LinearLayout(ctx);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12));

    TextView cancelBtn =
        createActionButton(
            ctx,
            ModuleResources.get(R.string.settings_cancel),
            LineTheme.fieldColor(ctx),
            SettingsDialogs.dialogBorderColor(ctx),
            SettingsDialogs.rippleColor(ctx),
            LineTheme.primaryTextColor(ctx),
            onCancel);
    LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, dp(ctx, 44), 1f);
    cancelLp.setMarginEnd(dp(ctx, 10));
    row.addView(cancelBtn, cancelLp);

    TextView okBtn =
        createActionButton(
            ctx,
            confirmLabel,
            LineTheme.accentGreen(ctx),
            0,
            SettingsDialogs.RIPPLE_ON_ACCENT,
            Color.WHITE,
            onConfirm);
    row.addView(okBtn, new LinearLayout.LayoutParams(0, dp(ctx, 44), 1f));

    bar.addView(row);
    return bar;
  }

  static void clearRowBackground(View row, Context ctx) {
    int containerId = SettingsDialogs.resId(ctx, "setting_item_container", "id");
    View container = containerId != 0 ? row.findViewById(containerId) : null;
    if (container != null) container.setBackground(null);
    row.setBackground(SettingsDialogs.rippleDrawable(SettingsDialogs.rippleColor(ctx), null, 0));
  }

  // LINE's setting_divider adds 16dp top/bottom margins, shifting the first choice row upward.
  static void compactRowDivider(View row, Context ctx) {
    int divId = SettingsDialogs.resId(ctx, "setting_divider", "id");
    View div = divId != 0 ? row.findViewById(divId) : null;
    if (div != null && div.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
      ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) div.getLayoutParams();
      if (lp.topMargin != 0 || lp.bottomMargin != 0) {
        lp.topMargin = 0;
        lp.bottomMargin = 0;
        div.setLayoutParams(lp);
      }
    }
  }

  private static TextView createActionButton(
      Context ctx,
      String label,
      int bgColor,
      int strokeColor,
      int rippleColor,
      int textColor,
      Runnable onClick) {
    float radius = dp(ctx, 10);
    Drawable bg =
        SettingsDialogs.roundedRect(
            bgColor, radius, strokeColor, strokeColor != 0 ? Math.max(1, dp(ctx, 1)) : 0);

    TextView btn = new TextView(ctx);
    btn.setText(label);
    btn.setTextColor(textColor);
    btn.setTextSize(15);
    btn.setTypeface(Typeface.DEFAULT_BOLD);
    btn.setGravity(Gravity.CENTER);
    btn.setBackground(SettingsDialogs.rippleDrawable(rippleColor, bg, radius));
    btn.setOnClickListener(v -> onClick.run());
    return btn;
  }

  private static void present(Dialog sheet, Context ctx, String title, View content, View footer) {
    MaxHeightFrameLayout listFrame = wrapScrollableContent(ctx, content);
    SheetRootLayout root = new SheetRootLayout(ctx, listFrame);
    root.setBackground(sheetBackground(ctx));
    root.addView(createDragHandle(ctx));
    addHeader(root, ctx, title);
    root.addView(
        listFrame,
        new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    int baseBottomPad = footer != null ? 0 : dp(ctx, 12);
    if (footer != null) root.addView(footer);
    root.setPadding(0, 0, 0, baseBottomPad + navBarHeight(ctx));
    root.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          int[] bars = SettingsViews.extractSystemBarInsets(insets);
          v.setPadding(bars[0], 0, bars[2], baseBottomPad + bars[3]);
          return insets;
        });

    sheet.setContentView(
        root,
        new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    configureWindow(sheet, ctx, root);
    sheet.show();
  }

  private static MaxHeightFrameLayout wrapScrollableContent(Context ctx, View content) {
    ViewGroup scrollView = LineBottomSheets.createScrollContainer(ctx);
    scrollView.addView(
        content,
        new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    MaxHeightFrameLayout listFrame = new MaxHeightFrameLayout(ctx);
    listFrame.addView(
        scrollView,
        new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    return listFrame;
  }

  private static Drawable sheetBackground(Context ctx) {
    float r = dp(ctx, 18);
    float[] radii = {r, r, r, r, 0f, 0f, 0f, 0f};

    GradientDrawable fill = new GradientDrawable();
    fill.setColor(LineTheme.backgroundColor(ctx));
    fill.setCornerRadii(radii);

    int borderColor = SettingsDialogs.dialogBorderColor(ctx);
    if (borderColor == 0) return fill;

    GradientDrawable border = new GradientDrawable();
    border.setColor(borderColor);
    border.setCornerRadii(radii);
    LayerDrawable layered = new LayerDrawable(new Drawable[] {border, fill});
    layered.setLayerInset(1, 0, Math.max(1, dp(ctx, 1)), 0, 0);
    return layered;
  }

  private static View createDragHandle(Context ctx) {
    View handle = new View(ctx);
    handle.setBackground(
        SettingsDialogs.roundedRect(
            LineTheme.isDark(ctx) ? 0x55FFFFFF : 0x33000000, dp(ctx, 2), 0, 0));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 4));
    lp.gravity = Gravity.CENTER_HORIZONTAL;
    lp.topMargin = dp(ctx, 10);
    lp.bottomMargin = dp(ctx, 8);
    handle.setLayoutParams(lp);
    return handle;
  }

  private static void addHeader(LinearLayout root, Context ctx, String title) {
    if (title == null || title.isEmpty()) return;

    TextView titleView = new TextView(ctx);
    titleView.setText(title);
    titleView.setTextColor(LineTheme.primaryTextColor(ctx));
    titleView.setTextSize(17);
    titleView.setTypeface(Typeface.DEFAULT_BOLD);
    titleView.setMaxLines(2);
    titleView.setEllipsize(TextUtils.TruncateAt.END);
    titleView.setPadding(dp(ctx, 20), dp(ctx, 4), dp(ctx, 20), dp(ctx, 12));
    root.addView(titleView);
    root.addView(
        horizontalDivider(ctx),
        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
  }

  private static View horizontalDivider(Context ctx) {
    View divider = new View(ctx);
    divider.setBackgroundColor(SettingsDialogs.dialogDividerColor(ctx));
    return divider;
  }

  private static void configureWindow(Dialog sheet, Context ctx, View root) {
    boolean materialSheet = LineBottomSheets.isMaterialSheet(sheet);
    Window window = sheet.getWindow();
    if (window != null) {
      window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
      window.setDimAmount(
          LineTheme.isDark(ctx) ? SettingsDialogs.DIM_DARK : SettingsDialogs.DIM_LIGHT);
      window.setNavigationBarColor(Color.TRANSPARENT);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        window.setDecorFitsSystemWindows(false);
      }
      SettingsViews.applyNavBarAppearance(window, !LineTheme.isDark(ctx));
      if (!materialSheet) {
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      }
    }

    sheet.setOnShowListener(
        d -> {
          root.requestApplyInsets();
          int sheetId = SettingsDialogs.resId(ctx, "design_bottom_sheet", "id");
          View bottomSheet = sheetId != 0 ? sheet.findViewById(sheetId) : null;
          if (bottomSheet == null) return;
          bottomSheet.setBackgroundColor(Color.TRANSPARENT);
          disableAncestorInsets(bottomSheet, ctx);
          Object behavior = LineBottomSheets.behaviorOf(bottomSheet);
          if (behavior == null) return;
          try {
            Reflect.callMethod(behavior, "setSkipCollapsed", true);
            Reflect.callMethod(behavior, "setState", STATE_EXPANDED);
          } catch (Throwable ignored) {
          }
        });
  }

  // Material's BottomSheet container has fitsSystemWindows=true, which lifts the sheet above the
  // nav bar.
  private static void disableAncestorInsets(View view, Context ctx) {
    int sheetId = SettingsDialogs.resId(ctx, "design_bottom_sheet", "id");
    int coordId = SettingsDialogs.resId(ctx, "coordinator", "id");
    int containerId = SettingsDialogs.resId(ctx, "container", "id");
    View cur = view;
    while (cur != null) {
      int id = cur.getId();
      if (id == 0 || (id != sheetId && id != coordId && id != containerId)) break;
      cur.setFitsSystemWindows(false);
      cur.setPadding(cur.getPaddingLeft(), 0, cur.getPaddingRight(), 0);
      if (id != sheetId) cur.setOnApplyWindowInsetsListener((v, insets) -> insets);
      cur = cur.getParent() instanceof View ? (View) cur.getParent() : null;
    }
  }

  private static int navBarHeight(Context ctx) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
      if (wm != null) {
        return wm.getCurrentWindowMetrics()
            .getWindowInsets()
            .getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout())
            .bottom;
      }
    }
    int id = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
    return id != 0 ? ctx.getResources().getDimensionPixelSize(id) : 0;
  }

  private static int windowHeight(Context ctx) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
      if (wm != null) {
        WindowMetrics metrics = wm.getCurrentWindowMetrics();
        Insets bars =
            metrics
                .getWindowInsets()
                .getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
        return Math.max(0, metrics.getBounds().height() - bars.top);
      }
    }
    return ctx.getResources().getDisplayMetrics().heightPixels;
  }

  private static final class MaxHeightFrameLayout extends FrameLayout {
    private int maxHeight = Integer.MAX_VALUE;

    MaxHeightFrameLayout(Context ctx) {
      super(ctx);
    }

    void setMaxHeight(int maxHeight) {
      this.maxHeight = maxHeight;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
      int mode = MeasureSpec.getMode(heightSpec);
      int size = MeasureSpec.getSize(heightSpec);
      int bounded = mode == MeasureSpec.UNSPECIFIED ? maxHeight : Math.min(size, maxHeight);
      super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(bounded, MeasureSpec.AT_MOST));
    }
  }

  private static final class SheetRootLayout extends LinearLayout {
    private final MaxHeightFrameLayout listFrame;

    SheetRootLayout(Context ctx, MaxHeightFrameLayout listFrame) {
      super(ctx);
      this.listFrame = listFrame;
      setOrientation(VERTICAL);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
      int windowH = windowHeight(getContext());
      int chromeHeight = getPaddingTop() + getPaddingBottom();
      int childMaxSpec = MeasureSpec.makeMeasureSpec(windowH, MeasureSpec.AT_MOST);
      for (int i = 0; i < getChildCount(); i++) {
        View child = getChildAt(i);
        if (child == listFrame || child.getVisibility() == GONE) continue;
        measureChildWithMargins(child, widthSpec, 0, childMaxSpec, 0);
        MarginLayoutParams lp = (MarginLayoutParams) child.getLayoutParams();
        chromeHeight += child.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
      }
      int available = Math.max(dp(getContext(), 96), windowH - chromeHeight);
      listFrame.setMaxHeight(Math.min((int) (windowH * SHEET_MAX_HEIGHT_RATIO), available));
      super.onMeasure(widthSpec, heightSpec);
    }
  }
}
