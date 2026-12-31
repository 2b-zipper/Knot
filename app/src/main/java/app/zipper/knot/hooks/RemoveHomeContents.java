package app.zipper.knot.hooks;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

public class RemoveHomeContents implements BaseHook {

  private static int recId = 0;
  private static int svcCarouselId = 0;
  private static int svcTitleId = 0;
  private static int noServicesId = 0;
  private static boolean isSetupDone = false;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();

    Knot.module
        .hook(Reflect.findMethodExact(cfg.main.mainActivity, lpparam.classLoader, "onResume"))
        .intercept(
            chain -> {
              if (!isSetupDone) {
                android.app.Activity host = (android.app.Activity) chain.getThisObject();
                String pkg = cfg.linePkg;
                recId = host.getResources().getIdentifier(cfg.home.resRecommendation, "id", pkg);
                svcCarouselId =
                    host.getResources().getIdentifier(cfg.home.resServiceCarouselId, "id", pkg);
                svcTitleId =
                    host.getResources().getIdentifier(cfg.home.resServiceTitleId, "id", pkg);
                noServicesId =
                    host.getResources().getIdentifier(cfg.home.resNoServicesId, "id", pkg);
                isSetupDone = true;
              }
              return chain.proceed();
            });

    Knot.module
        .hook(Reflect.findMethodExact(View.class, "onAttachedToWindow"))
        .intercept(
            chain -> {
              View target = (View) chain.getThisObject();
              int id = target.getId();
              if (id == View.NO_ID) return chain.proceed();

              if (id == recId && recId != 0) {
                if (isRecommendationsHidden(config)) {
                  hideView(target);
                }
                return chain.proceed();
              }

              if (id == svcCarouselId && svcCarouselId != 0) {
                if (isServicesHidden(config)) {
                  hideView(target);
                }
                return chain.proceed();
              }

              if ((id == svcTitleId && svcTitleId != 0)
                  || (id == noServicesId && noServicesId != 0)) {
                if (isServicesHidden(config)) {
                  ViewParent parent = target.getParent();
                  if (parent instanceof View) hideView((View) parent);
                }
              }
              return chain.proceed();
            });

    hookHome26ModuleFiltering(config, lpparam);
    hookHomeFlexFiltering(config, lpparam);
    hookHome26ActivityCards(config, lpparam);
  }

  private static void hookHome26ModuleFiltering(KnotConfig config, LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.home.home26LoadingMoreDataClass.isEmpty()) return;
    try {
      Set<String> feedPrefixes = csvSet(cfg.home.home26FeedTypePrefixes);
      Set<String> svcPrefixes = csvSet(cfg.home.home26ServiceTypePrefixes);
      Class<?> dataCls =
          Reflect.findClass(cfg.home.home26LoadingMoreDataClass, lpparam.classLoader);
      Knot.module
          .hook(findPageDataConstructor(dataCls))
          .intercept(
              chain -> {
                Object[] modifiedArgs = null;
                try {
                  boolean feedOff = isRecommendationsHidden(config);
                  boolean svcOff = isServicesHidden(config);
                  if (feedOff || svcOff) {
                    Object[] args = chain.getArgs().toArray();
                    boolean changed = false;
                    List<?> modules = args[0] instanceof List ? (List<?>) args[0] : null;
                    if (modules != null && !modules.isEmpty()) {
                      List<Object> filtered = new ArrayList<>();
                      boolean listChanged = false;
                      for (Object w : modules) {
                        String type = moduleType(cfg, w);
                        boolean remove =
                            (feedOff && hasAnyPrefix(type, feedPrefixes))
                                || (svcOff && hasAnyPrefix(type, svcPrefixes));
                        if (remove) {
                          listChanged = true;
                        } else {
                          filtered.add(w);
                        }
                      }
                      if (listChanged) {
                        args[0] = filtered;
                        changed = true;
                      }
                    }
                    if (feedOff && args.length > 5 && Boolean.TRUE.equals(args[5])) {
                      args[5] = Boolean.FALSE;
                      changed = true;
                    }
                    if (changed) modifiedArgs = args;
                  }
                } catch (Throwable t) {
                  Knot.log("Knot: RemoveHomeContents HOME26 filter error: " + t);
                }
                return modifiedArgs != null ? chain.proceed(modifiedArgs) : chain.proceed();
              });
      Knot.log(
          "Knot: RemoveHomeContents HOME26 module filtering hooked: "
              + cfg.home.home26LoadingMoreDataClass);
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHomeContents HOME26 module filtering hook failed: " + t);
    }
  }

  // FLEX also fills the shopping tab, so it needs the page id the module filter never sees
  private static void hookHomeFlexFiltering(KnotConfig config, LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.home.homePageWithModulesClass.isEmpty()) return;
    try {
      Set<String> homePages = csvSet(cfg.home.homePageIds);
      Class<?> pageCls = Reflect.findClass(cfg.home.homePageWithModulesClass, lpparam.classLoader);
      for (Constructor<?> ctor : pageCls.getDeclaredConstructors()) {
        Class<?>[] params = ctor.getParameterTypes();
        if (params.length < 3 || !List.class.isAssignableFrom(params[2])) continue;
        Knot.module
            .hook(ctor)
            .intercept(
                chain -> {
                  Object[] modifiedArgs = null;
                  try {
                    if (homePages.contains(String.valueOf(chain.getArg(0)))
                        && isRecommendationsHidden(config)) {
                      Object[] args = chain.getArgs().toArray();
                      if (args[2] instanceof List) {
                        List<Object> kept = new ArrayList<>((List<?>) args[2]);
                        if (kept.removeIf(
                            module ->
                                cfg.home.homeFlexModuleType.equals(moduleType(cfg, module)))) {
                          args[2] = kept;
                          modifiedArgs = args;
                        }
                      }
                    }
                  } catch (Throwable t) {
                    Knot.log("Knot: RemoveHomeContents home FLEX filter error: " + t);
                  }
                  return modifiedArgs != null ? chain.proceed(modifiedArgs) : chain.proceed();
                });
      }
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHomeContents home FLEX filtering hook failed: " + t);
    }
  }

  private static String moduleType(LineVersion.Config cfg, Object module) {
    if (module == null) return null;
    try {
      Object body = Reflect.getObjectField(module, cfg.home.home26ModuleBodyField);
      if (body == null) return null;
      Object type = Reflect.callMethod(body, cfg.home.home26ModuleTypeMethod);
      return type instanceof String ? (String) type : null;
    } catch (Throwable ignored) {
      return null;
    }
  }

  // Parameters after isLoadingMore change between versions (26.18 added contentVersion)
  private static Constructor<?> findPageDataConstructor(Class<?> dataCls)
      throws NoSuchMethodException {
    Class<?>[] leading = {
      List.class, Boolean.TYPE, Boolean.TYPE, Boolean.TYPE, Boolean.TYPE, Boolean.TYPE
    };
    Constructor<?> match = null;
    for (Constructor<?> ctor : dataCls.getDeclaredConstructors()) {
      Class<?>[] params = ctor.getParameterTypes();
      if (params.length < leading.length
          || !Arrays.equals(Arrays.copyOf(params, leading.length), leading)) continue;
      if (match == null || params.length < match.getParameterCount()) match = ctor;
    }
    if (match == null) throw new NoSuchMethodException(dataCls.getName() + ".<init>");
    match.setAccessible(true);
    return match;
  }

  private static Set<String> csvSet(String csv) {
    Set<String> out = new HashSet<>();
    if (csv != null) {
      for (String s : csv.split(",")) {
        s = s.trim();
        if (!s.isEmpty()) out.add(s);
      }
    }
    return out;
  }

  private static boolean hasAnyPrefix(String value, Set<String> prefixes) {
    if (value == null) return false;
    for (String p : prefixes) {
      if (value.startsWith(p)) return true;
    }
    return false;
  }

  private static void hookHome26ActivityCards(KnotConfig config, LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.home.home26FixedServiceCardClass.isEmpty()
        || cfg.home.home26RecentServiceCardClass.isEmpty()
        || cfg.home.home26CalendarCardClass.isEmpty()) return;
    try {
      ClassLoader cl = lpparam.classLoader;
      Class<?> fixed = Reflect.findClass(cfg.home.home26FixedServiceCardClass, cl);
      Class<?> recent = Reflect.findClass(cfg.home.home26RecentServiceCardClass, cl);
      Class<?> calendar = Reflect.findClass(cfg.home.home26CalendarCardClass, cl);
      Class<?> manual = findClassOrNull(cfg.home.home26ManualCardClass, cl);
      Class<?> sticker = findClassOrNull(cfg.home.home26StickerCardClass, cl);
      // The server sends the carousel as either one
      for (String holder :
          new String[] {cfg.home.home26ActivityCardClass, cfg.home.home26HybridCardClass}) {
        if (holder.isEmpty()) continue;
        for (Constructor<?> ctor : Reflect.findClass(holder, cl).getDeclaredConstructors()) {
          Class<?>[] params = ctor.getParameterTypes();
          if (params.length == 0 || params[0] != ArrayList.class) continue;
          Knot.module
              .hook(ctor)
              .intercept(
                  chain -> {
                    boolean svcOff = isServicesHidden(config);
                    boolean recOff = isRecommendationsHidden(config);
                    if (!svcOff && !recOff) return chain.proceed();
                    if (!(chain.getArg(0) instanceof List)) return chain.proceed();
                    Object[] args = chain.getArgs().toArray();
                    args[0] =
                        filterActivityCards(
                            (List<?>) args[0],
                            fixed,
                            recent,
                            calendar,
                            manual,
                            sticker,
                            svcOff,
                            recOff);
                    if (recOff
                        && manual != null
                        && args.length >= 3
                        && args[2] instanceof LinkedHashMap) {
                      args[2] = new LinkedHashMap<>();
                    }
                    return chain.proceed(args);
                  });
        }
        Knot.log("Knot: RemoveHomeContents HOME26 activity cards hooked: " + holder);
      }
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHomeContents HOME26 activity cards hook failed", t);
    }
  }

  private static ArrayList<Object> filterActivityCards(
      List<?> cards,
      Class<?> fixed,
      Class<?> recent,
      Class<?> calendar,
      Class<?> manual,
      Class<?> sticker,
      boolean svcOff,
      boolean recOff) {
    ArrayList<Object> kept = new ArrayList<>();
    boolean onlyCalendar = true;
    for (Object card : cards) {
      if (svcOff && isInstanceOfAny(card, fixed, recent)) continue;
      if (recOff && isInstanceOfAny(card, manual, sticker)) continue;
      kept.add(card);
      onlyCalendar &= calendar.isInstance(card);
    }
    // The row keeps its height when no card draws, and calendar draws only with events
    if (kept.size() < cards.size() && onlyCalendar) kept.clear();
    return kept;
  }

  private static boolean isRecommendationsHidden(KnotConfig config) {
    return SettingsStore.get(
        config.removeHomeRecommendations.key, config.removeHomeRecommendations.enabled);
  }

  private static boolean isServicesHidden(KnotConfig config) {
    return SettingsStore.get(config.removeHomeServices.key, config.removeHomeServices.enabled);
  }

  private static Class<?> findClassOrNull(String className, ClassLoader cl) {
    return className == null || className.isEmpty() ? null : Reflect.findClass(className, cl);
  }

  private static boolean isInstanceOfAny(Object obj, Class<?> a, Class<?> b) {
    return (a != null && a.isInstance(obj)) || (b != null && b.isInstance(obj));
  }

  private static void hideView(View target) {
    if (target.getVisibility() != View.GONE) target.setVisibility(View.GONE);
    ViewGroup.LayoutParams params = target.getLayoutParams();
    if (params != null && params.height != 0) {
      params.height = 0;
      target.setLayoutParams(params);
    }
  }
}
