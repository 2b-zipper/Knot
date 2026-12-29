package app.zipper.knot.utils;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class LineDBUtils {

  private static final int SQLITE_IN_BATCH_SIZE = 500;
  private static final int ATTACHMENT_IMAGE = 1;
  private static final int ATTACHMENT_VIDEO = 2;
  private static final int ATTACHMENT_AUDIO = 3;
  private static final int ATTACHMENT_STICKER = 7;
  private static final int ATTACHMENT_CONTACT = 13;
  private static final int ATTACHMENT_FILE = 14;
  private static final int ATTACHMENT_LOCATION = 15;
  private static final int ATTACHMENT_POST = 16;
  private static final int ATTACHMENT_EXTIMAGE = 21;

  private static volatile String cachedMyMid;

  public static String resolveMemberName(String mid) {
    if (mid == null) return null;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return null;
      File dbFile = context.getDatabasePath("contact");
      if (dbFile.exists()) {
        SQLiteDatabase db =
            SQLiteDatabase.openDatabase(
                dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
        Cursor cursor =
            db.rawQuery(
                "SELECT coalesce(overridden_name, address_book_name, profile_name) FROM contacts WHERE mid = ?",
                new String[] {mid});
        if (cursor.moveToFirst()) {
          String name = cursor.getString(0);
          cursor.close();
          db.close();
          return name;
        }
        cursor.close();
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: Member name resolution failed: " + t);
    }
    return null;
  }

  public static class ContactRelation {
    public final boolean isFriend;
    public final boolean isBlocked;
    public final String name;

    public ContactRelation(boolean isFriend, boolean isBlocked, String name) {
      this.isFriend = isFriend;
      this.isBlocked = isBlocked;
      this.name = name;
    }
  }

  public static ContactRelation resolveContactRelation(String mid) {
    if (mid == null || mid.isEmpty()) return null;
    try (SQLiteDatabase db = openReadOnlyDatabase("contact")) {
      if (db == null) return null;
      String sql =
          "SELECT friend_type, blocked_detail_type,"
              + " coalesce(overridden_name, address_book_name, profile_name)"
              + " FROM contacts WHERE mid = ? LIMIT 1";
      try (Cursor cursor = db.rawQuery(sql, new String[] {mid})) {
        if (cursor.moveToFirst()) {
          return new ContactRelation(
              cursor.getInt(0) > 0, cursor.getInt(1) > 0, cursor.getString(2));
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: resolveContactRelation failed: " + t);
    }
    return null;
  }

  public static class MemberProfile {
    public final String name;
    public final String picturePath;

    public MemberProfile(String name, String picturePath) {
      this.name = name;
      this.picturePath = picturePath;
    }
  }

  public static Map<String, MemberProfile> resolveMemberProfiles(Collection<String> mids) {
    Map<String, MemberProfile> results = new HashMap<>();
    List<String> ids = collectNonEmptyIds(mids);
    if (ids.isEmpty()) return results;
    try (SQLiteDatabase db = openReadOnlyDatabase("contact")) {
      if (db == null) return results;
      for (int start = 0; start < ids.size(); start += SQLITE_IN_BATCH_SIZE) {
        List<String> batch = ids.subList(start, Math.min(start + SQLITE_IN_BATCH_SIZE, ids.size()));
        String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
        String sql =
            "SELECT mid, coalesce(overridden_name, address_book_name, profile_name),"
                + " coalesce(picture_path, picture_status) FROM contacts WHERE mid IN ("
                + placeholders
                + ")";
        try (Cursor cursor = db.rawQuery(sql, batch.toArray(new String[0]))) {
          while (cursor.moveToNext()) {
            String mid = cursor.getString(0);
            if (mid != null && !mid.isEmpty()) {
              results.put(mid, new MemberProfile(cursor.getString(1), cursor.getString(2)));
            }
          }
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: resolveMemberProfiles failed: " + t);
    }
    return results;
  }

  public static class ContactTimes {
    public Long friendCreated;
    public Long favorite;
    public Long profileUpdated;

    public boolean isEmpty() {
      return friendCreated == null && favorite == null && profileUpdated == null;
    }
  }

  public static ContactTimes getContactTimes(String mid) {
    if (mid == null) return null;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return null;
      File dbFile = context.getDatabasePath("contact");
      if (!dbFile.exists()) return null;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        Cursor cursor =
            db.rawQuery(
                "SELECT friend_created_time_millis, favorite_time_millis,"
                    + " profile_updated_time_millis FROM contacts WHERE mid = ?",
                new String[] {mid});
        try {
          if (!cursor.moveToFirst()) return null;
          ContactTimes t = new ContactTimes();
          t.friendCreated = getNullableLong(cursor, 0);
          t.favorite = getNullableLong(cursor, 1);
          t.profileUpdated = getNullableLong(cursor, 2);
          return t;
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: getContactTimes failed: " + t);
    }
    return null;
  }

  private static Long getNullableLong(Cursor cursor, int index) {
    if (cursor.isNull(index)) return null;
    long value = cursor.getLong(index);
    return value > 0 ? value : null;
  }

  public static String resolveChatName(String chatId) {
    if (chatId == null) return null;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return null;
      File dbFile = context.getDatabasePath("naver_line");
      if (dbFile.exists()) {
        try (SQLiteDatabase db =
            SQLiteDatabase.openDatabase(
                dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
          return resolveChatName(db, chatId);
        }
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  private static String resolveChatName(SQLiteDatabase db, String chatId) {
    if (db == null || chatId == null) return null;
    try (Cursor cursor =
        db.rawQuery(
            "SELECT chat_name FROM chat WHERE chat_id = ? LIMIT 1", new String[] {chatId})) {
      if (cursor.moveToFirst()) return cursor.getString(0);
    } catch (Throwable ignored) {
    }
    return null;
  }

  public static boolean isChatArchived(String chatId) {
    if (chatId == null) return false;
    Context context = Knot.currentApplication();
    if (context == null) return false;
    Boolean archived = queryArchived(context, "naver_line", "chat", "chat_id", chatId);
    if (archived == null) archived = queryOpenChatArchived(context, chatId);
    return archived != null && archived;
  }

  private static Boolean queryOpenChatArchived(Context context, String chatMid) {
    return queryArchived(context, "square", "square_chat", "chat_mid", chatMid);
  }

  public static Set<String> getArchivedChatIds() {
    Set<String> ids = new HashSet<>();
    Context context = Knot.currentApplication();
    if (context == null) return ids;
    addArchivedIds(context, "naver_line", "chat", "chat_id", ids);
    addArchivedIds(context, "square", "square_chat", "chat_mid", ids);
    return ids;
  }

  private static void addArchivedIds(
      Context context, String dbName, String table, String idColumn, Set<String> ids) {
    try {
      File dbFile = context.getDatabasePath(dbName);
      if (!dbFile.exists()) return;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        Cursor cursor =
            db.rawQuery("SELECT " + idColumn + " FROM " + table + " WHERE is_archived = 1", null);
        try {
          while (cursor.moveToNext()) ids.add(cursor.getString(0));
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: getArchivedChatIds failed (" + dbName + "): " + t);
    }
  }

  private static Boolean queryArchived(
      Context context, String dbName, String table, String idColumn, String chatId) {
    try {
      File dbFile = context.getDatabasePath(dbName);
      if (!dbFile.exists()) return null;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        Cursor cursor =
            db.rawQuery(
                "SELECT is_archived FROM " + table + " WHERE " + idColumn + " = ? LIMIT 1",
                new String[] {chatId});
        try {
          // OpenChat also uses 2 (DELETED_ARCHIVED) and 3 (CREATED_ARCHIVED)
          return cursor.moveToFirst() ? cursor.getInt(0) == 1 : null;
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: queryArchived failed (" + dbName + "): " + t);
    }
    return null;
  }

  public static String resolveMessageContent(String serverId) {
    if (serverId == null || serverId.isEmpty()) return null;
    return resolveMessageContents(Collections.singletonList(serverId)).get(serverId);
  }

  public static String resolveMessageContentByLocalId(long localId) {
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return null;
      try (Cursor cursor =
          db.rawQuery(
              "SELECT content, parameter, attachement_type FROM chat_history WHERE id = ? LIMIT 1",
              new String[] {String.valueOf(localId)})) {
        if (cursor.moveToFirst()) return resolveMessageText(cursor, 0, 1, 2);
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  public static Map<String, String> resolveMessageContents(Collection<String> serverIds) {
    Map<String, String> results = new HashMap<>();
    List<String> ids = collectNonEmptyIds(serverIds);
    if (ids.isEmpty()) return results;
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return results;
      for (int start = 0; start < ids.size(); start += SQLITE_IN_BATCH_SIZE) {
        List<String> batch = ids.subList(start, Math.min(start + SQLITE_IN_BATCH_SIZE, ids.size()));
        String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
        String sql =
            "SELECT server_id, content, parameter, attachement_type FROM chat_history"
                + " WHERE server_id IN ("
                + placeholders
                + ")";
        try (Cursor cursor = db.rawQuery(sql, batch.toArray(new String[0]))) {
          while (cursor.moveToNext()) {
            String serverId = cursor.getString(0);
            String text = resolveMessageText(cursor, 1, 2, 3);
            if (serverId != null && text != null && !text.isEmpty()) {
              results.put(serverId, text);
            }
          }
        }
      }
    } catch (Throwable ignored) {
    }
    return results;
  }

  private static SQLiteDatabase openReadOnlyDatabase(String dbName) {
    Context context = Knot.currentApplication();
    if (context == null) return null;
    File dbFile = context.getDatabasePath(dbName);
    if (!dbFile.exists()) return null;
    return SQLiteDatabase.openDatabase(
        dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
  }

  private static List<String> collectNonEmptyIds(Collection<String> serverIds) {
    if (serverIds == null || serverIds.isEmpty()) return Collections.emptyList();
    Set<String> unique = new LinkedHashSet<>();
    for (String id : serverIds) {
      if (id != null && !id.isEmpty()) unique.add(id);
    }
    return unique.isEmpty() ? Collections.emptyList() : new ArrayList<>(unique);
  }

  public static final long SCHEDULED_TIME_UNKNOWN = -1L;

  public static final class ChatScheduledMessages {
    public final long maxServerId;
    public final Map<String, Long> scheduledTimes;

    public ChatScheduledMessages(long maxServerId, Map<String, Long> scheduledTimes) {
      this.maxServerId = maxServerId;
      this.scheduledTimes = scheduledTimes;
    }
  }

  public static ChatScheduledMessages loadChatScheduledMessages(String chatId) {
    if (isEmpty(chatId)) return null;
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return null;
      long maxServerId = queryMaxServerId(db, chatId);

      Map<String, Long> scheduled = new HashMap<>();
      try (Cursor cursor =
          db.rawQuery(
              "SELECT server_id, created_time, parameter FROM chat_history"
                  + " WHERE chat_id = ? AND parameter LIKE '%SCHEDULED_MESSAGE_ID%'",
              new String[] {chatId})) {
        while (cursor.moveToNext()) {
          String serverId = cursor.getString(0);
          if (isEmpty(serverId)) continue;
          String scheduledId = extractParameterValue(cursor.getString(2), "SCHEDULED_MESSAGE_ID");
          if (isEmpty(scheduledId)) continue;
          long createdTimeMs = cursor.getLong(1);
          scheduled.put(serverId, estimateScheduledTimeMs(serverId, createdTimeMs, scheduledId));
        }
      }
      return new ChatScheduledMessages(maxServerId, scheduled);
    } catch (Throwable t) {
      Knot.log("Knot: loadChatScheduledMessages failed: " + t);
      return null;
    }
  }

  public static Long resolveScheduledTimeMs(String serverId) {
    if (isEmpty(serverId)) return null;
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return null;
      try (Cursor cursor =
          db.rawQuery(
              "SELECT created_time, parameter FROM chat_history WHERE server_id = ? LIMIT 1",
              new String[] {serverId})) {
        if (!cursor.moveToFirst()) return null;
        String scheduledId = extractParameterValue(cursor.getString(1), "SCHEDULED_MESSAGE_ID");
        if (isEmpty(scheduledId)) return null;
        return estimateScheduledTimeMs(serverId, cursor.getLong(0), scheduledId);
      }
    } catch (Throwable t) {
      Knot.log("Knot: resolveScheduledTimeMs failed: " + t);
      return null;
    }
  }

  // LINE encodes a 10ms timestamp counter in the upper bits (id >> 24) of both IDs.
  private static long estimateScheduledTimeMs(
      String serverIdStr, long createdTimeMs, String scheduledIdStr) {
    try {
      long serverId = Long.parseLong(serverIdStr);
      long scheduledId = Long.parseLong(scheduledIdStr);
      if (serverId <= 0 || scheduledId <= 0 || createdTimeMs <= 0 || serverId <= scheduledId) {
        return SCHEDULED_TIME_UNKNOWN;
      }
      long deltaMs = ((serverId >> 24) - (scheduledId >> 24)) * 10L;
      long estimated = createdTimeMs - deltaMs;
      return estimated > 0 ? estimated : SCHEDULED_TIME_UNKNOWN;
    } catch (NumberFormatException ignored) {
      return SCHEDULED_TIME_UNKNOWN;
    }
  }

  public static final class ChatMuteMessages {
    public final long maxServerId;
    public final Set<String> muteMessageIds;

    public ChatMuteMessages(long maxServerId, Set<String> muteMessageIds) {
      this.maxServerId = maxServerId;
      this.muteMessageIds = muteMessageIds;
    }
  }

  public static ChatMuteMessages loadChatMuteMessages(String chatId) {
    if (isEmpty(chatId)) return null;
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return null;
      long maxServerId = queryMaxServerId(db, chatId);

      Set<String> muteIds = new HashSet<>();
      try (Cursor cursor =
          db.rawQuery(
              "SELECT server_id, parameter FROM chat_history"
                  + " WHERE chat_id = ? AND type = 1"
                  + " AND (parameter LIKE '%NOTIFICATION_DISABLED' || char(9) || 'true%'"
                  + " OR parameter LIKE '%PREMIUM_MUTE_MESSAGE' || char(9) || 'true%')",
              new String[] {chatId})) {
        while (cursor.moveToNext()) {
          String serverId = cursor.getString(0);
          if (!isEmpty(serverId) && isMuteMessageParameter(cursor.getString(1))) {
            muteIds.add(serverId);
          }
        }
      }
      return new ChatMuteMessages(maxServerId, muteIds);
    } catch (Throwable t) {
      Knot.log("Knot: loadChatMuteMessages failed: " + t);
      return null;
    }
  }

  public static boolean isMuteMessage(String serverId) {
    if (isEmpty(serverId)) return false;
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return false;
      try (Cursor cursor =
          db.rawQuery(
              "SELECT type, parameter FROM chat_history WHERE server_id = ? LIMIT 1",
              new String[] {serverId})) {
        if (!cursor.moveToFirst()) return false;
        return cursor.getInt(0) == 1 && isMuteMessageParameter(cursor.getString(1));
      }
    } catch (Throwable t) {
      Knot.log("Knot: isMuteMessage failed: " + t);
      return false;
    }
  }

  private static long queryMaxServerId(SQLiteDatabase db, String chatId) {
    try (Cursor cursor =
        db.rawQuery(
            "SELECT MAX(CAST(server_id AS INTEGER)) FROM chat_history"
                + " WHERE chat_id = ? AND server_id IS NOT NULL AND server_id != ''",
            new String[] {chatId})) {
      return cursor.moveToFirst() && !cursor.isNull(0) ? cursor.getLong(0) : 0L;
    }
  }

  private static boolean isMuteMessageParameter(String parameter) {
    return "true".equals(extractParameterValue(parameter, "NOTIFICATION_DISABLED"))
        || "true".equals(extractParameterValue(parameter, "PREMIUM_MUTE_MESSAGE"));
  }

  public static long resolveMessageCreatedTime(String serverId) {
    if (serverId == null) return 0L;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return 0L;
      File dbFile = context.getDatabasePath("naver_line");
      if (dbFile.exists()) {
        try (SQLiteDatabase db =
                SQLiteDatabase.openDatabase(
                    dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            Cursor cursor =
                db.rawQuery(
                    "SELECT created_time FROM chat_history WHERE server_id = ? LIMIT 1",
                    new String[] {serverId})) {
          if (cursor.moveToFirst()) return cursor.getLong(0);
        }
      }
    } catch (Throwable ignored) {
    }
    return 0L;
  }

  public static long resolveLocalMessageId(String serverId) {
    if (serverId == null) return -1L;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return -1L;
      File dbFile = context.getDatabasePath("naver_line");
      if (dbFile.exists()) {
        SQLiteDatabase db =
            SQLiteDatabase.openDatabase(
                dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
        Cursor cursor =
            db.rawQuery("SELECT id FROM chat_history WHERE server_id = ?", new String[] {serverId});
        long localId = -1L;
        if (cursor.moveToFirst()) {
          localId = cursor.getLong(0);
        }
        cursor.close();
        db.close();
        return localId;
      }
    } catch (Throwable ignored) {
    }
    return -1L;
  }

  public static String resolveChatIdByServerId(String serverId) {
    if (serverId == null) return null;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return null;
      File dbFile = context.getDatabasePath("naver_line");
      if (!dbFile.exists()) return null;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        Cursor cursor =
            db.rawQuery(
                "SELECT chat_id FROM chat_history WHERE server_id = ? LIMIT 1",
                new String[] {serverId});
        try {
          return cursor.moveToFirst() ? cursor.getString(0) : null;
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: resolveChatIdByServerId failed: " + t);
    }
    return null;
  }

  public static boolean isOwnMessage(String serverId) {
    if (serverId == null) return false;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return false;
      String myMid = getMyMid();
      File dbFile = context.getDatabasePath("naver_line");
      if (!dbFile.exists()) return false;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        Cursor cursor =
            db.rawQuery(
                "SELECT from_mid FROM chat_history WHERE server_id = ? LIMIT 1",
                new String[] {serverId});
        try {
          // Messages you sent yourself have a NULL from_mid
          if (!cursor.moveToFirst()) return false;
          if (cursor.isNull(0)) return true;
          String fromMid = cursor.getString(0);
          return fromMid.isEmpty() || fromMid.equals(myMid);
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: isOwnMessage failed: " + t);
    }
    return false;
  }

  private static String resolveMessageText(
      Cursor cursor, int contentCol, int paramCol, int attachmentTypeCol) {
    int attachmentType = cursor.isNull(attachmentTypeCol) ? 0 : cursor.getInt(attachmentTypeCol);
    return resolveMessageText(
        cursor.getString(contentCol), cursor.getString(paramCol), attachmentType);
  }

  public static String resolveMessageText(String content, String parameter) {
    return resolveMessageText(content, parameter, 0);
  }

  public static boolean isUnresolvedContent(String content) {
    return content == null
        || content.trim().isEmpty()
        || "null".equals(content)
        || "POSTNOTIFICATION".equals(content);
  }

  public static String resolveMessageText(String content, String parameter, int attachmentType) {
    if (attachmentType == ATTACHMENT_POST || "POSTNOTIFICATION".equals(content)) {
      return resolvePostNotificationLabel(content, parameter);
    }
    if (!isUnresolvedContent(content)) {
      return content;
    }
    String byType = resolveAttachmentLabel(attachmentType, parameter);
    if (byType != null) return byType;
    return resolveParameterLabel(parameter);
  }

  private static String resolvePostNotificationLabel(String content, String parameter) {
    String albumName = extractParameterValue(parameter, "albumName");
    String serviceType = extractParameterValue(parameter, "serviceType");
    String serviceName = extractParameterValue(parameter, "serviceName");
    if (albumName != null || "AB".equals(serviceType) || "Album".equalsIgnoreCase(serviceName)) {
      String label = ModuleResources.get(R.string.msg_album);
      return albumName != null ? label + " " + albumName : label;
    }
    String postText = extractParameterValue(parameter, "text");
    if (postText == null && !isUnresolvedContent(content)) {
      postText = content;
    }
    String label = ModuleResources.get(R.string.msg_post);
    return postText != null ? label + " " + postText : label;
  }

  private static String resolveAttachmentLabel(int attachmentType, String parameter) {
    switch (attachmentType) {
      case ATTACHMENT_IMAGE:
      case ATTACHMENT_EXTIMAGE:
        return ModuleResources.get(R.string.msg_image);
      case ATTACHMENT_VIDEO:
        return ModuleResources.get(R.string.msg_video);
      case ATTACHMENT_AUDIO:
        return ModuleResources.get(R.string.msg_audio);
      case ATTACHMENT_STICKER:
        return parameter != null && parameter.contains("CSSTKID")
            ? ModuleResources.get(R.string.msg_combination_sticker)
            : ModuleResources.get(R.string.msg_sticker);
      case ATTACHMENT_CONTACT:
        return ModuleResources.get(R.string.msg_contact);
      case ATTACHMENT_FILE:
        return ModuleResources.get(R.string.msg_file);
      case ATTACHMENT_LOCATION:
        return ModuleResources.get(R.string.msg_location);
      default:
        return null;
    }
  }

  private static String resolveParameterLabel(String parameter) {
    if (parameter == null) return null;
    if (parameter.contains("CSSTKID")) {
      return ModuleResources.get(R.string.msg_combination_sticker);
    }
    if (parameter.contains("STKPKGID") || parameter.contains("STKID")) {
      return ModuleResources.get(R.string.msg_sticker);
    }
    if (parameter.contains("IMAGE") || parameter.contains("image")) {
      return ModuleResources.get(R.string.msg_image);
    }
    if (parameter.contains("VIDEO") || parameter.contains("video")) {
      return ModuleResources.get(R.string.msg_video);
    }
    if (parameter.contains("FILE") || parameter.contains("file")) {
      return ModuleResources.get(R.string.msg_file);
    }
    if (parameter.contains("LOCATION") || parameter.contains("location")) {
      return ModuleResources.get(R.string.msg_location);
    }
    return extractParameterValue(parameter, "ALT_TEXT");
  }

  private static String extractParameterValue(String parameter, String key) {
    if (parameter == null || parameter.isEmpty()) return null;
    String[] parts = parameter.split("\t");
    for (int i = 0; i + 1 < parts.length; i += 2) {
      if (key.equals(parts[i]) && !parts[i + 1].isEmpty()) {
        return parts[i + 1];
      }
    }
    return null;
  }

  public static String getMyMid() {
    if (cachedMyMid != null) return cachedMyMid;
    try {
      Object profile = obtainMyProfileObject();
      if (profile == null) return null;
      LineVersion.Config cfg = LineVersion.get();
      if (cfg == null || cfg.profile.fieldMid.isEmpty()) return null;
      String mid = (String) Reflect.getObjectField(profile, cfg.profile.fieldMid);
      if (mid != null && mid.startsWith("u")) {
        cachedMyMid = mid;
        return mid;
      }
    } catch (Throwable t) {
      Knot.log("Knot: Error in getMyMid: " + t.getMessage());
    }
    return null;
  }

  public static MemberProfile getMyProfile() {
    try {
      Object profile = obtainMyProfileObject();
      LineVersion.Config cfg = LineVersion.get();
      if (profile == null || cfg == null) return null;
      String name = readStringField(profile, cfg.profile.fieldName);
      String picturePath =
          firstNonEmpty(
              readStringField(profile, cfg.profile.fieldPicturePath),
              readStringField(profile, cfg.profile.fieldPictureStatus));
      if (isEmpty(name) && isEmpty(picturePath)) return null;
      return new MemberProfile(name, picturePath);
    } catch (Throwable t) {
      Knot.log("Knot: Error in getMyProfile: " + t.getMessage());
      return null;
    }
  }

  private static Object obtainMyProfileObject() {
    try {
      Context context = Knot.currentApplication();
      LineVersion.Config cfg = LineVersion.get();
      if (context == null
          || cfg == null
          || isEmpty(cfg.services.locatorClass)
          || isEmpty(cfg.services.methodLocate)
          || isEmpty(cfg.profile.h13baClass)
          || isEmpty(cfg.profile.fieldH3)
          || isEmpty(cfg.profile.methodGetProfile)) {
        return null;
      }
      ClassLoader cl = context.getClassLoader();
      Class<?> locator = Reflect.findClass(cfg.services.locatorClass, cl);
      Class<?> h13ba = Reflect.findClass(cfg.profile.h13baClass, cl);
      Object h3 = Reflect.getStaticObjectField(h13ba, cfg.profile.fieldH3);
      if (h3 == null) return null;
      Object profileManager =
          Reflect.callStaticMethod(locator, cfg.services.methodLocate, context, h3);
      if (profileManager == null) return null;
      return Reflect.callMethod(profileManager, cfg.profile.methodGetProfile);
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static boolean isEmpty(String s) {
    return s == null || s.isEmpty();
  }

  private static String firstNonEmpty(String primary, String fallback) {
    return !isEmpty(primary) ? primary : fallback;
  }

  private static String readStringField(Object target, String fieldName) {
    if (target == null || isEmpty(fieldName)) return null;
    Object value = Reflect.getObjectField(target, fieldName);
    return value instanceof String ? (String) value : null;
  }

  public static class MemberInfo {
    public final String mid;
    public final String name;

    public MemberInfo(String mid, String name) {
      this.mid = mid;
      this.name = name;
    }
  }

  public static List<MessageRecord> searchMessagesByMember(
      String chatId, String senderMid, String keyword) {
    List<MessageRecord> results = new ArrayList<>();
    try {
      Context context = Knot.currentApplication();
      if (context == null) return results;
      File dbFile = context.getDatabasePath("naver_line");
      if (!dbFile.exists()) return results;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        SimpleDateFormat fmt = new SimpleDateFormat("MM/dd HH:mm", Locale.getDefault());
        String sql;
        String[] args;
        if (keyword == null || keyword.isEmpty()) {
          sql =
              "SELECT server_id, content, parameter, created_time, attachement_type"
                  + " FROM chat_history WHERE chat_id = ? AND from_mid = ?"
                  + " ORDER BY created_time DESC LIMIT 200";
          args = new String[] {chatId, senderMid};
        } else {
          sql =
              "SELECT server_id, content, parameter, created_time, attachement_type"
                  + " FROM chat_history WHERE chat_id = ? AND from_mid = ? AND content LIKE ?"
                  + " ORDER BY created_time DESC LIMIT 100";
          args = new String[] {chatId, senderMid, "%" + keyword + "%"};
        }
        Cursor cursor = db.rawQuery(sql, args);
        try {
          while (cursor.moveToNext()) {
            String text = resolveMessageText(cursor, 1, 2, 4);
            if (text == null || text.isEmpty()) continue;
            String ts = fmt.format(new Date(cursor.getLong(3)));
            results.add(
                new MessageRecord(cursor.getString(0), text, senderMid, null, chatId, null, ts));
          }
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: searchMessagesByMember failed: " + t);
    }
    return results;
  }

  public static List<MemberInfo> getChatMembers(String chatId) {
    List<MemberInfo> results = new ArrayList<>();
    if (chatId == null) return results;
    try {
      Context context = Knot.currentApplication();
      if (context == null) return results;
      File dbFile = context.getDatabasePath("naver_line");
      if (!dbFile.exists()) return results;
      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
      try {
        Cursor cursor =
            db.rawQuery(
                "SELECT from_mid FROM chat_history"
                    + " WHERE chat_id = ? AND from_mid IS NOT NULL"
                    + " GROUP BY from_mid ORDER BY MAX(created_time) DESC",
                new String[] {chatId});
        try {
          while (cursor.moveToNext()) {
            String mid = cursor.getString(0);
            String name = resolveMemberName(mid);
            results.add(new MemberInfo(mid, name != null ? name : mid));
          }
        } finally {
          cursor.close();
        }
        String myMid = getMyMid();
        if (myMid != null) {
          boolean alreadyPresent = false;
          for (MemberInfo mi : results) {
            if (myMid.equals(mi.mid)) {
              alreadyPresent = true;
              break;
            }
          }
          if (!alreadyPresent) {
            Cursor selfCursor =
                db.rawQuery(
                    "SELECT COUNT(*) FROM chat_history WHERE chat_id = ? AND from_mid IS NULL",
                    new String[] {chatId});
            try {
              if (selfCursor.moveToFirst() && selfCursor.getLong(0) > 0) {
                String myName = resolveMemberName(myMid);
                results.add(0, new MemberInfo(myMid, myName != null ? myName : myMid));
              }
            } finally {
              selfCursor.close();
            }
          }
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: getChatMembers failed: " + t);
    }
    return results;
  }

  public static class MessageRecord {
    public final String id;
    public final String text;
    public final String senderMid;
    public final String senderName;
    public final String chatId;
    public final String chatName;
    public final String timestamp;

    public MessageRecord(
        String id,
        String text,
        String senderMid,
        String senderName,
        String chatId,
        String chatName,
        String timestamp) {
      this.id = id;
      this.text = text;
      this.senderMid = senderMid;
      this.senderName = senderName;
      this.chatId = chatId;
      this.chatName = chatName;
      this.timestamp = timestamp;
    }
  }

  public static List<MessageRecord> fetchMyMessagesUpTo(
      String targetChatId, long minExclusiveId, long maxInclusiveId, String myMid) {
    List<MessageRecord> results = new ArrayList<>();
    if (targetChatId == null || myMid == null) return results;
    if (maxInclusiveId <= minExclusiveId) return results;

    try {
      Context context = Knot.currentApplication();
      if (context == null) return results;

      File dbFile = context.getDatabasePath("naver_line");
      if (!dbFile.exists()) return results;

      SQLiteDatabase db =
          SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);

      try {
        String sql =
            "SELECT server_id, content, parameter, from_mid, created_time, attachement_type "
                + "FROM chat_history WHERE chat_id = ? "
                + "AND CAST(server_id AS INTEGER) > ? "
                + "AND CAST(server_id AS INTEGER) <= ? "
                + "AND (from_mid = ? OR from_mid IS NULL) "
                + "ORDER BY CAST(server_id AS INTEGER) DESC";

        String[] args =
            new String[] {
              targetChatId, String.valueOf(minExclusiveId), String.valueOf(maxInclusiveId), myMid
            };

        Cursor cursor = db.rawQuery(sql, args);
        try {
          String currentChatName = null;
          String senderName = null;
          SimpleDateFormat dateFormat = null;

          while (cursor.moveToNext()) {
            String mId = cursor.getString(0);
            String fromMid = cursor.getString(3);
            long timeLong = cursor.getLong(4);

            if (fromMid == null) fromMid = myMid;
            if (!fromMid.equals(myMid)) continue;

            if (dateFormat == null) {
              dateFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
              String resolvedChatName = resolveChatName(db, targetChatId);
              currentChatName = resolvedChatName != null ? resolvedChatName : "Unknown";
              String resolvedSenderName = resolveMemberName(myMid);
              senderName = resolvedSenderName != null ? resolvedSenderName : "Unknown";
            }

            String resolvedText = resolveMessageText(cursor, 1, 2, 5);
            String formattedTime = dateFormat.format(new Date(timeLong));

            results.add(
                new MessageRecord(
                    mId,
                    resolvedText != null ? resolvedText : "",
                    fromMid,
                    senderName,
                    targetChatId,
                    currentChatName,
                    formattedTime));
          }
        } finally {
          cursor.close();
        }
      } finally {
        db.close();
      }
    } catch (Throwable t) {
      Knot.log("Knot: Message resolution error: " + t.getMessage());
    }
    return results;
  }

  public static boolean updateReadCountUpTo(String chatId, long targetServerId) {
    if (chatId == null || chatId.isEmpty() || targetServerId <= 0) return false;
    Context context = Knot.currentApplication();
    if (context == null) return false;
    File dbFile = context.getDatabasePath("naver_line");
    if (!dbFile.exists()) return false;

    try (SQLiteDatabase db =
        SQLiteDatabase.openDatabase(
            dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE)) {
      int messageCount;
      int currentReadCount;
      try (Cursor cursor =
          db.rawQuery(
              "SELECT message_count, read_message_count FROM chat WHERE chat_id = ? LIMIT 1",
              new String[] {chatId})) {
        if (!cursor.moveToFirst()) return false;
        messageCount = cursor.getInt(0);
        currentReadCount = cursor.getInt(1);
      }
      if (currentReadCount >= messageCount) return false;

      String myMid = getMyMid();
      boolean hasMid = myMid != null && !myMid.isEmpty();
      String sql =
          "SELECT COUNT(*) FROM chat_history WHERE chat_id = ? AND type = 1"
              + " AND from_mid IS NOT NULL AND from_mid != ''"
              + (hasMid ? " AND from_mid != ?" : "")
              + " AND server_id IS NOT NULL AND server_id != ''"
              + " AND CAST(server_id AS INTEGER) > ?";
      String[] args =
          hasMid
              ? new String[] {chatId, myMid, String.valueOf(targetServerId)}
              : new String[] {chatId, String.valueOf(targetServerId)};
      int remainingUnread = 0;
      try (Cursor cursor = db.rawQuery(sql, args)) {
        if (cursor.moveToFirst()) remainingUnread = cursor.getInt(0);
      }

      int newReadCount =
          Math.min(messageCount, Math.max(currentReadCount, messageCount - remainingUnread));
      if (newReadCount <= currentReadCount) return false;

      if (newReadCount >= messageCount) {
        db.execSQL(
            "UPDATE chat SET read_message_count = ?, latest_mentioned_position = 0,"
                + " unread_type_and_count = NULL WHERE chat_id = ?",
            new Object[] {newReadCount, chatId});
      } else {
        db.execSQL(
            "UPDATE chat SET read_message_count = ? WHERE chat_id = ?",
            new Object[] {newReadCount, chatId});
      }
      return true;
    } catch (Throwable t) {
      Knot.log("Knot: updateReadCountUpTo failed: " + t);
      return false;
    }
  }

  public static List<String> getMessageReaderMids(String chatId, long serverMsgId) {
    if (chatId == null || chatId.isEmpty() || serverMsgId <= 0) return Collections.emptyList();
    List<String> mids = new ArrayList<>();
    try (SQLiteDatabase db = openReadOnlyDatabase("read_notification")) {
      if (db == null) return mids;
      String msgId = String.valueOf(serverMsgId);
      // LINE treats a range as read for start < msgId <= end.
      String sql =
          "SELECT DISTINCT member_id FROM read_message_range"
              + " WHERE chat_id = ? AND from_msg_id < CAST(? AS INTEGER)"
              + " AND to_msg_id >= CAST(? AS INTEGER)";
      try (Cursor cursor = db.rawQuery(sql, new String[] {chatId, msgId, msgId})) {
        while (cursor.moveToNext()) {
          String mid = cursor.getString(0);
          if (mid != null && !mid.isEmpty()) mids.add(mid);
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: getMessageReaderMids failed: " + t);
    }
    return mids;
  }

  public static List<String> fetchServerMessageReaderMids(String chatId, long serverMsgId) {
    if (isEmpty(chatId) || serverMsgId <= 0) return Collections.emptyList();
    Context context = Knot.currentApplication();
    LineVersion.Config cfg = LineVersion.get();
    if (context == null || cfg == null || !hasReadRangeMappings(cfg.readReceipt)) {
      return Collections.emptyList();
    }
    LineVersion.Config.ReadReceipt rr = cfg.readReceipt;
    try {
      ClassLoader cl = context.getClassLoader();
      Object client =
          Reflect.callStaticMethod(
              Reflect.findClass(rr.talkServiceFactoryClass, cl), rr.methodGetTalkServiceClient);
      if (client == null) return Collections.emptyList();
      Object reason =
          Reflect.getStaticObjectField(Reflect.findClass(rr.syncReasonEnumClass, cl), "UNKNOWN");
      if (reason == null) return Collections.emptyList();
      Object result =
          Reflect.callMethod(
              client, rr.methodGetMessageReadRange, Collections.singletonList(chatId), reason);
      if (!(result instanceof List)) return Collections.emptyList();

      Set<String> readers = new LinkedHashSet<>();
      for (Object range : (List<?>) result) {
        collectReadersFromRange(range, chatId, serverMsgId, rr, readers);
      }
      return readers.isEmpty() ? Collections.emptyList() : new ArrayList<>(readers);
    } catch (Throwable t) {
      Knot.log("Knot: fetchServerMessageReaderMids failed: " + t);
      return Collections.emptyList();
    }
  }

  private static boolean hasReadRangeMappings(LineVersion.Config.ReadReceipt rr) {
    return !isEmpty(rr.talkServiceFactoryClass)
        && !isEmpty(rr.methodGetTalkServiceClient)
        && !isEmpty(rr.syncReasonEnumClass)
        && !isEmpty(rr.methodGetMessageReadRange)
        && !isEmpty(rr.readRangeChatIdField)
        && !isEmpty(rr.readRangeMapField)
        && !isEmpty(rr.readRangeEntryStartField)
        && !isEmpty(rr.readRangeEntryEndField);
  }

  private static void collectReadersFromRange(
      Object range,
      String chatId,
      long serverMsgId,
      LineVersion.Config.ReadReceipt rr,
      Set<String> out) {
    if (range == null || !chatId.equals(Reflect.getObjectField(range, rr.readRangeChatIdField))) {
      return;
    }
    Object rawMap = Reflect.getObjectField(range, rr.readRangeMapField);
    if (!(rawMap instanceof Map)) return;
    for (Map.Entry<?, ?> entry : ((Map<?, ?>) rawMap).entrySet()) {
      Object key = entry.getKey();
      Object val = entry.getValue();
      if (key instanceof String
          && !((String) key).isEmpty()
          && val instanceof List
          && matchesReadRange((List<?>) val, serverMsgId, rr)) {
        out.add((String) key);
      }
    }
  }

  private static boolean matchesReadRange(
      List<?> entries, long serverMsgId, LineVersion.Config.ReadReceipt rr) {
    for (Object item : entries) {
      if (item == null) continue;
      long start = Reflect.getLongField(item, rr.readRangeEntryStartField);
      long end = Reflect.getLongField(item, rr.readRangeEntryEndField);
      if (start < serverMsgId && end >= serverMsgId) return true;
    }
    return false;
  }

  public static String resolveMessageSenderMid(String chatId, String serverMsgId) {
    if (chatId == null || chatId.isEmpty() || serverMsgId == null || serverMsgId.isEmpty()) {
      return null;
    }
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return null;
      String sql = "SELECT from_mid FROM chat_history WHERE chat_id = ? AND server_id = ? LIMIT 1";
      try (Cursor cursor = db.rawQuery(sql, new String[] {chatId, serverMsgId})) {
        if (cursor.moveToFirst()) {
          String mid = cursor.getString(0);
          return mid != null && !mid.isEmpty() ? mid : null;
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: resolveMessageSenderMid failed: " + t);
    }
    return null;
  }

  public static boolean isMessageAlreadyRead(String chatId, long targetServerId) {
    if (chatId == null || chatId.isEmpty() || targetServerId <= 0) return false;
    try (SQLiteDatabase db = openReadOnlyDatabase("naver_line")) {
      if (db == null) return false;
      try (Cursor cursor =
          db.rawQuery(
              "SELECT read_up, message_count, read_message_count"
                  + " FROM chat WHERE chat_id = ? LIMIT 1",
              new String[] {chatId})) {
        if (!cursor.moveToFirst()) return false;
        String readUpStr = cursor.getString(0);
        int messageCount = cursor.getInt(1);
        int readCount = cursor.getInt(2);
        if (readCount >= messageCount) return true;
        if (readUpStr != null && !readUpStr.isEmpty()) {
          try {
            long readUp = Long.parseLong(readUpStr);
            if (readUp > 0 && targetServerId <= readUp) return true;
          } catch (NumberFormatException ignored) {
          }
        }
        return false;
      }
    } catch (Throwable ignored) {
      return false;
    }
  }

  // Square base chats ('m') and threads ('t') store chat_history in the square DB.
  public static String chatHistoryDbName(String chatId) {
    if (chatId != null && !chatId.isEmpty()) {
      char prefix = chatId.charAt(0);
      if (prefix == 'm' || prefix == 't') return "square";
    }
    return "naver_line";
  }

  public static List<Long> filterLocalIdsByChat(String chatId, List<Long> ids) {
    if (chatId == null || chatId.isEmpty() || ids == null || ids.isEmpty()) return ids;
    try (SQLiteDatabase db = openReadOnlyDatabase(chatHistoryDbName(chatId))) {
      if (db == null) return null;
      Set<Long> kept = new HashSet<>();
      for (int start = 0; start < ids.size(); start += SQLITE_IN_BATCH_SIZE) {
        int end = Math.min(start + SQLITE_IN_BATCH_SIZE, ids.size());
        List<Long> batch = new ArrayList<>(end - start);
        for (int i = start; i < end; i++) {
          Long id = ids.get(i);
          if (id != null) batch.add(id);
        }
        if (batch.isEmpty()) continue;

        String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
        String sql =
            "SELECT id FROM chat_history WHERE chat_id = ? AND id IN (" + placeholders + ")";
        String[] args = new String[batch.size() + 1];
        args[0] = chatId;
        for (int i = 0; i < batch.size(); i++) args[i + 1] = String.valueOf(batch.get(i));

        try (Cursor cursor = db.rawQuery(sql, args)) {
          while (cursor.moveToNext()) kept.add(cursor.getLong(0));
        }
      }

      List<Long> filtered = new ArrayList<>(kept.size());
      for (Long id : ids) {
        if (id != null && kept.contains(id)) filtered.add(id);
      }
      return filtered;
    } catch (Throwable t) {
      Knot.log("Knot: filterLocalIdsByChat failed: " + t);
      return null;
    }
  }

  public static List<Long> fetchLocalLikeMatchIds(
      String chatId, String keyword, String senderMid, int limit) {
    if (chatId == null || chatId.isEmpty() || keyword == null || limit <= 0) return null;
    String trimmed = keyword.trim();
    if (trimmed.isEmpty()) return Collections.emptyList();

    List<String> terms = new ArrayList<>();
    for (String part : trimmed.split("\\s+")) {
      if (!part.isEmpty()) terms.add(part);
    }
    if (terms.isEmpty()) return Collections.emptyList();

    try (SQLiteDatabase db = openReadOnlyDatabase(chatHistoryDbName(chatId))) {
      if (db == null) return null;
      StringBuilder sql =
          new StringBuilder(
              "SELECT id FROM chat_history WHERE chat_id = ? AND content IS NOT NULL");
      List<String> args = new ArrayList<>(terms.size() + 3);
      args.add(chatId);
      for (String term : terms) {
        sql.append(" AND content LIKE ? ESCAPE '\\'");
        args.add("%" + escapeSqlLike(term) + "%");
      }
      if (senderMid != null && !senderMid.isEmpty()) {
        if (senderMid.equals(getMyMid())) {
          sql.append(" AND (from_mid = ? OR from_mid IS NULL)");
        } else {
          sql.append(" AND from_mid = ?");
        }
        args.add(senderMid);
      }
      sql.append(" ORDER BY id DESC LIMIT ?");
      args.add(String.valueOf(limit));

      try (Cursor cursor = db.rawQuery(sql.toString(), args.toArray(new String[0]))) {
        List<Long> result = new ArrayList<>();
        while (cursor.moveToNext()) result.add(cursor.getLong(0));
        return result;
      }
    } catch (Throwable t) {
      Knot.log("Knot: fetchLocalLikeMatchIds failed: " + t);
      return null;
    }
  }

  private static String escapeSqlLike(String value) {
    StringBuilder escaped = new StringBuilder(value.length());
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c == '\\' || c == '%' || c == '_') escaped.append('\\');
      escaped.append(c);
    }
    return escaped.toString();
  }
}
