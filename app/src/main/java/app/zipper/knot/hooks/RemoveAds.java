package app.zipper.knot.hooks;

import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Reflect;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public class RemoveAds implements BaseHook {

  private static final int PENDING_HIDE_TAG = 0x7f7a0026;
  private static final Map<Class<?>, Boolean> adClassCache =
      Collections.synchronizedMap(new WeakHashMap<>());

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();

    hookLadAdView(lpparam, cfg.ads.ladAdView);
    hookLadAdView(lpparam, cfg.ads.ladAdViewV2);
    hookSmartChannel(lpparam, cfg);
    hookAdRcDisabled(lpparam, cfg.ads.homeTabConfigClass, cfg.ads.homeTabAdEnabledMethod);
    hookAdRcDisabled(lpparam, cfg.ads.chatTabConfigClass, cfg.ads.chatTabAdEnabledMethod);
    hookAdRcDisabled(lpparam, cfg.ads.calendarConfigClass, cfg.ads.calendarAdEnabledMethod);
    hookKeyboardBanner(lpparam, cfg);
    hookEntryBanner(lpparam, cfg);
    hookSquareAdDisabled(lpparam, cfg);
    hookSquareEmbeddedAdDisabled(lpparam, cfg);
    hookGcsAdModels(lpparam, cfg);
    OpenChatWebAdBlocker.install();
    hookGenericAddView();
  }

  private void hookLadAdView(LoadParam lpparam, String className) {
    try {
      Class<?> ladCls = lpparam.classLoader.loadClass(className);
      Knot.module
          .hook(Reflect.findMethodExact(ladCls, "onAttachedToWindow"))
          .intercept(
              chain -> {
                View view = (View) chain.getThisObject();
                // LyadAdView leaves WILL_NOT_DRAW set, which would bypass onDrawForeground
                view.setWillNotDraw(false);
                hideAdWrapper(view);
                return chain.proceed();
              });

      // Neither class overrides setVisibility; re-hide asynchronously after draw if shown again
      Knot.module
          .hook(Reflect.findMethodExact(ladCls, "onDrawForeground", Canvas.class))
          .intercept(
              chain -> {
                scheduleHide((View) chain.getThisObject());
                return null;
              });
    } catch (Throwable ignored) {
    }
  }

  private void hookSmartChannel(LoadParam lpparam, LineVersion.Config cfg) {
    try {
      Class<?> smartCls = lpparam.classLoader.loadClass(cfg.ads.smartChannel);
      Knot.module
          .hook(Reflect.findMethodExact(smartCls, "dispatchDraw", Canvas.class))
          .intercept(
              chain -> {
                scheduleHide((View) chain.getThisObject());
                return chain.proceed();
              });
    } catch (Throwable ignored) {
    }
  }

  private static void scheduleHide(View view) {
    if (view == null || view.getVisibility() == View.GONE) return;
    if (view.getTag(PENDING_HIDE_TAG) != null) return;
    view.setTag(PENDING_HIDE_TAG, Boolean.TRUE);
    view.post(
        () -> {
          view.setTag(PENDING_HIDE_TAG, null);
          hideAdWrapper(view);
        });
  }

  // Minor-region (e.g. Taiwan) Google ad on home / chat list; off makes LINE skip the slot itself
  private void hookAdRcDisabled(LoadParam lpparam, String configClass, String enabledMethod) {
    if (configClass.isEmpty() || enabledMethod.isEmpty()) return;
    try {
      Class<?> configCls = lpparam.classLoader.loadClass(configClass);
      Knot.module.hook(Reflect.findMethodExact(configCls, enabledMethod)).intercept(chain -> false);
    } catch (Throwable t) {
      Knot.log("Knot: RemoveAds Google ad flag hook failed: " + t);
    }
  }

  // Suspend function, so the list is returned without proceeding
  private void hookKeyboardBanner(LoadParam lpparam, LineVersion.Config cfg) {
    if (cfg.ads.keyboardBannerRepoClass.isEmpty()) return;
    try {
      Class<?> repoCls = lpparam.classLoader.loadClass(cfg.ads.keyboardBannerRepoClass);
      Knot.module
          .hook(
              Reflect.findMethodExact(
                  repoCls, cfg.ads.keyboardBannerListMethod, cfg.ads.keyboardBannerListParam))
          .intercept(chain -> new ArrayList<>());
    } catch (Throwable t) {
      Knot.log("Knot: RemoveAds keyboard banner hook failed: " + t);
    }
  }

  // Same as the server enabling no bubble type
  private void hookEntryBanner(LoadParam lpparam, LineVersion.Config cfg) {
    if (cfg.ads.entryBannerRepoClass.isEmpty()) return;
    try {
      Class<?> repoCls = lpparam.classLoader.loadClass(cfg.ads.entryBannerRepoClass);
      Knot.module
          .hook(Reflect.findMethodExact(repoCls, cfg.ads.entryBannerTypesMethod))
          .intercept(chain -> Collections.emptySet());
    } catch (Throwable t) {
      Knot.log("Knot: RemoveAds entry banner hook failed: " + t);
    }
  }

  // Suspend function; returning NONE skips all OpenChat ad slots
  private void hookSquareAdDisabled(LoadParam lpparam, LineVersion.Config cfg) {
    if (cfg.ads.squareAdPlatformEnumClass.isEmpty()
        || cfg.ads.squareAdPlatformClass.isEmpty()
        || cfg.ads.squareAdPlatformMethod.isEmpty()) {
      return;
    }
    try {
      Class<?> enumCls = lpparam.classLoader.loadClass(cfg.ads.squareAdPlatformEnumClass);
      Object none = Reflect.getStaticObjectField(enumCls, "NONE");
      for (Method m :
          Reflect.findMethodsByName(
              cfg.ads.squareAdPlatformClass, lpparam.classLoader, cfg.ads.squareAdPlatformMethod)) {
        if (m.getParameterCount() == 3
            && !Modifier.isStatic(m.getModifiers())
            && Enum.class.isAssignableFrom(m.getReturnType())) {
          Knot.module.hook(m).intercept(chain -> none);
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: RemoveAds square ad platform hook failed: " + t);
    }
  }

  // Routes embedded chatroom ads through the header path, which hookSquareAdDisabled turns into
  // NONE
  private void hookSquareEmbeddedAdDisabled(LoadParam lpparam, LineVersion.Config cfg) {
    if (cfg.ads.squareAdPositionEnumClass.isEmpty()
        || cfg.ads.squareAdPositionClass.isEmpty()
        || cfg.ads.squareAdPositionMethod.isEmpty()) {
      return;
    }
    try {
      Class<?> enumCls = lpparam.classLoader.loadClass(cfg.ads.squareAdPositionEnumClass);
      Object header = Reflect.getStaticObjectField(enumCls, "HEADER");
      for (Method m :
          Reflect.findMethodsByName(
              cfg.ads.squareAdPositionClass, lpparam.classLoader, cfg.ads.squareAdPositionMethod)) {
        if (m.getParameterCount() == 2
            && !Modifier.isStatic(m.getModifiers())
            && Enum.class.isAssignableFrom(m.getReturnType())) {
          Knot.module.hook(m).intercept(chain -> header);
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: RemoveAds square embedded ad hook failed: " + t);
    }
  }

  private void hookGcsAdModels(LoadParam lpparam, LineVersion.Config cfg) {
    if (cfg.home.homePageWithModulesClass.isEmpty()
        || cfg.home.home26ModuleBodyField.isEmpty()
        || cfg.home.home26ModuleTypeMethod.isEmpty()) {
      return;
    }
    try {
      Class<?> pageCls = Reflect.findClass(cfg.home.homePageWithModulesClass, lpparam.classLoader);
      for (Constructor<?> ctor : pageCls.getDeclaredConstructors()) {
        Class<?>[] params = ctor.getParameterTypes();
        if (params.length < 3 || !List.class.isAssignableFrom(params[2])) continue;
        Knot.module
            .hook(ctor)
            .intercept(
                chain -> {
                  Object arg2 = chain.getArg(2);
                  if (!(arg2 instanceof List)) return chain.proceed();
                  List<?> modules = (List<?>) arg2;
                  List<Object> kept = new ArrayList<>(modules.size());
                  boolean removed = false;
                  for (Object module : modules) {
                    String type = moduleType(cfg, module);
                    if ("AdModel".equals(type) || "HomePerformanceAd".equals(type)) {
                      removed = true;
                      continue;
                    }
                    kept.add(module);
                  }
                  if (!removed) return chain.proceed();
                  Object[] args = chain.getArgs().toArray();
                  args[2] = kept;
                  return chain.proceed(args);
                });
      }
    } catch (Throwable t) {
      Knot.log("Knot: RemoveAds GCS ad filtering hook failed: " + t);
    }
  }

  private static String moduleType(LineVersion.Config cfg, Object module) {
    if (module == null) return null;
    Object body = Reflect.getObjectField(module, cfg.home.home26ModuleBodyField);
    if (body == null) return null;
    Object type = Reflect.callMethod(body, cfg.home.home26ModuleTypeMethod);
    return type instanceof String ? (String) type : null;
  }

  private void hookGenericAddView() {
    Knot.module
        .hook(
            Reflect.findMethodExact(
                ViewGroup.class, "addView", View.class, int.class, ViewGroup.LayoutParams.class))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              View view = (View) chain.getArg(0);
              if (view != null && isAdComponent(view.getClass())) hideAdWrapper(view);
              return result;
            });
  }

  private static void hideAdWrapper(View view) {
    if (view == null) return;
    try {
      collapse(view);

      View current = view;
      for (int depth = 0; depth < 5; depth++) {
        View parent = (View) current.getParent();
        if (!(parent instanceof ViewGroup) || !isEmptyAdWrapper((ViewGroup) parent, current)) break;
        collapse(parent);
        current = parent;
      }
    } catch (Throwable ignored) {
    }
  }

  private static void collapse(View view) {
    if (view.getVisibility() != View.GONE) view.setVisibility(View.GONE);
    ViewGroup.LayoutParams lp = view.getLayoutParams();
    if (lp != null) {
      boolean changed = false;
      if (lp.height != 0) {
        lp.height = 0;
        changed = true;
      }
      if (lp instanceof ViewGroup.MarginLayoutParams) {
        ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
        if (mlp.leftMargin != 0
            || mlp.topMargin != 0
            || mlp.rightMargin != 0
            || mlp.bottomMargin != 0
            || mlp.getMarginStart() != 0
            || mlp.getMarginEnd() != 0) {
          mlp.setMargins(0, 0, 0, 0);
          mlp.setMarginStart(0);
          mlp.setMarginEnd(0);
          changed = true;
        }
      }
      if (changed) view.setLayoutParams(lp);
    }
  }

  private static boolean isEmptyAdWrapper(ViewGroup parent, View adChild) {
    String name = parent.getClass().getSimpleName();
    if (name.contains("RecyclerView") || name.contains("ListView") || name.contains("ViewPager")) {
      return false;
    }
    if (parent.getPaddingTop() != 0 || parent.getPaddingBottom() != 0) return false;
    ViewGroup.LayoutParams lp = parent.getLayoutParams();
    if (lp != null && lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) return false;
    for (int i = 0; i < parent.getChildCount(); i++) {
      View child = parent.getChildAt(i);
      if (child != adChild && child.getVisibility() != View.GONE) return false;
    }
    return true;
  }

  private static boolean isAdComponent(Class<?> cls) {
    Boolean cached = adClassCache.get(cls);
    if (cached != null) return cached;

    boolean result = performAdCheck(cls.getName());
    adClassCache.put(cls, result);
    return result;
  }

  private static boolean performAdCheck(String className) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg != null) {
      if (className.startsWith(cfg.ads.classAdSdkBase)) return true;
      if (className.startsWith(cfg.ads.classAdMolinBase)) return true;
    }
    String simpleName = className.substring(className.lastIndexOf('.') + 1);
    String lower = simpleName.toLowerCase();
    return simpleName.contains("NativeAd")
        || simpleName.contains("AdCard")
        || simpleName.contains("AdCell")
        || simpleName.contains("AdItem")
        || simpleName.contains("AdUnit")
        || simpleName.contains("AdView")
        || simpleName.contains("AdBanner")
        || simpleName.contains("AdModule")
        || lower.contains("sponsored")
        || lower.contains("promoted");
  }
}
