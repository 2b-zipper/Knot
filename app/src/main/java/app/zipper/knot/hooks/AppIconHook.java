package app.zipper.knot.hooks;

import android.content.ComponentName;
import android.content.Context;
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

  // LINE hides the icon shelf and its deep links behind boolean entitlement checks and rolls
  // the applied icon back when the server-side record disagrees; everything goes through
  // no-arg boolean/void methods on the facade implementation, so matching by shape keeps
  // working when R8 renames them per build
  private static void hookFacade(LineVersion.Config.AppIcon cfg, ClassLoader cl) throws Throwable {
    if (cfg.facadeImplClass.isEmpty()) return;
    Class<?> facade = Reflect.findClass(cfg.facadeImplClass, cl);
    int gated = 0;
    for (Method m : facade.getDeclaredMethods()) {
      if (m.getParameterCount() != 0) continue;
      if (m.getReturnType() == boolean.class) {
        Knot.module.hook(m).intercept(chain -> Boolean.TRUE);
        gated++;
      } else if (m.getReturnType() == void.class) {
        Knot.module.hook(m).intercept(chain -> null);
        gated++;
      }
    }
    Knot.log("Knot: AppIcon gated " + gated + " facade methods on " + cfg.facadeImplClass);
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
    String desired;
    if (Main.options.changeAppIcon.enabled) {
      desired = Main.options.appIconName.value;
      if (desired == null || desired.isEmpty()) return false;
      if (SettingsStore.getString(SNAPSHOT_KEY, "").isEmpty()) {
        String lineSide = currentIconName(context, cfg, cl);
        if (lineSide != null && !lineSide.equals(desired)) {
          SettingsStore.save(SNAPSHOT_KEY, lineSide);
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
      String current = currentIconName(context, cfg, cl);
      if (desired.equals(current)) return false;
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
      String current = currentIconName(context, cfg, cl);
      if (!desired.equals(current)) {
        Knot.log(
            "Knot: AppIcon: saved "
                + desired
                + " is pending; applied alias is "
                + (current == null ? "unknown" : current)
                + " (applies on LINE restart)");
      }
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon state read failed", t);
    }
  }

  // Returns the icon name whose launcher alias currently reads as enabled, mirroring how
  // LINE's own repository detects the applied icon; null when the state cannot be read
  private static String currentIconName(Context context, LineVersion.Config cfg, ClassLoader cl) {
    try {
      Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
      Object[] constants = enumClass.getEnumConstants();
      if (constants == null) return null;
      Field aliasField = enumClass.getDeclaredField(cfg.appIcon.fieldAliasName);
      Field iconField = enumClass.getDeclaredField(cfg.appIcon.fieldIconName);
      aliasField.setAccessible(true);
      iconField.setAccessible(true);
      PackageManager pm = context.getPackageManager();
      String pkg = context.getPackageName();
      for (Object entry : constants) {
        ComponentName cn = new ComponentName(pkg, pkg + "." + aliasField.get(entry));
        int state = pm.getComponentEnabledSetting(cn);
        if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
          return (String) iconField.get(entry);
        }
      }
      return null;
    } catch (Throwable t) {
      Knot.log("Knot: AppIcon state read failed", t);
      return null;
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
    String alias = (String) aliasField.get(icon);
    ComponentName cn = new ComponentName(pkg, pkg + "." + alias);
    try {
      return pm.getActivityInfo(cn, PackageManager.MATCH_DISABLED_COMPONENTS) != null;
    } catch (PackageManager.NameNotFoundException missing) {
      return false;
    }
  }

  // Switches the alias with the minimum change: enable the target and disable only the
  // currently enabled one. The fewer components flip, the less the system juggles tasks;
  // the exact one-enabled invariant LINE's repository maintains is restored naturally
  // over successive picks.
  static void applyIcon(Context context, LineVersion.Config cfg, ClassLoader cl, Object icon)
      throws Exception {
    Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
    Object[] constants = enumClass.getEnumConstants();
    if (constants == null) return;
    Field aliasField = enumClass.getDeclaredField(cfg.appIcon.fieldAliasName);
    aliasField.setAccessible(true);

    PackageManager pm = context.getPackageManager();
    String pkg = context.getPackageName();
    String targetAlias = (String) aliasField.get(icon);

    String currentAlias = null;
    for (Object entry : constants) {
      ComponentName cn = new ComponentName(pkg, pkg + "." + aliasField.get(entry));
      int state = pm.getComponentEnabledSetting(cn);
      if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
          || state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
        currentAlias = (String) aliasField.get(entry);
        break;
      }
    }
    pm.setComponentEnabledSetting(
        new ComponentName(pkg, pkg + "." + targetAlias),
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
        PackageManager.DONT_KILL_APP);
    if (currentAlias != null && !currentAlias.equals(targetAlias)) {
      pm.setComponentEnabledSetting(
          new ComponentName(pkg, pkg + "." + currentAlias),
          PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
          PackageManager.DONT_KILL_APP);
    }
    Knot.log(
        "Knot: AppIcon alias "
            + targetAlias
            + " enabled"
            + (currentAlias != null && !currentAlias.equals(targetAlias)
                ? ", " + currentAlias + " disabled"
                : ""));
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
    if (cfg == null || cfg.appIcon.iconEnumClass.isEmpty() || cfg.appIcon.fieldIconName.isEmpty()) {
      return names;
    }
    try {
      Class<?> enumClass = Reflect.findClass(cfg.appIcon.iconEnumClass, cl);
      Object[] constants = enumClass.getEnumConstants();
      if (constants == null) return names;
      Field iconField = enumClass.getDeclaredField(cfg.appIcon.fieldIconName);
      iconField.setAccessible(true);
      String pkg = ctx.getPackageName();
      for (Object entry : constants) {
        Object name = iconField.get(entry);
        if (!(name instanceof String)) continue;
        if (name.equals(DEFAULT_ICON)) continue;
        if (ctx.getResources().getIdentifier(LAUNCHER_PREFIX + name, "mipmap", pkg) == 0) {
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
