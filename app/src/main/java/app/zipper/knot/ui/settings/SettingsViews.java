package app.zipper.knot.ui.settings;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.lang.reflect.Method;
import java.util.Locale;

public final class SettingsViews {

  public static final String TAG_SECTION_HEADER = "section_header";

  private static final long PAGE_ANIM_MS = 250;
  private static final long REPEAT_TAP_MS = 250;

  private static long lastTapAt;
  private static volatile Object switchToggleType;
  private static volatile Object switchRadioType;
  private static volatile Object switchSyncSuccess;

  private SettingsViews() {}

  public static View.OnClickListener singleTap(View.OnClickListener listener) {
    return v -> {
      long now = SystemClock.uptimeMillis();
      if (now - lastTapAt < REPEAT_TAP_MS) return;
      lastTapAt = now;
      listener.onClick(v);
    };
  }

  public static Activity activityOf(Context ctx) {
    if (ctx instanceof Activity) return (Activity) ctx;
    if (ctx instanceof ContextWrapper) return activityOf(((ContextWrapper) ctx).getBaseContext());
    return null;
  }

  public static int dp(Context ctx, float value) {
    return (int) (value * ctx.getResources().getDisplayMetrics().density);
  }

  public static void applyFullScreenWindow(Dialog dialog, Context ctx) {
    Window win = dialog.getWindow();
    if (win == null) return;

    win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    win.setDimAmount(0);
    win.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
    win.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
    win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
    win.setStatusBarColor(Color.TRANSPARENT);
    win.setNavigationBarColor(Color.TRANSPARENT);

    boolean lightBars = !LineTheme.isDark(ctx);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      win.setDecorFitsSystemWindows(false);
      int lightMask =
          WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
              | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
      setBarAppearanceApi30(win, lightBars, lightMask);
      win.getDecorView().post(() -> setBarAppearanceApi30(win, lightBars, lightMask));
    } else {
      applyBarAppearanceLegacy(win, lightBars);
    }

    win.getDecorView().setPadding(0, 0, 0, 0);
    win.getDecorView().requestApplyInsets();
  }

  static void applyNavBarAppearance(Window win, boolean lightNavBar) {
    if (win == null) return;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      int mask = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
      setBarAppearanceApi30(win, lightNavBar, mask);
      win.getDecorView().post(() -> setBarAppearanceApi30(win, lightNavBar, mask));
    } else {
      setNavBarAppearanceLegacy(win, lightNavBar);
    }
  }

  private static void setBarAppearanceApi30(Window win, boolean light, int mask) {
    WindowInsetsController controller = win.getInsetsController();
    if (controller == null) controller = win.getDecorView().getWindowInsetsController();
    if (controller == null) return;
    controller.setSystemBarsAppearance(light ? mask : 0, mask);
  }

  @SuppressWarnings("deprecation")
  private static void setNavBarAppearanceLegacy(Window win, boolean lightNavBar) {
    View decor = win.getDecorView();
    int flags = decor.getSystemUiVisibility();
    int flag = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    decor.setSystemUiVisibility(lightNavBar ? flags | flag : flags & ~flag);
  }

  @SuppressWarnings("deprecation")
  private static void applyBarAppearanceLegacy(Window win, boolean lightBars) {
    int visibility =
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
    if (lightBars) {
      visibility |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    }
    win.getDecorView().setSystemUiVisibility(visibility);
  }

  public static void padForSystemBars(View target) {
    target.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          int[] bars = extractSystemBarInsets(insets);
          v.setPadding(bars[0], bars[1], bars[2], bars[3]);
          return insets;
        });
    requestApplyInsetsWhenAttached(target);
  }

  public static void padHorizontalForSystemBars(View target) {
    target.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          int[] bars = extractSystemBarInsets(insets);
          v.setPadding(bars[0], v.getPaddingTop(), bars[2], v.getPaddingBottom());
          return insets;
        });
    requestApplyInsetsWhenAttached(target);
  }

  public static void padBottomForSystemBars(View target, int extraBottomPx) {
    target.setPadding(
        target.getPaddingLeft(), target.getPaddingTop(), target.getPaddingRight(), extraBottomPx);
    target.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          int[] bars = extractSystemBarInsets(insets);
          v.setPadding(
              v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bars[3] + extraBottomPx);
          return insets;
        });
    requestApplyInsetsWhenAttached(target);
  }

  private static void requestApplyInsetsWhenAttached(View target) {
    target.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          @Override
          public void onViewAttachedToWindow(View v) {
            v.requestApplyInsets();
          }

          @Override
          public void onViewDetachedFromWindow(View v) {}
        });
    if (target.isAttachedToWindow()) target.requestApplyInsets();
  }

  static int[] extractSystemBarInsets(WindowInsets insets) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Insets bars =
          insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
      return new int[] {bars.left, bars.top, bars.right, bars.bottom};
    }
    return legacyInsets(insets);
  }

  @SuppressWarnings("deprecation")
  private static int[] legacyInsets(WindowInsets insets) {
    return new int[] {
      insets.getSystemWindowInsetLeft(),
      insets.getSystemWindowInsetTop(),
      insets.getSystemWindowInsetRight(),
      insets.getSystemWindowInsetBottom()
    };
  }

  public static void applyVisibility(View root, int viewId, int state) {
    View v = root.findViewById(viewId);
    if (v != null) v.setVisibility(state);
  }

  public static Drawable moduleIcon() {
    return ModuleResources.drawable("ic_knot");
  }

  public static void slide(View v, float toX) {
    slide(v, toX, PAGE_ANIM_MS, null);
  }

  public static void slide(View v, float toX, Runnable endAction) {
    slide(v, toX, PAGE_ANIM_MS, endAction);
  }

  public static void slide(View v, float toX, long durationMs, Runnable endAction) {
    v.animate()
        .translationX(toX)
        .setDuration(durationMs)
        .setInterpolator(new DecelerateInterpolator())
        .withEndAction(endAction)
        .start();
  }

  public static void sectionHeader(Context ctx, LinearLayout parent, String text) {
    try {
      LineVersion.Config cfg = LineVersion.get();
      View header = LayoutInflater.from(ctx).inflate(cfg.res.layoutSectionHeader, parent, false);
      if (header instanceof TextView) ((TextView) header).setText(text);
      header.setTag(TAG_SECTION_HEADER);
      parent.addView(header);
    } catch (Throwable t) {
      Knot.log("Knot: Failed to inflate section header: " + t);
    }
  }

  public static Row row(Context ctx, LinearLayout parent) {
    return new Row(ctx, parent);
  }

  static String searchTag(CharSequence title, CharSequence description) {
    String text = String.valueOf(title);
    if (description != null && description.length() > 0) text += " " + description;
    return text.toLowerCase(Locale.ROOT);
  }

  static Object switchToggleType(Context ctx, LineVersion.Config cfg) {
    ensureSwitchConstants(ctx, cfg);
    return switchToggleType;
  }

  static Object switchRadioType(Context ctx, LineVersion.Config cfg) {
    ensureSwitchConstants(ctx, cfg);
    return switchRadioType;
  }

  static Object switchSyncSuccess(Context ctx, LineVersion.Config cfg) {
    ensureSwitchConstants(ctx, cfg);
    return switchSyncSuccess;
  }

  private static void ensureSwitchConstants(Context ctx, LineVersion.Config cfg) {
    if (switchToggleType != null && switchRadioType != null && switchSyncSuccess != null) return;
    if (cfg == null || cfg.res.layoutCheckbox == 0) return;
    try {
      View probe = LayoutInflater.from(ctx).inflate(cfg.res.layoutCheckbox, null, false);
      for (Method m : probe.getClass().getMethods()) {
        if (m.getParameterCount() != 1) continue;
        Class<?> p = m.getParameterTypes()[0];
        if (!p.isEnum()) continue;
        if (cfg.settings.methodSetItemType.equals(m.getName())) {
          for (Object c : p.getEnumConstants()) {
            String name = c.toString();
            if ("TOGGLE".equals(name)) switchToggleType = c;
            else if ("RADIO".equals(name)) switchRadioType = c;
          }
        } else if (cfg.settings.methodSetSyncStatus.equals(m.getName())) {
          for (Object c : p.getEnumConstants()) {
            if ("SUCCESS".equals(c.toString())) switchSyncSuccess = c;
          }
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: Failed to resolve switch constants: " + t);
    }
  }

  public static final class Row {

    private final Context ctx;
    private final LinearLayout parent;

    private CharSequence title;
    private CharSequence description;
    private CharSequence value;
    private Integer titleColor;
    private Drawable icon;
    private boolean arrow = true;
    private boolean divider;
    private String searchTag;
    private View.OnClickListener onClick;

    private Row(Context ctx, LinearLayout parent) {
      this.ctx = ctx;
      this.parent = parent;
    }

    public Row title(CharSequence title) {
      this.title = title;
      return this;
    }

    public Row description(CharSequence description) {
      this.description = description;
      return this;
    }

    public Row value(CharSequence value) {
      this.value = value;
      return this;
    }

    public Row titleColor(int color) {
      this.titleColor = color;
      return this;
    }

    public Row icon(Drawable icon) {
      this.icon = icon;
      return this;
    }

    public Row noArrow() {
      this.arrow = false;
      return this;
    }

    public Row divider() {
      this.divider = true;
      return this;
    }

    public Row searchTag(String searchTag) {
      this.searchTag = searchTag;
      return this;
    }

    public Row onClick(View.OnClickListener onClick) {
      this.onClick = onClick;
      return this;
    }

    public View add() {
      try {
        View row = icon != null ? iconRow() : textRow();
        if (row == null) return null;
        if (onClick != null) row.setOnClickListener(singleTap(onClick));

        row.setTag(searchTag != null ? searchTag : SettingsViews.searchTag(title, description));
        parent.addView(row);
        return row;
      } catch (Throwable t) {
        Knot.log("Knot: Failed to build settings row: " + t);
        return null;
      }
    }

    private View textRow() {
      View row = LineTheme.createTextRow(ctx);
      if (row == null) return null;

      LineTheme.setRowTitle(row, title);
      if (hasDescription()) LineTheme.setRowDescription(row, description);
      LineTheme.setRowArrowVisible(row, arrow);
      LineTheme.setRowDividerVisible(row, divider);
      if (titleColor != null) LineTheme.setRowTitleColor(row, titleColor);
      if (value != null) LineTheme.setRowValue(row, value);
      return row;
    }

    private View iconRow() {
      LineVersion.Config cfg = LineVersion.get();
      View row = LayoutInflater.from(ctx).inflate(cfg.res.typeRow, parent, false);
      LineTheme.applyRowTheme(ctx, row);

      TextView titleView = row.findViewById(cfg.res.idTitle);
      titleView.setText(title);
      ImageView iconView = row.findViewById(cfg.res.idIcon);
      iconView.setImageDrawable(icon);
      iconView.setImageTintList(titleView.getTextColors());
      TextView desc = row.findViewById(cfg.res.idDesc);
      if (hasDescription()) {
        desc.setText(description);
      } else {
        desc.setVisibility(View.GONE);
      }
      applyVisibility(row, cfg.res.idArrow, arrow ? View.VISIBLE : View.GONE);
      return row;
    }

    private boolean hasDescription() {
      return description != null && description.length() > 0;
    }
  }
}
