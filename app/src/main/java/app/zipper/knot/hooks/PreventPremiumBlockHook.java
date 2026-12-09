package app.zipper.knot.hooks;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Parcelable;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.ModuleResources;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public class PreventPremiumBlockHook implements BaseHook {

  private static final String CHANNEL_ID = "knot_premium_block";
  private static final int NOTIFICATION_BASE_ID = 9000;
  private static final int ATTR_HIDDEN_FROM_LIST = 1024;
  private static final String PKG_LINE = "jp.naver.line.android";
  private static final String FRIEND_TRACKING_ROUTE_CLASS =
      "com.linecorp.line.mainchatdata.model.friendtracking.FriendTrackingRoute$ExternalUrlScheme";
  private static final String EXTRA_FRIEND_TRACKING_ROUTE = "USER_PROFILE_FRIEND_TRACKING_ROUTE";
  private static final long RECENT_OP_TTL_MS = 120_000L;
  private static final int MAX_RECENT_OPS = 64;

  private static final ExecutorService executor =
      Executors.newSingleThreadExecutor(r -> new Thread(r, "Knot-PremiumBlock"));
  private static final Map<String, Long> knownBlockers = new ConcurrentHashMap<>();
  private static final Map<String, RecentOp> recentHiddenOps = new ConcurrentHashMap<>();
  private static volatile boolean stateLoaded;

  private static final class RecentOp {
    final long eventTime;
    final long recordedAt;

    RecentOp(long eventTime, long recordedAt) {
      this.eventTime = eventTime;
      this.recordedAt = recordedAt;
    }
  }

  private static final class WriteAdapterSpec {
    final String adapterClass;
    final String methodName;
    final String entityClass;
    final String midField;
    final String profileField;
    final String friendField;
    final String blockedField;

    WriteAdapterSpec(
        String adapterClass,
        String methodName,
        String entityClass,
        String midField,
        String profileField,
        String friendField,
        String blockedField) {
      this.adapterClass = adapterClass;
      this.methodName = methodName;
      this.entityClass = entityClass;
      this.midField = midField;
      this.profileField = profileField;
      this.friendField = friendField;
      this.blockedField = blockedField;
    }
  }

  private static boolean isEnabled() {
    return Main.options.preventPremiumBlock.enabled;
  }

  private static boolean isBlank(String s) {
    return s == null || s.isEmpty();
  }

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.preventPremiumBlock.enabled) return;

    LineVersion.Config version = LineVersion.get();
    if (version == null) return;
    LineVersion.Config.PremiumBlock cfg = version.premiumBlock;
    if (isBlank(cfg.profileEntityClass) || isBlank(cfg.profileEntityShouldHideField)) return;

    executor.execute(PreventPremiumBlockHook::ensureStateLoaded);

    WriteAdapterSpec[] specs = {
      new WriteAdapterSpec(
          cfg.insertContactAdapterClass,
          cfg.insertContactAdapterMethod,
          cfg.contactEntityClass,
          cfg.contactEntityMidField,
          cfg.contactEntityProfileField,
          cfg.contactEntityFriendField,
          cfg.contactEntityBlockedField),
      new WriteAdapterSpec(
          cfg.updateRequiredAdapterClass,
          cfg.updateRequiredAdapterMethod,
          cfg.contactRequiredPartClass,
          cfg.contactRequiredPartMidField,
          cfg.contactRequiredPartProfileField,
          cfg.contactRequiredPartFriendField,
          cfg.contactRequiredPartBlockedField),
      new WriteAdapterSpec(
          cfg.updateProfileAdapterClass,
          cfg.updateProfileAdapterMethod,
          cfg.contactProfileUpdateClass,
          cfg.contactProfileUpdateMidField,
          cfg.contactProfileUpdateProfileField,
          null,
          null)
    };

    ClassLoader cl = lpparam.classLoader;
    int writers = 0;
    for (WriteAdapterSpec spec : specs) {
      if (hookWriteAdapter(cl, cfg, spec)) writers++;
    }
    int mapperHooks = hookContactMapper(cl, cfg);
    int opHooks = hookNotifiedUpdateProfile(cl, cfg, version.unsend);
    Knot.log(
        "Knot: PreventPremiumBlockHook armed (writers="
            + writers
            + "/"
            + specs.length
            + ", mapper="
            + mapperHooks
            + ", op="
            + opHooks
            + ")");
  }

  private static boolean hookWriteAdapter(
      ClassLoader cl, LineVersion.Config.PremiumBlock cfg, WriteAdapterSpec spec) {
    if (isBlank(spec.adapterClass)
        || isBlank(spec.methodName)
        || isBlank(spec.entityClass)
        || isBlank(spec.midField)
        || isBlank(spec.profileField)) {
      return false;
    }
    try {
      Class<?> adapterClass = Reflect.findClass(spec.adapterClass, cl);
      Class<?> entityClass = Reflect.findClass(spec.entityClass, cl);
      Method target = findAdapterBindMethod(adapterClass, spec.methodName);
      if (target == null) {
        Knot.log(
            "Knot: PreventPremiumBlockHook bind method not found: "
                + spec.adapterClass
                + "#"
                + spec.methodName);
        return false;
      }
      target.setAccessible(true);

      Knot.module
          .hook(target)
          .intercept(
              chain -> {
                if (isEnabled()) {
                  try {
                    Object entity = chain.getArg(1);
                    if (entityClass.isInstance(entity)) {
                      handleWriteEntity(entity, spec, cfg);
                    }
                  } catch (Throwable t) {
                    Knot.log("Knot: PreventPremiumBlockHook write intercept failed: " + t);
                  }
                }
                return chain.proceed();
              });
      return true;
    } catch (Throwable t) {
      Knot.log(
          "Knot: PreventPremiumBlockHook adapter hook failed (" + spec.adapterClass + "): " + t);
      return false;
    }
  }

  private static Method findAdapterBindMethod(Class<?> adapterClass, String methodName) {
    for (Method m : adapterClass.getDeclaredMethods()) {
      if (!m.getName().equals(methodName) || Modifier.isAbstract(m.getModifiers())) continue;
      Class<?>[] params = m.getParameterTypes();
      if (params.length == 2 && params[1] == Object.class) return m;
    }
    return null;
  }

  private static void handleWriteEntity(
      Object entity, WriteAdapterSpec spec, LineVersion.Config.PremiumBlock cfg) {
    Object midObj = Reflect.getObjectField(entity, spec.midField);
    if (!(midObj instanceof String)) return;
    String mid = (String) midObj;
    if (mid.isEmpty()) return;

    Object profileEntity = Reflect.getObjectField(entity, spec.profileField);
    if (profileEntity == null) return;

    boolean shouldHide = Reflect.getBooleanField(profileEntity, cfg.profileEntityShouldHideField);
    if (shouldHide) {
      Reflect.setBooleanField(profileEntity, cfg.profileEntityShouldHideField, false);
      String fallbackName = readProfileName(profileEntity, cfg);
      Boolean inMemoryActiveFriend = isActiveFriendEntity(entity, spec, cfg);
      long eventTime = consumeRecentOpTime(mid);
      executor.execute(
          () -> onPremiumBlockDetected(mid, fallbackName, inMemoryActiveFriend, eventTime));
    } else if (knownBlockers.containsKey(mid)) {
      executor.execute(() -> onPremiumBlockCleared(mid));
    }
  }

  private static String readProfileName(Object profileEntity, LineVersion.Config.PremiumBlock cfg) {
    if (isBlank(cfg.profileEntityNameField)) return null;
    try {
      Object name = Reflect.getObjectField(profileEntity, cfg.profileEntityNameField);
      return name instanceof String && !((String) name).isEmpty() ? (String) name : null;
    } catch (Throwable t) {
      return null;
    }
  }

  private static Boolean isActiveFriendEntity(
      Object entity, WriteAdapterSpec spec, LineVersion.Config.PremiumBlock cfg) {
    if (isBlank(spec.friendField)
        || isBlank(spec.blockedField)
        || isBlank(cfg.friendEntityTypeField)
        || isBlank(cfg.blockedDetailTypeField)) {
      return null;
    }
    try {
      Object friendObj = Reflect.getObjectField(entity, spec.friendField);
      Object blockedObj = Reflect.getObjectField(entity, spec.blockedField);
      if (friendObj == null || blockedObj == null) return null;
      Object friendType = Reflect.getObjectField(friendObj, cfg.friendEntityTypeField);
      Object blockedType = Reflect.getObjectField(blockedObj, cfg.blockedDetailTypeField);
      if (!(friendType instanceof Enum) || !(blockedType instanceof Enum)) return null;
      boolean isFriend = !"NOT_FRIEND".equals(((Enum<?>) friendType).name());
      boolean notBlocked = "NOT_BLOCKED".equals(((Enum<?>) blockedType).name());
      return isFriend && notBlocked;
    } catch (Throwable t) {
      return null;
    }
  }

  private static int hookContactMapper(ClassLoader cl, LineVersion.Config.PremiumBlock cfg) {
    if (isBlank(cfg.contactMapperClass)
        || isBlank(cfg.contactMapperMethod)
        || isBlank(cfg.contactDataClass)
        || isBlank(cfg.contactDataShouldHideField)) {
      return 0;
    }
    int hooked = 0;
    try {
      Class<?> mapperClass = Reflect.findClass(cfg.contactMapperClass, cl);
      for (Method m : mapperClass.getDeclaredMethods()) {
        if (!m.getName().equals(cfg.contactMapperMethod)
            || Modifier.isAbstract(m.getModifiers())
            || !m.getReturnType().getName().equals(cfg.contactDataClass)) {
          continue;
        }
        m.setAccessible(true);
        Knot.module
            .hook(m)
            .intercept(
                chain -> {
                  Object result = chain.proceed();
                  if (result != null && isEnabled()) {
                    try {
                      Reflect.setBooleanField(result, cfg.contactDataShouldHideField, false);
                    } catch (Throwable ignored) {
                    }
                  }
                  return result;
                });
        hooked++;
      }
    } catch (Throwable t) {
      Knot.log("Knot: PreventPremiumBlockHook mapper hook failed: " + t);
    }
    return hooked;
  }

  private static int hookNotifiedUpdateProfile(
      ClassLoader cl, LineVersion.Config.PremiumBlock cfg, LineVersion.Config.Unsend unsend) {
    if (isBlank(cfg.notifiedUpdateProfileHandlerClass)
        || isBlank(cfg.methodNotifiedUpdateProfile)
        || isBlank(unsend.operationParam1Field)
        || isBlank(unsend.operationParam2Field)
        || isBlank(unsend.operationCreatedTimeField)) {
      return 0;
    }
    int hooked = 0;
    try {
      Class<?> handlerClass = Reflect.findClass(cfg.notifiedUpdateProfileHandlerClass, cl);
      for (Method m : handlerClass.getDeclaredMethods()) {
        if (!m.getName().equals(cfg.methodNotifiedUpdateProfile)
            || m.getParameterCount() != 3
            || Modifier.isAbstract(m.getModifiers())) {
          continue;
        }
        m.setAccessible(true);
        Knot.module
            .hook(m)
            .intercept(
                chain -> {
                  if (isEnabled()) {
                    recordProfileUpdateOp(chain, unsend);
                  }
                  return chain.proceed();
                });
        hooked++;
      }
    } catch (Throwable t) {
      Knot.log("Knot: PreventPremiumBlockHook op hook failed: " + t);
    }
    return hooked;
  }

  private static void recordProfileUpdateOp(
      XposedInterface.Chain chain, LineVersion.Config.Unsend unsend) {
    try {
      Object op = chain.getArg(1);
      if (op == null) return;
      Object p1 = Reflect.getObjectField(op, unsend.operationParam1Field);
      Object p2 = Reflect.getObjectField(op, unsend.operationParam2Field);
      if (!(p1 instanceof String) || !(p2 instanceof String)) return;
      String mid = (String) p1;
      if (mid.isEmpty()) return;
      int attrs = Integer.parseInt((String) p2);
      if ((attrs & ATTR_HIDDEN_FROM_LIST) == 0) return;

      long now = System.currentTimeMillis();
      long createdTime = Reflect.getLongField(op, unsend.operationCreatedTimeField);
      long ts = createdTime > 0 ? createdTime : now;
      pruneRecentOps(now);
      recentHiddenOps.put(mid, new RecentOp(ts, now));
    } catch (Throwable ignored) {
    }
  }

  private static long consumeRecentOpTime(String mid) {
    RecentOp recorded = recentHiddenOps.remove(mid);
    long now = System.currentTimeMillis();
    if (recorded != null && now - recorded.recordedAt <= RECENT_OP_TTL_MS) {
      return recorded.eventTime;
    }
    return now;
  }

  private static void pruneRecentOps(long now) {
    if (recentHiddenOps.size() < MAX_RECENT_OPS) return;
    Iterator<Map.Entry<String, RecentOp>> it = recentHiddenOps.entrySet().iterator();
    while (it.hasNext()) {
      Map.Entry<String, RecentOp> e = it.next();
      if (now - e.getValue().recordedAt > RECENT_OP_TTL_MS) it.remove();
    }
  }

  private static void onPremiumBlockDetected(
      String mid, String fallbackName, Boolean inMemoryActiveFriend, long timestamp) {
    ensureStateLoaded();
    if (knownBlockers.containsKey(mid)) return;

    LineDBUtils.ContactRelation rel = LineDBUtils.resolveContactRelation(mid);
    boolean isActiveFriend =
        inMemoryActiveFriend != null
            ? inMemoryActiveFriend
            : (rel != null && rel.isFriend && !rel.isBlocked);
    if (!isActiveFriend) return;

    long detectedAt = timestamp > 0 ? timestamp : System.currentTimeMillis();
    knownBlockers.put(mid, detectedAt);
    saveState();

    String displayName =
        rel != null && !isBlank(rel.name)
            ? rel.name
            : (!isBlank(fallbackName) ? fallbackName : mid);
    Context context = Knot.currentApplication();
    if (context != null) {
      issueNotification(context, mid, displayName, detectedAt);
    }
  }

  private static void onPremiumBlockCleared(String mid) {
    ensureStateLoaded();
    if (knownBlockers.remove(mid) != null) {
      saveState();
    }
  }

  private static void ensureStateLoaded() {
    if (stateLoaded) return;
    synchronized (PreventPremiumBlockHook.class) {
      if (stateLoaded) return;
      JSONObject json =
          SettingsStore.isConfigured() ? SettingsStore.loadPremiumBlockers() : new JSONObject();
      Iterator<String> keys = json.keys();
      while (keys.hasNext()) {
        String mid = keys.next();
        long ts = json.optLong(mid, 0L);
        if (!mid.isEmpty() && ts > 0L) {
          knownBlockers.put(mid, ts);
        }
      }
      stateLoaded = true;
    }
  }

  private static void saveState() {
    if (!SettingsStore.isConfigured()) return;
    JSONObject json = new JSONObject();
    for (Map.Entry<String, Long> entry : knownBlockers.entrySet()) {
      try {
        json.put(entry.getKey(), entry.getValue());
      } catch (Throwable ignored) {
      }
    }
    SettingsStore.savePremiumBlockers(json);
  }

  private static void issueNotification(
      Context context, String mid, String displayName, long timestamp) {
    NotificationManager nm =
        (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    if (nm == null) return;

    nm.createNotificationChannel(
        new NotificationChannel(
            CHANNEL_ID,
            ModuleResources.get(R.string.premium_block_notif_channel),
            NotificationManager.IMPORTANCE_DEFAULT));

    int notifId = NOTIFICATION_BASE_ID + (mid.hashCode() & 0x0FFFFFFF);
    Intent intent = buildNotificationIntent(context, mid);

    PendingIntent pi =
        PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

    Notification.Builder builder = new Notification.Builder(context, CHANNEL_ID);
    int knotIconId = ModuleResources.drawableId("ic_knot");
    if (knotIconId != 0) {
      builder.setSmallIcon(Icon.createWithResource(ModuleResources.MODULE_PACKAGE, knotIconId));
    } else {
      builder.setSmallIcon(android.R.drawable.ic_dialog_info);
    }

    String title = ModuleResources.get(R.string.premium_block_notif_title);
    String body = ModuleResources.get(R.string.premium_block_notif_body, displayName);
    builder
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(new Notification.BigTextStyle().bigText(body))
        .setAutoCancel(true)
        .setContentIntent(pi);

    if (timestamp > 0) {
      builder.setWhen(timestamp);
      builder.setShowWhen(true);
      builder.setSubText(
          new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
              .format(new Date(timestamp)));
    }

    nm.notify(notifId, builder.build());
  }

  private static Intent buildNotificationIntent(Context context, String mid) {
    LineVersion.Config version = LineVersion.get();
    Intent intent = buildProfileIntent(context, version, mid);
    if (intent == null) intent = buildChatIntent(context, version, mid);
    if (intent == null) intent = buildFallbackIntent(context, version, mid);
    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    return intent;
  }

  private static Intent buildProfileIntent(
      Context context, LineVersion.Config version, String mid) {
    if (version == null
        || isBlank(version.profileTimestamps.activityClass)
        || isBlank(version.profileTimestamps.midExtraKey)) {
      return null;
    }
    try {
      ClassLoader cl = context.getClassLoader();
      Class<?> profileActivityCls = cl.loadClass(version.profileTimestamps.activityClass);
      Parcelable trackingRoute = resolveFriendTrackingRoute(cl);
      if (trackingRoute == null) return null;
      Intent intent = new Intent(context, profileActivityCls);
      intent.putExtra(version.profileTimestamps.midExtraKey, mid);
      intent.putExtra(EXTRA_FRIEND_TRACKING_ROUTE, trackingRoute);
      return intent;
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static Intent buildChatIntent(Context context, LineVersion.Config version, String mid) {
    if (version == null
        || isBlank(version.notification.chatHistoryRequestClass)
        || isBlank(version.notification.chatHistoryActivityLaunchActivityClass)) {
      return null;
    }
    try {
      ClassLoader cl = context.getClassLoader();
      Class<?> reqCls = cl.loadClass(version.notification.chatHistoryRequestClass);
      Object request = Reflect.newInstance(reqCls, mid, false);
      Intent intent = new Intent();
      intent.setClassName(PKG_LINE, version.notification.chatHistoryActivityLaunchActivityClass);
      intent.putExtra("chatHistoryRequest", (Parcelable) request);
      return intent;
    } catch (Throwable ignored) {
      return null;
    }
  }

  private static Intent buildFallbackIntent(
      Context context, LineVersion.Config version, String mid) {
    Intent intent = new Intent();
    if (version != null && !isBlank(version.main.mainActivity)) {
      intent.setClassName(PKG_LINE, version.main.mainActivity);
      intent.putExtra("chatId", mid);
      return intent;
    }
    Intent launch = context.getPackageManager().getLaunchIntentForPackage(PKG_LINE);
    return launch != null ? launch : intent.setPackage(PKG_LINE);
  }

  private static Parcelable resolveFriendTrackingRoute(ClassLoader cl) {
    try {
      Class<?> cls = cl.loadClass(FRIEND_TRACKING_ROUTE_CLASS);
      Object instance = cls.getField("INSTANCE").get(null);
      return instance instanceof Parcelable ? (Parcelable) instance : null;
    } catch (Throwable ignored) {
      return null;
    }
  }
}
