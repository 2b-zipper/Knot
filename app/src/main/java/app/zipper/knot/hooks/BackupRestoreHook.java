package app.zipper.knot.hooks;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import androidx.documentfile.provider.DocumentFile;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.RestartActivity;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class BackupRestoreHook {

  private static final ExecutorService syncExecutor = Executors.newSingleThreadExecutor();
  private static final Handler uiHandler = new Handler(Looper.getMainLooper());

  private static final List<String> DB_NAMES = Arrays.asList("naver_line", "contact", "square");
  private static final String[] DB_SUFFIXES = {"", "-wal"};
  private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};
  private static final String MARKER_ENTRY = "knot-backup-v1";
  private static final String FTS_REBUILD_MARKER = ".knot_fts_rebuild_pending";
  private static final int COPY_BUFFER_SIZE = 64 * 1024;
  private static final AtomicBoolean ftsRebuildTriggered = new AtomicBoolean();

  public static void runBackup(Context context) {
    final ProgressDialog pd =
        createSyncProgress(context, ModuleResources.get(R.string.restore_preparing));
    pd.show();
    LineTheme.applyDialogColors(pd, context);

    syncExecutor.execute(
        () -> {
          final boolean result = executeKnotBackup(context);
          uiHandler.post(
              () -> {
                dismissSilently(pd);
                if (isActivityGone(context)) return;
                notifySyncResult(
                    context,
                    result,
                    ModuleResources.get(R.string.backup_success),
                    ModuleResources.get(R.string.backup_error));
              });
        });
  }

  public static void runRestore(Context context, File backupFile) {
    final ProgressDialog pd =
        createSyncProgress(context, ModuleResources.get(R.string.restore_processing));
    pd.show();
    LineTheme.applyDialogColors(pd, context);

    syncExecutor.execute(
        () -> {
          final boolean result = executeFullRestore(context, backupFile);
          uiHandler.post(
              () -> {
                try {
                  dismissSilently(pd);
                  if (isActivityGone(context)) return;
                  if (result) {
                    LineTheme.applyDialogColors(
                        new AlertDialog.Builder(context, LineTheme.dialogTheme(context))
                            .setTitle(ModuleResources.get(R.string.restore_success))
                            .setMessage(ModuleResources.get(R.string.manager_restart_required))
                            .setPositiveButton(
                                ModuleResources.get(R.string.restart_ok),
                                (d, w) -> {
                                  RestartActivity.requestRestart(context);
                                  android.os.Process.killProcess(android.os.Process.myPid());
                                })
                            .setCancelable(false)
                            .show(),
                        context);
                  } else {
                    notifySyncResult(
                        context,
                        false,
                        ModuleResources.get(R.string.restore_success),
                        ModuleResources.get(R.string.restore_error));
                  }
                } catch (Throwable t) {
                  Knot.log("Knot: BackupRestoreHook dialog failed: " + t);
                } finally {
                  if (backupFile.getName().startsWith("knot_restore_")) {
                    backupFile.delete();
                  }
                }
              });
        });
  }

  private static void dismissSilently(ProgressDialog pd) {
    try {
      if (pd != null && pd.isShowing()) pd.dismiss();
    } catch (Throwable ignored) {
    }
  }

  private static boolean isActivityGone(Context context) {
    Context c = context;
    while (c instanceof ContextWrapper) {
      if (c instanceof Activity) {
        Activity a = (Activity) c;
        return a.isFinishing() || a.isDestroyed();
      }
      c = ((ContextWrapper) c).getBaseContext();
    }
    return false;
  }

  private static boolean executeKnotBackup(Context context) {
    DocumentFile outFile = null;
    try {
      String dirUriStr = SettingsStore.getSettingsDirUri();
      if (dirUriStr == null) return false;

      DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(dirUriStr));
      if (root == null || !root.canWrite()) {
        Knot.log("Knot: BackupRestore: Cannot access backup directory: " + dirUriStr);
        return false;
      }

      File mainDb = context.getDatabasePath("naver_line");
      if (!mainDb.exists()) {
        Knot.log("Knot: BackupRestore: Source database not found");
        return false;
      }

      String stamp =
          new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
      DocumentFile knotFolder = ensureSubDir(root, "KnotBackup");
      if (knotFolder == null) return false;

      outFile = knotFolder.createFile("application/octet-stream", "Knot_" + stamp + ".knotbak");
      if (outFile == null) return false;

      writeBackupZip(context, outFile.getUri());
      return true;
    } catch (Exception e) {
      Knot.log("Knot: BackupRestore: Backup failed", e);
      if (outFile != null) safeDelete(outFile);
      return false;
    }
  }

  private static void writeBackupZip(Context context, Uri dst) throws IOException {
    try (OutputStream raw = context.getContentResolver().openOutputStream(dst);
        ZipOutputStream zip = new ZipOutputStream(raw)) {

      zip.putNextEntry(new ZipEntry(MARKER_ENTRY));
      zip.closeEntry();

      for (String dbName : DB_NAMES) {
        File baseDb = context.getDatabasePath(dbName);
        for (String suffix : DB_SUFFIXES) {
          File f = new File(baseDb.getPath() + suffix);
          if (f.isFile()) {
            writeFileEntry(zip, dbName + ".db" + suffix, f);
          }
        }
      }
    }
  }

  private static void writeFileEntry(ZipOutputStream zip, String name, File file)
      throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    try (FileInputStream in = new FileInputStream(file)) {
      copyStream(in, zip);
    }
    zip.closeEntry();
  }

  private static boolean executeFullRestore(Context context, File srcFile) {
    return isZipFile(srcFile) ? restoreFromZip(context, srcFile) : restoreLegacy(context, srcFile);
  }

  private static boolean restoreFromZip(Context context, File srcFile) {
    try (ZipFile zip = new ZipFile(srcFile)) {
      if (zip.getEntry(MARKER_ENTRY) == null) {
        Knot.log("Knot: BackupRestore: Restore failed: not a Knot backup");
        return false;
      }

      Set<String> dbsToReplace = new HashSet<>();
      Enumeration<? extends ZipEntry> entries = zip.entries();
      while (entries.hasMoreElements()) {
        String name = entries.nextElement().getName();
        String dbName = matchedDbName(name);
        if (dbName != null && name.equals(dbName + ".db")) {
          dbsToReplace.add(dbName);
        }
      }

      for (String dbName : dbsToReplace) wipeDbFamily(context.getDatabasePath(dbName));
      wipeFtsDatabases(
          context, dbsToReplace.contains("naver_line"), dbsToReplace.contains("square"));

      entries = zip.entries();
      while (entries.hasMoreElements()) {
        ZipEntry e = entries.nextElement();
        if (e.isDirectory() || MARKER_ENTRY.equals(e.getName())) continue;

        String dbName = matchedDbName(e.getName());
        if (dbName == null) {
          Knot.log("Knot: BackupRestore: Skipping unknown entry: " + e.getName());
          continue;
        }

        File baseDb = context.getDatabasePath(dbName);
        File target = new File(baseDb.getPath() + e.getName().substring((dbName + ".db").length()));
        try (InputStream in = zip.getInputStream(e);
            OutputStream out = new FileOutputStream(target)) {
          copyStream(in, out);
        }
      }
      return true;
    } catch (Exception e) {
      Knot.log("Knot: BackupRestore: Zip restore failed", e);
      return false;
    }
  }

  private static boolean restoreLegacy(Context context, File srcFile) {
    try (SQLiteDatabase check =
        SQLiteDatabase.openDatabase(
            srcFile.getAbsolutePath(),
            null,
            SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS)) {
    } catch (Exception e) {
      Knot.log("Knot: BackupRestore: Restore failed: Invalid database file", e);
      return false;
    }

    File localDb = context.getDatabasePath("naver_line");
    try {
      wipeDbFamily(localDb);
      wipeFtsDatabases(context, true, false);
      try (InputStream in = new FileInputStream(srcFile);
          OutputStream out = new FileOutputStream(localDb)) {
        copyStream(in, out);
      }
      return true;
    } catch (Exception e) {
      Knot.log("Knot: BackupRestore: Legacy restore failed", e);
      return false;
    }
  }

  private static String matchedDbName(String entryName) {
    for (String name : DB_NAMES) {
      for (String suffix : DB_SUFFIXES) {
        if (entryName.equals(name + ".db" + suffix)) return name;
      }
    }
    return null;
  }

  private static void wipeDbFamily(File baseDb) {
    baseDb.delete();
    new File(baseDb.getPath() + "-wal").delete();
    new File(baseDb.getPath() + "-shm").delete();
  }

  // LINE's FTS sync worker never reconciles chat_id mismatches for surviving rowids,
  // so restoring chat_history without clearing FTS files causes cross-chat search hits.
  private static void wipeFtsDatabases(Context context, boolean wipeNormal, boolean wipeSquare) {
    if (!wipeNormal && !wipeSquare) return;
    File dbDir = context.getDatabasePath("naver_line").getParentFile();
    if (dbDir == null || !dbDir.isDirectory()) return;
    File[] files = dbDir.listFiles();
    if (files == null) return;
    for (File f : files) {
      if (!f.isFile()) continue;
      String name = f.getName();
      if (!name.contains("full_text_search_message")) continue;
      boolean isSquareFts = name.contains("_square");
      if ((isSquareFts && wipeSquare) || (!isSquareFts && wipeNormal)) {
        if (f.delete()) {
          Knot.log("Knot: BackupRestore: Deleted stale FTS file " + name);
        }
      }
    }
    // Synchronous marker survives Process.killProcess on restore restart confirmation.
    markFtsRebuildPending(dbDir);
  }

  private static void markFtsRebuildPending(File dbDir) {
    File marker = new File(dbDir, FTS_REBUILD_MARKER);
    try {
      marker.createNewFile();
    } catch (IOException e) {
      Knot.log("Knot: BackupRestore: Failed to mark FTS rebuild: " + e);
    }
  }

  private static File ftsRebuildMarker(Context context) {
    File dbDir = context.getDatabasePath("naver_line").getParentFile();
    return dbDir != null ? new File(dbDir, FTS_REBUILD_MARKER) : null;
  }

  static void runPendingFtsRebuildIfNeeded(Context context, ClassLoader classLoader) {
    if (context == null || !context.getPackageName().equals(Knot.processName)) return;
    File marker = ftsRebuildMarker(context);
    if (marker == null || !marker.isFile()) return;
    if (triggerFtsRebuildOnce(context, classLoader)) marker.delete();
  }

  static boolean triggerFtsRebuildOnce(Context context, ClassLoader classLoader) {
    if (!ftsRebuildTriggered.compareAndSet(false, true)) return true;
    if (triggerFtsRebuild(context, classLoader)) return true;
    ftsRebuildTriggered.set(false);
    return false;
  }

  private static boolean triggerFtsRebuild(Context context, ClassLoader classLoader) {
    if (context == null) return false;
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null
        || cfg.chat.ftsWorkerSchedulerClass.isEmpty()
        || cfg.chat.methodScheduleFtsWorker.isEmpty()) {
      return false;
    }
    try {
      Context appCtx = context.getApplicationContext();
      if (appCtx == null) appCtx = context;
      Class<?> cls = Reflect.findClass(cfg.chat.ftsWorkerSchedulerClass, classLoader);
      Object scheduler = Reflect.findConstructorExact(cls, Context.class).newInstance(appCtx);
      Reflect.findMethodExact(cls, cfg.chat.methodScheduleFtsWorker, boolean.class)
          .invoke(scheduler, Boolean.TRUE);
      Knot.log(
          "Knot: Scheduled immediate FTS rebuild via "
              + cfg.chat.ftsWorkerSchedulerClass
              + "#"
              + cfg.chat.methodScheduleFtsWorker);
      return true;
    } catch (Throwable t) {
      Knot.log("Knot: Failed to schedule FTS rebuild: " + t);
      return false;
    }
  }

  private static boolean isZipFile(File file) {
    if (file == null || !file.exists() || file.length() < ZIP_MAGIC.length) return false;
    try (FileInputStream in = new FileInputStream(file)) {
      byte[] header = new byte[ZIP_MAGIC.length];
      return in.read(header) == ZIP_MAGIC.length && Arrays.equals(header, ZIP_MAGIC);
    } catch (Throwable t) {
      return false;
    }
  }

  private static void copyStream(InputStream in, OutputStream out) throws IOException {
    byte[] buf = new byte[COPY_BUFFER_SIZE];
    int n;
    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
  }

  private static DocumentFile ensureSubDir(DocumentFile parent, String name) {
    DocumentFile dir = parent.findFile(name);
    return (dir != null && dir.isDirectory()) ? dir : parent.createDirectory(name);
  }

  private static void safeDelete(DocumentFile file) {
    try {
      file.delete();
    } catch (Throwable ignored) {
    }
  }

  private static ProgressDialog createSyncProgress(Context context, String text) {
    ProgressDialog pd = new ProgressDialog(context, LineTheme.dialogTheme(context));
    pd.setMessage(text);
    pd.setCancelable(false);
    return pd;
  }

  private static void notifySyncResult(Context context, boolean success, String sMsg, String eMsg) {
    Toast.makeText(context, success ? sMsg : eMsg, Toast.LENGTH_LONG).show();
  }
}
