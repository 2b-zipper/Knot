package app.zipper.knot.hooks;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.Reflect;
import app.zipper.knot.ui.settings.SettingsViews;
import app.zipper.knot.utils.ModuleResources;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public class KeywordAssistInSearchBarHook implements BaseHook {

  private static final String BUTTON_TAG = "knot_keyword_assist";
  private static final float BUTTON_DP = 28f;
  private static final float BUTTON_END_DP = 4f;
  private static final float ICON_PADDING_DP = 4f;
  // Values reference views/activities, so strong values would keep keys from being collected.
  private static final Map<View, WeakReference<Toggle>> toggles = new WeakHashMap<>();
  private static final Map<Activity, WeakReference<GlobalSearchController>> globalControllers =
      new WeakHashMap<>();

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.keywordAssistInSearchBar.enabled) return;
    LineVersion.Config version = LineVersion.get();
    if (version == null) return;
    LineVersion.Config.KeywordAssist cfg = version.keywordAssist;
    if (!cfg.toggleViewClass.isEmpty()) hookInChat(cfg, lpparam);
    if (hasGlobalMappings(cfg)) hookGlobalSearch(cfg, lpparam);
  }

  private static void hookInChat(LineVersion.Config.KeywordAssist cfg, LoadParam lpparam) {
    Class<?> rowClass = Reflect.findClass(cfg.toggleViewClass, lpparam.classLoader);

    Knot.hookAllCtors(
        rowClass,
        chain -> {
          Object result = chain.proceed();
          View row = (View) chain.getThisObject();
          row.addOnAttachStateChangeListener(
              new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                  install(row, cfg);
                }

                @Override
                public void onViewDetachedFromWindow(View v) {}
              });
          return result;
        });

    Knot.module
        .hook(Reflect.findMethodExact(rowClass, cfg.methodSetChecked, boolean.class))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              Toggle toggle = toggleOf(chain.getThisObject());
              if (toggle != null) toggle.render((boolean) chain.getArg(0));
              return result;
            });
  }

  private static boolean hasGlobalMappings(LineVersion.Config.KeywordAssist cfg) {
    return !cfg.globalSearchViewModelClass.isEmpty()
        && !cfg.globalSearchPageViewModelMethod.isEmpty()
        && !cfg.globalSearchToggleMethod.isEmpty()
        && !cfg.globalSearchUpdateMethod.isEmpty()
        && !cfg.globalSearchViewTypeField.isEmpty()
        && !cfg.globalSearchItemsField.isEmpty()
        && !cfg.globalSearchViewModelStateField.isEmpty()
        && !cfg.globalSearchStateClass.isEmpty()
        && !cfg.globalSearchStateSetCheckedMethod.isEmpty()
        && !cfg.globalSearchStateFlowField.isEmpty();
  }

  private static void hookGlobalSearch(LineVersion.Config.KeywordAssist cfg, LoadParam lpparam) {
    ClassLoader cl = lpparam.classLoader;
    Class<?> activityClass = Reflect.findClass(cfg.globalSearchActivityClass, cl);
    Class<?> pageClass = Reflect.findClass(cfg.globalSearchPageFragmentClass, cl);
    Class<?> viewModelClass = Reflect.findClass(cfg.globalSearchViewModelClass, cl);
    Class<?> stateClass = Reflect.findClass(cfg.globalSearchStateClass, cl);

    Knot.module
        .hook(Reflect.findMethodExact(activityClass, "onCreate", Bundle.class))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              installGlobal((Activity) chain.getThisObject(), cfg);
              return result;
            });

    Knot.module
        .hook(Reflect.findMethodExact(activityClass, "onStart"))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              GlobalSearchController controller = controllerOf(chain.getThisObject());
              if (controller != null) controller.refresh();
              return result;
            });

    Knot.module
        .hook(Reflect.findMethodExact(pageClass, "onViewCreated", View.class, Bundle.class))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              collapseGlobalToggleRows((View) chain.getArg(0), cfg);
              return result;
            });

    Knot.module
        .hook(Reflect.findMethodExact(pageClass, "onResume"))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              onGlobalPageResumed(chain.getThisObject(), cfg);
              return result;
            });

    Knot.module
        .hook(Reflect.findMethodExact(pageClass, "onDestroyView"))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              onGlobalPageDestroyed(chain.getThisObject());
              return result;
            });

    // Parameter order varies across LINE versions.
    Knot.hookAll(
        viewModelClass,
        cfg.globalSearchUpdateMethod,
        chain -> {
          Object result = chain.proceed();
          Object vm = chain.getThisObject();
          for (GlobalSearchController controller : snapshotControllers()) {
            if (controller.matchesViewModel(vm)) controller.postRefresh();
          }
          return result;
        });

    Knot.module
        .hook(
            Reflect.findMethodExact(
                stateClass, cfg.globalSearchStateSetCheckedMethod, boolean.class))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              Object state = chain.getThisObject();
              boolean checked = (boolean) chain.getArg(0);
              for (GlobalSearchController controller : snapshotControllers()) {
                if (controller.matchesState(state)) controller.postRender(checked);
              }
              return result;
            });
  }

  private static void installGlobal(Activity activity, LineVersion.Config.KeywordAssist cfg) {
    if (!Main.options.keywordAssistInSearchBar.enabled || activity == null) return;
    try {
      View decor = activity.getWindow().getDecorView();
      if (!(decor instanceof ViewGroup)) return;
      SearchBar bar =
          SearchBar.find(
              (ViewGroup) decor,
              cfg.resSearchBarBg,
              cfg.resGlobalSearchBarInput,
              cfg.resGlobalSearchBarCancel,
              cfg.resGlobalSearchBarIcon);
      int onColorId = hostId(activity, cfg.resOnColor, "color");
      if (bar == null || onColorId == 0) {
        Knot.log("Knot: KeywordAssistInSearchBar could not find the global search bar.");
        return;
      }

      bar.ensureButton(hostString(activity, cfg.resTitle), false);
      GlobalSearchController controller =
          new GlobalSearchController(
              cfg, bar, ColorStateList.valueOf(activity.getColor(onColorId)), bar.offColor());
      synchronized (globalControllers) {
        globalControllers.put(activity, new WeakReference<>(controller));
      }

      if (bar.input instanceof TextView) {
        ((TextView) bar.input)
            .addTextChangedListener(
                new TextWatcher() {
                  @Override
                  public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

                  @Override
                  public void onTextChanged(CharSequence s, int start, int before, int count) {}

                  @Override
                  public void afterTextChanged(Editable s) {
                    // Returning to Entry may hide the fragment view without destroying it.
                    controller.postRefresh();
                  }
                });
      }
      Knot.log("Knot: KeywordAssistInSearchBar attached to the global search bar.");
    } catch (Throwable t) {
      Knot.log("Knot: KeywordAssistInSearchBar global install failed", t);
    }
  }

  private static void collapseGlobalToggleRows(View root, LineVersion.Config.KeywordAssist cfg) {
    if (!Main.options.keywordAssistInSearchBar.enabled || !(root instanceof ViewGroup)) return;
    try {
      ViewGroup group = (ViewGroup) root;
      View emptyToggle = findView(group, cfg.resGlobalSearchEmptyToggle);
      // ConstraintLayout treats height 0 as MATCH_CONSTRAINT; DisposeOnViewTreeLifecycleDestroyed
      // keeps the Compose tree (and its popups) alive while GONE.
      if (emptyToggle != null) emptyToggle.setVisibility(View.GONE);

      View list = findView(group, cfg.resGlobalSearchContentList);
      int listToggleId = hostId(root.getContext(), cfg.resGlobalSearchListToggle, "id");
      if (!(list instanceof ViewGroup) || listToggleId == 0) return;

      ViewGroup recycler = (ViewGroup) list;
      for (int i = 0; i < recycler.getChildCount(); i++) {
        View child = recycler.getChildAt(i);
        if (child.getId() == listToggleId) collapseRow(child);
      }
      recycler.setOnHierarchyChangeListener(
          new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
              if (child.getId() == listToggleId) collapseRow(child);
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {}
          });
    } catch (Throwable t) {
      Knot.log("Knot: KeywordAssistInSearchBar failed to collapse global toggle rows", t);
    }
  }

  private static void onGlobalPageResumed(Object fragment, LineVersion.Config.KeywordAssist cfg) {
    try {
      Object activity = Reflect.callMethod(fragment, "getActivity");
      GlobalSearchController controller = controllerOf(activity);
      if (controller == null) return;
      Object vm = Reflect.callMethod(fragment, cfg.globalSearchPageViewModelMethod);
      if (vm == null) return;
      controller.onPageResumed(fragment, vm);
    } catch (Throwable t) {
      Knot.log("Knot: KeywordAssistInSearchBar onResume failed", t);
    }
  }

  private static void onGlobalPageDestroyed(Object fragment) {
    try {
      Object activity = Reflect.callMethod(fragment, "getActivity");
      GlobalSearchController controller = controllerOf(activity);
      if (controller != null) controller.onPageDestroyed(fragment);
    } catch (Throwable t) {
      Knot.log("Knot: KeywordAssistInSearchBar onDestroyView failed", t);
    }
  }

  private static GlobalSearchController controllerOf(Object activity) {
    if (!(activity instanceof Activity)) return null;
    synchronized (globalControllers) {
      WeakReference<GlobalSearchController> ref = globalControllers.get(activity);
      return ref == null ? null : ref.get();
    }
  }

  private static List<GlobalSearchController> snapshotControllers() {
    List<GlobalSearchController> snapshot = new ArrayList<>();
    synchronized (globalControllers) {
      for (WeakReference<GlobalSearchController> ref : globalControllers.values()) {
        GlobalSearchController controller = ref == null ? null : ref.get();
        if (controller != null) snapshot.add(controller);
      }
    }
    return snapshot;
  }

  private static void install(View row, LineVersion.Config.KeywordAssist cfg) {
    if (!Main.options.keywordAssistInSearchBar.enabled
        || toggleOf(row) != null
        || !(row.getParent() instanceof ViewGroup)) return;

    try {
      Context context = row.getContext();
      SearchBar bar = SearchBar.find((ViewGroup) row.getParent(), cfg);
      int onColorId = hostId(context, cfg.resOnColor, "color");
      if (bar == null || onColorId == 0) {
        Knot.log("Knot: KeywordAssistInSearchBar could not find the in-chat search bar.");
        return;
      }

      ImageView button = bar.ensureButton(hostString(context, cfg.resTitle), true);
      collapseRow(row);

      Toggle toggle =
          new Toggle(
              row,
              cfg,
              button,
              ColorStateList.valueOf(context.getColor(onColorId)),
              bar.offColor());
      toggles.put(row, new WeakReference<>(toggle));
      toggle.render((boolean) Reflect.callMethod(row, cfg.methodGetChecked));
      Knot.log("Knot: KeywordAssistInSearchBar moved the toggle into the in-chat search bar.");
    } catch (Throwable t) {
      Knot.log("Knot: KeywordAssistInSearchBar install failed", t);
    }
  }

  // Collapse instead of hiding with GONE so Compose still renders subscription popups.
  private static void collapseRow(View row) {
    ViewGroup.LayoutParams lp = row.getLayoutParams();
    if (lp == null) return;
    boolean changed = lp.height != 0;
    lp.height = 0;
    if (lp instanceof ViewGroup.MarginLayoutParams) {
      ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
      if (mlp.topMargin != 0 || mlp.bottomMargin != 0) {
        mlp.topMargin = 0;
        mlp.bottomMargin = 0;
        changed = true;
      }
    }
    if (changed) row.setLayoutParams(lp);
  }

  private static Toggle toggleOf(Object row) {
    WeakReference<Toggle> ref = toggles.get(row);
    return ref == null ? null : ref.get();
  }

  private static View findView(ViewGroup root, String name) {
    int id = hostId(root.getContext(), name, "id");
    return id == 0 ? null : root.findViewById(id);
  }

  private static String hostString(Context context, String name) {
    int id = hostId(context, name, "string");
    return id == 0 ? null : context.getString(id);
  }

  private static int hostId(Context context, String name, String type) {
    return context.getResources().getIdentifier(name, type, context.getPackageName());
  }

  private static final class SearchBar {
    final ViewGroup container;
    final View background;
    final View input;
    final View clearButton;
    final ImageView searchIcon;
    private ImageView button;
    private Runnable placeButton;
    private int baseInputPaddingEnd;
    private int buttonSize;
    private boolean buttonVisible;

    private SearchBar(
        ViewGroup container, View background, View input, View clearButton, ImageView searchIcon) {
      this.container = container;
      this.background = background;
      this.input = input;
      this.clearButton = clearButton;
      this.searchIcon = searchIcon;
    }

    static SearchBar find(ViewGroup header, LineVersion.Config.KeywordAssist cfg) {
      return find(
          header,
          cfg.resSearchBarBg,
          cfg.resSearchBarInput,
          cfg.resSearchBarCancel,
          cfg.resSearchBarIcon);
    }

    static SearchBar find(
        ViewGroup root, String bgName, String inputName, String cancelName, String iconName) {
      View background = findView(root, bgName);
      View input = findView(root, inputName);
      View clearButton = findView(root, cancelName);
      View searchIcon = findView(root, iconName);
      if (background == null
          || input == null
          || clearButton == null
          || !(searchIcon instanceof ImageView)
          || !(background.getParent() instanceof ViewGroup)) return null;
      return new SearchBar(
          (ViewGroup) background.getParent(),
          background,
          input,
          clearButton,
          (ImageView) searchIcon);
    }

    ColorStateList offColor() {
      ColorStateList tint = searchIcon.getImageTintList();
      if (tint != null) return tint;
      if (input instanceof TextView) {
        TextView tv = (TextView) input;
        tint = tv.getHintTextColors();
        return tint != null ? tint : tv.getTextColors();
      }
      return null;
    }

    // The bar's constraint fields are obfuscated, so the button is placed by hand and the clear
    // button and the text make room for it.
    ImageView ensureButton(String description, boolean initiallyVisible) {
      ImageView existing = container.findViewWithTag(BUTTON_TAG);
      if (existing != null) {
        button = existing;
        return button;
      }

      Context context = container.getContext();
      buttonSize = SettingsViews.dp(context, BUTTON_DP);
      baseInputPaddingEnd = input.getPaddingEnd();
      int padding = SettingsViews.dp(context, ICON_PADDING_DP);
      int endInset = SettingsViews.dp(context, BUTTON_END_DP);

      button = new ImageView(context);
      button.setTag(BUTTON_TAG);
      button.setImageDrawable(ModuleResources.drawable("ic_keyword_assist"));
      button.setPadding(padding, padding, padding, padding);
      button.setContentDescription(description);
      button.setVisibility(View.GONE);
      buttonVisible = false;
      container.addView(button, new ViewGroup.LayoutParams(buttonSize, buttonSize));

      placeButton =
          () -> {
            if (background.getWidth() == 0) return;
            button.setX(background.getRight() - endInset - buttonSize);
            button.setY(background.getTop() + (background.getHeight() - buttonSize) / 2f);
          };
      View.OnLayoutChangeListener onLayout =
          (v, l, t, r, b, oldL, oldT, oldR, oldB) -> placeButton.run();
      background.addOnLayoutChangeListener(onLayout);
      button.addOnLayoutChangeListener(onLayout);
      background.post(placeButton);
      setButtonVisible(initiallyVisible);
      return button;
    }

    void setButtonVisible(boolean visible) {
      if (button == null || buttonVisible == visible) return;
      buttonVisible = visible;
      button.setVisibility(visible ? View.VISIBLE : View.GONE);
      input.setPaddingRelative(
          input.getPaddingStart(),
          input.getPaddingTop(),
          baseInputPaddingEnd + (visible ? buttonSize : 0),
          input.getPaddingBottom());
      clearButton.setTranslationX(visible ? -buttonSize : 0f);
      if (visible && placeButton != null) placeButton.run();
    }
  }

  private static final class GlobalSearchController {
    private static final WeakReference<Object> EMPTY = new WeakReference<>(null);
    final LineVersion.Config.KeywordAssist cfg;
    final SearchBar bar;
    final ColorStateList on;
    final ColorStateList off;
    private volatile WeakReference<Object> activePage = EMPTY;
    private volatile WeakReference<Object> activeViewModel = EMPTY;
    private volatile WeakReference<Object> sharedState = EMPTY;
    private WeakReference<Object> lastShownPage = EMPTY;

    GlobalSearchController(
        LineVersion.Config.KeywordAssist cfg,
        SearchBar bar,
        ColorStateList on,
        ColorStateList off) {
      this.cfg = cfg;
      this.bar = bar;
      this.on = on;
      this.off = off;
      bar.button.setOnClickListener(v -> flip());
    }

    void onPageResumed(Object page, Object vm) {
      activePage = new WeakReference<>(page);
      activeViewModel = new WeakReference<>(vm);
      try {
        sharedState =
            new WeakReference<>(Reflect.getObjectField(vm, cfg.globalSearchViewModelStateField));
      } catch (Throwable t) {
        sharedState = EMPTY;
      }
      refresh();
    }

    void onPageDestroyed(Object page) {
      if (activePage.get() == page) {
        activePage = EMPTY;
        activeViewModel = EMPTY;
        lastShownPage = EMPTY;
        postRefresh();
      }
    }

    boolean matchesViewModel(Object vm) {
      return vm != null && activeViewModel.get() == vm;
    }

    boolean matchesState(Object state) {
      return state != null && sharedState.get() == state;
    }

    void postRefresh() {
      bar.container.post(this::refresh);
    }

    void postRender(boolean checked) {
      if (Looper.myLooper() == Looper.getMainLooper()) {
        render(checked);
      } else {
        bar.container.post(() -> render(checked));
      }
    }

    void refresh() {
      if (Looper.myLooper() != Looper.getMainLooper()) {
        bar.container.post(this::refresh);
        return;
      }
      if (!Main.options.keywordAssistInSearchBar.enabled) {
        lastShownPage = EMPTY;
        bar.setButtonVisible(false);
        return;
      }

      try {
        Object page = activePage.get();
        Object vm = activeViewModel.get();
        Object pageViewObj = page == null ? null : Reflect.callMethod(page, "getView");
        View pageView = pageViewObj instanceof View ? (View) pageViewObj : null;
        if (page == null
            || vm == null
            || pageView == null
            || !pageView.isAttachedToWindow()
            || !pageView.isShown()) {
          lastShownPage = EMPTY;
          bar.setButtonVisible(false);
          return;
        }

        boolean shouldShow = shouldShowForPage(page, vm);
        lastShownPage = shouldShow ? new WeakReference<>(page) : EMPTY;
        bar.setButtonVisible(shouldShow);
        if (shouldShow) render(readChecked(vm));
      } catch (Throwable t) {
        Knot.log("Knot: KeywordAssistInSearchBar global refresh failed", t);
      }
    }

    private boolean shouldShowForPage(Object page, Object vm) {
      Object viewTypeLiveData = Reflect.getObjectField(vm, cfg.globalSearchViewTypeField);
      Object viewType =
          viewTypeLiveData == null ? null : Reflect.callMethod(viewTypeLiveData, "getValue");
      if (!(viewType instanceof Enum<?>)) return false;
      String name = ((Enum<?>) viewType).name();
      if ("EMPTY_AI_KEYWORD_EXPANSION".equals(name)) return true;
      if ("CONTENT".equals(name)) {
        Object itemsLiveData = Reflect.getObjectField(vm, cfg.globalSearchItemsField);
        Object items = itemsLiveData == null ? null : Reflect.callMethod(itemsLiveData, "getValue");
        if (!(items instanceof List<?>)) return false;
        for (Object item : (List<?>) items) {
          if (item != null && cfg.globalSearchToggleItemClass.equals(item.getClass().getName())) {
            return true;
          }
        }
        return false;
      }
      // Keep the button visible across LOADING triggered by toggling.
      return "LOADING".equals(name) && lastShownPage.get() == page;
    }

    private boolean readChecked(Object vm) {
      Object state = sharedState.get();
      if (state == null) {
        state = Reflect.getObjectField(vm, cfg.globalSearchViewModelStateField);
        sharedState = new WeakReference<>(state);
      }
      if (state == null) return false;
      Object flow = Reflect.getObjectField(state, cfg.globalSearchStateFlowField);
      Object value = flow == null ? null : Reflect.callMethod(flow, "getValue");
      return Boolean.TRUE.equals(value);
    }

    private void render(boolean checked) {
      bar.button.setImageTintList(checked ? on : off);
      bar.button.setSelected(checked);
    }

    private void flip() {
      try {
        Object vm = activeViewModel.get();
        if (vm == null) return;
        boolean checked = readChecked(vm);
        Reflect.callMethod(vm, cfg.globalSearchToggleMethod, !checked);
      } catch (Throwable t) {
        Knot.log("Knot: KeywordAssistInSearchBar global toggle failed", t);
      }
    }
  }

  private static final class Toggle {
    final View row;
    final LineVersion.Config.KeywordAssist cfg;
    final ImageView button;
    final ColorStateList on;
    final ColorStateList off;

    Toggle(
        View row,
        LineVersion.Config.KeywordAssist cfg,
        ImageView button,
        ColorStateList on,
        ColorStateList off) {
      this.row = row;
      this.cfg = cfg;
      this.button = button;
      this.on = on;
      this.off = off;
      button.setOnClickListener(v -> flip());
    }

    void render(boolean checked) {
      button.setImageTintList(checked ? on : off);
      button.setSelected(checked);
    }

    private void flip() {
      try {
        Object onCheckedChange = Reflect.callMethod(row, cfg.methodGetOnCheckedChange);
        if (onCheckedChange == null) return;
        boolean checked = (boolean) Reflect.callMethod(row, cfg.methodGetChecked);
        Reflect.callMethod(onCheckedChange, "invoke", !checked);
      } catch (Throwable t) {
        Knot.log("Knot: KeywordAssistInSearchBar toggle failed", t);
      }
    }
  }
}
