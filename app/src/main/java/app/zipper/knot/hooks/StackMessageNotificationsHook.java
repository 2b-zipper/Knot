package app.zipper.knot.hooks;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.utils.ModuleResources;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;

public class StackMessageNotificationsHook implements BaseHook {
  private static final String MESSAGE_TEXT_KEY = "text";
  private static final String MESSAGE_TIME_KEY = "time";
  private static final String MESSAGE_SENDER_KEY = "sender";
  private static final String MESSAGE_SENDER_PERSON_KEY = "sender_person";
  private static final String MESSAGE_DATA_MIME_TYPE_KEY = "type";
  private static final String MESSAGE_DATA_URI_KEY = "uri";
  private static final String MESSAGE_EXTRAS_KEY = "extras";
  // LINE stores the message id in each MessagingStyle message's extras.
  private static final String LINE_MESSAGE_ID_KEY = "MESSAGE_ID";
  private static final String KNOT_REPLY_ID_KEY = "knot.reply_id";
  private static final String SELF_REPLY_ID_PREFIX = "knot_reply:";
  private static final String MEDIA_MESSAGE_ID_EXTRA = "knot.media_message_id";
  private static final String KNOT_REACTION_CHANNEL_ID = "knot_reaction";
  private static final int MAX_STACKED_LINES = 7;
  private static final int MAX_CACHE_KEYS = 32;
  private static final long MEDIA_HANDOFF_GRACE_MS = TimeUnit.SECONDS.toMillis(5);
  private static final long DUPLICATE_REPLY_WINDOW_MS = 500L;
  private static final LinkedHashMap<NotificationKey, StackState> stackedLines =
      new LinkedHashMap<NotificationKey, StackState>(MAX_CACHE_KEYS, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<NotificationKey, StackState> eldest) {
          return size() > MAX_CACHE_KEYS;
        }
      };
  private static final LinkedHashMap<String, NotificationKey> chatIdToKey =
      new LinkedHashMap<String, NotificationKey>(MAX_CACHE_KEYS * 2, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, NotificationKey> eldest) {
          return size() > MAX_CACHE_KEYS * 2;
        }
      };
  private static final Set<Intent> handledReplyIntents =
      Collections.newSetFromMap(new WeakHashMap<>());
  private static long selfReplySequence = 0L;
  private static long clearGeneration = 0L;
  private static NotificationKey lastReplyKey = null;
  private static CharSequence lastReplyText = null;
  private static long lastReplyAtMs = 0L;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    Knot.module
        .hook(
            Reflect.findMethodExact(
                NotificationManager.class, "notify", String.class, int.class, Notification.class))
        .intercept(
            chain -> {
              if (!config.stackMessageNotifications.enabled) return chain.proceed();

              String tag = (String) chain.getArg(0);
              int id = (int) chain.getArg(1);
              Notification notification = (Notification) chain.getArg(2);
              if (notification == null
                  || (notification.extras != null
                      && notification.extras.getBoolean(
                          NotificationMediaPreviewHook.REPOST_MARKER, false))) {
                return chain.proceed();
              }
              LineVersion.Config version = LineVersion.get();
              if (version == null
                  || !isLineMessageNotificationTag(version.notification, tag)
                  || !isLineMessageNotification(notification)) {
                return chain.proceed();
              }

              synchronized (NotificationMediaPreviewHook.NOTIFICATION_POST_LOCK) {
                Notification stacked =
                    mergeNotification(Knot.currentApplication(), tag, id, notification);
                if (stacked == notification) return chain.proceed();
                return chain.proceed(new Object[] {tag, id, stacked});
              }
            });

    Knot.module
        .hook(Reflect.findMethodExact(RemoteInput.class, "getResultsFromIntent", Intent.class))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              if (!config.stackMessageNotifications.enabled || !(result instanceof Bundle)) {
                return result;
              }
              captureDirectReply((Intent) chain.getArg(0), (Bundle) result);
              return result;
            });

    Knot.module
        .hook(Reflect.findMethodExact(NotificationManager.class, "cancel", String.class, int.class))
        .intercept(
            chain -> {
              clearStack((String) chain.getArg(0), (int) chain.getArg(1));
              return chain.proceed();
            });

    Knot.module
        .hook(Reflect.findMethodExact(NotificationManager.class, "cancel", int.class))
        .intercept(
            chain -> {
              clearStack(null, (int) chain.getArg(0));
              return chain.proceed();
            });

    Knot.module
        .hook(Reflect.findMethodExact(NotificationManager.class, "cancelAll"))
        .intercept(
            chain -> {
              clearAllStacks();
              return chain.proceed();
            });
  }

  static Notification mergeNotification(
      Context context, String tag, int id, Notification notification) {
    if (context == null || !isLineMessageNotification(notification)) return notification;
    LineVersion.Config version = LineVersion.get();
    if (version == null || !isLineMessageNotificationTag(version.notification, tag)) {
      return notification;
    }
    return mergeNotification(
        context,
        tag,
        id,
        notification,
        findActiveNotification(context, new NotificationKey(tag, id)));
  }

  static Notification mergeNotification(
      Context context, String tag, int id, Notification notification, Notification active) {
    LineVersion.Config version = LineVersion.get();
    if (version == null) return notification;
    LineVersion.Config.Notification notificationConfig = version.notification;
    if (!isLineMessageNotificationTag(notificationConfig, tag)) return notification;
    if (!isLineMessageNotification(notification)) return notification;
    if (context == null) return notification;

    Bundle extras = notification.extras;
    String messageId = stringExtra(extras, MEDIA_MESSAGE_ID_EXTRA);
    if (!hasText(messageId)) {
      messageId = stringExtra(extras, notificationConfig.messageIdExtra);
    }
    CharSequence text = firstText(extras);
    if (!hasText(messageId) || !hasText(text)) return notification;

    NotificationKey key = new NotificationKey(tag, id);
    String chatId = stringExtra(extras, notificationConfig.chatIdExtra);
    if (hasText(chatId)) rememberChatKey(chatId, key);
    List<MessageLine> incoming = incomingLines(extras, messageId, text);
    List<MessageLine> lines = mergedLines(key, active, incoming);
    if (lines.size() <= 1) return notification;

    try {
      Notification.Builder builder = Notification.Builder.recoverBuilder(context, notification);
      builder.setContentText(text);
      if (usesMessagingStyle(lines, extras)) {
        builder.setRemoteInputHistory(null);
        builder.setStyle(messagingStyle(lines, extras));
      } else {
        builder.setStyle(inboxStyle(lines, extras));
      }
      return builder.build();
    } catch (Throwable t) {
      Knot.log("Knot: Failed to stack message notification: " + t);
      return notification;
    }
  }

  private static boolean isLineMessageNotification(Notification notification) {
    if (notification == null) return false;
    if ((notification.flags & Notification.FLAG_ONGOING_EVENT) != 0) return false;
    if ((notification.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) return false;
    if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
    if (KNOT_REACTION_CHANNEL_ID.equals(notification.getChannelId())) return false;

    String category = notification.category;
    if (Notification.CATEGORY_SERVICE.equals(category)
        || Notification.CATEGORY_CALL.equals(category)
        || Notification.CATEGORY_TRANSPORT.equals(category)
        || Notification.CATEGORY_STATUS.equals(category)) {
      return false;
    }

    return notification.extras != null;
  }

  private static synchronized void rememberChatKey(String chatId, NotificationKey key) {
    chatIdToKey.put(chatId, key);
  }

  private static void captureDirectReply(Intent intent, Bundle results) {
    CharSequence replyText = firstReplyText(results);
    if (!hasText(replyText)) return;

    NotificationKey key;
    long now;
    long clearGen;
    boolean needsActive;
    synchronized (StackMessageNotificationsHook.class) {
      if (intent != null && !handledReplyIntents.add(intent)) return;
      key = resolveReplyKey(intent);
      if (key == null) return;

      now = SystemClock.elapsedRealtime();
      if (key.equals(lastReplyKey)
          && sameText(replyText, lastReplyText)
          && now - lastReplyAtMs <= DUPLICATE_REPLY_WINDOW_MS) {
        return;
      }
      lastReplyKey = key;
      lastReplyText = replyText;
      lastReplyAtMs = now;

      needsActive = stackedLines.get(key) == null;
      if (!needsActive) {
        recordDirectReplyLocked(key, null, replyText, now);
        return;
      }
      clearGen = clearGeneration;
    }

    Context context = Knot.currentApplication();
    Notification active = context != null ? findActiveNotification(context, key) : null;
    synchronized (StackMessageNotificationsHook.class) {
      if (clearGeneration != clearGen) return;
      recordDirectReplyLocked(key, active, replyText, now);
    }
  }

  private static CharSequence firstReplyText(Bundle results) {
    for (String k : results.keySet()) {
      CharSequence v = results.getCharSequence(k);
      if (hasText(v)) return v;
    }
    return null;
  }

  private static NotificationKey resolveReplyKey(Intent intent) {
    if (intent == null) return null;
    LineVersion.Config version = LineVersion.get();
    if (version != null) {
      LineVersion.Config.Notification cfg = version.notification;
      NotificationKey key = keyForChatId(intent.getStringExtra(cfg.accessServiceChatIdExtra));
      if (key != null) return key;
      key = keyForChatId(intent.getStringExtra(cfg.chatIdExtra));
      if (key != null) return key;
    }
    Bundle extras = intent.getExtras();
    if (extras != null) {
      for (String k : extras.keySet()) {
        Object val = extras.get(k);
        if (val instanceof String) {
          NotificationKey key = keyForChatId((String) val);
          if (key != null) return key;
        }
      }
    }
    Uri data = intent.getData();
    return data != null ? keyForChatId(data.getLastPathSegment()) : null;
  }

  private static NotificationKey keyForChatId(String chatId) {
    return hasText(chatId) ? chatIdToKey.get(chatId) : null;
  }

  private static void recordDirectReplyLocked(
      NotificationKey key, Notification active, CharSequence replyText, long now) {
    List<MessageLine> lines = new ArrayList<>();
    StackState cachedState = stackedLines.get(key);
    if (cachedState != null) {
      for (MessageLine line : cachedState.lines) {
        addLine(lines, line);
      }
    } else if (active != null && active.extras != null) {
      seedLinesFromNotification(lines, active);
    }

    String replyId = SELF_REPLY_ID_PREFIX + (++selfReplySequence);
    addLine(lines, MessageLine.selfReply(replyId, replyText, System.currentTimeMillis()));
    trimLines(lines);
    stackedLines.put(key, new StackState(new ArrayList<>(lines), now));
  }

  private static synchronized List<MessageLine> mergedLines(
      NotificationKey key, Notification active, List<MessageLine> incomingLines) {
    List<MessageLine> lines = new ArrayList<>();
    StackState cachedState = stackedLines.get(key);
    long now = SystemClock.elapsedRealtime();
    boolean recentMediaHandoff =
        active == null
            && anyIncomingHasData(incomingLines)
            && cachedState != null
            && now - cachedState.updatedAtMs <= MEDIA_HANDOFF_GRACE_MS;
    if (active == null && !recentMediaHandoff) {
      stackedLines.remove(key);
      cachedState = null;
    }

    if (cachedState != null) {
      for (MessageLine line : cachedState.lines) {
        addLine(lines, line);
      }
    }

    if (active != null && active.extras != null) {
      seedLinesFromNotification(lines, active);
    }

    for (MessageLine line : incomingLines) {
      addLine(lines, line);
    }

    trimLines(lines);
    stackedLines.put(key, new StackState(new ArrayList<>(lines), now));
    return lines;
  }

  private static void seedLinesFromNotification(
      List<MessageLine> lines, Notification notification) {
    Bundle extras = notification.extras;
    addMessagingLines(lines, extras);

    long fallbackTime = notification.when > 0 ? notification.when : System.currentTimeMillis();
    addRemoteInputHistory(lines, extras, fallbackTime);

    CharSequence[] activeLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
    if (activeLines != null) {
      for (CharSequence line : activeLines) {
        addLine(lines, new MessageLine(null, line, null, null, null, 0L, false));
      }
    }

    if (lines.isEmpty()) {
      CharSequence fallback = firstText(extras);
      if (hasText(fallback)) {
        addLine(
            lines,
            new MessageLine(
                null,
                messageLineText(extras, fallback),
                null,
                null,
                conversationTitle(extras),
                fallbackTime,
                false));
      }
    }
  }

  private static boolean anyIncomingHasData(List<MessageLine> incomingLines) {
    for (MessageLine line : incomingLines) {
      if (line.hasData()) return true;
    }
    return false;
  }

  private static void trimLines(List<MessageLine> lines) {
    while (lines.size() > MAX_STACKED_LINES) {
      lines.remove(0);
    }
  }

  private static Notification.MessagingStyle messagingStyle(
      List<MessageLine> lines, Bundle extras) {
    Notification.MessagingStyle style = newMessagingStyle(extras);
    CharSequence conversationTitle = conversationTitle(lines, extras);
    if (hasText(conversationTitle)) style.setConversationTitle(conversationTitle);
    for (MessageLine line : lines) {
      style.addMessage(message(line));
    }
    return style;
  }

  // Keep LINE's own user so direct replies are still drawn with the user's name and icon.
  private static Notification.MessagingStyle newMessagingStyle(Bundle extras) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      Parcelable user = extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON);
      if (user instanceof Person && ((Person) user).getName() != null) {
        return new Notification.MessagingStyle((Person) user);
      }
    }
    CharSequence selfName = extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME);
    return new Notification.MessagingStyle(hasText(selfName) ? selfName : "");
  }

  static Notification buildMediaMessageNotification(
      Context context,
      String tag,
      int id,
      Notification base,
      Notification mediaSource,
      String messageId,
      NotificationMediaFileStore.Attachment attachment,
      boolean stackEnabled) {
    if (context == null
        || base == null
        || base.extras == null
        || mediaSource == null
        || mediaSource.extras == null
        || attachment == null) {
      return null;
    }

    try {
      CharSequence mediaText = firstText(mediaSource.extras);
      if (!hasText(mediaText)) return null;
      MessageLine line =
          primaryIncomingLine(mediaSource.extras, messageId, mediaText)
              .withData(attachment.mimeType, attachment.uri);
      Notification.Builder builder = Notification.Builder.recoverBuilder(context, base);
      CharSequence currentText = firstText(base.extras);
      builder.setContentText(hasText(currentText) ? currentText : mediaText);
      builder.setOnlyAlertOnce(true);
      List<MessageLine> lines = new ArrayList<>();
      lines.add(line);
      builder.setStyle(messagingStyle(lines, mediaSource.extras));
      Bundle mediaExtras = new Bundle();
      mediaExtras.putString(MEDIA_MESSAGE_ID_EXTRA, messageId);
      builder.addExtras(mediaExtras);
      Notification built = builder.build();
      return stackEnabled ? mergeNotification(context, tag, id, built, base) : built;
    } catch (Throwable t) {
      Knot.log("Knot: media MessagingStyle build failed: " + t.getClass().getSimpleName());
      return null;
    }
  }

  private static Notification.InboxStyle inboxStyle(List<MessageLine> lines, Bundle extras) {
    Notification.InboxStyle style = new Notification.InboxStyle();
    CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
    if (hasText(title)) style.setBigContentTitle(title);
    style.setSummaryText(
        ModuleResources.getQuantity(
            R.plurals.notification_message_count, lines.size(), lines.size()));
    for (MessageLine line : lines) {
      style.addLine(line.text);
    }
    return style;
  }

  static synchronized void clearStack(String tag, int id) {
    if (tag == null) {
      clearGeneration++;
      List<NotificationKey> keys = new ArrayList<>();
      for (NotificationKey key : stackedLines.keySet()) {
        if (key.id == id) keys.add(key);
      }
      for (NotificationKey key : keys) {
        removeStackedKeyLocked(key);
      }
      return;
    }
    LineVersion.Config version = LineVersion.get();
    if (version != null && isLineMessageNotificationTag(version.notification, tag)) {
      clearGeneration++;
      removeStackedKeyLocked(new NotificationKey(tag, id));
    }
  }

  private static void removeStackedKeyLocked(NotificationKey key) {
    stackedLines.remove(key);
    if (key.equals(lastReplyKey)) clearLastReplyLocked();
  }

  private static synchronized void clearAllStacks() {
    clearGeneration++;
    stackedLines.clear();
    chatIdToKey.clear();
    clearLastReplyLocked();
  }

  private static void clearLastReplyLocked() {
    lastReplyKey = null;
    lastReplyText = null;
    lastReplyAtMs = 0L;
  }

  private static Notification findActiveNotification(Context context, NotificationKey key) {
    try {
      NotificationManager nm =
          (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm == null) return null;
      for (StatusBarNotification sbn : nm.getActiveNotifications()) {
        if (sbn.getId() == key.id && sameTag(sbn.getTag(), key.tag)) {
          return sbn.getNotification();
        }
      }
    } catch (Throwable ignored) {
    }
    return null;
  }

  static Notification activeNotification(Context context, String tag, int id) {
    if (context == null) return null;
    return findActiveNotification(context, new NotificationKey(tag, id));
  }

  private static void addLine(List<MessageLine> lines, MessageLine next) {
    if (next == null || (!hasText(next.text) && !next.hasData())) return;
    for (int i = 0; i < lines.size(); i++) {
      MessageLine current = lines.get(i);
      if (hasText(next.messageId) && next.messageId.equals(current.messageId)) {
        lines.set(i, next);
        return;
      }
      if (next.fromSelf && current.fromSelf && sameText(next.text, current.text)) {
        if (!hasText(next.messageId)) return;
        if (hasText(current.messageId) && current.messageId.startsWith(SELF_REPLY_ID_PREFIX)) {
          lines.set(i, next);
          return;
        }
      }
      if (!next.fromSelf && !hasText(next.messageId) && !current.fromSelf) {
        if (sameText(next.text, current.text) && sameText(next.sender, current.sender)) return;
      }
    }
    lines.add(next);
  }

  private static MessageLine primaryIncomingLine(
      Bundle extras, String messageId, CharSequence text) {
    List<MessageLine> parsed = parseMessagingLines(extras, messageId);
    for (int i = parsed.size() - 1; i >= 0; i--) {
      if (!parsed.get(i).fromSelf) return parsed.get(i);
    }
    return new MessageLine(
        messageId,
        messageLineText(extras, text),
        null,
        null,
        null,
        System.currentTimeMillis(),
        false);
  }

  private static List<MessageLine> incomingLines(
      Bundle extras, String messageId, CharSequence text) {
    List<MessageLine> lines = new ArrayList<>();
    for (MessageLine line : parseMessagingLines(extras, messageId)) {
      addLine(lines, line);
    }

    if (lines.isEmpty()) {
      addLine(
          lines,
          new MessageLine(
              messageId,
              messageLineText(extras, text),
              null,
              null,
              null,
              System.currentTimeMillis(),
              false));
    }
    addRemoteInputHistory(lines, extras, System.currentTimeMillis());
    return lines;
  }

  private static void addRemoteInputHistory(
      List<MessageLine> lines, Bundle extras, long fallbackTimeMs) {
    CharSequence[] history = extras.getCharSequenceArray(Notification.EXTRA_REMOTE_INPUT_HISTORY);
    if (history == null || history.length == 0) return;
    // Android stores the newest direct reply at index 0.
    for (int i = history.length - 1; i >= 0; i--) {
      if (hasText(history[i])) {
        addLine(lines, MessageLine.selfReply(null, history[i], fallbackTimeMs));
      }
    }
  }

  private static void addMessagingLines(List<MessageLine> lines, Bundle extras) {
    for (MessageLine line : parseMessagingLines(extras, null)) {
      addLine(lines, line);
    }
  }

  private static List<MessageLine> parseMessagingLines(Bundle extras, String fallbackMessageId) {
    Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
    if (messages == null || messages.length == 0) return Collections.emptyList();

    CharSequence conversationTitle = conversationTitle(extras);
    List<MessageLine> parsed = new ArrayList<>(messages.length);
    boolean hasMessageId = false;
    int lastNonSelfIndex = -1;
    for (Parcelable message : messages) {
      if (!(message instanceof Bundle)) continue;
      MessageLine line = messagingLine((Bundle) message, null, conversationTitle, extras);
      if (line == null) continue;
      if (hasText(line.messageId)) hasMessageId = true;
      if (!line.fromSelf) lastNonSelfIndex = parsed.size();
      parsed.add(line);
    }
    if (!hasMessageId && hasText(fallbackMessageId) && lastNonSelfIndex >= 0) {
      parsed.set(lastNonSelfIndex, parsed.get(lastNonSelfIndex).withMessageId(fallbackMessageId));
    }
    return parsed;
  }

  private static MessageLine messagingLine(
      Bundle message, String fallbackMessageId, CharSequence conversationTitle, Bundle rootExtras) {
    CharSequence text = message.getCharSequence(MESSAGE_TEXT_KEY);
    String dataMimeType = message.getString(MESSAGE_DATA_MIME_TYPE_KEY);
    Parcelable dataValue = message.getParcelable(MESSAGE_DATA_URI_KEY);
    Uri dataUri = dataValue instanceof Uri ? (Uri) dataValue : null;
    if (!hasText(text) && (!hasText(dataMimeType) || dataUri == null)) return null;

    Parcelable senderPerson = message.getParcelable(MESSAGE_SENDER_PERSON_KEY);
    CharSequence sender = messageSender(message, senderPerson);
    boolean fromSelf = isSelfMessage(rootExtras, senderPerson, sender);
    long timestamp = message.getLong(MESSAGE_TIME_KEY, System.currentTimeMillis());

    Bundle msgExtras = message.getBundle(MESSAGE_EXTRAS_KEY);
    String messageId = stringExtra(msgExtras, LINE_MESSAGE_ID_KEY);
    if (!hasText(messageId)) messageId = stringExtra(msgExtras, KNOT_REPLY_ID_KEY);
    if (!hasText(messageId) && !fromSelf) messageId = fallbackMessageId;

    return new MessageLine(
        messageId,
        text,
        fromSelf ? null : sender,
        fromSelf ? null : senderPerson,
        conversationTitle,
        timestamp,
        dataMimeType,
        dataUri,
        fromSelf);
  }

  private static boolean isSelfMessage(
      Bundle rootExtras, Parcelable senderPerson, CharSequence sender) {
    if (senderPerson == null && !hasText(sender)) return true;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        && rootExtras != null
        && senderPerson instanceof Person) {
      Parcelable selfObj = rootExtras.getParcelable(Notification.EXTRA_MESSAGING_PERSON);
      if (selfObj instanceof Person) {
        Person self = (Person) selfObj;
        Person candidate = (Person) senderPerson;
        if (self.equals(candidate)) return true;
        if (hasText(self.getKey()) && self.getKey().equals(candidate.getKey())) return true;
      }
    }
    return false;
  }

  private static Notification.MessagingStyle.Message message(MessageLine line) {
    Notification.MessagingStyle.Message message;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && line.fromSelf) {
      message = new Notification.MessagingStyle.Message(line.text, line.timestamp, (Person) null);
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        && line.senderPerson instanceof Person) {
      message =
          new Notification.MessagingStyle.Message(
              line.text, line.timestamp, (Person) line.senderPerson);
    } else {
      message =
          new Notification.MessagingStyle.Message(
              line.text, line.timestamp, line.fromSelf ? (CharSequence) null : line.sender);
    }
    if (line.hasData()) message.setData(line.dataMimeType, line.dataUri);
    if (hasText(line.messageId)) {
      String extraKey =
          line.fromSelf || line.messageId.startsWith(SELF_REPLY_ID_PREFIX)
              ? KNOT_REPLY_ID_KEY
              : LINE_MESSAGE_ID_KEY;
      message.getExtras().putString(extraKey, line.messageId);
    }
    return message;
  }

  private static CharSequence messageSender(Bundle message, Parcelable senderPerson) {
    CharSequence sender = message.getCharSequence(MESSAGE_SENDER_KEY);
    if (hasText(sender)) return sender;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && senderPerson instanceof Person) {
      return ((Person) senderPerson).getName();
    }
    return null;
  }

  private static CharSequence firstText(Bundle extras) {
    if (extras == null) return null;
    CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
    if (hasText(text)) return text;
    return extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
  }

  private static CharSequence messageLineText(Bundle extras, CharSequence text) {
    if (extras == null) return text;

    CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
    CharSequence subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
    if (!hasText(title) || !hasText(subText)) return text;
    if (sameText(title, subText)) return text;
    if (startsWithSenderPrefix(text, title)) return text;

    return title + ": " + text;
  }

  private static CharSequence conversationTitle(List<MessageLine> lines, Bundle extras) {
    for (int i = lines.size() - 1; i >= 0; i--) {
      CharSequence title = lines.get(i).conversationTitle;
      if (hasText(title)) return title;
    }
    return conversationTitle(extras);
  }

  private static CharSequence conversationTitle(Bundle extras) {
    if (extras == null) return null;
    CharSequence conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
    if (hasText(conversationTitle)) return conversationTitle;

    CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
    CharSequence subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
    if (hasText(title) && hasText(subText) && !sameText(title, subText)) return subText;
    return null;
  }

  private static boolean usesMessagingStyle(List<MessageLine> lines, Bundle extras) {
    if (extras != null
        && (extras.containsKey(Notification.EXTRA_MESSAGES)
            || extras.containsKey(Notification.EXTRA_MESSAGING_PERSON))) {
      return true;
    }
    for (MessageLine line : lines) {
      if (hasText(line.sender) || line.senderPerson != null || line.hasData()) return true;
    }
    return false;
  }

  private static String stringExtra(Bundle extras, String key) {
    if (extras == null) return null;
    Object value = extras.get(key);
    return value == null ? null : value.toString();
  }

  private static boolean hasText(CharSequence text) {
    return text != null && text.length() > 0;
  }

  private static boolean sameTag(String a, String b) {
    return a == null ? b == null : a.equals(b);
  }

  private static boolean sameText(CharSequence a, CharSequence b) {
    return a == null ? b == null : b != null && a.toString().contentEquals(b);
  }

  private static boolean startsWithSenderPrefix(CharSequence text, CharSequence sender) {
    if (!hasText(text) || !hasText(sender)) return false;
    return text.toString().startsWith(sender + ": ") || text.toString().startsWith(sender + " : ");
  }

  private static boolean isLineMessageNotificationTag(
      LineVersion.Config.Notification notificationConfig, String tag) {
    return sameNonEmptyText(tag, notificationConfig.messageNotificationTag)
        || sameNonEmptyText(tag, notificationConfig.chatNotificationTag);
  }

  private static boolean sameNonEmptyText(String a, String b) {
    return hasText(a) && a.equals(b);
  }

  private static final class NotificationKey {
    final String tag;
    final int id;

    NotificationKey(String tag, int id) {
      this.tag = tag;
      this.id = id;
    }

    @Override
    public boolean equals(Object obj) {
      if (this == obj) return true;
      if (!(obj instanceof NotificationKey)) return false;
      NotificationKey other = (NotificationKey) obj;
      return id == other.id && sameTag(tag, other.tag);
    }

    @Override
    public int hashCode() {
      return 31 * id + (tag == null ? 0 : tag.hashCode());
    }
  }

  private static final class StackState {
    final List<MessageLine> lines;
    final long updatedAtMs;

    StackState(List<MessageLine> lines, long updatedAtMs) {
      this.lines = lines;
      this.updatedAtMs = updatedAtMs;
    }
  }

  private static final class MessageLine {
    final String messageId;
    final CharSequence text;
    final CharSequence sender;
    final Parcelable senderPerson;
    final CharSequence conversationTitle;
    final long timestamp;
    final String dataMimeType;
    final Uri dataUri;
    final boolean fromSelf;

    MessageLine(
        String messageId,
        CharSequence text,
        CharSequence sender,
        Parcelable senderPerson,
        CharSequence conversationTitle,
        long timestamp,
        boolean fromSelf) {
      this(
          messageId,
          text,
          sender,
          senderPerson,
          conversationTitle,
          timestamp,
          null,
          null,
          fromSelf);
    }

    MessageLine(
        String messageId,
        CharSequence text,
        CharSequence sender,
        Parcelable senderPerson,
        CharSequence conversationTitle,
        long timestamp,
        String dataMimeType,
        Uri dataUri,
        boolean fromSelf) {
      this.messageId = messageId;
      this.text = text;
      this.sender = sender;
      this.senderPerson = senderPerson;
      this.conversationTitle = conversationTitle;
      this.timestamp = timestamp;
      this.dataMimeType = dataMimeType;
      this.dataUri = dataUri;
      this.fromSelf = fromSelf;
    }

    static MessageLine selfReply(String messageId, CharSequence text, long timestamp) {
      return new MessageLine(messageId, text, null, null, null, timestamp, true);
    }

    MessageLine withMessageId(String newMessageId) {
      return new MessageLine(
          newMessageId,
          text,
          sender,
          senderPerson,
          conversationTitle,
          timestamp,
          dataMimeType,
          dataUri,
          fromSelf);
    }

    MessageLine withData(String mimeType, Uri uri) {
      return new MessageLine(
          messageId,
          text,
          sender,
          senderPerson,
          conversationTitle,
          timestamp,
          mimeType,
          uri,
          fromSelf);
    }

    boolean hasData() {
      return hasText(dataMimeType) && dataUri != null;
    }
  }
}
