package app.zipper.knot.hooks;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DisableIncomingCallInCallHook implements BaseHook {

  private static final String PREFS_NAME = "knot_call_incoming_state";
  private static final String KEY_SUPPRESSED = "suppressed_by_knot";

  private static final ExecutorService executor =
      Executors.newSingleThreadExecutor(r -> new Thread(r, "Knot-InCallIncoming"));
  private static volatile boolean inCall;

  private static boolean isBlank(String s) {
    return s == null || s.isEmpty();
  }

  private static boolean hasRequiredMappings(
      LineVersion.Config.CallIncoming cfg, LineVersion.Config.Services services) {
    return !isBlank(cfg.stateObserverClass)
        && !isBlank(cfg.stateObserverMethod)
        && !isBlank(cfg.connectingStateClass)
        && !isBlank(cfg.connectedStateClass)
        && !isBlank(cfg.idleStateClass)
        && !isBlank(cfg.voipSettingInterfaceClass)
        && !isBlank(cfg.voipSettingKeyField)
        && !isBlank(cfg.methodIsAllowVoiceCall)
        && !isBlank(cfg.methodSetAllowVoiceCall)
        && !isBlank(services.locatorClass)
        && !isBlank(services.methodLocate);
  }

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config version = LineVersion.get();
    if (version == null) return;
    LineVersion.Config.CallIncoming cfg = version.callIncoming;
    if (!hasRequiredMappings(cfg, version.services)) return;

    ClassLoader cl = lpparam.classLoader;
    Class<?> stateObserverClass = Reflect.findClass(cfg.stateObserverClass, cl);
    Class<?> connectingClass = Reflect.findClass(cfg.connectingStateClass, cl);
    Class<?> connectedClass = Reflect.findClass(cfg.connectedStateClass, cl);
    Class<?> idleClass = Reflect.findClass(cfg.idleStateClass, cl);

    Knot.module
        .hook(
            Reflect.findMethodExact(
                stateObserverClass, cfg.stateObserverMethod, Object.class, Object.class))
        .intercept(
            chain -> {
              Object state = chain.getArg(0);
              Object result = chain.proceed();
              if (connectedClass.isInstance(state) || connectingClass.isInstance(state)) {
                onCallActive(cl, version);
              } else if (idleClass.isInstance(state)) {
                onCallIdle(cl, version);
              }
              return result;
            });

    Looper.getMainLooper()
        .getQueue()
        .addIdleHandler(
            () -> {
              executor.execute(() -> restoreIfSuppressed(cl, version));
              return false;
            });

    Knot.log("Knot: DisableIncomingCallInCallHook armed");
  }

  private static void onCallActive(ClassLoader cl, LineVersion.Config version) {
    inCall = true;
    if (!Main.options.disableIncomingCallInCall.enabled) return;
    executor.execute(() -> disableWhileInCall(cl, version));
  }

  private static void disableWhileInCall(ClassLoader cl, LineVersion.Config version) {
    if (!inCall || !Main.options.disableIncomingCallInCall.enabled) return;
    Context app = resolveAppContext();
    if (app == null) {
      Knot.log("Knot: DisableIncomingCallInCallHook: skipped (app context unavailable)");
      return;
    }
    if (isSuppressed(app)) return;

    Object module = locateVoipSettingModule(app, cl, version);
    if (module == null) return;

    Boolean allowed = callBoolean(module, version.callIncoming.methodIsAllowVoiceCall);
    if (!Boolean.TRUE.equals(allowed)) {
      Knot.log("Knot: DisableIncomingCallInCallHook: skipped (allowVoiceCall=" + allowed + ")");
      return;
    }

    // Persist before the remote update so an unexpected process termination recovers on next
    // launch.
    setSuppressed(app, true);
    Boolean ok = callBoolean(module, version.callIncoming.methodSetAllowVoiceCall, false);
    if (!Boolean.TRUE.equals(ok)) {
      setSuppressed(app, false);
      Knot.log("Knot: DisableIncomingCallInCallHook: failed to disable incoming calls");
      return;
    }

    Knot.log("Knot: DisableIncomingCallInCallHook: disabled incoming calls");
    if (!inCall) {
      restoreIfSuppressedNow(app, cl, version);
    }
  }

  private static void onCallIdle(ClassLoader cl, LineVersion.Config version) {
    inCall = false;
    executor.execute(() -> restoreIfSuppressed(cl, version));
  }

  private static void restoreIfSuppressed(ClassLoader cl, LineVersion.Config version) {
    if (inCall) return;
    restoreIfSuppressedNow(resolveAppContext(), cl, version);
  }

  private static Context resolveAppContext() {
    Context app = Knot.currentApplication();
    return app != null ? app : SettingsStore.getContext();
  }

  private static void restoreIfSuppressedNow(
      Context app, ClassLoader cl, LineVersion.Config version) {
    if (inCall || app == null || !isSuppressed(app)) return;

    Object module = locateVoipSettingModule(app, cl, version);
    if (module == null) return;

    Boolean ok = callBoolean(module, version.callIncoming.methodSetAllowVoiceCall, true);
    if (Boolean.TRUE.equals(ok)) {
      setSuppressed(app, false);
      Knot.log("Knot: DisableIncomingCallInCallHook: restored incoming calls");
    } else {
      Knot.log("Knot: DisableIncomingCallInCallHook: failed to restore incoming calls");
    }
  }

  private static Object locateVoipSettingModule(
      Context app, ClassLoader cl, LineVersion.Config version) {
    try {
      LineVersion.Config.CallIncoming cfg = version.callIncoming;
      Class<?> iface = Reflect.findClass(cfg.voipSettingInterfaceClass, cl);
      Object key = Reflect.getStaticObjectField(iface, cfg.voipSettingKeyField);
      Class<?> locator = Reflect.findClass(version.services.locatorClass, cl);
      return Reflect.callStaticMethod(locator, version.services.methodLocate, app, key);
    } catch (Throwable t) {
      Knot.log("Knot: DisableIncomingCallInCallHook service lookup failed: " + t);
      return null;
    }
  }

  private static Boolean callBoolean(Object target, String method, Object... args) {
    try {
      Object result = Reflect.callMethod(target, method, args);
      return result instanceof Boolean ? (Boolean) result : null;
    } catch (Throwable t) {
      Knot.log("Knot: DisableIncomingCallInCallHook call failed (" + method + "): " + t);
      return null;
    }
  }

  private static boolean isSuppressed(Context app) {
    SharedPreferences prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    return prefs.getBoolean(KEY_SUPPRESSED, false);
  }

  private static void setSuppressed(Context app, boolean value) {
    app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(KEY_SUPPRESSED, value)
        .commit();
  }
}
