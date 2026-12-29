package app.zipper.knot.hooks;

import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.utils.LineDBUtils;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONObject;

public class ReadReceiptHandler implements BaseHook {

  private static final String TIME_FMT = "yyyy-MM-dd HH:mm:ss";
  private static final String NOP_CHAT_ID = "KNOT_NOP";
  private static final String UNKNOWN_READER_NAME = "Unknown";

  private static volatile boolean isBulkReading = false;
  private static final Set<String> pendingManualReads = ConcurrentHashMap.newKeySet();
  private static final ExecutorService readHistoryExecutor =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-ReadReceipt");
            t.setDaemon(true);
            return t;
          });
  private static Object readManager;

  static {
    SettingsStore.registerReadHistoryPreFlushHook(ReadReceiptHandler::flushAsync);
  }

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();
    ClassLoader cl = lpparam.classLoader;

    if (recordingEnabled()) {
      readHistoryExecutor.execute(SettingsStore::ensureReadHistoryLoaded);
    }
    hookOperationForHistory(cfg, cl);
    hookThriftReadReceipt(cfg, cl);
    hookReadReceiptManager(cfg, cl);
  }

  public static void runReadHistoryTask(Runnable task) {
    if (task != null) readHistoryExecutor.execute(task);
  }

  public static Future<?> flushAsync() {
    return readHistoryExecutor.submit(() -> {});
  }

  private void hookOperationForHistory(LineVersion.Config cfg, ClassLoader cl) {
    try {
      Knot.hookAll(
          Reflect.findClass(cfg.unsend.notifiedReadMessageHandlerClass, cl),
          cfg.unsend.methodReadBuffer,
          chain -> {
            Object result = chain.proceed();
            if (!recordingEnabled()) return result;
            Object op = chain.getArg(1);
            if (op == null || op instanceof String) return result;
            try {
              Object type = Reflect.getObjectField(op, cfg.unsend.operationTypeField);
              if (type == null
                  || !cfg.readReceipt.operationNotifiedReadName.equals(type.toString())) {
                return result;
              }
              String chatId = (String) Reflect.getObjectField(op, cfg.unsend.operationParam1Field);
              String readerMid =
                  (String) Reflect.getObjectField(op, cfg.unsend.operationParam2Field);
              String lastMsgIdStr =
                  (String) Reflect.getObjectField(op, cfg.unsend.operationParam3Field);
              long readTime = Reflect.getLongField(op, cfg.unsend.operationCreatedTimeField);
              if (chatId != null && readerMid != null && lastMsgIdStr != null) {
                readHistoryExecutor.execute(
                    () -> recordReadEvent(chatId, readerMid, lastMsgIdStr, readTime));
              }
            } catch (Throwable ignored) {
            }
            return result;
          });
    } catch (Throwable ignored) {
    }
  }

  // Lets one read that the user explicitly asked Knot for pass read avoidance
  static void addPendingManualRead(String chatId) {
    pendingManualReads.add(chatId);
  }

  static void markReadUpTo(String chatId, long messageId) {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null || cfg.readReceipt.readReceiptManagerClass.isEmpty()) return;
    pendingManualReads.add(chatId);
    new Thread(
            () -> {
              try {
                Class<?> managerCls =
                    Reflect.findClass(
                        cfg.readReceipt.readReceiptManagerClass,
                        Knot.currentApplication().getClassLoader());
                Object manager = obtainReadManager(managerCls);
                Reflect.callMethod(
                    manager, cfg.readReceipt.methodSendReadReceipt, messageId, chatId, false);
                if (LineDBUtils.updateReadCountUpTo(chatId, messageId)) {
                  notifyChatListRefresh(manager);
                }
              } catch (Throwable t) {
                Knot.log("Knot: mark read up to failed: " + t);
              } finally {
                pendingManualReads.remove(chatId);
              }
            },
            "Knot-MarkReadUpTo")
        .start();
  }

  private static void notifyChatListRefresh(Object manager) {
    try {
      String innerPrefix = manager.getClass().getName() + "$";
      for (Field f : manager.getClass().getDeclaredFields()) {
        // ReadReceiptManager holds both the top-level chat list refresh Runnable and an inner
        // Runnable.
        if (Runnable.class.isAssignableFrom(f.getType())
            && !f.getType().getName().startsWith(innerPrefix)) {
          f.setAccessible(true);
          Object r = f.get(manager);
          if (r instanceof Runnable) {
            ((Runnable) r).run();
            break;
          }
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: notifyChatListRefresh failed: " + t);
    }
  }

  private boolean recordingEnabled() {
    return SettingsStore.get("record_read_history", false);
  }

  private void hookThriftReadReceipt(LineVersion.Config cfg, ClassLoader cl) {
    try {
      Knot.hookAll(
          cl.loadClass(cfg.thrift.talkServiceClientImplClass),
          cfg.thrift.v1,
          chain -> {
            List<Object> args = chain.getArgs();
            if (args.isEmpty() || args.get(0) == null) return chain.proceed();
            if (containsPendingManualRead(args) || !shouldBlockReadReceipt()) {
              return chain.proceed();
            }
            if (args.get(0) instanceof String) {
              Object[] newArgs = args.toArray();
              newArgs[0] = NOP_CHAT_ID;
              return chain.proceed(newArgs);
            }
            return null;
          });
    } catch (Throwable ignored) {
    }
  }

  private boolean containsPendingManualRead(List<Object> args) {
    for (Object a : args) {
      if (a instanceof String && pendingManualReads.contains(a)) return true;
    }
    return false;
  }

  private void hookReadReceiptManager(LineVersion.Config cfg, ClassLoader cl) {
    Class<?> managerCls = getManagerClass(cfg, cl);
    if (managerCls == null) return;

    hookSendReadReceipt(managerCls, cfg);
    hookExecuteReadReceiptAsync(managerCls, cfg);
    hookResolveReadTarget(managerCls, cfg);
    hookReadAll(managerCls, cfg);
    hookReactionMarkRead(managerCls, cfg, cl);
  }

  private void hookResolveReadTarget(Class<?> managerCls, LineVersion.Config cfg) {
    String method = cfg.readReceipt.methodResolveReadTarget;
    if (method == null || method.isEmpty()) return;
    try {
      Knot.hookAll(
          managerCls,
          method,
          chain -> {
            Object result = chain.proceed();
            if (result instanceof Long
                && (Long) result == 0L
                && !chain.getArgs().isEmpty()
                && chain.getArg(0) instanceof String) {
              pendingManualReads.remove(chain.getArg(0));
            }
            return result;
          });
    } catch (Throwable ignored) {
    }
  }

  private void hookSendReadReceipt(Class<?> managerCls, LineVersion.Config cfg) {
    try {
      Knot.hookAll(
          managerCls,
          cfg.readReceipt.methodSendReadReceipt,
          chain -> {
            Class<?>[] params = ((Method) chain.getExecutable()).getParameterTypes();
            String chatId = null;
            if (params.length == 3 && params[0] == long.class && chain.getArgs().size() > 1) {
              Object arg = chain.getArg(1);
              if (arg instanceof String) chatId = (String) arg;
            }

            boolean isManualRead = chatId != null && pendingManualReads.contains(chatId);
            boolean skip = chatId != null && !isManualRead && shouldBlockReadReceipt();

            Object result = skip ? null : chain.proceed();
            if (chatId != null) pendingManualReads.remove(chatId);
            return result;
          });
    } catch (Throwable ignored) {
    }
  }

  private void hookExecuteReadReceiptAsync(Class<?> managerCls, LineVersion.Config cfg) {
    try {
      Knot.hookAll(
          managerCls,
          cfg.readReceipt.methodExecuteReadReceiptAsync,
          chain -> {
            if (ReadToggle.PREVENT_READ.isActive()) {
              Class<?>[] params = ((Method) chain.getExecutable()).getParameterTypes();
              if (params.length == 1
                  && params[0] == String.class
                  && shouldRememberManualRead(cfg)) {
                pendingManualReads.add((String) chain.getArg(0));
              }
            }
            return chain.proceed();
          });
    } catch (Throwable ignored) {
    }
  }

  private boolean shouldRememberManualRead(LineVersion.Config cfg) {
    String manualClass = cfg.readReceipt.longPressReadClass;
    boolean manual = manualClass != null && !manualClass.isEmpty() && isFromClass(manualClass);
    return manual || ReadToggle.SEND_MARK_READ.isOn();
  }

  private void hookReadAll(Class<?> managerCls, LineVersion.Config cfg) {
    try {
      Knot.hookAll(
          managerCls,
          cfg.readReceipt.methodReadAll,
          chain -> {
            boolean isNoArg = ((Method) chain.getExecutable()).getParameterCount() == 0;
            if (ReadToggle.PREVENT_READ.isActive() && isNoArg) isBulkReading = true;
            try {
              return chain.proceed();
            } finally {
              if (isNoArg) isBulkReading = false;
            }
          });
    } catch (Throwable ignored) {
    }
  }

  private void hookReactionMarkRead(Class<?> managerCls, LineVersion.Config cfg, ClassLoader cl) {
    String method = cfg.readReceipt.methodReact;
    if (method == null || method.isEmpty()) return;
    try {
      Class<?> successCls = Reflect.findClass(cfg.readReceipt.reactSuccessResultClass, cl);
      Knot.hookAll(
          Reflect.findClass(cfg.readReceipt.reactClientClass, cl),
          method,
          chain -> {
            Object result = chain.proceed();
            if (!successCls.isInstance(result) || !ReadToggle.REACTION_MARK_READ.isActive()) {
              return result;
            }
            try {
              long messageId =
                  Reflect.getLongField(chain.getArg(0), cfg.readReceipt.reactRequestMessageIdField);
              new Thread(() -> markReadAfterReaction(managerCls, cfg, messageId)).start();
            } catch (Throwable t) {
              Knot.log("Knot: reaction message id read failed: " + t);
            }
            return result;
          });
    } catch (Throwable ignored) {
    }
  }

  private void markReadAfterReaction(Class<?> managerCls, LineVersion.Config cfg, long messageId) {
    String chatId = LineDBUtils.resolveChatIdByServerId(String.valueOf(messageId));
    if (chatId == null) return;
    pendingManualReads.add(chatId);
    try {
      Object manager = obtainReadManager(managerCls);
      long target =
          (long) Reflect.callMethod(manager, cfg.readReceipt.methodResolveReadTarget, chatId);
      if (target != 0L) {
        Reflect.callMethod(manager, cfg.readReceipt.methodSendReadReceipt, target, chatId, true);
      }
    } catch (Throwable t) {
      Knot.log("Knot: mark read after reaction failed: " + t);
    } finally {
      pendingManualReads.remove(chatId);
    }
  }

  private static synchronized Object obtainReadManager(Class<?> managerCls) {
    if (readManager == null) {
      readManager = Reflect.newInstance(managerCls, Knot.currentApplication());
    }
    return readManager;
  }

  private boolean shouldBlockReadReceipt() {
    return ReadToggle.PREVENT_READ.isActive() && !isBulkReading;
  }

  private boolean isFromClass(String prefix) {
    for (StackTraceElement el : Thread.currentThread().getStackTrace()) {
      String n = el.getClassName();
      if (n.equals(prefix) || n.startsWith(prefix + "$") || n.startsWith(prefix + ".")) return true;
    }
    return false;
  }

  private Class<?> getManagerClass(LineVersion.Config cfg, ClassLoader cl) {
    if (cfg.readReceipt.readReceiptManagerClass.isEmpty()) return null;
    try {
      return Reflect.findClass(cfg.readReceipt.readReceiptManagerClass, cl);
    } catch (Throwable ignored) {
      return null;
    }
  }

  private void recordReadEvent(
      String chatId, String readerMid, String lastMsgIdStr, long readTime) {
    if (chatId == null || readerMid == null || lastMsgIdStr == null) return;

    long lastMsgId = parseLong(lastMsgIdStr, -1L);
    if (lastMsgId < 0) return;

    String myMid = LineDBUtils.getMyMid();
    if (myMid == null || readerMid.equals(myMid)) return;

    SettingsStore.ensureReadHistoryLoaded();
    JSONObject historySnapshot;
    boolean chatExisted;
    long prevHwm;
    boolean hasExistingUnmarked;
    synchronized (SettingsStore.readHistoryLock()) {
      try {
        historySnapshot = SettingsStore.getCachedReadHistory();
        if (historySnapshot == null) return;
        JSONObject existingChats = historySnapshot.optJSONObject("c");
        chatExisted = existingChats != null && existingChats.has(chatId);
        JSONObject chat = ensureChat(historySnapshot, chatId);
        prevHwm = getReaderHwm(chat, readerMid);
        hasExistingUnmarked = hasUnmarkedMessagesUpTo(chat, readerMid, lastMsgId);
      } catch (Throwable ignored) {
        return;
      }
    }
    if (lastMsgId <= prevHwm) return;

    long lowerBound = prevHwm > 0 ? prevHwm : lastMsgId - 1;
    List<LineDBUtils.MessageRecord> records =
        LineDBUtils.fetchMyMessagesUpTo(chatId, lowerBound, lastMsgId, myMid);
    String readerName = UNKNOWN_READER_NAME;
    if (!records.isEmpty() || hasExistingUnmarked) {
      String resolvedName = LineDBUtils.resolveMemberName(readerMid);
      if (resolvedName != null) readerName = resolvedName;
    }

    synchronized (SettingsStore.readHistoryLock()) {
      try {
        JSONObject history = SettingsStore.getCachedReadHistory();
        if (history == null || history != historySnapshot) return;
        JSONObject chatsNow = history.optJSONObject("c");
        if (chatExisted && (chatsNow == null || !chatsNow.has(chatId))) return;
        JSONObject chat = ensureChat(history, chatId);
        long currentHwm = getReaderHwm(chat, readerMid);
        if (lastMsgId <= currentHwm) return;

        ensureMessageEntries(chat, records);
        boolean marked = markReaderOnMessagesUpTo(chat, readerMid, readerName, readTime, lastMsgId);
        setReaderHwm(chat, readerMid, lastMsgId);
        if (currentHwm == 0 || !records.isEmpty() || marked) {
          SettingsStore.saveReadHistory(history);
        }
      } catch (Throwable ignored) {
      }
    }
  }

  private JSONObject ensureChat(JSONObject history, String chatId) throws Exception {
    JSONObject chats = history.optJSONObject("c");
    if (chats == null) history.put("c", chats = new JSONObject());
    JSONObject chat = chats.optJSONObject(chatId);
    if (chat == null) chats.put(chatId, chat = new JSONObject());
    return chat;
  }

  private long getReaderHwm(JSONObject chat, String readerMid) {
    JSONObject hwm = chat.optJSONObject("rh");
    return hwm == null ? 0L : parseLong(hwm.optString(readerMid, ""), 0L);
  }

  private void setReaderHwm(JSONObject chat, String readerMid, long msgId) throws Exception {
    JSONObject hwm = chat.optJSONObject("rh");
    if (hwm == null) chat.put("rh", hwm = new JSONObject());
    hwm.put(readerMid, String.valueOf(msgId));
  }

  private void ensureMessageEntries(JSONObject chat, List<LineDBUtils.MessageRecord> records)
      throws Exception {
    if (records.isEmpty()) return;
    JSONObject messages = chat.optJSONObject("m");
    if (messages == null) chat.put("m", messages = new JSONObject());

    if (!chat.has("n")) {
      String chatName = records.get(0).chatName;
      if (chatName != null) chat.put("n", chatName);
    }

    for (LineDBUtils.MessageRecord record : records) {
      if (messages.has(record.id)) continue;
      JSONObject msg = new JSONObject();
      msg.put("c", record.text);
      msg.put("sn", record.senderName);
      msg.put("ct", record.timestamp);
      msg.put("r", new JSONObject());
      messages.put(record.id, msg);
    }
  }

  private boolean hasUnmarkedMessagesUpTo(JSONObject chat, String readerMid, long lastMsgId) {
    JSONObject messages = chat.optJSONObject("m");
    if (messages == null) return false;
    Iterator<String> it = messages.keys();
    while (it.hasNext()) {
      String key = it.next();
      if (parseLong(key, Long.MAX_VALUE) > lastMsgId) continue;
      JSONObject msg = messages.optJSONObject(key);
      if (msg == null) continue;
      JSONObject readers = msg.optJSONObject("r");
      if (readers == null || !readers.has(readerMid)) return true;
    }
    return false;
  }

  private boolean markReaderOnMessagesUpTo(
      JSONObject chat, String readerMid, String readerName, long readTime, long lastMsgId)
      throws Exception {
    JSONObject messages = chat.optJSONObject("m");
    if (messages == null) return false;

    boolean marked = false;
    String timeStr = null;

    Iterator<String> it = messages.keys();
    while (it.hasNext()) {
      String key = it.next();
      if (parseLong(key, Long.MAX_VALUE) > lastMsgId) continue;
      JSONObject msg = messages.optJSONObject(key);
      if (msg == null) continue;

      JSONObject readers = msg.optJSONObject("r");
      if (readers == null) {
        readers = new JSONObject();
        msg.put("r", readers);
      }
      if (readers.has(readerMid)) continue;

      if (timeStr == null) {
        timeStr = new SimpleDateFormat(TIME_FMT, Locale.getDefault()).format(new Date(readTime));
      }
      JSONObject info = new JSONObject();
      info.put("n", readerName);
      info.put("t", timeStr);
      readers.put(readerMid, info);
      marked = true;
    }
    return marked;
  }

  private static long parseLong(String s, long fallback) {
    if (s == null || s.isEmpty()) return fallback;
    try {
      return Long.parseLong(s);
    } catch (NumberFormatException e) {
      return fallback;
    }
  }
}
