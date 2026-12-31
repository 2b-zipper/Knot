package app.zipper.knot.hooks;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Looper;
import android.widget.ImageView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.ui.EditHistoryViewer;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.ModuleResources;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Proxy;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

public class EditHistoryHook implements BaseHook {

  private static final String PLACEHOLDER_ITEM = "INVALID";
  private static final String ICON_DRAWABLE = "clock_edit";
  private static final int ICON_ID = 0x64000010;
  private static final String APPCOMPAT_IMAGE_VIEW = "androidx.appcompat.widget.AppCompatImageView";
  private static final String TIME_FMT = "yyyy/MM/dd HH:mm:ss";

  private static final long SAVE_RETRY_DELAY_MS = 5000L;
  private static final int SAVE_MAX_RETRIES = 3;
  private static final Map<String, JSONArray> cache = new ConcurrentHashMap<>();
  private static final Set<String> deletedIds = new HashSet<>();
  private static final Object persistLock = new Object();
  private static final AtomicBoolean savePending = new AtomicBoolean(false);
  private static final ScheduledExecutorService historyExecutor =
      Executors.newSingleThreadScheduledExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-EditHistory");
            t.setDaemon(true);
            return t;
          });
  private static volatile boolean loaded = false;
  private static volatile Uri loadedTreeUri = null;
  private static Uri activeTreeUri = null;
  private static boolean dirty = false;
  private static int retryCount = 0;
  private static ScheduledFuture<?> pendingRetry = null;
  private static LineVersion.Config.MessageEditHistory cfg;
  private static volatile Object menuItem;
  private static volatile Object menuAction;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.showEditHistory.enabled) return;
    LineVersion.Config version = LineVersion.get();
    if (version == null || version.messageEditHistory.editRequestClass.isEmpty()) return;
    cfg = version.messageEditHistory;

    SettingsStore.registerFlushHook(EditHistoryHook::flushAsync);
    SettingsStore.registerDirChangeListener(EditHistoryHook::onDirChanged);
    historyExecutor.execute(EditHistoryHook::loadCache);
    hookCapture(lpparam.classLoader);
    hookMenu(lpparam.classLoader);
    hookIcon(lpparam.classLoader);
  }

  // LINE builds this request just before overwriting the row, so the DB still holds the old text.
  private static void hookCapture(ClassLoader cl) {
    try {
      Knot.hookAllCtors(
          Reflect.findClass(cfg.editRequestClass, cl),
          chain -> {
            Object result = chain.proceed();
            if (Main.options.showEditHistory.enabled) {
              try {
                Object request = chain.getThisObject();
                Object id = Reflect.getObjectField(request, cfg.editRequestIdField);
                Object text = Reflect.getObjectField(request, cfg.editRequestTextField);
                if (id != null && text != null) record(String.valueOf(id), text.toString());
              } catch (Throwable ignored) {
              }
            }
            return result;
          });
    } catch (Throwable t) {
      Knot.log("Knot: edit history capture hook failed: " + t);
    }
  }

  private static void record(String msgId, String newText) {
    if (msgId.isEmpty() || "null".equals(msgId)) return;
    if (Looper.myLooper() != Looper.getMainLooper()) loadCache();
    synchronized (persistLock) {
      syncActiveTreeLocked(SettingsStore.currentTreeUri());
      JSONArray versions = cache.get(msgId);
      try {
        if (versions == null) {
          versions = new JSONArray();
          String oldText = LineDBUtils.resolveMessageContent(msgId);
          if (oldText != null && !oldText.isEmpty() && !oldText.equals(newText)) {
            long createdTime = LineDBUtils.resolveMessageCreatedTime(msgId);
            versions.put(version(oldText, createdTime > 0 ? formatTime(createdTime) : ""));
          }
        } else if (newText.equals(lastText(versions))) {
          return;
        }
        versions.put(version(newText, formatTime(System.currentTimeMillis())));
        cache.put(msgId, versions);
        persist();
      } catch (Throwable ignored) {
      }
    }
  }

  // INVALID is a never-displayed fallback constant, so its label/icon/action can be repurposed.
  private static void hookMenu(ClassLoader cl) {
    if (cfg.menuListBuilderClass.isEmpty()) return;
    try {
      Class<?> presentationEnum = Reflect.findClass(cfg.menuPresentationEnumClass, cl);

      hookMenuList(cl);

      Knot.module
          .hook(Reflect.findMethodExact(presentationEnum, cfg.methodMenuLabel, Context.class))
          .intercept(
              chain ->
                  isPlaceholder(chain)
                      ? ModuleResources.get(R.string.edit_history_title)
                      : chain.proceed());

      Knot.module
          .hook(Reflect.findMethodExact(presentationEnum, cfg.methodMenuIcon))
          .intercept(chain -> isPlaceholder(chain) ? ICON_ID : chain.proceed());

      Knot.module
          .hook(Reflect.findMethodExact(presentationEnum, cfg.methodMenuActionAccessor))
          .intercept(
              chain -> {
                Object action = isPlaceholder(chain) ? action(cl) : null;
                return action != null ? action : chain.proceed();
              });
    } catch (Throwable t) {
      Knot.log("Knot: edit history menu hook failed: " + t);
    }
  }

  private static void hookMenuList(ClassLoader cl) throws Throwable {
    Knot.hookAll(
        Reflect.findClass(cfg.menuListBuilderClass, cl),
        cfg.menuListMethod,
        chain -> {
          Object result = chain.proceed();
          if (!Main.options.showEditHistory.enabled || !(result instanceof List)) return result;
          if (!isEdited(messageData(chain.getArg(2)))) return result;
          Object item = menuItem(cl);
          return item != null && action(cl) != null ? withItem((List<?>) result, item) : result;
        });
  }

  private static List<Object> withItem(List<?> items, Object item) {
    List<Object> copy = new ArrayList<>(items);
    copy.add(item);
    return copy;
  }

  // By name, so the menu enums and the action proxy are not built at startup
  private static boolean isPlaceholder(XposedInterface.Chain chain) {
    Object self = chain.getThisObject();
    return Main.options.showEditHistory.enabled
        && self instanceof Enum
        && PLACEHOLDER_ITEM.equals(((Enum<?>) self).name());
  }

  private static Object menuItem(ClassLoader cl) {
    if (menuItem == null) {
      try {
        menuItem = enumConstant(Reflect.findClass(cfg.menuItemEnumClass, cl), PLACEHOLDER_ITEM);
      } catch (Throwable t) {
        Knot.log("Knot: edit history menu item unavailable: " + t);
      }
    }
    return menuItem;
  }

  private static Object action(ClassLoader cl) {
    if (menuAction == null) {
      try {
        menuAction = buildAction(cl);
      } catch (Throwable t) {
        Knot.log("Knot: edit history menu action unavailable: " + t);
      }
    }
    return menuAction;
  }

  private static Object buildAction(ClassLoader cl) throws Throwable {
    Class<?> lambdaClass = Reflect.findClass(cfg.menuActionLambdaClass, cl);
    Object callback =
        Proxy.newProxyInstance(
            cl,
            new Class<?>[] {lambdaClass.getDeclaredConstructors()[0].getParameterTypes()[0]},
            (proxy, method, args) -> {
              if (args != null && args.length == 3 && args[0] instanceof Context) {
                String msgId = messageId(messageData(args[1]));
                if (msgId != null) EditHistoryViewer.show((Context) args[0], msgId);
              }
              return kotlinUnit(cl);
            });
    return Reflect.newInstance(lambdaClass, callback);
  }

  private static Object messageData(Object menuContext) {
    if (menuContext == null) return null;
    try {
      Object holder = Reflect.getObjectField(menuContext, cfg.menuContextMessageField);
      return holder == null ? null : Reflect.getObjectField(holder, cfg.menuMessageDataField);
    } catch (Throwable t) {
      return null;
    }
  }

  private static boolean isEdited(Object data) {
    if (data == null) return false;
    try {
      return Boolean.TRUE.equals(Reflect.getObjectField(data, cfg.menuEditedFlagField));
    } catch (Throwable t) {
      return false;
    }
  }

  private static String messageId(Object data) {
    if (data == null) return null;
    try {
      Object id = Reflect.getObjectField(data, cfg.menuMessageIdField);
      String value = id == null ? "" : String.valueOf(id);
      return value.isEmpty() || "0".equals(value) ? null : value;
    } catch (Throwable t) {
      return null;
    }
  }

  // Module drawables are unresolvable in LINE's Resources, so the icon is served under a fake id.
  private static void hookIcon(ClassLoader cl) {
    try {
      Knot.module
          .hook(Reflect.findMethodExact(APPCOMPAT_IMAGE_VIEW, cl, "setImageResource", int.class))
          .intercept(
              chain -> {
                if ((int) chain.getArg(0) != ICON_ID) return chain.proceed();
                Drawable icon = ModuleResources.drawable(ICON_DRAWABLE);
                if (icon == null) return chain.proceed();
                ((ImageView) chain.getThisObject()).setImageDrawable(icon);
                return null;
              });
    } catch (Throwable t) {
      Knot.log("Knot: edit history icon hook failed: " + t);
    }
  }

  public static JSONArray historyFor(String msgId) {
    if (msgId == null) return null;
    if (Looper.myLooper() != Looper.getMainLooper()) {
      loadCache();
    } else if (!loaded) {
      historyExecutor.execute(EditHistoryHook::loadCache);
    }
    return cache.get(msgId);
  }

  public static void clearHistory(String msgId) {
    if (msgId == null) return;
    synchronized (persistLock) {
      syncActiveTreeLocked(SettingsStore.currentTreeUri());
      if (!loaded) deletedIds.add(msgId);
      cache.remove(msgId);
      persist();
    }
  }

  private static void syncActiveTreeLocked(Uri current) {
    if (activeTreeUri != null && !activeTreeUri.equals(current)) {
      cache.clear();
      deletedIds.clear();
      loaded = false;
      loadedTreeUri = null;
      dirty = false;
      retryCount = 0;
      cancelRetryLocked();
    }
    activeTreeUri = current;
  }

  private static void cancelRetryLocked() {
    if (pendingRetry != null) {
      pendingRetry.cancel(false);
      pendingRetry = null;
    }
  }

  private static void scheduleRetryLocked() {
    if (retryCount >= SAVE_MAX_RETRIES) return;
    cancelRetryLocked();
    retryCount++;
    pendingRetry =
        historyExecutor.schedule(
            EditHistoryHook::saveIfDirty, SAVE_RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
  }

  private static void onDirChanged() {
    synchronized (persistLock) {
      syncActiveTreeLocked(SettingsStore.currentTreeUri());
    }
    historyExecutor.execute(EditHistoryHook::loadCache);
  }

  private static void loadCache() {
    Uri tree = SettingsStore.currentTreeUri();
    if (tree == null) return;
    synchronized (persistLock) {
      if (loaded && tree.equals(loadedTreeUri)) return;
    }
    JSONObject json = SettingsStore.loadEditHistoryOrNull(tree);
    if (json == null) return;
    boolean shouldFlush;
    synchronized (persistLock) {
      if (!tree.equals(SettingsStore.currentTreeUri())) return;
      syncActiveTreeLocked(tree);
      if (loaded && tree.equals(loadedTreeUri)) return;
      try {
        Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
          String id = keys.next();
          if (deletedIds.contains(id)) continue;
          JSONArray versions = json.optJSONArray(id);
          if (versions == null) continue;
          JSONArray mem = cache.get(id);
          cache.put(id, mem == null ? versions : mergeVersions(versions, mem));
        }
        deletedIds.clear();
      } catch (Throwable ignored) {
      }
      loadedTreeUri = tree;
      loaded = true;
      shouldFlush = dirty;
    }
    if (shouldFlush) scheduleSave();
  }

  private static JSONArray mergeVersions(JSONArray diskVersions, JSONArray memVersions) {
    JSONArray merged = new JSONArray();
    for (int i = 0; i < diskVersions.length(); i++) {
      Object item = diskVersions.opt(i);
      if (item != null) merged.put(item);
    }
    String lastDiskText = lastText(diskVersions);
    int start = 0;
    if (lastDiskText != null && memVersions.length() > 0) {
      JSONObject firstMem = memVersions.optJSONObject(0);
      if (firstMem != null && lastDiskText.equals(firstMem.optString("t", null))) {
        start = 1;
      }
    }
    for (int i = start; i < memVersions.length(); i++) {
      Object item = memVersions.opt(i);
      if (item != null) merged.put(item);
    }
    return merged;
  }

  public static Future<?> flushAsync() {
    return historyExecutor.submit(EditHistoryHook::saveIfDirty);
  }

  private static void persist() {
    dirty = true;
    retryCount = 0;
    cancelRetryLocked();
    scheduleSave();
  }

  private static void scheduleSave() {
    if (!savePending.compareAndSet(false, true)) return;
    historyExecutor.execute(EditHistoryHook::saveIfDirty);
  }

  private static void saveIfDirty() {
    savePending.set(false);
    loadCache();
    Uri tree;
    String payload;
    synchronized (persistLock) {
      if (!dirty) return;
      if (!loaded) {
        if (SettingsStore.currentTreeUri() != null) scheduleRetryLocked();
        return;
      }
      tree = loadedTreeUri;
      if (tree == null || !tree.equals(SettingsStore.currentTreeUri())) return;
      cancelRetryLocked();
      try {
        JSONObject json = new JSONObject();
        for (Map.Entry<String, JSONArray> entry : cache.entrySet()) {
          json.put(entry.getKey(), entry.getValue());
        }
        payload = json.toString();
      } catch (Throwable ignored) {
        return;
      }
      dirty = false;
    }
    boolean ok = SettingsStore.saveEditHistoryJson(tree, payload);
    synchronized (persistLock) {
      if (ok) {
        if (tree.equals(loadedTreeUri)) retryCount = 0;
      } else if (tree.equals(loadedTreeUri) && tree.equals(SettingsStore.currentTreeUri())) {
        dirty = true;
        scheduleRetryLocked();
      }
    }
  }

  private static JSONObject version(String text, String timestamp) throws Throwable {
    JSONObject version = new JSONObject();
    version.put("t", text);
    version.put("ts", timestamp);
    return version;
  }

  private static String lastText(JSONArray versions) {
    JSONObject last = versions.optJSONObject(versions.length() - 1);
    return last == null ? null : last.optString("t", null);
  }

  public static String formatTime(long epochMs) {
    return new SimpleDateFormat(TIME_FMT, Locale.getDefault()).format(new Date(epochMs));
  }

  private static Object kotlinUnit(ClassLoader cl) {
    try {
      LineVersion.Config.Kotlin kotlin = LineVersion.get().kotlin;
      return Reflect.findClass(kotlin.unitClass, cl).getField(kotlin.fieldUnitInstance).get(null);
    } catch (Throwable t) {
      return null;
    }
  }

  private static Object enumConstant(Class<?> enumClass, String name) {
    for (Object constant : enumClass.getEnumConstants()) {
      if (((Enum<?>) constant).name().equals(name)) return constant;
    }
    return null;
  }
}
