package app.zipper.knot.ui.settings;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.widget.Toast;
import androidx.documentfile.provider.DocumentFile;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.hooks.BackupRestoreHook;
import app.zipper.knot.utils.FontFileUtil;
import app.zipper.knot.utils.ModuleResources;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SettingsFilePickers {

  private static final int PICK_DIRECTORY_CODE = 0x4C58;
  private static final int PICK_FONT_CODE = 0x4C59;
  private static final int PICK_RESTORE_DB_CODE = 0x4C5A;
  private static final int PICK_RINGTONE_CODE = 0x4C5B;

  private static final String FONT_NAME_KEY = "custom_font_name";
  private static final String RINGTONE_NAME_KEY = "custom_ringtone_name";
  private static final String FONT_FILE = "knot_custom_font.ttf";
  private static final String RINGTONE_FILE = "knot_custom_ringtone";

  private static String cachedFontPath;
  private static long cachedFontModified;
  private static long cachedFontLength;
  private static Typeface cachedFontTypeface;
  private static final AtomicBoolean restorePickerPending = new AtomicBoolean();

  private SettingsFilePickers() {}

  public static boolean consumeResult(Activity host, int requestCode, int resultCode, Intent data) {
    if (requestCode != PICK_DIRECTORY_CODE
        && requestCode != PICK_FONT_CODE
        && requestCode != PICK_RESTORE_DB_CODE
        && requestCode != PICK_RINGTONE_CODE) {
      return false;
    }
    Uri uri = resultCode == Activity.RESULT_OK && data != null ? data.getData() : null;
    if (uri == null) return true;

    if (requestCode == PICK_DIRECTORY_CODE) {
      onDirectoryPicked(host, uri);
    } else if (requestCode == PICK_FONT_CODE) {
      onFontPicked(host, uri);
    } else if (requestCode == PICK_RINGTONE_CODE) {
      onRingtonePicked(host, uri);
    } else {
      new Thread(() -> prepareRestoreDb(host, uri)).start();
    }
    return true;
  }

  public static void openFolderPicker(Context ctx) {
    showStorageChooser(
        ctx,
        () -> launchPicker(ctx, createFolderPickerIntent(), PICK_DIRECTORY_CODE),
        KnotSettingsDialog::notifyConfigChanged);
  }

  /**
   * Lets the user either pick a SAF folder or use the app's own folder. The latter works where the
   * system folder picker cannot reach the storage in use (e.g. HyperOS dual-app user 999).
   */
  public static void showStorageChooser(Context ctx, Runnable pickFolder, Runnable onLocalApplied) {
    SettingsDialogs.showActions(
        ctx,
        ModuleResources.get(R.string.storage_choice_title),
        new String[] {
          ModuleResources.get(R.string.storage_choice_pick),
          ModuleResources.get(R.string.storage_choice_local)
        },
        null,
        which -> {
          if (which == 0) {
            pickFolder.run();
            return;
          }
          SettingsStore.useLocalStorage();
          SettingsStore.load(Main.options);
          ModuleResources.invalidate();
          onLocalApplied.run();
        });
  }

  public static Intent createFolderPickerIntent() {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
    intent.addFlags(
        Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    Uri initialUri = currentFolderUri();
    if (initialUri != null) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri);
    return intent;
  }

  private static Uri currentFolderUri() {
    String dirUriStr = SettingsStore.getSettingsDirUri();
    if (dirUriStr == null) return null;
    try {
      Uri treeUri = Uri.parse(dirUriStr);
      String treeId = DocumentsContract.getTreeDocumentId(treeUri);
      return treeId != null ? DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId) : null;
    } catch (Throwable ignored) {
      return null;
    }
  }

  public static void openFontPicker(Context ctx) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("*/*");
    intent.putExtra(
        Intent.EXTRA_MIME_TYPES,
        new String[] {"font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf"});
    launchPicker(ctx, intent, PICK_FONT_CODE);
  }

  public static void openRingtonePicker(Context ctx) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("audio/*");
    launchPicker(ctx, intent, PICK_RINGTONE_CODE);
  }

  public static void openRestorePicker(Context ctx) {
    Activity host = SettingsViews.activityOf(ctx);
    if (host == null) return;
    if (SettingsStore.getSettingsDirUri() == null) {
      launchPicker(host, createRestorePickerIntent(null), PICK_RESTORE_DB_CODE);
      return;
    }
    if (!restorePickerPending.compareAndSet(false, true)) return;
    Context appCtx = host.getApplicationContext();
    new Thread(
            () -> {
              Uri initialUri = backupFolderUri(appCtx);
              new Handler(Looper.getMainLooper())
                  .post(
                      () -> {
                        restorePickerPending.set(false);
                        if (host.isFinishing() || host.isDestroyed()) return;
                        launchPicker(
                            host, createRestorePickerIntent(initialUri), PICK_RESTORE_DB_CODE);
                      });
            },
            "Knot-RestorePicker")
        .start();
  }

  private static Intent createRestorePickerIntent(Uri initialUri) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("*/*");
    intent.putExtra(Intent.EXTRA_TITLE, "Knot_*.knotbak");
    if (initialUri != null) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri);
    return intent;
  }

  private static void launchPicker(Context ctx, Intent intent, int requestCode) {
    Activity host = SettingsViews.activityOf(ctx);
    if (host == null) return;
    try {
      host.startActivityForResult(intent, requestCode);
    } catch (Throwable t) {
      Knot.log("Knot: Failed to open file picker: " + t.getMessage());
      Toast.makeText(
              ctx.getApplicationContext(),
              ModuleResources.get(R.string.file_picker_unavailable),
              Toast.LENGTH_SHORT)
          .show();
    }
  }

  private static Uri backupFolderUri(Context ctx) {
    try {
      String dirUriStr = SettingsStore.getSettingsDirUri();
      if (dirUriStr == null) return null;

      Uri treeUri = Uri.parse(dirUriStr);
      String treeId = DocumentsContract.getTreeDocumentId(treeUri);
      DocumentFile root = DocumentFile.fromTreeUri(ctx, treeUri);
      DocumentFile backupDir = root == null ? null : root.findFile("KnotBackup");

      String targetId = treeId;
      if (backupDir != null && backupDir.isDirectory()) {
        targetId = treeId + (treeId.endsWith(":") ? "" : "/") + "KnotBackup";
      }
      return DocumentsContract.buildDocumentUriUsingTree(treeUri, targetId);
    } catch (Throwable ignored) {
      return null;
    }
  }

  public static void applyPickedDirectory(Activity host, Uri treeUri, KnotConfig config) {
    try {
      host.getContentResolver()
          .takePersistableUriPermission(
              treeUri,
              Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
    } catch (Throwable ignored) {
    }
    SettingsStore.setSettingsDir(treeUri.toString());
    SettingsStore.load(config);
    // The new directory carries its own settings file, language included
    ModuleResources.invalidate();
  }

  private static void onDirectoryPicked(Activity host, Uri treeUri) {
    applyPickedDirectory(host, treeUri, Main.options);
    KnotSettingsDialog.notifyConfigChanged();
  }

  private static void onFontPicked(Activity host, Uri fontUri) {
    Context appCtx = host.getApplicationContext();
    new Thread(() -> importFont(appCtx, fontUri)).start();
  }

  private static void importFont(Context ctx, Uri fontUri) {
    File out = new File(ctx.getFilesDir(), FONT_FILE);
    File temp = new File(out.getPath() + ".tmp");
    try {
      try (InputStream is = ctx.getContentResolver().openInputStream(fontUri);
          OutputStream os = new FileOutputStream(temp)) {
        if (is == null) throw new IOException("openInputStream returned null");
        copy(is, os);
      }
      String fontName = resolveFontName(ctx, temp, fontUri);
      if (!replaceAndStoreFile(
          temp, out, Main.options.customFontPath.key, FONT_NAME_KEY, fontName)) {
        throw new IOException("settings save failed");
      }
      clearFontCache();
      new Handler(Looper.getMainLooper()).post(KnotSettingsDialog::notifyConfigChanged);
    } catch (Throwable t) {
      Knot.log("Knot: Failed to copy font file: " + t.getMessage());
      postToast(ctx, R.string.file_import_failed);
    } finally {
      temp.delete();
    }
  }

  private static void onRingtonePicked(Activity host, Uri ringtoneUri) {
    Context appCtx = host.getApplicationContext();
    RingtoneEditor.show(
        host,
        ringtoneUri,
        fileBaseName(host, ringtoneUri),
        (encoded, title) -> importRingtone(appCtx, encoded, title));
  }

  private static boolean importRingtone(Context ctx, File encoded, String name) {
    if (Thread.currentThread().isInterrupted()) return false;
    File out = new File(ctx.getFilesDir(), RINGTONE_FILE);
    if (!replaceAndStoreFile(
        encoded, out, Main.options.customRingtonePath.key, RINGTONE_NAME_KEY, name)) {
      return false;
    }
    new Handler(Looper.getMainLooper()).post(KnotSettingsDialog::notifyConfigChanged);
    return true;
  }

  private static boolean replaceAndStoreFile(
      File staged, File out, String pathKey, String nameKey, String displayName) {
    File backup = new File(out.getPath() + ".bak");
    if (backup.exists() && !backup.delete()) return false;
    boolean hadPrevious = out.isFile();
    if (hadPrevious && !out.renameTo(backup)) return false;

    boolean moved = false;
    try {
      moveFile(staged, out);
      moved = true;
      if (!persistFileEntries(pathKey, nameKey, out.getAbsolutePath(), displayName, true)) {
        rollbackFile(out, backup, hadPrevious, moved);
        return false;
      }
      if (hadPrevious) backup.delete();
      return true;
    } catch (Throwable t) {
      Knot.log("Knot: Failed to replace file " + out.getName() + ": " + t.getMessage());
      rollbackFile(out, backup, hadPrevious, moved);
      return false;
    }
  }

  private static void rollbackFile(File out, File backup, boolean hadPrevious, boolean moved) {
    if (moved && out.exists()) out.delete();
    if (hadPrevious && !out.exists()) backup.renameTo(out);
  }

  private static void moveFile(File src, File dst) throws IOException {
    if (src.renameTo(dst)) return;
    try (InputStream is = new FileInputStream(src);
        OutputStream os = new FileOutputStream(dst)) {
      copy(is, os);
    } catch (IOException e) {
      dst.delete();
      throw e;
    }
    src.delete();
  }

  public static String currentRingtoneName() {
    return SettingsStore.getString(RINGTONE_NAME_KEY, "");
  }

  public static void clearFont(Context ctx) {
    if (clearFile(ctx, FONT_FILE, Main.options.customFontPath.key, FONT_NAME_KEY)) {
      clearFontCache();
    }
  }

  public static void clearRingtone(Context ctx) {
    clearFile(ctx, RINGTONE_FILE, Main.options.customRingtonePath.key, RINGTONE_NAME_KEY);
  }

  private static boolean clearFile(Context ctx, String fileName, String pathKey, String nameKey) {
    if (!persistFileEntries(pathKey, nameKey, "", "", false)) {
      postToast(ctx, R.string.settings_save_failed);
      return false;
    }
    File file = new File(ctx.getFilesDir(), fileName);
    if (file.isFile() && !file.delete()) Knot.log("Knot: Failed to delete " + file);
    KnotSettingsDialog.notifyConfigChanged();
    return true;
  }

  private static boolean persistFileEntries(
      String pathKey, String nameKey, String path, String name, boolean sync) {
    Map<String, Object> updates = new LinkedHashMap<>();
    updates.put(pathKey, path);
    updates.put(nameKey, name);
    boolean ok = sync ? SettingsStore.saveAllSync(updates) : SettingsStore.saveAll(updates);
    if (!ok) return false;
    KnotConfig.Item registered = Main.options.find(pathKey);
    if (registered != null) registered.value = path;
    return true;
  }

  public static String currentFontName() {
    String stored = SettingsStore.getString(FONT_NAME_KEY, "");
    if (!stored.isEmpty()) return stored;

    String path = SettingsStore.getString(Main.options.customFontPath.key, "");
    String name = path.isEmpty() ? null : FontFileUtil.readFontName(new File(path));
    if (name == null) return "";

    SettingsStore.save(FONT_NAME_KEY, name);
    return name;
  }

  public static synchronized Typeface currentFontTypeface(String path) {
    if (path == null || path.isEmpty()) return null;
    File file = new File(path);
    if (!file.isFile()) return null;

    long modified = file.lastModified();
    long length = file.length();
    if (path.equals(cachedFontPath)
        && modified == cachedFontModified
        && length == cachedFontLength
        && cachedFontTypeface != null) {
      return cachedFontTypeface;
    }

    try {
      Typeface typeface = Typeface.createFromFile(file);
      if (typeface == null) return null;
      cachedFontPath = path;
      cachedFontModified = modified;
      cachedFontLength = length;
      cachedFontTypeface = typeface;
      return typeface;
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static synchronized void clearFontCache() {
    cachedFontPath = null;
    cachedFontModified = 0L;
    cachedFontLength = 0L;
    cachedFontTypeface = null;
  }

  private static String resolveFontName(Context ctx, File fontFile, Uri fontUri) {
    String name = FontFileUtil.readFontName(fontFile);
    return name != null ? name : fileBaseName(ctx, fontUri);
  }

  private static String fileBaseName(Context ctx, Uri uri) {
    String[] columns = {OpenableColumns.DISPLAY_NAME};
    try (Cursor cursor = ctx.getContentResolver().query(uri, columns, null, null, null)) {
      if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) {
        String name = cursor.getString(0);
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
      }
    } catch (Throwable ignored) {
    }
    return "";
  }

  private static void prepareRestoreDb(Activity host, Uri dbUri) {
    File tempFile = null;
    try {
      tempFile = File.createTempFile("knot_restore_", ".db", host.getCacheDir());
      try (InputStream is = host.getContentResolver().openInputStream(dbUri);
          OutputStream os = new FileOutputStream(tempFile)) {
        if (is == null) throw new IOException("openInputStream returned null");
        copy(is, os);
      }
      final File finalFile = tempFile;
      new Handler(Looper.getMainLooper())
          .post(
              () -> {
                if (host.isFinishing() || host.isDestroyed()) {
                  finalFile.delete();
                  return;
                }
                confirmRestore(host, finalFile);
              });
    } catch (Throwable t) {
      Knot.log("Knot: Failed to prepare restore DB: " + t.getMessage());
      if (tempFile != null) tempFile.delete();
      postToast(host, R.string.restore_error);
    }
  }

  private static void confirmRestore(Activity host, File file) {
    SettingsDialogs.showConfirm(
        host,
        ModuleResources.get(R.string.restore_confirm_title),
        ModuleResources.get(R.string.restore_confirm_msg),
        ModuleResources.get(R.string.settings_yes),
        ModuleResources.get(R.string.settings_cancel),
        true,
        () -> BackupRestoreHook.runRestore(host, file),
        file::delete,
        file::delete);
  }

  private static void postToast(Context ctx, int messageRes) {
    Context appCtx = ctx.getApplicationContext();
    new Handler(Looper.getMainLooper())
        .post(
            () ->
                Toast.makeText(appCtx, ModuleResources.get(messageRes), Toast.LENGTH_SHORT).show());
  }

  private static void copy(InputStream is, OutputStream os) throws IOException {
    byte[] buffer = new byte[8192];
    int len;
    while ((len = is.read(buffer)) != -1) os.write(buffer, 0, len);
  }
}
