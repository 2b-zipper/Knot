package app.zipper.knot.hooks;

import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

public class RemoveOpenChatContents implements BaseHook {

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null) return;

    hookSquareTabModules(config, cfg, lpparam.classLoader);
    hookJoinedChatListExpansion(config, cfg, lpparam.classLoader);
  }

  private static boolean isEnabled(KnotConfig config) {
    if (SettingsStore.get(config.removeTabOpenChat.key, config.removeTabOpenChat.enabled)) {
      return false;
    }
    return SettingsStore.get(
        config.removeOpenChatRecommendations.key, config.removeOpenChatRecommendations.enabled);
  }

  private static void hookSquareTabModules(
      KnotConfig config, LineVersion.Config cfg, ClassLoader cl) {
    if (cfg.home.homePageWithModulesClass.isEmpty() || cfg.home.home26ModuleBodyField.isEmpty()) {
      return;
    }
    try {
      Class<?> pageCls = Reflect.findClass(cfg.home.homePageWithModulesClass, cl);
      int hooked = 0;
      for (Constructor<?> ctor : pageCls.getDeclaredConstructors()) {
        Class<?>[] params = ctor.getParameterTypes();
        if (params.length < 3 || !List.class.isAssignableFrom(params[2])) continue;
        Knot.module
            .hook(ctor)
            .intercept(
                chain -> {
                  if (!cfg.openChat.pageId.equals(String.valueOf(chain.getArg(0)))
                      || !isEnabled(config)) {
                    return chain.proceed();
                  }
                  Object[] args = chain.getArgs().toArray();
                  List<?> modules = args[2] instanceof List ? (List<?>) args[2] : null;
                  if (modules != null) {
                    List<Object> kept = new ArrayList<>();
                    for (Object module : modules) {
                      if (cfg.openChat.joinedChatListModuleType.equals(moduleType(cfg, module))) {
                        kept.add(module);
                      }
                    }
                    args[2] = kept;
                  }
                  // Disable GCS canLoadMore pagination so recommendation feeds aren't appended
                  if (args.length > 6 && args[6] instanceof Boolean) {
                    args[6] = Boolean.FALSE;
                  }
                  return chain.proceed(args);
                });
        hooked++;
      }
      if (hooked > 0) {
        Knot.log("Knot: RemoveOpenChatContents GCS filtering hooked: " + pageCls.getName());
      } else {
        Knot.log(
            "Knot: RemoveOpenChatContents GCS filtering constructor not found: "
                + pageCls.getName());
      }
    } catch (Throwable t) {
      Knot.log("Knot: RemoveOpenChatContents GCS filtering hook failed: " + t);
    }
  }

  private static void hookJoinedChatListExpansion(
      KnotConfig config, LineVersion.Config cfg, ClassLoader cl) {
    if (!cfg.openChat.chatListStateClass.isEmpty() && !cfg.openChat.methodIsExpanded.isEmpty()) {
      try {
        Class<?> stateCls = Reflect.findClass(cfg.openChat.chatListStateClass, cl);
        Method isExpanded = stateCls.getDeclaredMethod(cfg.openChat.methodIsExpanded);
        Knot.module
            .hook(isExpanded)
            .intercept(
                chain -> {
                  if (isEnabled(config)) return Boolean.TRUE;
                  return chain.proceed();
                });
        Knot.log("Knot: RemoveOpenChatContents auto-expand hooked");
      } catch (Throwable t) {
        Knot.log("Knot: RemoveOpenChatContents auto-expand hook failed: " + t);
      }
    }

    if (!cfg.openChat.seeMoreButtonClass.isEmpty() && !cfg.openChat.methodSeeMoreButton.isEmpty()) {
      try {
        Class<?> seeMoreCls = Reflect.findClass(cfg.openChat.seeMoreButtonClass, cl);
        for (Method m : seeMoreCls.getDeclaredMethods()) {
          if (!Modifier.isStatic(m.getModifiers())
              || m.getReturnType() != Void.TYPE
              || !cfg.openChat.methodSeeMoreButton.equals(m.getName())) {
            continue;
          }
          Knot.module
              .hook(m)
              .intercept(
                  chain -> {
                    if (isEnabled(config)) return null;
                    return chain.proceed();
                  });
        }
        Knot.log("Knot: RemoveOpenChatContents See more suppression hooked");
      } catch (Throwable t) {
        Knot.log("Knot: RemoveOpenChatContents See more hook failed: " + t);
      }
    }

    if (!cfg.openChat.floatingSeeLessClass.isEmpty()
        && !cfg.openChat.methodFloatingSeeLess.isEmpty()) {
      try {
        Class<?> seeLessCls = Reflect.findClass(cfg.openChat.floatingSeeLessClass, cl);
        for (Method m : seeLessCls.getDeclaredMethods()) {
          Class<?>[] params = m.getParameterTypes();
          if (!Modifier.isStatic(m.getModifiers())
              || m.getReturnType() != Void.TYPE
              || !cfg.openChat.methodFloatingSeeLess.equals(m.getName())
              || params.length == 0
              || params[0] != Boolean.TYPE) {
            continue;
          }
          Knot.module
              .hook(m)
              .intercept(
                  chain -> {
                    if (!isEnabled(config)) return chain.proceed();
                    Object[] args = chain.getArgs().toArray();
                    args[0] = Boolean.FALSE;
                    return chain.proceed(args);
                  });
        }
        Knot.log("Knot: RemoveOpenChatContents See less suppression hooked");
      } catch (Throwable t) {
        Knot.log("Knot: RemoveOpenChatContents See less hook failed: " + t);
      }
    }
  }

  private static String moduleType(LineVersion.Config cfg, Object module) {
    if (module == null) return null;
    Object body = Reflect.getObjectField(module, cfg.home.home26ModuleBodyField);
    if (body == null) return null;
    Object type = Reflect.callMethod(body, cfg.home.home26ModuleTypeMethod);
    return type instanceof String ? (String) type : null;
  }
}
