package app.zipper.knot;

import android.content.ContentResolver;
import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import org.json.JSONException;
import org.json.JSONObject;

public class SettingsStore {

  public enum StorageState {
    UNSET,
    PERMISSION_LOST,
    READY
  }

  private static final String SETTINGS_FILE = "knot_settings.bin";
  private static final String UNSEND_HISTORY_FILE = "knot_unsend_history.bin";
  private static final String READ_HISTORY_FILE = "knot_read_history.bin";
  private static final String EDIT_HISTORY_FILE = "knot_edit_history.bin";
  private static final String PREMIUM_BLOCKERS_FILE = "knot_premium_blockers.bin";

  private static final byte[] UNSEND_HISTORY_MAGIC = {'K', 'U', 'H', '1'};
  private static final byte[] READ_HISTORY_MAGIC = {'K', 'R', 'H', '1'};

  private static final String READ_HISTORY_TIME_FMT = "yyyy-MM-dd HH:mm:ss";
  private static final String UNSEND_HISTORY_TIME_FMT = "yyyy/MM/dd HH:mm:ss";

  private static final Object ioLock = new Object();
  private static final Object docListLock = new Object();
  private static final Object readHistoryLock = new Object();
  private static final Object mirrorLock = new Object();
  private static final long FLUSH_TIMEOUT_MS = 4000L;
  private static final long READ_HISTORY_DEBOUNCE_MS = 1500L;
  private static final long READ_HISTORY_RETRY_DELAY_MS = 5000L;
  private static final int READ_HISTORY_MAX_RETRIES = 3;
  private static final CopyOnWriteArrayList<Supplier<Future<?>>> flushHooks =
      new CopyOnWriteArrayList<>();
  private static final CopyOnWriteArrayList<Supplier<Future<?>>> readHistoryPreFlushHooks =
      new CopyOnWriteArrayList<>();
  private static final CopyOnWriteArrayList<Runnable> dirChangeListeners =
      new CopyOnWriteArrayList<>();
  private static final ExecutorService saveExecutor =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-SettingsSave");
            t.setDaemon(true);
            return t;
          });
  private static final ScheduledExecutorService readHistoryExecutor =
      Executors.newSingleThreadScheduledExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-ReadHistorySave");
            t.setDaemon(true);
            return t;
          });

  private static volatile String pointerPath = null;
  private static volatile Context appContext = null;
  private static volatile Uri cachedTreeUri = null;
  private static volatile boolean pointerChecked = false;
  private static final Map<String, Uri> cachedDocUris = new ConcurrentHashMap<>();
  private static volatile boolean docsListed = false;
  private static volatile boolean isModuleLoaded = false;
  private static volatile JSONObject cachedSettingsJson = null;
  private static volatile JSONObject cachedReadHistory = null;
  private static Uri cachedReadHistoryTreeUri = null;
  private static boolean readHistoryDirty = false;
  private static int readHistoryRetryCount = 0;
  private static long readHistoryWriteGen = 0L;
  private static ScheduledFuture<?> pendingReadHistoryFlush = null;
  private static volatile long settingsGeneration = 0L;
  private static PendingWrite pendingWrite = null;
  private static boolean flushScheduled = false;
  private static volatile Runnable writeFailureListener = null;

  public static Object readHistoryLock() {
    return readHistoryLock;
  }

  public static Uri currentTreeUri() {
    return ensureTreeUri();
  }

  public static void registerFlushHook(Supplier<Future<?>> hook) {
    if (hook != null) flushHooks.addIfAbsent(hook);
  }

  public static void registerReadHistoryPreFlushHook(Supplier<Future<?>> hook) {
    if (hook != null) readHistoryPreFlushHooks.addIfAbsent(hook);
  }

  public static void registerDirChangeListener(Runnable listener) {
    if (listener != null) dirChangeListeners.addIfAbsent(listener);
  }

  private static void notifyDirChanged() {
    for (Runnable listener : dirChangeListeners) {
      try {
        listener.run();
      } catch (Throwable ignored) {
      }
    }
  }

  private static final class PendingWrite {
    final long generation;
    final Uri treeUri;
    final String jsonText;

    PendingWrite(long generation, Uri treeUri, String jsonText) {
      this.generation = generation;
      this.treeUri = treeUri;
      this.jsonText = jsonText;
    }
  }

  public static void setWriteFailureListener(Runnable listener) {
    writeFailureListener = listener;
  }

  public static void init(android.app.Activity activity) {
    appContext = activity.getApplicationContext();
    ensurePointerPath(activity);
    Uri refreshed = readTreeUri();
    if (Objects.equals(cachedTreeUri, refreshed)) {
      if (pointerPath != null) pointerChecked = true;
      return;
    }
    boolean changed;
    synchronized (SettingsStore.class) {
      refreshed = readTreeUri();
      changed = !Objects.equals(cachedTreeUri, refreshed);
      if (changed) {
        settingsGeneration++;
        pendingWrite = null;
        synchronized (docListLock) {
          cachedTreeUri = refreshed;
          cachedDocUris.clear();
          docsListed = false;
        }
        resetReadHistoryCache();
        cachedSettingsJson = null;
        deleteMirror();
      }
      if (pointerPath != null) pointerChecked = true;
    }
    if (changed) notifyDirChanged();
  }

  public static void setContext(Context context) {
    appContext = context;
    ensurePointerPath(context);
  }

  public static Context getContext() {
    return appContext;
  }

  public static boolean isLoaded() {
    return isModuleLoaded;
  }

  public static void setLoaded(boolean loaded) {
    isModuleLoaded = loaded;
  }

  public static boolean isConfigured() {
    return storageState() == StorageState.READY;
  }

  public static StorageState storageState() {
    Uri tree = ensureTreeUri();
    if (tree == null) return StorageState.UNSET;
    Context ctx = appContext;
    if (ctx == null) return StorageState.READY;
    return hasPersistedPermission(ctx, tree) ? StorageState.READY : StorageState.PERMISSION_LOST;
  }

  private static boolean hasPersistedPermission(Context ctx, Uri tree) {
    try {
      for (UriPermission perm : ctx.getContentResolver().getPersistedUriPermissions()) {
        if (tree.equals(perm.getUri()) && perm.isReadPermission() && perm.isWritePermission()) {
          return true;
        }
      }
      return false;
    } catch (Throwable t) {
      Knot.log("Knot: Failed to check persisted URI permissions: " + t);
      return true;
    }
  }

  public static String getSettingsDir() {
    Uri tree = ensureTreeUri();
    return tree != null ? uriToDisplayPath(tree) : null;
  }

  public static String getSettingsDirUri() {
    Uri tree = ensureTreeUri();
    return tree != null ? tree.toString() : null;
  }

  public static void setSettingsDir(String uriString) {
    ensurePointerPath(appContext);
    if (pointerPath == null) return;
    try {
      synchronized (SettingsStore.class) {
        settingsGeneration++;
        pendingWrite = null;
        writePointerAtomic(pointerPath, uriString);
        synchronized (docListLock) {
          cachedTreeUri = Uri.parse(uriString);
          cachedDocUris.clear();
          docsListed = false;
        }
        pointerChecked = true;
        resetReadHistoryCache();
        cachedSettingsJson = null;
        deleteMirror();
      }
      notifyDirChanged();
    } catch (Throwable e) {
      Knot.log("Knot: SettingsStore.setSettingsDir failed", e);
    }
  }

  private static void writePointerAtomic(String path, String uriString) throws IOException {
    File target = new File(path);
    File tmp = new File(path + "." + android.os.Process.myPid() + ".tmp");
    try (FileWriter w = new FileWriter(tmp)) {
      w.write(uriString);
    }
    if (!tmp.renameTo(target)) {
      tmp.delete();
      try (FileWriter w = new FileWriter(target)) {
        w.write(uriString);
      }
    }
  }

  public static void load(KnotConfig config) {
    ensurePointerPath(appContext);
    try {
      JSONObject json = getSettingsJson();
      for (KnotConfig.Item item : config.items) {
        boolean nextEnabled = item.defaultEnabled();
        String nextValue = item.defaultValue;
        if (json.has(item.key)) {
          Object val = json.get(item.key);
          if (val instanceof Boolean) nextEnabled = (Boolean) val;
          else if (val instanceof String) nextValue = (String) val;
        }
        item.enabled = nextEnabled;
        item.value = nextValue;
      }
    } catch (Throwable ignored) {
    }
  }

  public static boolean save(String key, boolean value) {
    return putSettings(Collections.singletonMap(key, value));
  }

  public static boolean save(String key, String value) {
    return putSettings(Collections.singletonMap(key, value));
  }

  public static boolean saveAll(Map<String, Object> entries) {
    if (entries == null || entries.isEmpty()) return true;
    return putSettings(entries);
  }

  public static boolean saveAllSync(Map<String, Object> entries) {
    if (entries == null || entries.isEmpty()) return true;
    if (!isConfigured()) return false;
    synchronized (ioLock) {
      JSONObject prev;
      JSONObject updated;
      Uri tree;
      long gen;
      synchronized (SettingsStore.class) {
        try {
          prev = cachedSettingsJson;
          updated = mergedSettings(entries);
          tree = ensureTreeUri();
          if (tree == null) return false;
          cachedSettingsJson = updated;
          gen = ++settingsGeneration;
          pendingWrite = null;
        } catch (Throwable e) {
          Knot.log("Knot: SettingsStore.save failed", e);
          return false;
        }
      }
      try {
        writeDeflatedToTree(
            tree, SETTINGS_FILE, updated.toString().getBytes(StandardCharsets.UTF_8));
        writeMirror(tree, updated, gen);
        return true;
      } catch (Throwable e) {
        Knot.log("Knot: SettingsStore.save failed", e);
        invalidateDocUri(tree, SETTINGS_FILE);
        synchronized (SettingsStore.class) {
          if (gen == settingsGeneration && pendingWrite == null) {
            cachedSettingsJson = prev;
          }
        }
        return false;
      }
    }
  }

  public static void flush() {
    long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(FLUSH_TIMEOUT_MS);
    List<Future<?>> independent = new ArrayList<>();
    try {
      independent.add(saveExecutor.submit(() -> {}));
    } catch (Throwable ignored) {
    }
    for (Supplier<Future<?>> hook : flushHooks) {
      try {
        Future<?> f = hook.get();
        if (f != null) independent.add(f);
      } catch (Throwable ignored) {
      }
    }
    List<Future<?>> preReadHistory = new ArrayList<>();
    for (Supplier<Future<?>> hook : readHistoryPreFlushHooks) {
      try {
        Future<?> f = hook.get();
        if (f != null) preReadHistory.add(f);
      } catch (Throwable ignored) {
      }
    }
    for (Future<?> f : preReadHistory) {
      awaitFuture(f, deadline);
    }
    try {
      independent.add(readHistoryExecutor.submit(SettingsStore::flushReadHistory));
    } catch (Throwable ignored) {
    }
    for (Future<?> f : independent) {
      awaitFuture(f, deadline);
    }
  }

  private static void awaitFuture(Future<?> future, long deadlineNanos) {
    long rem = remainingFlushMs(deadlineNanos);
    if (rem <= 0) return;
    try {
      future.get(rem, TimeUnit.MILLISECONDS);
    } catch (Throwable ignored) {
    }
  }

  private static long remainingFlushMs(long deadlineNanos) {
    return TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime());
  }

  public static boolean get(String key, boolean defaultValue) {
    try {
      JSONObject json = getSettingsJson();
      if (json.has(key)) return json.getBoolean(key);
    } catch (Throwable ignored) {
    }
    return defaultValue;
  }

  public static String getString(String key, String defaultValue) {
    try {
      JSONObject json = getSettingsJson();
      if (json.has(key)) return json.getString(key);
    } catch (Throwable ignored) {
    }
    return defaultValue;
  }

  public static JSONObject loadAll() {
    try {
      return readJson(SETTINGS_FILE);
    } catch (Throwable e) {
      return new JSONObject();
    }
  }

  public static void reset() {
    Uri oldTree;
    long wipeGen;
    synchronized (SettingsStore.class) {
      oldTree = ensureTreeUri();
      wipeGen = ++settingsGeneration;
      pendingWrite = null;
      try {
        ensurePointerPath(appContext);
        if (pointerPath != null) {
          File f = new File(pointerPath);
          if (f.exists()) f.delete();
        }
      } catch (Throwable ignored) {
      }
      synchronized (docListLock) {
        cachedTreeUri = null;
        cachedDocUris.clear();
        docsListed = false;
      }
      pointerChecked = true;
      resetReadHistoryCache();
      cachedSettingsJson = null;
      deleteMirror();
    }
    notifyDirChanged();
    if (oldTree != null) {
      saveExecutor.execute(
          () -> {
            synchronized (ioLock) {
              if (wipeGen != settingsGeneration) return;
              try {
                writeDeflatedToTree(oldTree, SETTINGS_FILE, "{}".getBytes(StandardCharsets.UTF_8));
              } catch (Throwable e) {
                Knot.log("Knot: SettingsStore.reset wipe failed", e);
              }
            }
          });
    }
  }

  private static JSONObject getSettingsJson() throws Throwable {
    if (cachedSettingsJson != null) return cachedSettingsJson;
    if (ensureTreeUri() == null) return new JSONObject();
    synchronized (SettingsStore.class) {
      if (cachedSettingsJson != null) return cachedSettingsJson;
      JSONObject mirrored = readMirror();
      if (mirrored != null) {
        cachedSettingsJson = mirrored;
        new Thread(SettingsStore::refreshMirror, "Knot-SettingsMirror").start();
        return mirrored;
      }
      JSONObject shared = readShared();
      if (shared == null) return new JSONObject();
      cachedSettingsJson = shared;
      writeMirror(shared);
      return shared;
    }
  }

  private static JSONObject readShared() throws Throwable {
    Uri tree = ensureTreeUri();
    if (tree == null) return null;
    byte[] data = readDeflatedExact(tree, SETTINGS_FILE);
    if (data == null) return null;
    String text = new String(data, StandardCharsets.UTF_8).trim();
    return text.isEmpty() ? new JSONObject() : new JSONObject(text);
  }

  // Read at startup instead of the shared folder over IPC, then refreshed from it in the background
  private static File mirrorFile() {
    return new File(new File(appContext.getFilesDir(), "knot"), "settings.json");
  }

  private static JSONObject readMirror() {
    Uri tree = ensureTreeUri();
    if (tree == null || appContext == null) return null;
    try {
      File file = mirrorFile();
      if (!file.isFile()) return null;
      JSONObject root =
          new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
      return tree.toString().equals(root.optString("tree")) ? root.getJSONObject("settings") : null;
    } catch (Throwable t) {
      return null;
    }
  }

  private static void writeMirror(JSONObject settings) {
    writeMirror(ensureTreeUri(), settings, -1L);
  }

  private static void deleteMirror() {
    synchronized (mirrorLock) {
      if (appContext != null) mirrorFile().delete();
    }
  }

  private static void writeMirror(Uri tree, JSONObject settings, long expectedGen) {
    if (tree == null || appContext == null) return;
    synchronized (mirrorLock) {
      if (expectedGen >= 0 && expectedGen != settingsGeneration) return;
      if (!tree.equals(cachedTreeUri)) return;
      try {
        JSONObject root = new JSONObject();
        root.put("tree", tree.toString());
        root.put("settings", settings);
        File file = mirrorFile();
        file.getParentFile().mkdirs();
        File tmp = new File(file.getPath() + "." + android.os.Process.myPid() + ".tmp");
        Files.write(tmp.toPath(), root.toString().getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(file)) tmp.delete();
      } catch (Throwable t) {
        Knot.log("Knot: settings mirror not saved: " + t);
      }
    }
  }

  private static void resetReadHistoryCache() {
    synchronized (readHistoryLock) {
      cachedReadHistory = null;
      cachedReadHistoryTreeUri = null;
      readHistoryDirty = false;
      readHistoryRetryCount = 0;
      readHistoryWriteGen++;
      if (pendingReadHistoryFlush != null) {
        pendingReadHistoryFlush.cancel(false);
        pendingReadHistoryFlush = null;
      }
    }
  }

  private static void refreshMirror() {
    long genBefore;
    synchronized (SettingsStore.class) {
      if (pendingWrite != null) return;
      genBefore = settingsGeneration;
    }
    JSONObject shared;
    try {
      shared = readShared();
    } catch (Throwable t) {
      Knot.log("Knot: settings mirror refresh failed: " + t);
      return;
    }
    if (shared == null) return;
    Uri tree;
    synchronized (SettingsStore.class) {
      if (genBefore != settingsGeneration || pendingWrite != null) return;
      if (shared.toString().equals(String.valueOf(cachedSettingsJson))) return;
      cachedSettingsJson = shared;
      tree = ensureTreeUri();
    }
    writeMirror(tree, shared, genBefore);
  }

  private static JSONObject mergedSettings(Map<String, Object> entries) throws Throwable {
    JSONObject updated = new JSONObject(getSettingsJson().toString());
    for (Map.Entry<String, Object> entry : entries.entrySet()) {
      updated.put(entry.getKey(), entry.getValue());
    }
    return updated;
  }

  private static boolean putSettings(Map<String, Object> entries) {
    if (!isConfigured()) return false;
    try {
      synchronized (SettingsStore.class) {
        JSONObject updated = mergedSettings(entries);
        Uri tree = ensureTreeUri();
        if (tree == null) return false;
        cachedSettingsJson = updated;
        long gen = ++settingsGeneration;
        pendingWrite = new PendingWrite(gen, tree, updated.toString());
        if (!flushScheduled) {
          flushScheduled = true;
          saveExecutor.execute(SettingsStore::drainPendingWrites);
        }
        return true;
      }
    } catch (Throwable e) {
      Knot.log("Knot: SettingsStore.save failed", e);
      return false;
    }
  }

  private static void drainPendingWrites() {
    while (true) {
      PendingWrite job;
      synchronized (SettingsStore.class) {
        job = pendingWrite;
        pendingWrite = null;
        if (job == null) {
          flushScheduled = false;
          return;
        }
      }
      persistWrite(job);
    }
  }

  private static void persistWrite(PendingWrite job) {
    boolean failedLatest = false;
    synchronized (ioLock) {
      if (job.generation != settingsGeneration) return;
      try {
        writeDeflatedToTree(
            job.treeUri, SETTINGS_FILE, job.jsonText.getBytes(StandardCharsets.UTF_8));
        writeMirror(job.treeUri, new JSONObject(job.jsonText), job.generation);
      } catch (Throwable e) {
        Knot.log("Knot: SettingsStore.save failed", e);
        invalidateDocUri(job.treeUri, SETTINGS_FILE);
        synchronized (SettingsStore.class) {
          failedLatest = job.generation == settingsGeneration && pendingWrite == null;
          if (failedLatest) {
            cachedSettingsJson = null;
          }
        }
      }
    }
    if (failedLatest) {
      Runnable listener = writeFailureListener;
      if (listener != null) listener.run();
    }
  }

  public static JSONObject loadEditHistoryOrNull(Uri tree) {
    if (tree == null || appContext == null) return null;
    try {
      byte[] data = readDeflatedExact(tree, EDIT_HISTORY_FILE);
      if (data == null) return new JSONObject();
      String text = new String(data, StandardCharsets.UTF_8).trim();
      return text.isEmpty() ? new JSONObject() : new JSONObject(text);
    } catch (Throwable e) {
      return null;
    }
  }

  public static boolean saveEditHistoryJson(Uri tree, String jsonText) {
    if (tree == null || jsonText == null) return false;
    try {
      writeDeflatedToTree(tree, EDIT_HISTORY_FILE, jsonText.getBytes(StandardCharsets.UTF_8));
      return true;
    } catch (Throwable ignored) {
      invalidateDocUri(tree, EDIT_HISTORY_FILE);
      return false;
    }
  }

  public static JSONObject loadPremiumBlockers() {
    try {
      return readJson(PREMIUM_BLOCKERS_FILE);
    } catch (Throwable e) {
      return new JSONObject();
    }
  }

  public static void savePremiumBlockers(JSONObject json) {
    try {
      writeJson(PREMIUM_BLOCKERS_FILE, json);
    } catch (Throwable ignored) {
    }
  }

  public static JSONObject loadUnsendHistoryOrNull(Uri tree) {
    if (tree == null || appContext == null) return null;
    try {
      DataInputStream in = openBinaryExact(tree, UNSEND_HISTORY_FILE, UNSEND_HISTORY_MAGIC);
      if (in == null) return new JSONObject();
      return decodeUnsendHistory(in);
    } catch (Throwable e) {
      return null;
    }
  }

  public static boolean saveUnsendHistory(Uri tree, JSONObject json) {
    if (tree == null || json == null) return false;
    try {
      writeDeflatedToTree(tree, UNSEND_HISTORY_FILE, encodeUnsendHistory(json));
      return true;
    } catch (Throwable ignored) {
      invalidateDocUri(tree, UNSEND_HISTORY_FILE);
      return false;
    }
  }

  private static JSONObject decodeUnsendHistory(DataInputStream in) throws Throwable {
    SimpleDateFormat fmt = new SimpleDateFormat(UNSEND_HISTORY_TIME_FMT, Locale.getDefault());
    JSONObject json = new JSONObject();
    int count = readVarInt(in);
    for (int i = 0; i < count; i++) {
      long msgId = readVarLong(in);
      long ts = readVarLong(in);
      json.put(String.valueOf(msgId), formatTime(fmt, ts));
    }
    return json;
  }

  private static byte[] encodeUnsendHistory(JSONObject json) throws Throwable {
    SimpleDateFormat fmt = new SimpleDateFormat(UNSEND_HISTORY_TIME_FMT, Locale.getDefault());

    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(buf);
    out.write(UNSEND_HISTORY_MAGIC);

    List<String> keys = keysOf(json);
    writeVarInt(out, keys.size());
    for (String k : keys) {
      writeVarLong(out, parseLongSafe(k));
      writeVarLong(out, parseTimeSafe(fmt, json.optString(k, "")));
    }
    out.flush();
    return buf.toByteArray();
  }

  private static void invalidateDocUri(Uri tree, String fileName) {
    if (tree == null) return;
    synchronized (docListLock) {
      if (tree.equals(cachedTreeUri)) {
        cachedDocUris.remove(fileName);
        docsListed = false;
      }
    }
  }

  public static JSONObject getCachedReadHistory() {
    synchronized (readHistoryLock) {
      return cachedReadHistory;
    }
  }

  public static void ensureReadHistoryLoaded() {
    if (cachedReadHistory != null) return;
    Uri tree = ensureTreeUri();
    if (tree == null || appContext == null) return;
    JSONObject loaded;
    try {
      loaded = readReadHistory(tree);
    } catch (Throwable e) {
      return;
    }
    synchronized (readHistoryLock) {
      if (cachedReadHistory == null && tree.equals(cachedTreeUri)) {
        cachedReadHistory = loaded;
        cachedReadHistoryTreeUri = tree;
      }
    }
  }

  public static void saveReadHistory(JSONObject json) {
    if (json == null) return;
    synchronized (readHistoryLock) {
      if (json != cachedReadHistory) return;
      Uri tree = cachedReadHistoryTreeUri;
      if (tree == null || !tree.equals(cachedTreeUri)) return;
      readHistoryDirty = true;
      readHistoryRetryCount = 0;
      readHistoryWriteGen++;
      if (pendingReadHistoryFlush != null) {
        pendingReadHistoryFlush.cancel(false);
      }
      pendingReadHistoryFlush =
          readHistoryExecutor.schedule(
              SettingsStore::flushReadHistory, READ_HISTORY_DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }
  }

  private static void flushReadHistory() {
    long gen;
    Uri tree;
    byte[] encoded;
    synchronized (readHistoryLock) {
      if (!readHistoryDirty || cachedReadHistory == null) return;
      tree = cachedReadHistoryTreeUri;
      if (tree == null) return;
      gen = readHistoryWriteGen;
      try {
        encoded = encodeReadHistory(cachedReadHistory);
      } catch (Throwable t) {
        Knot.log("Knot: SettingsStore.saveReadHistory encode failed", t);
        return;
      }
      readHistoryDirty = false;
      if (pendingReadHistoryFlush != null) {
        pendingReadHistoryFlush.cancel(false);
        pendingReadHistoryFlush = null;
      }
    }
    try {
      writeDeflatedToTree(tree, READ_HISTORY_FILE, encoded);
      synchronized (readHistoryLock) {
        if (gen == readHistoryWriteGen) readHistoryRetryCount = 0;
      }
    } catch (Throwable t) {
      Knot.log("Knot: SettingsStore.saveReadHistory failed", t);
      invalidateDocUri(tree, READ_HISTORY_FILE);
      synchronized (readHistoryLock) {
        if (gen == readHistoryWriteGen) {
          readHistoryDirty = true;
          if (readHistoryRetryCount < READ_HISTORY_MAX_RETRIES) {
            readHistoryRetryCount++;
            pendingReadHistoryFlush =
                readHistoryExecutor.schedule(
                    SettingsStore::flushReadHistory,
                    READ_HISTORY_RETRY_DELAY_MS,
                    TimeUnit.MILLISECONDS);
          }
        }
      }
    }
  }

  private static JSONObject readReadHistory(Uri tree) throws Throwable {
    DataInputStream in = openBinaryExact(tree, READ_HISTORY_FILE, READ_HISTORY_MAGIC);
    if (in == null) return new JSONObject();

    String[] strings = readStringTable(in);
    SimpleDateFormat fmt = new SimpleDateFormat(READ_HISTORY_TIME_FMT, Locale.getDefault());

    JSONObject root = new JSONObject();
    JSONObject chats = new JSONObject();
    root.put("c", chats);

    int chatCount = readVarInt(in);
    for (int i = 0; i < chatCount; i++) {
      String chatId = strings[readVarInt(in)];
      chats.put(chatId, readChat(in, strings, fmt));
    }
    return root;
  }

  private static JSONObject readChat(DataInputStream in, String[] strings, SimpleDateFormat fmt)
      throws IOException, JSONException {
    JSONObject chat = new JSONObject();
    String chatName = strings[readVarInt(in)];
    if (!chatName.isEmpty()) chat.put("n", chatName);

    int hwmCount = readVarInt(in);
    if (hwmCount > 0) {
      JSONObject hwm = new JSONObject();
      for (int j = 0; j < hwmCount; j++) {
        hwm.put(strings[readVarInt(in)], String.valueOf(readVarLong(in)));
      }
      chat.put("rh", hwm);
    }

    int msgCount = readVarInt(in);
    if (msgCount > 0) {
      JSONObject messages = new JSONObject();
      for (int j = 0; j < msgCount; j++) {
        long msgId = readVarLong(in);
        messages.put(String.valueOf(msgId), readMessage(in, strings, fmt));
      }
      chat.put("m", messages);
    }
    return chat;
  }

  private static JSONObject readMessage(DataInputStream in, String[] strings, SimpleDateFormat fmt)
      throws IOException, JSONException {
    JSONObject msg = new JSONObject();
    msg.put("sn", strings[readVarInt(in)]);
    msg.put("ct", formatTime(fmt, readVarLong(in)));
    msg.put("c", readUtf8(in));

    JSONObject readers = new JSONObject();
    int readerCount = readVarInt(in);
    for (int k = 0; k < readerCount; k++) {
      String mid = strings[readVarInt(in)];
      JSONObject info = new JSONObject();
      info.put("n", strings[readVarInt(in)]);
      info.put("t", formatTime(fmt, readVarLong(in)));
      readers.put(mid, info);
    }
    msg.put("r", readers);
    return msg;
  }

  private static byte[] encodeReadHistory(JSONObject json) throws IOException {
    SimpleDateFormat fmt = new SimpleDateFormat(READ_HISTORY_TIME_FMT, Locale.getDefault());

    LinkedHashMap<String, Integer> table = new LinkedHashMap<>();
    table.put("", 0);

    ByteArrayOutputStream payloadBuf = new ByteArrayOutputStream();
    DataOutputStream payload = new DataOutputStream(payloadBuf);

    JSONObject chats = optObject(json, "c");
    List<String> chatIds = keysOf(chats);
    writeVarInt(payload, chatIds.size());
    for (String chatId : chatIds) {
      writeVarInt(payload, internString(table, chatId));
      writeChat(payload, table, fmt, optObject(chats, chatId));
    }
    payload.flush();

    ByteArrayOutputStream finalBuf = new ByteArrayOutputStream();
    DataOutputStream out = new DataOutputStream(finalBuf);
    out.write(READ_HISTORY_MAGIC);
    writeStringTable(out, table);
    out.write(payloadBuf.toByteArray());
    out.flush();
    return finalBuf.toByteArray();
  }

  private static void writeChat(
      DataOutputStream out,
      LinkedHashMap<String, Integer> table,
      SimpleDateFormat fmt,
      JSONObject chat)
      throws IOException {
    writeVarInt(out, internString(table, chat.optString("n", "")));

    JSONObject hwm = optObject(chat, "rh");
    List<String> hwmKeys = keysOf(hwm);
    writeVarInt(out, hwmKeys.size());
    for (String mid : hwmKeys) {
      writeVarInt(out, internString(table, mid));
      writeVarLong(out, parseLongSafe(hwm.optString(mid, "0")));
    }

    JSONObject messages = optObject(chat, "m");
    List<String> msgIds = keysOf(messages);
    writeVarInt(out, msgIds.size());
    for (String msgIdStr : msgIds) {
      writeVarLong(out, parseLongSafe(msgIdStr));
      writeMessage(out, table, fmt, optObject(messages, msgIdStr));
    }
  }

  private static void writeMessage(
      DataOutputStream out,
      LinkedHashMap<String, Integer> table,
      SimpleDateFormat fmt,
      JSONObject msg)
      throws IOException {
    writeVarInt(out, internString(table, msg.optString("sn", "")));
    writeVarLong(out, parseTimeSafe(fmt, msg.optString("ct", "")));
    writeUtf8(out, msg.optString("c", ""));

    JSONObject readers = optObject(msg, "r");
    List<String> readerMids = keysOf(readers);
    writeVarInt(out, readerMids.size());
    for (String mid : readerMids) {
      JSONObject info = optObject(readers, mid);
      writeVarInt(out, internString(table, mid));
      writeVarInt(out, internString(table, info.optString("n", "")));
      writeVarLong(out, parseTimeSafe(fmt, info.optString("t", "")));
    }
  }

  private static void ensurePointerPath(Context ctx) {
    if (pointerPath != null || ctx == null) return;
    try {
      File extDir = ctx.getExternalFilesDir(null);
      if (extDir != null) {
        extDir.mkdirs();
        pointerPath = extDir.getAbsolutePath() + "/knot_ptr";
      }
    } catch (Throwable ignored) {
    }
  }

  private static String readPointer() {
    ensurePointerPath(appContext);
    if (pointerPath == null) return null;
    try {
      File f = new File(pointerPath);
      if (!f.exists()) return null;
      try (BufferedReader r = new BufferedReader(new FileReader(f))) {
        String line = r.readLine();
        return line != null ? line.trim() : null;
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  private static Uri readTreeUri() {
    String saved = readPointer();
    if (saved == null || !saved.startsWith("content://")) return null;
    return Uri.parse(saved);
  }

  private static Uri ensureTreeUri() {
    Uri existing = cachedTreeUri;
    if (existing != null || pointerChecked) return existing;
    synchronized (SettingsStore.class) {
      if (cachedTreeUri != null || pointerChecked) return cachedTreeUri;
      long gen = settingsGeneration;
      ensurePointerPath(appContext);
      Uri uri = readTreeUri();
      if (gen == settingsGeneration) {
        synchronized (docListLock) {
          if (cachedTreeUri == null) cachedTreeUri = uri;
        }
        if (pointerPath != null) pointerChecked = true;
      }
      return cachedTreeUri;
    }
  }

  private static Uri getDocUri(Uri treeUri, String fileName, boolean createIfMissing)
      throws Throwable {
    if (treeUri == null || appContext == null) return null;

    Uri resolved = resolveExistingDocUri(treeUri, fileName, createIfMissing);
    if (resolved != null || !createIfMissing) return resolved;

    ContentResolver resolver = appContext.getContentResolver();
    String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
    Uri parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId);
    Uri newUri =
        DocumentsContract.createDocument(
            resolver, parentDocUri, "application/octet-stream", fileName);
    if (newUri != null) {
      synchronized (docListLock) {
        if (treeUri.equals(cachedTreeUri)) cachedDocUris.put(fileName, newUri);
      }
    }
    return newUri;
  }

  private static Uri resolveExistingDocUri(Uri treeUri, String fileName, boolean refreshIfMissing)
      throws IOException {
    synchronized (docListLock) {
      if (treeUri.equals(cachedTreeUri)) {
        Uri cached = cachedDocUris.get(fileName);
        if (cached != null) return cached;
        // A write lists again, so a file another LINE process created is not made twice
        if (!docsListed || refreshIfMissing) {
          try (Cursor cursor = queryTreeChildren(treeUri)) {
            if (cursor == null) throw new IOException("SAF directory query returned null");
            while (cursor.moveToNext()) {
              cachedDocUris.put(
                  cursor.getString(1),
                  DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0)));
            }
            docsListed = true;
          }
        }
        return cachedDocUris.get(fileName);
      }
    }
    return findChildDocUriExact(treeUri, fileName);
  }

  private static Cursor queryTreeChildren(Uri treeUri) {
    String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
    Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId);
    return appContext
        .getContentResolver()
        .query(
            childrenUri,
            new String[] {
              DocumentsContract.Document.COLUMN_DOCUMENT_ID,
              DocumentsContract.Document.COLUMN_DISPLAY_NAME
            },
            null,
            null,
            null);
  }

  private static Uri findChildDocUriExact(Uri treeUri, String fileName) throws IOException {
    try (Cursor cursor = queryTreeChildren(treeUri)) {
      if (cursor == null) throw new IOException("SAF directory query returned null");
      while (cursor.moveToNext()) {
        if (fileName.equals(cursor.getString(1))) {
          return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0));
        }
      }
    }
    return null;
  }

  private static JSONObject readJson(String fileName) throws Throwable {
    byte[] data = readDeflated(fileName);
    if (data == null) return new JSONObject();
    String text = new String(data, StandardCharsets.UTF_8).trim();
    return text.isEmpty() ? new JSONObject() : new JSONObject(text);
  }

  private static void writeJson(String fileName, JSONObject json) throws Throwable {
    writeDeflated(fileName, json.toString().getBytes(StandardCharsets.UTF_8));
  }

  private static byte[] readDeflated(String fileName) throws Throwable {
    try {
      return readDeflatedExact(ensureTreeUri(), fileName);
    } catch (Throwable t) {
      return null;
    }
  }

  private static byte[] readDeflatedExact(Uri treeUri, String fileName) throws Throwable {
    if (treeUri == null || appContext == null) throw new IllegalStateException("Not configured");
    Uri docUri = getDocUri(treeUri, fileName, false);
    if (docUri == null) return null;
    try (InputStream is = appContext.getContentResolver().openInputStream(docUri);
        InflaterInputStream iis = new InflaterInputStream(is)) {
      ByteArrayOutputStream bos = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = iis.read(buf)) != -1) bos.write(buf, 0, n);
      return bos.toByteArray();
    } catch (Throwable t) {
      invalidateDocUri(treeUri, fileName);
      throw t;
    }
  }

  private static void writeDeflated(String fileName, byte[] data) throws Throwable {
    writeDeflatedToTree(ensureTreeUri(), fileName, data);
  }

  private static void writeDeflatedToTree(Uri treeUri, String fileName, byte[] data)
      throws Throwable {
    Uri docUri = getDocUri(treeUri, fileName, true);
    if (docUri == null || appContext == null) throw new IllegalStateException("Not configured");
    try (OutputStream os = appContext.getContentResolver().openOutputStream(docUri, "wt")) {
      Deflater def = new Deflater(Deflater.DEFAULT_COMPRESSION);
      try (DeflaterOutputStream dos = new DeflaterOutputStream(os, def)) {
        dos.write(data);
      } finally {
        def.end();
      }
    }
  }

  private static DataInputStream openBinaryExact(Uri treeUri, String fileName, byte[] magic)
      throws Throwable {
    byte[] raw = readDeflatedExact(treeUri, fileName);
    if (raw == null || raw.length < magic.length) return null;
    for (int i = 0; i < magic.length; i++) if (raw[i] != magic[i]) return null;
    return new DataInputStream(
        new ByteArrayInputStream(raw, magic.length, raw.length - magic.length));
  }

  private static void writeVarInt(DataOutputStream out, int v) throws IOException {
    while ((v & ~0x7F) != 0) {
      out.writeByte((v & 0x7F) | 0x80);
      v >>>= 7;
    }
    out.writeByte(v);
  }

  private static void writeVarLong(DataOutputStream out, long v) throws IOException {
    while ((v & ~0x7FL) != 0) {
      out.writeByte((int) ((v & 0x7F) | 0x80));
      v >>>= 7;
    }
    out.writeByte((int) v);
  }

  private static int readVarInt(DataInputStream in) throws IOException {
    int result = 0;
    for (int shift = 0; ; shift += 7) {
      int b = in.readUnsignedByte();
      result |= (b & 0x7F) << shift;
      if ((b & 0x80) == 0) return result;
    }
  }

  private static long readVarLong(DataInputStream in) throws IOException {
    long result = 0;
    for (int shift = 0; ; shift += 7) {
      int b = in.readUnsignedByte();
      result |= ((long) (b & 0x7F)) << shift;
      if ((b & 0x80) == 0) return result;
    }
  }

  private static void writeUtf8(DataOutputStream out, String s) throws IOException {
    byte[] b = s.getBytes(StandardCharsets.UTF_8);
    writeVarInt(out, b.length);
    out.write(b);
  }

  private static String readUtf8(DataInputStream in) throws IOException {
    int len = readVarInt(in);
    byte[] b = new byte[len];
    in.readFully(b);
    return new String(b, StandardCharsets.UTF_8);
  }

  private static String[] readStringTable(DataInputStream in) throws IOException {
    int count = readVarInt(in);
    String[] strings = new String[count];
    for (int i = 0; i < count; i++) strings[i] = readUtf8(in);
    return strings;
  }

  private static void writeStringTable(DataOutputStream out, LinkedHashMap<String, Integer> table)
      throws IOException {
    writeVarInt(out, table.size());
    for (String s : table.keySet()) writeUtf8(out, s);
  }

  private static int internString(LinkedHashMap<String, Integer> table, String s) {
    if (s == null) s = "";
    Integer idx = table.get(s);
    if (idx != null) return idx;
    int newIdx = table.size();
    table.put(s, newIdx);
    return newIdx;
  }

  private static List<String> keysOf(JSONObject json) {
    List<String> keys = new ArrayList<>();
    if (json == null) return keys;
    Iterator<String> it = json.keys();
    while (it.hasNext()) keys.add(it.next());
    return keys;
  }

  private static JSONObject optObject(JSONObject parent, String key) {
    JSONObject child = parent != null ? parent.optJSONObject(key) : null;
    return child != null ? child : new JSONObject();
  }

  private static long parseLongSafe(String s) {
    if (s == null || s.isEmpty()) return 0L;
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      return 0L;
    }
  }

  private static long parseTimeSafe(SimpleDateFormat fmt, String s) {
    if (s == null || s.isEmpty()) return 0L;
    try {
      Date d = fmt.parse(s);
      return d != null ? d.getTime() : 0L;
    } catch (Throwable t) {
      return 0L;
    }
  }

  private static String formatTime(SimpleDateFormat fmt, long ms) {
    return ms > 0 ? fmt.format(new Date(ms)) : "";
  }

  private static String uriToDisplayPath(Uri uri) {
    if (uri == null) return null;
    try {
      String decoded = Uri.decode(uri.toString());
      if (decoded.contains("/tree/primary:")) {
        String path =
            decoded.substring(decoded.indexOf("/tree/primary:") + "/tree/primary:".length());
        if (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        return "/sdcard/" + path;
      }
      String docId = DocumentsContract.getTreeDocumentId(uri);
      if (docId != null && docId.contains(":")) {
        return "Internal:/" + docId.substring(docId.indexOf(":") + 1);
      }
      return Uri.decode(uri.getLastPathSegment());
    } catch (Throwable ignored) {
    }
    return uri.getLastPathSegment();
  }
}
