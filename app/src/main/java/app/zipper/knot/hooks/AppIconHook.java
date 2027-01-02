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

  // BASIC_DEFAULT's icon name; the launcher alias itself stays LINE's real launcher activity
  public static final String DEFAULT_ICON = "basic_default";
  private static final String LAUNCHER_PREFIX = "ic_launcher_";

  // The icon LINE had selected before Knot first overrode the aliases; restoring it on a
  // switch-off restart keeps LINE's startup reconciliation from re-applying its icon on a
  // live process, which tears the task down and looks like a force-stop
  private static final String SNAPSHOT_KEY = "app_icon_line_snapshot";

  private static volatile ClassLoader classLoader;

  @Override
  public void hook(KnotConfig options, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.appIcon.iconEnumClass.isEmpty()) return;

    classLoader = lpparam.classLoader;
    hookFacade(cfg.appIcon, lpparam.classLoader);

    // Read-only check dispatched off the main thread once startup settles: aliases are never
    // rewritten while LINE runs, because disabling the alias that fronts the launcher makes
    // the system drop its task right after launch, which looks like LINE being force-stopped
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

  // Switches launcher aliases, called immediately before the process dies (restart
  // flows), so the outgoing alias's task is about to be torn down anyway and no visible
  // window breaks. A no-op when the applied alias already matches: restarts fire on
  // every settings change and identical flips are pure PackageManager churn.
  // Self-contained on purpose: the restart right after flipping the switch on runs in a
  // session where hook() never fired (the switch was off when the process loaded), so
  // the mapping and class loader resolve here, not from hook state.
  // Switch on applies the Knot choice. Switch off restores the snapshot of LINE's own
  // selection (SNAPSHOT_KEY), so LINE's startup reconciliation finds the alias matching
  // its record; with neither, Knot never touched the aliases and leaves them alone.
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
      // One-shot: once restored, LINE owns the state again and a future switch-on
      // re-snapshots whatever LINE selected in the meantime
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
      // Only touch the aliases when something actually changed; restarts happen for
      // unrelated settings too and identical flips are pure PackageManager churn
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

  // Informational only: reports drift between the saved choice and the applied alias so
  // the log explains why the icon is not the saved one until the next restart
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

  // The alias must exist in the installed manifest (enabled or disabled); a name deleted
  // from the manifest would disable every launchable entry when applied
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

  // Lists every icon whose assets are still shipped, even ones LINE's UI hides for being
  // outside their event period; retired icons whose assets were stripped drop out here.
  // BASIC_DEFAULT always leads — its art is the application icon (mipmap/icon), not an
  // ic_launcher_* asset, so it is unconditionally included.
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

  // The picker thumbnail, handed over untouched: an AdaptiveIconDrawable masks itself
  // with the device's own launcher shape, so the cell must not clip it itself. The
  // platform rasterizes adaptive layers into a bitmap sized by the drawable's bounds,
  // and some of LINE's vectors declare a small intrinsic size (38dp where the canvas is
  // 108dp), so the cell draws FIT_XY to rasterize at the cell's resolution instead of
  // upscaling from that intrinsic size.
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
