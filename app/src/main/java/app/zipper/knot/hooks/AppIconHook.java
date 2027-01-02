package app.zipper.knot.hooks;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public class AppIconHook implements BaseHook {

  public static final String DEFAULT_ICON = "basic_default";
  private static final String LAUNCHER_PREFIX = "ic_launcher_";

  // LINE's icon before Knot first switched aliases, restored when the feature is turned off.
  private static final String SNAPSHOT_KEY = "app_icon_line_snapshot";

  private static volatile ClassLoader classLoader;

  @Override
  public void hook(KnotConfig options, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.appIcon.iconEnumClass.isEmpty()) return;

    classLoader = lpparam.classLoader;
    hookFacade(cfg.appIcon, lpparam.classLoader);

    Looper.getMainLooper()
        .getQueue()
        .addIdleHandler(
            () -> {
              Thread check = new Thread(AppIconHook::logPendingIcon, "knot-app-icon-check");
              check.setDaemon(true);
              check.start();
              return false;
            });
  }

  // Suppresses LINE's startup rollback and GSS icon verification.
  private static void hookFacade(LineVersion.Config.AppIcon cfg, ClassLoader cl) throws Throwable {
    if (cfg.facadeImplClass.isEmpty()) return;
    Class<?> facade = Reflect.findClass(cfg.facadeImplClass, cl);
    int hooked = 0;
    for (String name : new String[] {cfg.methodRollbackToDefaultIcon, cfg.methodVerifyGssData}) {
      if (name == null || name.isEmpty()) continue;
      Method m = Reflect.findMethodExact(facade, name);
      Knot.module.hook(m).intercept(chain -> null);
      hooked++;
    }
    Knot.log("Knot: AppIcon hooked " + hooked + " facade methods on " + cfg.facadeImplClass);
  }

  // Called just before process exit; resolves its own context because hook() does not run while
  // disabled.
  public static boolean applySavedIcon(Context ctx) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.appIcon.iconEnumClass.isEmpty()
        || cfg.appIcon.fieldIconName.isEmpty()
        || cfg.appIcon.fieldAliasName.isEmpty()) {
      return false;
    }
    Context context;
    ClassLoader cl;
    try {
      context = resolveContext(ctx);
      if (context == null) return false;
      cl = context.getClassLoader();
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon apply failed", t);
      return false;
    }
    List<String> enabled = null;
    String desired;
    if (Main.options.changeAppIcon.enabled) {
      desired = Main.options.appIconName.value;
      if (desired == null || desired.isEmpty()) return false;
      if (SettingsStore.getString(SNAPSHOT_KEY, "").isEmpty()) {
        enabled = enabledIconNames(context, cfg, cl);
        if (!enabled.isEmpty() && !enabled.get(0).equals(desired)) {
          SettingsStore.save(SNAPSHOT_KEY, enabled.get(0));
        }
      }
    } else {
      desired = SettingsStore.getString(SNAPSHOT_KEY, "");
      if (desired.isEmpty()) return false;
      SettingsStore.save(SNAPSHOT_KEY, "");
    }
    try {
      Object icon = resolveIcon(cfg, desired, cl);
      if (icon == null) {
        Knot.log("Knot: AppIcon: " + desired + " not in this LINE version");
        return false;
      }
      if (!hasAliasAssets(context, cfg, cl, icon)) {
        Knot.log("Knot: AppIcon: alias assets for " + desired + " are gone; keeping current");
        return false;
      }
      if (enabled == null) enabled = enabledIconNames(context, cfg, cl);
      if (enabled.size() == 1 && desired.equals(enabled.get(0))) return false;
      applyIcon(context, cfg, cl, icon);
      Knot.log("Knot: AppIcon applied " + desired);
      return true;
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon apply failed", t);
      return false;
    }
  }

  private static Context resolveContext(Context ctx) {
    if (ctx != null) {
      Context app = ctx.getApplicationContext();
      return app != null ? app : ctx;
    }
    return Knot.currentApplication();
  }

  private static void logPendingIcon() {
    try {
      if (!Main.options.changeAppIcon.enabled) return;
      String desired = Main.options.appIconName.value;
      if (desired == null || desired.isEmpty()) return;
      LineVersion.Config cfg = LineVersion.get();
      ClassLoader cl = classLoader;
      Context context = Knot.currentApplication();
      if (cfg == null || cl == null || context == null) return;
      List<String> enabled = enabledIconNames(context, cfg, cl);
      if (enabled.size() != 1 || !desired.equals(enabled.get(0))) {
        Knot.log(
            "Knot: AppIcon: saved "
                + desired
                + " is pending; applied aliases: "
                + (enabled.isEmpty() ? "none" : enabled)
                + " (applies on LINE restart)");
      }
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon state read failed", t);
    }
  }

  private static List<String> enabledIconNames(
      Context context, LineVersion.Config cfg, ClassLoader cl) {
    List<String> names = new ArrayList<>();
    try {
      Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
      Object[] constants = enumClass.getEnumConstants();
      if (constants == null) return names;
      Field aliasField = enumClass.getDeclaredField(cfg.appIcon.fieldAliasName);
      Field iconField = enumClass.getDeclaredField(cfg.appIcon.fieldIconName);
      aliasField.setAccessible(true);
      iconField.setAccessible(true);
      PackageManager pm = context.getPackageManager();
      String pkg = context.getPackageName();
      for (Object entry : constants) {
        Object alias = aliasField.get(entry);
        Object iconName = iconField.get(entry);
        if (!(alias instanceof String) || !(iconName instanceof String)) continue;
        if (isComponentEnabled(pm, new ComponentName(pkg, pkg + "." + alias))) {
          names.add((String) iconName);
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon state read failed", t);
    }
    return names;
  }

  // Untouched aliases report DEFAULT even when android:enabled="false" in the manifest.
  private static boolean isComponentEnabled(PackageManager pm, ComponentName cn) {
    int state = pm.getComponentEnabledSetting(cn);
    if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
      return componentExists(pm, cn);
    }
    if (state != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) return false;
    try {
      ActivityInfo info = pm.getActivityInfo(cn, PackageManager.MATCH_DISABLED_COMPONENTS);
      return info != null && info.enabled;
    } catch (PackageManager.NameNotFoundException missing) {
      return false;
    }
  }

  private static boolean componentExists(PackageManager pm, ComponentName cn) {
    try {
      return pm.getActivityInfo(cn, PackageManager.MATCH_DISABLED_COMPONENTS) != null;
    } catch (PackageManager.NameNotFoundException missing) {
      return false;
    }
  }

  private static boolean hasAliasAssets(
      Context context, LineVersion.Config cfg, ClassLoader cl, Object icon) throws Exception {
    PackageManager pm = context.getPackageManager();
    String pkg = context.getPackageName();
    Field aliasField =
        Reflect.findClass(cfg.appIcon.iconEnumClass, cl)
            .getDeclaredField(cfg.appIcon.fieldAliasName);
    aliasField.setAccessible(true);
    Object alias = aliasField.get(icon);
    if (!(alias instanceof String)) return false;
    return componentExists(pm, new ComponentName(pkg, pkg + "." + alias));
  }

  static void applyIcon(Context context, LineVersion.Config cfg, ClassLoader cl, Object icon)
      throws Exception {
    Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
    Object[] constants = enumClass.getEnumConstants();
    if (constants == null) return;
    Field aliasField = enumClass.getDeclaredField(cfg.appIcon.fieldAliasName);
    aliasField.setAccessible(true);

    PackageManager pm = context.getPackageManager();
    String pkg = context.getPackageName();
    Object targetObj = aliasField.get(icon);
    if (!(targetObj instanceof String)) return;
    String targetAlias = (String) targetObj;

    // Enable the target first so the app always keeps a launchable entry.
    pm.setComponentEnabledSetting(
        new ComponentName(pkg, pkg + "." + targetAlias),
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP);

    List<String> disabled = new ArrayList<>();
    for (Object entry : constants) {
      Object aliasObj = aliasField.get(entry);
      if (!(aliasObj instanceof String)) continue;
      String alias = (String) aliasObj;
      if (alias.equals(targetAlias)) continue;
      ComponentName cn = new ComponentName(pkg, pkg + "." + alias);
      if (isComponentEnabled(pm, cn)) {
        pm.setComponentEnabledSetting(
            cn, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        disabled.add(alias);
      }
    }
    Knot.log(
        "Knot: AppIcon alias "
            + targetAlias
            + " enabled"
            + (disabled.isEmpty() ? "" : ", disabled " + disabled));
  }

  static Object resolveIcon(LineVersion.Config cfg, String iconName, ClassLoader cl)
      throws Exception {
    if (cfg == null) return null;
    Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
    Object[] constants = enumClass.getEnumConstants();
    if (constants == null) return null;
    Field iconField = enumClass.getDeclaredField(cfg.appIcon.fieldIconName);
    iconField.setAccessible(true);
    for (Object entry : constants) {
      if (iconName.equals(iconField.get(entry))) return entry;
    }
    return null;
  }

  // Default icon uses mipmap/icon rather than ic_launcher_*, so include it unconditionally.
  public static List<String> availableIcons(Context ctx, ClassLoader cl) {
    List<String> names = new ArrayList<>();
    names.add(DEFAULT_ICON);
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.appIcon.iconEnumClass.isEmpty()
        || cfg.appIcon.fieldIconName.isEmpty()
        || cfg.appIcon.fieldAliasName.isEmpty()) {
      return names;
    }
    try {
      Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
      Object[] constants = enumClass.getEnumConstants();
      if (constants == null) return names;
      Field iconField = enumClass.getDeclaredField(cfg.appIcon.fieldIconName);
      Field aliasField = enumClass.getDeclaredField(cfg.appIcon.fieldAliasName);
      iconField.setAccessible(true);
      aliasField.setAccessible(true);
      PackageManager pm = ctx.getPackageManager();
      String pkg = ctx.getPackageName();
      for (Object entry : constants) {
        Object name = iconField.get(entry);
        Object alias = aliasField.get(entry);
        if (!(name instanceof String) || !(alias instanceof String)) continue;
        if (name.equals(DEFAULT_ICON)) continue;
        if (ctx.getResources().getIdentifier(LAUNCHER_PREFIX + name, "mipmap", pkg) == 0) {
          continue;
        }
        if (!componentExists(pm, new ComponentName(pkg, pkg + "." + alias))) {
          continue;
        }
        names.add((String) name);
      }
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon listing failed", t);
    }
    return names;
  }

  public static Drawable iconDrawable(Context ctx, String iconName) {
    try {
      String resName = LAUNCHER_PREFIX + iconName;
      if (iconName.equals(DEFAULT_ICON)) resName = "icon";
      int id = ctx.getResources().getIdentifier(resName, "mipmap", ctx.getPackageName());
      return id == 0 ? null : ctx.getDrawable(id);
    } catch (Throwable t) {
      return null;
    }
  }
}
