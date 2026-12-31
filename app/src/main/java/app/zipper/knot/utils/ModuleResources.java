package app.zipper.knot.utils;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.os.Build;
import android.util.DisplayMetrics;
import app.zipper.knot.Knot;
import app.zipper.knot.R;
import app.zipper.knot.SettingsStore;
import io.github.libxposed.api.XposedInterface;
import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class ModuleResources {

  public static final String MODULE_PACKAGE = "app.zipper.knot";

  // A view tag as much as a label, so it is never translated
  public static final String BRAND_NAME = "Knot";

  public static final String LANGUAGE_KEY = "language";

  // Stored value meaning "follow the device language"
  public static final String LANGUAGE_SYSTEM = "";

  // Locales the module ships, in picker order; en is served by the default values folder
  public static final String[] SUPPORTED_LANGUAGES = {"en", "ja", "zh-Hant"};

  private static final Map<String, Resources> cachedByKey = new HashMap<>();

  private static volatile Context hostContext;
  private static volatile String language;
  private static volatile Resources cached;
  private static volatile String cachedKey;
  private static volatile boolean resolveFailureLogged;

  private ModuleResources() {}

  // Remembers a context to resolve the module APK with, before SettingsStore has one
  public static void attach(Context context) {
    if (context == null || hostContext != null) return;
    Context app = context.getApplicationContext();
    hostContext = app != null ? app : context;
    warmup();
  }

  public static String get(int resId) {
    Resources res = resources();
    if (res == null) return "";
    try {
      return res.getString(resId);
    } catch (Throwable t) {
      return "";
    }
  }

  public static String get(int resId, Object... formatArgs) {
    Resources res = resources();
    if (res == null) return "";
    try {
      return res.getString(resId, formatArgs);
    } catch (Throwable t) {
      return "";
    }
  }

  public static String getQuantity(int resId, int quantity, Object... formatArgs) {
    Resources res = resources();
    if (res == null) return "";
    try {
      return res.getQuantityString(resId, quantity, formatArgs);
    } catch (Throwable t) {
      return "";
    }
  }

  public static Drawable drawable(String name) {
    return drawable(baseContext(), name);
  }

  public static Drawable drawable(Context context, String name) {
    Context target = context != null ? context : baseContext();
    Resources res = resourcesFor(language(), target);
    if (res == null) return null;
    try {
      int id = res.getIdentifier(name, "drawable", MODULE_PACKAGE);
      if (id == 0) return null;
      Drawable drawable = res.getDrawable(id, null);
      return matchDensity(drawable, res, target != null ? target.getResources() : null);
    } catch (Throwable t) {
      return null;
    }
  }

  private static Drawable matchDensity(Drawable drawable, Resources srcRes, Resources dstRes) {
    if (drawable == null || srcRes == null || dstRes == null) return drawable;
    float srcDensity = srcRes.getDisplayMetrics().density;
    float dstDensity = dstRes.getDisplayMetrics().density;
    if (srcDensity <= 0f || dstDensity <= 0f || Math.abs(srcDensity - dstDensity) < 0.001f) {
      return drawable;
    }
    int srcW = drawable.getIntrinsicWidth();
    int srcH = drawable.getIntrinsicHeight();
    if (srcW <= 0 || srcH <= 0) return drawable;
    float scale = dstDensity / srcDensity;
    int dstW = Math.max(1, Math.round(srcW * scale));
    int dstH = Math.max(1, Math.round(srcH * scale));
    return new DrawableWrapper(drawable) {
      @Override
      public int getIntrinsicWidth() {
        return dstW;
      }

      @Override
      public int getIntrinsicHeight() {
        return dstH;
      }
    };
  }

  public static Bitmap bitmap(String name, int sizePx) {
    Drawable drawable = drawable(name);
    if (drawable == null || sizePx <= 0) return null;
    Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
    drawable.setBounds(0, 0, sizePx, sizePx);
    drawable.draw(new Canvas(bitmap));
    return bitmap;
  }

  public static int drawableId(String name) {
    Resources res = resources();
    if (res == null) return 0;
    try {
      return res.getIdentifier(name, "drawable", MODULE_PACKAGE);
    } catch (Throwable t) {
      return 0;
    }
  }

  public static String language() {
    String current = language;
    if (current != null) return current;
    synchronized (ModuleResources.class) {
      if (language == null) {
        String stored = null;
        try {
          stored = SettingsStore.getString(LANGUAGE_KEY, LANGUAGE_SYSTEM);
        } catch (Throwable ignored) {
        }
        language = stored != null ? stored : LANGUAGE_SYSTEM;
      }
      return language;
    }
  }

  public static boolean setLanguage(String tag) {
    String value = tag != null ? tag : LANGUAGE_SYSTEM;
    if (!SettingsStore.save(LANGUAGE_KEY, value)) return false;
    synchronized (ModuleResources.class) {
      language = value;
      cached = null;
      cachedKey = null;
    }
    return true;
  }

  public static void invalidate() {
    synchronized (ModuleResources.class) {
      language = null;
      cached = null;
      cachedKey = null;
    }
  }

  // Opens the module APK at startup before an in-place update can unlink its startup path
  private static void warmup() {
    resourcesFor(LANGUAGE_SYSTEM);
    Thread t =
        new Thread(
            () -> {
              for (String tag : SUPPORTED_LANGUAGES) resourcesFor(tag);
            },
            "Knot-ResWarmup");
    t.setDaemon(true);
    t.start();
  }

  // Each translation names itself; Locale.getDisplayName would render zh-Hant as "中文 (繁體)"
  public static String displayName(String tag) {
    try {
      Resources res = resourcesFor(tag);
      if (res != null) return res.getString(R.string.language_name);
    } catch (Throwable ignored) {
    }
    return tag;
  }

  // Accepts both BCP-47 (ja-JP) and the Java Locale form (ja_JP)
  private static Locale localeOf(String tag) {
    return Locale.forLanguageTag(tag.replace('_', '-'));
  }

  private static String keyOf(String lang, Context host) {
    String langKey = lang.isEmpty() ? "system:" + Locale.getDefault().toLanguageTag() : lang;
    if (host == null) return langKey;
    DisplayMetrics dm = host.getResources().getDisplayMetrics();
    return langKey + "@" + dm.densityDpi + "x" + Float.floatToRawIntBits(dm.density);
  }

  private static Resources resourcesFor(String tag) {
    return resourcesFor(tag, baseContext());
  }

  private static Resources resourcesFor(String tag, Context host) {
    String lang = tag != null ? tag : LANGUAGE_SYSTEM;
    Context target = host != null ? host : baseContext();
    String key = keyOf(lang, target);
    synchronized (ModuleResources.class) {
      Resources existing = cachedByKey.get(key);
      if (existing != null) return existing;
    }
    Resources built = build(lang, target);
    synchronized (ModuleResources.class) {
      Resources existing = cachedByKey.get(key);
      if (existing != null) return existing;
      if (built != null) {
        cachedByKey.put(key, built);
        return built;
      }
      if (cached != null) return cached;
      return cachedByKey.isEmpty() ? null : cachedByKey.values().iterator().next();
    }
  }

  private static Resources resources() {
    String lang = language();
    Context target = baseContext();
    String key = keyOf(lang, target);

    Resources current = cached;
    if (current != null && key.equals(cachedKey)) return current;

    synchronized (ModuleResources.class) {
      if (cached != null && key.equals(cachedKey)) return cached;
      Resources resolved = resourcesFor(lang, target);
      if (resolved == null) return cached;
      cached = resolved;
      cachedKey = key;
      return resolved;
    }
  }

  private static Resources build(String lang, Context host) {
    if (host == null) return null;

    Configuration config = new Configuration(host.getResources().getConfiguration());
    if (!lang.isEmpty()) {
      config.setLocale(localeOf(lang));
    }

    try {
      if (MODULE_PACKAGE.equals(host.getPackageName())) {
        return (lang.isEmpty() ? host : host.createConfigurationContext(config)).getResources();
      }

      PackageManager pm = host.getPackageManager();
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ApplicationInfo info = applicationInfo(host);
        if (info == null) return null;
        return pm.getResourcesForApplication(info, config);
      }

      // No Configuration overload below API 31, and building a Resources over the shared
      // AssetManager would reconfigure every Resources using it, not just this one.
      return host.createPackageContext(MODULE_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
          .createConfigurationContext(config)
          .getResources();
    } catch (Throwable t) {
      logResolveFailure(t);
      return lang.isEmpty() ? null : build("", host);
    }
  }

  // Issue #38: the host's PackageManager may not see the module, so ask the framework first.
  public static ApplicationInfo applicationInfo(Context host) {
    XposedInterface module = Knot.module;
    if (module != null) {
      try {
        ApplicationInfo info = withPublicSourceDir(module.getModuleApplicationInfo());
        if (hasSourceFile(info)) return info;
      } catch (Throwable ignored) {
      }
    }

    Context base = host != null ? host : baseContext();
    if (base == null) return null;
    try {
      ApplicationInfo info =
          withPublicSourceDir(base.getPackageManager().getApplicationInfo(MODULE_PACKAGE, 0));
      if (hasSourceFile(info)) return info;
    } catch (Throwable t) {
      logResolveFailure(t);
    }
    return null;
  }

  private static boolean hasSourceFile(ApplicationInfo info) {
    return info != null && info.publicSourceDir != null && new File(info.publicSourceDir).isFile();
  }

  // Another uid's resources are read from publicSourceDir, which the framework may leave unset.
  private static ApplicationInfo withPublicSourceDir(ApplicationInfo info) {
    if (info == null) return null;
    if (info.publicSourceDir != null && !info.publicSourceDir.isEmpty()) return info;
    if (info.sourceDir == null || info.sourceDir.isEmpty()) return info;
    ApplicationInfo copy = new ApplicationInfo(info);
    copy.publicSourceDir = info.sourceDir;
    return copy;
  }

  // Every string would come back empty, so make the cause findable without spamming the log
  private static void logResolveFailure(Throwable t) {
    if (resolveFailureLogged) return;
    resolveFailureLogged = true;
    Knot.log("Knot: module resources unavailable: " + t);
  }

  private static Context baseContext() {
    Context base = hostContext;
    if (base == null) base = SettingsStore.getContext();
    if (base == null) base = Knot.currentApplication();
    return base;
  }
}
