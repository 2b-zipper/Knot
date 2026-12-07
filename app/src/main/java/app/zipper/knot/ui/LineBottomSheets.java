package app.zipper.knot.ui;

import android.app.Dialog;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ScrollView;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.Reflect;

public final class LineBottomSheets {

  public static final String LINE_PKG = "jp.naver.line.android";
  private static final String BOTTOM_SHEET_BEHAVIOR_CLASS =
      "com.google.android.material.bottomsheet.BottomSheetBehavior";
  private static final String NESTED_SCROLL_VIEW_CLASS = "androidx.core.widget.NestedScrollView";

  private LineBottomSheets() {}

  public static Dialog createMaterialDialog(Context ctx) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.readReceipt.bottomSheetDialogClass.isEmpty()) return null;
    try {
      int themeId = resId(ctx, "chat_ui_message_reaction_sheet", "style");
      if (themeId == 0) themeId = resId(ctx, "BottomSheetDialog", "style");
      Class<?> cls =
          Reflect.findClass(cfg.readReceipt.bottomSheetDialogClass, ctx.getClassLoader());
      return (Dialog)
          Reflect.findConstructorExact(cls, Context.class, int.class).newInstance(ctx, themeId);
    } catch (Throwable t) {
      Knot.log("Knot: BottomSheetDialog creation fell back to Dialog: " + t);
      return null;
    }
  }

  public static Dialog createFallbackDialog(Context ctx) {
    Dialog fallback = new Dialog(ctx);
    fallback.requestWindowFeature(Window.FEATURE_NO_TITLE);
    return fallback;
  }

  public static Dialog createDialog(Context ctx) {
    Dialog dialog = createMaterialDialog(ctx);
    return dialog != null ? dialog : createFallbackDialog(ctx);
  }

  public static boolean isMaterialSheet(Dialog dialog) {
    return dialog != null && dialog.getClass() != Dialog.class;
  }

  public static ViewGroup createScrollContainer(Context ctx) {
    try {
      Class<?> cls = Reflect.findClass(NESTED_SCROLL_VIEW_CLASS, ctx.getClassLoader());
      return (ViewGroup) Reflect.findConstructorExact(cls, Context.class).newInstance(ctx);
    } catch (Throwable ignored) {
      return new ScrollView(ctx);
    }
  }

  public static Object behaviorOf(View bottomSheet) {
    if (bottomSheet == null) return null;
    try {
      Class<?> behaviorCls =
          Reflect.findClass(BOTTOM_SHEET_BEHAVIOR_CLASS, bottomSheet.getContext().getClassLoader());
      return Reflect.findMethodExact(behaviorCls, "from", View.class).invoke(null, bottomSheet);
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static int resId(Context ctx, String name, String defType) {
    return ctx.getResources().getIdentifier(name, defType, LINE_PKG);
  }
}
