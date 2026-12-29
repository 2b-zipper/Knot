package app.zipper.knot.hooks;

import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Reflect;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public class KeywordAssistLypPathHook implements BaseHook {

  private static final ThreadLocal<Integer> SCOPE_DEPTH =
      new ThreadLocal<Integer>() {
        @Override
        protected Integer initialValue() {
          return 0;
        }
      };

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.keywordAssistLypPath.enabled) return;
    LineVersion.Config version = LineVersion.get();
    if (version == null) return;
    LineVersion.Config.KeywordAssist cfg = version.keywordAssist;
    if (cfg.aiConfigClass.isEmpty() || cfg.methodIsAgentiSubscriptionEnabled.isEmpty()) return;

    Method isAgentiMethod;
    try {
      Class<?> aiConfigCls = lpparam.classLoader.loadClass(cfg.aiConfigClass);
      isAgentiMethod = Reflect.findMethodExact(aiConfigCls, cfg.methodIsAgentiSubscriptionEnabled);
    } catch (Throwable t) {
      Knot.log(
          "Knot: KeywordAssistLypPathHook failed on "
              + cfg.aiConfigClass
              + "#"
              + cfg.methodIsAgentiSubscriptionEnabled
              + ": "
              + t);
      return;
    }

    List<Method> scopes = new ArrayList<>();
    List<String> scopeNames = new ArrayList<>();
    addSubscriptionCheckScope(
        lpparam.classLoader,
        cfg.subscriptionCheckClass,
        cfg.subscriptionCheckMethod,
        scopes,
        scopeNames);
    if (scopes.isEmpty()) {
      addScope(
          lpparam.classLoader,
          version.chat.searchPresenterClass,
          cfg.inChatEligibilityMethod,
          scopes,
          scopeNames);
      addScope(
          lpparam.classLoader,
          cfg.globalSearchViewModelClass,
          cfg.globalSearchEligibilityMethod,
          scopes,
          scopeNames);
    }

    if (scopes.isEmpty()) {
      Knot.log("Knot: KeywordAssistLypPathHook skipped: no eligibility scope methods resolved");
      return;
    }

    // Eligibility methods check isAgentiSubscriptionEnabled synchronously before suspending.
    for (Method scope : scopes) {
      Knot.module
          .hook(scope)
          .intercept(
              chain -> {
                int prev = SCOPE_DEPTH.get();
                SCOPE_DEPTH.set(prev + 1);
                try {
                  return chain.proceed();
                } finally {
                  if (prev == 0) SCOPE_DEPTH.remove();
                  else SCOPE_DEPTH.set(prev);
                }
              });
    }

    Knot.module
        .hook(isAgentiMethod)
        .intercept(chain -> SCOPE_DEPTH.get() > 0 ? false : chain.proceed());

    Knot.log(
        "Knot: KeywordAssistLypPathHook armed on "
            + cfg.aiConfigClass
            + "#"
            + cfg.methodIsAgentiSubscriptionEnabled
            + " scoped to "
            + scopeNames);
  }

  private static void addScope(
      ClassLoader cl,
      String className,
      String methodName,
      List<Method> scopes,
      List<String> scopeNames) {
    if (className.isEmpty() || methodName.isEmpty()) return;
    try {
      Class<?> cls = cl.loadClass(className);
      Method m = findEligibilityMethod(cls, methodName);
      scopes.add(m);
      scopeNames.add(className + "#" + methodName);
    } catch (Throwable t) {
      Knot.log(
          "Knot: KeywordAssistLypPathHook scope failed on "
              + className
              + "#"
              + methodName
              + ": "
              + t);
    }
  }

  private static void addSubscriptionCheckScope(
      ClassLoader cl,
      String className,
      String methodName,
      List<Method> scopes,
      List<String> scopeNames) {
    if (className.isEmpty() || methodName.isEmpty()) return;
    try {
      Class<?> cls = cl.loadClass(className);
      Method m = findSubscriptionCheckMethod(cls, methodName);
      scopes.add(m);
      scopeNames.add(className + "#" + methodName);
    } catch (Throwable t) {
      Knot.log(
          "Knot: KeywordAssistLypPathHook scope failed on "
              + className
              + "#"
              + methodName
              + ": "
              + t);
    }
  }

  private static Method findSubscriptionCheckMethod(Class<?> cls, String name) {
    for (Method m : cls.getDeclaredMethods()) {
      if (m.getName().equals(name)
          && m.getReturnType() == Object.class
          && m.getParameterCount() == 1) {
        m.setAccessible(true);
        return m;
      }
    }
    throw new NoSuchMethodError(cls.getName() + "#" + name);
  }

  private static Method findEligibilityMethod(Class<?> cls, String name) {
    for (Method m : cls.getDeclaredMethods()) {
      if (m.getName().equals(name)
          && Enum.class.isAssignableFrom(m.getReturnType())
          && m.getParameterCount() >= 1) {
        m.setAccessible(true);
        return m;
      }
    }
    throw new NoSuchMethodError(cls.getName() + "#" + name);
  }
}
