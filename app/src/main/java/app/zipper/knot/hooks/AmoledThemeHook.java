package app.zipper.knot.hooks;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.BitmapFactory;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.Reflect;
import io.github.libxposed.api.XposedInterface.Hooker;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipFile;

public class AmoledThemeHook implements BaseHook {

  private static final int BLACK = 0xFF000000;

  private static final String[] THEME_PATH_HINTS = {
    "jp.naver.line.android", "/Themes/", "/themes/", "/.theme", "/theme/"
  };

  private static final String PRIMARY_BACKGROUND = "primaryBackground";
  // AssetManager dereferences dark-mode canvas color aliases to linegray900 before Java sees them.
  private static final String NIGHT_CANVAS_COLOR = "linegray900";
  private static final String[] PASSCODE_BACKGROUND_VIEWS = {
    "passcode_bg", "passcode_top", "passcode_fake_status_bar"
  };
  private static final String NAVIGATION_BAR_BACKGROUND = "main_navigation_bar_background";

  private static final Set<String> SCHEDULED_MESSAGE_BLACK_COLORS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "chat_ui_scheduled_message_activity_card_view_background",
                  "chat_ui_scheduled_message_activity_navigation_background")));
  private static final String SCHEDULED_MESSAGE_INPUT_VIEW = "message_input_view";
  private static final String SCHEDULED_MESSAGE_BOTTOM_CONTAINER =
      "bottom_control_container_layout";
  private static final String SCHEDULED_MESSAGE_EDIT_BAR =
      "chat_ui_edit_mode_bottom_button_container";

  private static final Set<String> VALIDATION_METHODS =
      Collections.unmodifiableSet(
          new HashSet<>(
              Arrays.asList(
                  "getProductValidationScheme",
                  "getProductValidationScheme_args",
                  "getProductValidationScheme_result",
                  "getProductLatestVersionForUser",
                  "getProductLatestVersionForUser_args",
                  "getProductLatestVersionForUser_result")));

  private static final int[] NO_COLOR = new int[0];

  private static final Map<Integer, int[]> resIdCache = new ConcurrentHashMap<>();
  private static final Map<Integer, Boolean> blackDrawableCache = new ConcurrentHashMap<>();
  private static volatile int navigationBarBackgroundId = -1;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    AmoledThemeBundle.load();

    installFileRedirects();
    installThemeImageFileBridge();
    installThemeSemanticColors();
    installWindowBlackening();
    installNavigationBarBackgroundGuard();
    installPasscodeBackgroundOverride(lpparam);
    installNightModePin(lpparam);
    installDefaultThemeOverride(lpparam);
    installScheduledMessageThemeOverride(lpparam);
    installThriftValidationHijack(lpparam);
  }

  private static boolean enabled() {
    return Main.options.useAmoledTheme.enabled;
  }

  private void installFileRedirects() {
    Hooker openHook =
        chain -> {
          if (!enabled()) return chain.proceed();
          Object first = chain.getArg(0);
          File mapped = mapToBundle(first);
          if (mapped != null) {
            Object[] args = chain.getArgs().toArray();
            args[0] = (first instanceof File) ? mapped : mapped.getAbsolutePath();
            return chain.proceed(args);
          }
          return chain.proceed();
        };

    for (Constructor<?> c : openableConstructors()) {
      Knot.module.hook(c).intercept(openHook);
    }
    for (Executable m : decodeFileMethods()) {
      Knot.module.hook(m).intercept(openHook);
    }
  }

  // LINE checks File.exists() before opening a theme image, so the redirect above never gets a
  // chance while the selected theme has no extracted images of its own.
  private void installThemeImageFileBridge() {
    try {
      Knot.module
          .hook(Reflect.findMethodExact(File.class, "exists"))
          .intercept(
              chain -> {
                Object original = chain.proceed();
                if (Boolean.TRUE.equals(original) || !enabled()) return original;

                File requested = (File) chain.getThisObject();
                String name = requested.getName();
                if (name == null || !AmoledThemeBundle.hasImage(name)) return original;

                String path = requested.getAbsolutePath();
                if (path == null || !looksLikeThemePath(path)) return original;

                File cached = AmoledThemeBundle.alreadyExtractedImage(name);
                if (cached == null || cached.length() <= 0L) return original;

                return Boolean.TRUE;
              });
      log("theme image File.exists bridge installed");
    } catch (Throwable t) {
      log("theme image File.exists bridge unavailable: " + t);
    }
  }

  private static List<Constructor<?>> openableConstructors() {
    return Arrays.asList(
        Reflect.findConstructorExact(FileInputStream.class, File.class),
        Reflect.findConstructorExact(FileInputStream.class, String.class),
        Reflect.findConstructorExact(ZipFile.class, File.class),
        Reflect.findConstructorExact(ZipFile.class, String.class),
        Reflect.findConstructorExact(ZipFile.class, File.class, int.class));
  }

  private static List<Executable> decodeFileMethods() {
    return Arrays.asList(
        Reflect.findMethodExact(BitmapFactory.class, "decodeFile", String.class),
        Reflect.findMethodExact(
            BitmapFactory.class, "decodeFile", String.class, BitmapFactory.Options.class));
  }

  private static File mapToBundle(Object target) {
    String name;
    if (target instanceof File) {
      name = ((File) target).getName();
    } else if (target instanceof String) {
      String raw = (String) target;
      int slash = raw.lastIndexOf('/');
      name = slash >= 0 ? raw.substring(slash + 1) : raw;
    } else {
      return null;
    }
    if (name == null || name.isEmpty()) return null;

    boolean isThemeJson = AmoledThemeBundle.THEME_JSON.equals(name);
    boolean isThemeFile =
        name.startsWith(AmoledThemeBundle.THEME_FILE_PREFIX) && parseRevision(name) >= 0;
    boolean isImage = AmoledThemeBundle.hasImage(name);
    if (!isThemeJson && !isThemeFile && !isImage) return null;

    String path = (target instanceof File) ? ((File) target).getAbsolutePath() : (String) target;
    if (path == null || !looksLikeThemePath(path)) return null;

    if (isThemeJson) return AmoledThemeBundle.themeJson();
    if (isThemeFile) return AmoledThemeBundle.themeFile();
    return AmoledThemeBundle.image(name);
  }

  private static boolean looksLikeThemePath(String path) {
    for (String hint : THEME_PATH_HINTS) {
      if (path.contains(hint)) return true;
    }
    return false;
  }

  private static int parseRevision(String name) {
    int dot = name.lastIndexOf('.');
    if (dot < 0 || dot == name.length() - 1) return -1;
    try {
      return Integer.parseInt(name.substring(dot + 1));
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  private void installThemeSemanticColors() {
    Map<String, Integer> colors = AmoledThemeBundle.semanticColors();
    if (colors == null || colors.isEmpty()) return;

    Hooker colorHook =
        chain -> {
          if (enabled()) {
            Integer c = resolve((Resources) chain.getThisObject(), (Integer) chain.getArg(0));
            if (c != null) return c;
          }
          return chain.proceed();
        };
    Hooker colorStateListHook =
        chain -> {
          if (enabled()) {
            Integer c = resolve((Resources) chain.getThisObject(), (Integer) chain.getArg(0));
            if (c != null) return ColorStateList.valueOf(c);
          }
          return chain.proceed();
        };

    Hooker colorDrawableHook =
        chain -> {
          if (enabled()
              && isBlackColorDrawable(
                  (Resources) chain.getThisObject(), (Integer) chain.getArg(0))) {
            return new ColorDrawable(BLACK);
          }
          return chain.proceed();
        };

    Knot.module
        .hook(Reflect.findMethodExact(Resources.class, "getColor", int.class))
        .intercept(colorHook);
    Knot.module
        .hook(
            Reflect.findMethodExact(Resources.class, "getColor", int.class, Resources.Theme.class))
        .intercept(colorHook);
    Knot.module
        .hook(Reflect.findMethodExact(Resources.class, "getColorStateList", int.class))
        .intercept(colorStateListHook);
    Knot.module
        .hook(
            Reflect.findMethodExact(
                Resources.class, "getColorStateList", int.class, Resources.Theme.class))
        .intercept(colorStateListHook);
    // XML @color drawables bypass Resources.getColor; restrict replacement to BLACK tokens so
    // pills, dividers, and pressed states stay intact.
    Knot.module
        .hook(Reflect.findMethodExact(Resources.class, "getDrawable", int.class))
        .intercept(colorDrawableHook);
    Knot.module
        .hook(
            Reflect.findMethodExact(
                Resources.class, "getDrawable", int.class, Resources.Theme.class))
        .intercept(colorDrawableHook);
    Knot.module
        .hook(
            Reflect.findMethodExact(Resources.class, "getDrawableForDensity", int.class, int.class))
        .intercept(colorDrawableHook);
    Knot.module
        .hook(
            Reflect.findMethodExact(
                Resources.class,
                "getDrawableForDensity",
                int.class,
                int.class,
                Resources.Theme.class))
        .intercept(colorDrawableHook);
    Knot.module
        .hook(Reflect.findMethodExact(TypedArray.class, "getDrawable", int.class))
        .intercept(
            chain -> {
              if (enabled()) {
                try {
                  TypedArray a = (TypedArray) chain.getThisObject();
                  int index = (Integer) chain.getArg(0);
                  int type = a.getType(index);
                  if (type >= TypedValue.TYPE_FIRST_COLOR_INT
                      && type <= TypedValue.TYPE_LAST_COLOR_INT
                      && isBlackColorDrawable(a.getResources(), a.getResourceId(index, 0))) {
                    return new ColorDrawable(BLACK);
                  }
                } catch (Throwable ignored) {
                }
              }
              return chain.proceed();
            });

    log("routing " + colors.size() + " color tokens through theme");
  }

  private static Integer resolve(Resources res, int id) {
    if ((id >>> 24) != 0x7f) return null;
    int[] cached = resIdCache.get(id);
    if (cached != null) return cached.length == 0 ? null : cached[0];

    Integer color = null;
    try {
      if ("color".equals(res.getResourceTypeName(id))) {
        color = resolveColorToken(res.getResourceEntryName(id));
      }
    } catch (Throwable ignored) {
    }
    resIdCache.put(id, color == null ? NO_COLOR : new int[] {color});
    return color;
  }

  // Only used for ColorDrawable replacements so text/icon lookups are unaffected.
  private static boolean isBlackColorDrawable(Resources res, int id) {
    if ((id >>> 24) != 0x7f) return false;
    Boolean cached = blackDrawableCache.get(id);
    if (cached != null) return cached;

    boolean black = false;
    try {
      if ("color".equals(res.getResourceTypeName(id))) {
        String entryName = res.getResourceEntryName(id);
        black =
            NIGHT_CANVAS_COLOR.equals(entryName)
                || Integer.valueOf(BLACK).equals(resolveColorToken(entryName));
      }
    } catch (Throwable ignored) {
    }
    blackDrawableCache.put(id, black);
    return black;
  }

  private static Integer resolveColorToken(String entryName) {
    if (SCHEDULED_MESSAGE_BLACK_COLORS.contains(entryName)) return BLACK;
    Map<String, Integer> colors = AmoledThemeBundle.semanticColors();
    return colors != null ? colors.get(entryName) : null;
  }

  private void installWindowBlackening() {
    try {
      Knot.module
          .hook(Reflect.findMethodExact(Activity.class, "onResume"))
          .intercept(
              chain -> {
                Object result = chain.proceed();
                if (!enabled()) return result;
                try {
                  Activity activity = (Activity) chain.getThisObject();
                  Window window = activity.getWindow();
                  if (isScheduledMessageActivity(activity)) {
                    applyScheduledMessageBackground(activity, window);
                  } else if (window != null && !window.isFloating() && !isTranslucent(activity)) {
                    window.getDecorView().setBackgroundColor(BLACK);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                      window.setNavigationBarContrastEnforced(false);
                    }
                  }
                } catch (Throwable ignored) {
                }
                return result;
              });
    } catch (Throwable t) {
      log("window blackening failed: " + t);
    }
  }

  private static boolean isScheduledMessageActivity(Activity activity) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.nightMode.scheduledMessageActivityClass.isEmpty()) return false;
    return cfg.nightMode.scheduledMessageActivityClass.equals(activity.getClass().getName());
  }

  @SuppressWarnings("deprecation")
  private static void applyScheduledMessageBackground(Activity activity, Window window) {
    if (window != null) {
      window.setNavigationBarColor(BLACK);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        window.setNavigationBarContrastEnforced(false);
      }
    }
    applyScheduledMessageCardBackground(activity);
    applyScheduledMessageBars(activity);
  }

  private static void applyScheduledMessageCardBackground(Activity activity) {
    try {
      ViewGroup content = activity.findViewById(android.R.id.content);
      if (content != null && content.getChildCount() > 0) {
        Reflect.callMethod(content.getChildAt(0), "setCardBackgroundColor", BLACK);
      }
    } catch (Throwable t) {
      log("scheduled message card background failed: " + t);
    }
  }

  private static void applyScheduledMessageBars(Activity activity) {
    try {
      Resources res = activity.getResources();
      String pkg = activity.getPackageName();
      int inputId = res.getIdentifier(SCHEDULED_MESSAGE_INPUT_VIEW, "id", pkg);
      if (inputId != 0) {
        View inputView = activity.findViewById(inputId);
        if (inputView != null) inputView.setBackgroundColor(BLACK);
      }
      int editBarId = res.getIdentifier(SCHEDULED_MESSAGE_EDIT_BAR, "id", pkg);
      if (editBarId == 0) return;
      View editBar = activity.findViewById(editBarId);
      if (editBar != null) {
        editBar.setBackgroundColor(BLACK);
      } else {
        watchEditBarInflation(activity, res, pkg, editBarId);
      }
    } catch (Throwable t) {
      log("scheduled message bar background failed: " + t);
    }
  }

  private static void watchEditBarInflation(
      Activity activity, Resources res, String pkg, int editBarId) {
    int bottomId = res.getIdentifier(SCHEDULED_MESSAGE_BOTTOM_CONTAINER, "id", pkg);
    View bottom = bottomId != 0 ? activity.findViewById(bottomId) : null;
    if (!(bottom instanceof ViewGroup) || bottom.getTag(editBarId) != null) return;
    bottom.setTag(editBarId, Boolean.TRUE);
    ((ViewGroup) bottom)
        .setOnHierarchyChangeListener(
            new ViewGroup.OnHierarchyChangeListener() {
              @Override
              public void onChildViewAdded(View parent, View child) {
                if (enabled() && child.getId() == editBarId) {
                  child.setBackgroundColor(BLACK);
                }
              }

              @Override
              public void onChildViewRemoved(View parent, View child) {}
            });
  }

  private static boolean isTranslucent(Activity activity) {
    try {
      String name = activity.getClass().getName();
      if (name.contains("Preview") || name.contains("BottomSheet") || name.contains("Popup")) {
        return true;
      }
      TypedValue tv = new TypedValue();
      if (activity.getTheme().resolveAttribute(android.R.attr.windowIsTranslucent, tv, true)
          && tv.type == TypedValue.TYPE_INT_BOOLEAN
          && tv.data != 0) {
        return true;
      }
    } catch (Throwable ignored) {
    }
    return false;
  }

  // LINE draws the area behind the gesture/button bar with its own view: the window is edge-to-edge
  // and targetSdk 36 makes setNavigationBarColor a no-op, so only this view controls that strip.
  // With the built-in theme active LINE repaints it with a hardcoded grey on every tab switch.
  private void installNavigationBarBackgroundGuard() {
    try {
      Knot.module
          .hook(Reflect.findMethodExact(View.class, "setBackgroundColor", int.class))
          .intercept(
              chain -> {
                if (!enabled()) return chain.proceed();
                View view = (View) chain.getThisObject();
                int id = navigationBarBackgroundId;
                if (id == -1) id = navigationBarBackgroundId(view.getContext());
                if (id == 0 || view.getId() != id) return chain.proceed();
                return chain.proceed(new Object[] {BLACK});
              });
      log("navigation bar background guard installed");
    } catch (Throwable t) {
      log("navigation bar background guard unavailable: " + t);
    }
  }

  private static int navigationBarBackgroundId(Context context) {
    int id = navigationBarBackgroundId;
    if (id != -1) return id;
    try {
      id =
          context
              .getResources()
              .getIdentifier(NAVIGATION_BAR_BACKGROUND, "id", context.getPackageName());
    } catch (Throwable t) {
      id = 0;
    }
    navigationBarBackgroundId = id;
    return id;
  }

  private void installPasscodeBackgroundOverride(LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.nightMode.inputPassActivityClass.isEmpty()) return;

    try {
      Class<?> inputPassActivity =
          Reflect.findClass(cfg.nightMode.inputPassActivityClass, lpparam.classLoader);
      Knot.module
          .hook(Reflect.findMethodExact(inputPassActivity, "onStart"))
          .intercept(
              chain -> {
                Object result = chain.proceed();
                if (enabled()) applyPasscodeBackground((Activity) chain.getThisObject());
                return result;
              });
    } catch (Throwable t) {
      log("passcode background unavailable: " + t);
    }
  }

  private static void applyPasscodeBackground(Activity activity) {
    try {
      Resources res = activity.getResources();
      String pkg = activity.getPackageName();
      int primaryBackgroundId = res.getIdentifier(PRIMARY_BACKGROUND, "color", pkg);
      if (primaryBackgroundId == 0) return;

      Integer color = resolve(res, primaryBackgroundId);
      if (color == null) return;

      for (String name : PASSCODE_BACKGROUND_VIEWS) {
        int id = res.getIdentifier(name, "id", pkg);
        if (id == 0) continue;
        View view = activity.findViewById(id);
        if (view != null) view.setBackgroundColor(color);
      }
    } catch (Throwable t) {
      log("passcode background failed: " + t);
    }
  }

  private void installNightModePin(LoadParam lpparam) {
    try {
      NightModePin.install(lpparam, AmoledThemeHook::enabled, "Knot: AmoledTheme");
    } catch (Throwable t) {
      log("night mode pin failed: " + t);
    }
  }

  // LINE skips theme file loading entirely while the built-in light theme is selected, leaving the
  // AMOLED bundle unused. Reporting a non-default theme routes it through the file redirects.
  private void installDefaultThemeOverride(LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.nightMode.darkThemeManagerClass.isEmpty()
        || cfg.nightMode.methodIsDefaultTheme.isEmpty()) {
      log("default theme predicate not mapped for current LINE version");
      return;
    }

    try {
      Method predicate =
          Reflect.findMethodExact(
              cfg.nightMode.darkThemeManagerClass,
              lpparam.classLoader,
              cfg.nightMode.methodIsDefaultTheme);
      if (predicate.getReturnType() != boolean.class) {
        log("default theme predicate is not boolean");
        return;
      }

      Knot.module.hook(predicate).intercept(chain -> enabled() ? Boolean.FALSE : chain.proceed());
      log("default theme predicate overridden on " + cfg.nightMode.darkThemeManagerClass);
    } catch (Throwable t) {
      log("default theme predicate unavailable: " + t);
    }
  }

  // ScheduledMessageActivity wraps ThemeManager to suppress custom themes; forward calls to its
  // delegate so the input bar and rows follow the AMOLED theme.
  private void installScheduledMessageThemeOverride(LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.nightMode.scheduledMessageThemeManagerClass.isEmpty()
        || cfg.nightMode.scheduledMessageThemeDelegateField.isEmpty()) {
      log("scheduled message theme wrapper not mapped for current LINE version");
      return;
    }

    try {
      Class<?> wrapperClass =
          Reflect.findClass(cfg.nightMode.scheduledMessageThemeManagerClass, lpparam.classLoader);
      Field delegateField =
          wrapperClass.getDeclaredField(cfg.nightMode.scheduledMessageThemeDelegateField);
      delegateField.setAccessible(true);
      Class<?> themeInterface = delegateField.getType();

      int hooked = 0;
      for (Method ifaceMethod : themeInterface.getDeclaredMethods()) {
        if (!Modifier.isAbstract(ifaceMethod.getModifiers())) continue;
        Method impl;
        try {
          impl =
              wrapperClass.getDeclaredMethod(
                  ifaceMethod.getName(), ifaceMethod.getParameterTypes());
        } catch (NoSuchMethodException ignored) {
          continue;
        }
        ifaceMethod.setAccessible(true);
        Knot.module.hook(impl).intercept(forwardToDelegate(delegateField, ifaceMethod));
        hooked++;
      }
      log(
          "scheduled message theme wrapper delegated ("
              + hooked
              + " methods) on "
              + cfg.nightMode.scheduledMessageThemeManagerClass);
    } catch (Throwable t) {
      log("scheduled message theme wrapper unavailable: " + t);
    }
  }

  private static Hooker forwardToDelegate(Field delegateField, Method target) {
    return chain -> {
      if (!enabled()) return chain.proceed();
      Object self = chain.getThisObject();
      Object delegate = delegateField.get(self);
      if (delegate == null || delegate == self) return chain.proceed();
      try {
        return target.invoke(delegate, chain.getArgs().toArray());
      } catch (InvocationTargetException e) {
        Throwable cause = e.getCause();
        throw cause != null ? cause : e;
      }
    };
  }

  private void installThriftValidationHijack(LoadParam lpparam) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.thrift.protocolClass.isEmpty()
        || cfg.thrift.methodWriteMessageBegin.isEmpty()
        || cfg.thrift.methodReadMessageBegin.isEmpty()
        || cfg.thrift.messageClass.isEmpty()) {
      log("thrift config incomplete for current LINE version");
      return;
    }

    Hooker swap =
        chain -> {
          if (!enabled()) return chain.proceed();
          Object arg0 = chain.getArg(0);
          if (arg0 instanceof String && isValidationMethod((String) arg0)) {
            Object[] args = chain.getArgs().toArray();
            args[0] = "noop";
            return chain.proceed(args);
          }
          return chain.proceed();
        };

    for (String method :
        new String[] {cfg.thrift.methodWriteMessageBegin, cfg.thrift.methodReadMessageBegin}) {
      Knot.module
          .hook(
              Reflect.findMethodExact(
                  cfg.thrift.protocolClass,
                  lpparam.classLoader,
                  method,
                  String.class,
                  cfg.thrift.messageClass))
          .intercept(swap);
    }
    log(
        "Thrift hijack on "
            + cfg.thrift.protocolClass
            + "."
            + cfg.thrift.methodWriteMessageBegin
            + "/"
            + cfg.thrift.methodReadMessageBegin);
  }

  private static boolean isValidationMethod(String name) {
    return VALIDATION_METHODS.contains(name) || name.contains("validateProduct");
  }

  private static void log(String message) {
    Knot.log("Knot: AmoledTheme: " + message);
  }
}
