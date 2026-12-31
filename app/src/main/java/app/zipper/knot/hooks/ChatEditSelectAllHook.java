package app.zipper.knot.hooks;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.StateSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.Reflect;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

public class ChatEditSelectAllHook implements BaseHook {

  private static final String LAYOUT_BOTTOM_BUTTONS = "chat_ui_edit_mode_bottom_button";
  private static final String ID_TOGGLE_BUTTON = "chat_ui_edit_mode_bottom_option_toggle_button";
  private static final String ID_EXECUTION_BUTTON = "chat_ui_edit_mode_bottom_execution_button";
  private static final String[] ID_MESSAGE_LISTS = {
    "chathistory_message_list", "message_recycler_view"
  };

  private static final int CLICK_BOUND_TAG = 0x7f7a0022;
  private static final int[] STATE_PRESSED = {android.R.attr.state_pressed};
  private static final int[] STATE_SELECTED = {android.R.attr.state_selected};

  private LineVersion.Config.ChatEditSelectAll cfg;
  private Class<?> providerClass;
  private final Map<Class<?>, List<Method>> providerMethodsCache =
      Collections.synchronizedMap(new WeakHashMap<>());
  private volatile int bottomButtonsLayoutId = -1;
  private static volatile int deleteLabelId = -1;
  private static volatile int selectAllLabelId = -1;
  private static volatile int deselectAllLabelId = -1;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.selectAllInEditMode.enabled) return;
    LineVersion.Config version = LineVersion.get();
    if (version == null) return;
    cfg = version.chatEditSelectAll;
    if (version.message.selectionProviderClass.isEmpty()) return;
    providerClass = Reflect.findClass(version.message.selectionProviderClass, lpparam.classLoader);

    Knot.module
        .hook(
            Reflect.findMethodExact(
                LayoutInflater.class, "inflate", int.class, ViewGroup.class, boolean.class))
        .intercept(
            chain -> {
              View result = (View) chain.proceed();
              if (result != null && Main.options.selectAllInEditMode.enabled) {
                injectToggleButton(result, (int) chain.getArg(0));
              }
              return result;
            });
  }

  private void injectToggleButton(View inflated, int layoutId) {
    Context context = inflated.getContext();
    if (context == null) return;
    try {
      Resources res = context.getResources();
      String pkg = context.getPackageName();
      if (layoutId != bottomButtonsLayoutId(res, pkg)) return;

      int toggleBtnId = res.getIdentifier(ID_TOGGLE_BUTTON, "id", pkg);
      int execBtnId = res.getIdentifier(ID_EXECUTION_BUTTON, "id", pkg);
      if (toggleBtnId == 0 || execBtnId == 0) return;

      TextView toggleBtn = inflated.findViewById(toggleBtnId);
      if (toggleBtn == null) return;

      toggleBtn.setText(selectAllLabel(context));
      toggleBtn.setEnabled(true);
      applyOutlineStyle(toggleBtn);
      toggleBtn
          .getViewTreeObserver()
          .addOnGlobalLayoutListener(() -> onToggleLayout(toggleBtn, execBtnId));
    } catch (Exception ignored) {
    }
  }

  private int bottomButtonsLayoutId(Resources res, String pkg) {
    int id = bottomButtonsLayoutId;
    if (id == -1) {
      id = res.getIdentifier(LAYOUT_BOTTOM_BUTTONS, "layout", pkg);
      bottomButtonsLayoutId = id;
    }
    return id;
  }

  private void onToggleLayout(TextView toggleBtn, int execBtnId) {
    try {
      Object parent = toggleBtn.getParent();
      if (!(parent instanceof View) || !((View) parent).isShown()) return;
      Context context = toggleBtn.getContext();
      boolean ours = ownsSlot(toggleBtn, context);

      if (!isDeleteMode(toggleBtn, execBtnId, context)) {
        // LINE resolves this view only in capture mode, and its hide path no-ops until it does.
        if (toggleBtn.getTag(CLICK_BOUND_TAG) != null) toggleBtn.setTag(CLICK_BOUND_TAG, null);
        if (ours && toggleBtn.getVisibility() != View.GONE) toggleBtn.setVisibility(View.GONE);
        return;
      }

      if (!ours) setTextIfChanged(toggleBtn, selectAllLabel(context));
      updateButtonText(toggleBtn);
      if (!ours || toggleBtn.getTag(CLICK_BOUND_TAG) == null) {
        toggleBtn.setOnClickListener(v -> handleSelectAll(toggleBtn));
        toggleBtn.setTag(CLICK_BOUND_TAG, Boolean.TRUE);
      }
      if (!toggleBtn.isEnabled()) toggleBtn.setEnabled(true);
      if (toggleBtn.getVisibility() != View.VISIBLE) toggleBtn.setVisibility(View.VISIBLE);
    } catch (Exception ignored) {
    }
  }

  private static boolean isDeleteMode(TextView toggleBtn, int execBtnId, Context context) {
    View parent = (View) toggleBtn.getParent();
    if (parent == null) return false;
    TextView execBtn = parent.findViewById(execBtnId);
    return execBtn != null && execBtn.getText().toString().contains(deleteLabel(context));
  }

  private static boolean ownsSlot(TextView toggleBtn, Context context) {
    String label = toggleBtn.getText().toString();
    return label.equals(selectAllLabel(context)) || label.equals(deselectAllLabel(context));
  }

  private void handleSelectAll(TextView toggleBtn) {
    try {
      Context context = toggleBtn.getContext();
      Selection selection = resolve(toggleBtn);
      if (selection == null) {
        Knot.log("Knot SelectAll: provider not found");
        return;
      }

      int selectedCount = selection.selectedCount();
      boolean deselect =
          selectedCount == selection.count
              || (selectedCount > 0
                  && deselectAllLabel(context).equals(toggleBtn.getText().toString()));

      selection.toggleAll(deselect);
      toggleBtn.setText(deselect ? selectAllLabel(context) : deselectAllLabel(context));
      selection.notifyChanged();
    } catch (Throwable t) {
      Knot.log("Knot SelectAll Error: " + t);
    }
  }

  private void updateButtonText(TextView toggleBtn) {
    try {
      Context context = toggleBtn.getContext();
      Selection selection = resolve(toggleBtn);
      if (selection == null) return;

      int selectedCount = selection.selectedCount();
      if (selectedCount > 0 && selectedCount == selection.count) {
        setTextIfChanged(toggleBtn, deselectAllLabel(context));
      } else if (selectedCount < selection.count) {
        setTextIfChanged(toggleBtn, selectAllLabel(context));
      }
    } catch (Exception ignored) {
    }
  }

  private static void setTextIfChanged(TextView view, String text) {
    if (!text.contentEquals(view.getText())) view.setText(text);
  }

  private static String deleteLabel(Context context) {
    int id = deleteLabelId;
    if (id == -1) {
      id = lineStringId(context, "chat_edit_action_delete");
      deleteLabelId = id;
    }
    return context.getString(id);
  }

  private static String selectAllLabel(Context context) {
    int id = selectAllLabelId;
    if (id == -1) {
      id = lineStringId(context, "line_settings_button_selectall");
      selectAllLabelId = id;
    }
    return context.getString(id);
  }

  private static String deselectAllLabel(Context context) {
    int id = deselectAllLabelId;
    if (id == -1) {
      id = lineStringId(context, "line_settings_button_deselectall");
      deselectAllLabelId = id;
    }
    return context.getString(id);
  }

  private static int lineStringId(Context context, String resName) {
    return context.getResources().getIdentifier(resName, "string", context.getPackageName());
  }

  // LINE styles this slot only in capture mode, as its "hide info" button. Rebuilt from single
  // colors rather than its selector XML so AmoledThemeHook's Resources.getColor override applies.
  private static void applyOutlineStyle(TextView button) {
    Context context = button.getContext();
    Resources res = context.getResources();
    String pkg = context.getPackageName();

    OutlineColors normal =
        OutlineColors.resolve(res, pkg, "primarySurface", "primaryNeutralFill", "defaultText");
    OutlineColors pressed =
        OutlineColors.resolve(
            res, pkg, "primarySurfacePressed", "primaryNeutralFill_pressed", "defaultText_pressed");
    if (normal == null || pressed == null) {
      applyOutlineSelectors(button, res, pkg);
      return;
    }

    float density = res.getDisplayMetrics().density;
    float radius = lineDimension(res, pkg, "chat_ui_editmode_bottom_button_radius", 5f * density);
    int strokeWidth =
        Math.round(lineDimension(res, pkg, "chat_ui_simple_button_stroke_width", density));

    StateListDrawable background = new StateListDrawable();
    background.addState(STATE_PRESSED, outlineShape(pressed, strokeWidth, radius));
    background.addState(StateSet.WILD_CARD, outlineShape(normal, strokeWidth, radius));
    button.setBackground(background);

    button.setTextColor(
        new ColorStateList(
            new int[][] {STATE_PRESSED, STATE_SELECTED, StateSet.WILD_CARD},
            new int[] {pressed.text, pressed.text, normal.text}));
  }

  private static void applyOutlineSelectors(TextView button, Resources res, String pkg) {
    int backgroundId = res.getIdentifier("chat_ui_selector_selection_mode_white", "drawable", pkg);
    int textId =
        res.getIdentifier("chat_ui_selector_message_edit_outline_button_text", "color", pkg);
    if (backgroundId != 0) button.setBackgroundResource(backgroundId);
    if (textId != 0) button.setTextColor(res.getColorStateList(textId, null));
  }

  private static GradientDrawable outlineShape(
      OutlineColors colors, int strokeWidth, float radius) {
    GradientDrawable shape = new GradientDrawable();
    shape.setShape(GradientDrawable.RECTANGLE);
    shape.setColor(colors.fill);
    shape.setStroke(strokeWidth, colors.stroke);
    shape.setCornerRadius(radius);
    return shape;
  }

  private static final class OutlineColors {
    final int fill;
    final int stroke;
    final int text;

    private OutlineColors(int fill, int stroke, int text) {
      this.fill = fill;
      this.stroke = stroke;
      this.text = text;
    }

    static OutlineColors resolve(
        Resources res, String pkg, String fill, String stroke, String text) {
      Integer fillColor = lineColor(res, pkg, fill);
      Integer strokeColor = lineColor(res, pkg, stroke);
      Integer textColor = lineColor(res, pkg, text);
      return fillColor == null || strokeColor == null || textColor == null
          ? null
          : new OutlineColors(fillColor, strokeColor, textColor);
    }
  }

  private static Integer lineColor(Resources res, String pkg, String name) {
    int id = res.getIdentifier(name, "color", pkg);
    return id == 0 ? null : res.getColor(id, null);
  }

  private static float lineDimension(Resources res, String pkg, String name, float fallback) {
    int id = res.getIdentifier(name, "dimen", pkg);
    return id == 0 ? fallback : res.getDimension(id);
  }

  private Selection resolve(View anchor) {
    Object adapter = findAdapter(anchor);
    Object provider = findProvider(adapter);
    return provider == null ? null : new Selection(adapter, provider);
  }

  private final class Selection {
    final Object adapter;
    final Object provider;
    final Object state;
    final int count;

    Selection(Object adapter, Object provider) {
      this.adapter = adapter;
      this.provider = provider;
      this.state = Reflect.callMethod(provider, cfg.methodGetSelectionState);
      this.count = (int) Reflect.callMethod(provider, cfg.methodGetCount);
    }

    int selectedCount() {
      Object set = Reflect.callMethod(state, cfg.methodGetSelectedIds);
      return set instanceof Set ? ((Set<?>) set).size() : 0;
    }

    void toggleAll(boolean deselect) {
      for (int i = 0; i < count; i++) {
        try {
          Object item = Reflect.callMethod(provider, cfg.methodGetItem, i);
          if (item == null) continue;
          boolean selected = (boolean) Reflect.callMethod(state, cfg.methodIsItemSelected, item);
          if (selected == deselect) Reflect.callMethod(state, cfg.methodToggleItem, item);
        } catch (Exception ignored) {
        }
      }
    }

    void notifyChanged() {
      Reflect.callMethod(adapter, "notifyDataSetChanged");
    }
  }

  private Object findProvider(Object adapter) {
    if (adapter == null) return null;
    Class<?> cls = adapter.getClass();
    List<Method> methods = providerMethodsCache.get(cls);
    if (methods == null) {
      methods = new ArrayList<>();
      for (Method m : cls.getMethods()) {
        if (m.getParameterCount() == 0 && providerClass.isAssignableFrom(m.getReturnType())) {
          try {
            m.setAccessible(true);
            methods.add(m);
          } catch (Exception ignored) {
          }
        }
      }
      providerMethodsCache.put(cls, methods);
    }
    for (Method m : methods) {
      try {
        Object provider = m.invoke(adapter);
        if (provider != null) return provider;
      } catch (Exception ignored) {
      }
    }
    return null;
  }

  private static Object findAdapter(View anchor) {
    Context context = anchor.getContext();
    Activity activity = resolveActivity(context);
    View searchRoot =
        activity != null && activity.getWindow() != null
            ? activity.getWindow().getDecorView()
            : anchor.getRootView();
    if (searchRoot == null) return null;

    Resources res = context.getResources();
    String pkg = context.getPackageName();
    for (String name : ID_MESSAGE_LISTS) {
      int listId = res.getIdentifier(name, "id", pkg);
      if (listId == 0) continue;
      View recyclerView = searchRoot.findViewById(listId);
      if (recyclerView == null) continue;
      try {
        Object adapter = Reflect.callMethod(recyclerView, "getAdapter");
        if (adapter != null) return adapter;
      } catch (Throwable ignored) {
      }
    }
    return null;
  }

  private static Activity resolveActivity(Context context) {
    while (context instanceof ContextWrapper) {
      if (context instanceof Activity) return (Activity) context;
      context = ((ContextWrapper) context).getBaseContext();
    }
    return null;
  }
}
