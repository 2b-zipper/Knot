package app.zipper.knot.hooks;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.utils.ModuleResources;
import java.lang.ref.WeakReference;

public class LineForegroundKeepAliveHook implements BaseHook {

  private static final String KEEP_ALIVE_ACTION = "app.zipper.knot.action.LINE_KEEP_ALIVE";
  private static final String KEEP_ALIVE_CHANNEL_ID = "knot_line_keep_alive";
  private static final int KEEP_ALIVE_NOTIFICATION_ID = 0x4b4e5446;

  private static final int MAX_RESTART_ATTEMPTS = 5;
  private static final long RESTART_BASE_DELAY_MS = 5000L;
  private static final long RESTART_MAX_DELAY_MS = 300_000L; // 5min

  private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

  private static volatile Context appContext;
  private static volatile String serviceClass;
  private static volatile boolean mainProcess;
  private static volatile WeakReference<Service> activeService;
  private static volatile boolean keepAliveActive;
  private static volatile int restartAttempts;
  private static Runnable pendingStart;

  private static boolean isEnabled() {
    return Main.options.lineForegroundKeepAlive.enabled;
  }

  private static Notification buildNotification(Context context) {
    NotificationManager notificationManager =
        (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notificationManager != null) {
      NotificationChannel channel =
          new NotificationChannel(
              KEEP_ALIVE_CHANNEL_ID,
              ModuleResources.get(R.string.keep_alive_channel_name),
              NotificationManager.IMPORTANCE_LOW);
      channel.setDescription(ModuleResources.get(R.string.keep_alive_notification_text));
      channel.setShowBadge(false);
      notificationManager.createNotificationChannel(channel);
    }

    int smallIcon = context.getApplicationInfo().icon;
    if (smallIcon == 0) {
      smallIcon = android.R.drawable.stat_notify_sync;
    }

    String notificationText = ModuleResources.get(R.string.keep_alive_notification_text);
    Notification.Builder builder =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? new Notification.Builder(context, KEEP_ALIVE_CHANNEL_ID)
            : new Notification.Builder(context);
    builder
        .setSmallIcon(smallIcon)
        .setContentTitle("LINE")
        .setContentText(notificationText)
        .setStyle(new Notification.BigTextStyle().bigText(notificationText))
        .setOngoing(true)
        .setShowWhen(false)
        .setLocalOnly(true)
        .setCategory(Notification.CATEGORY_SERVICE)
        .addAction(
            android.R.drawable.ic_menu_manage,
            ModuleResources.get(R.string.keep_alive_notification_settings),
            buildSettingsPendingIntent(context));

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
      builder.setPriority(Notification.PRIORITY_LOW);
    }

    return builder.build();
  }

  private static PendingIntent buildSettingsPendingIntent(Context context) {
    Intent intent;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      intent = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
      intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
      intent.putExtra(Settings.EXTRA_CHANNEL_ID, KEEP_ALIVE_CHANNEL_ID);
    } else {
      intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
      intent.setData(Uri.parse("package:" + context.getPackageName()));
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

    int flags = PendingIntent.FLAG_UPDATE_CURRENT;
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      flags |= PendingIntent.FLAG_IMMUTABLE;
    }
    return PendingIntent.getActivity(context, 0, intent, flags);
  }

  private static int getForegroundServiceType() {
    return android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
  }

  private static void startKeepAlive(Service service) {
    Notification notification = buildNotification(service);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      service.startForeground(KEEP_ALIVE_NOTIFICATION_ID, notification, getForegroundServiceType());
      return;
    }
    service.startForeground(KEEP_ALIVE_NOTIFICATION_ID, notification);
  }

  private static Context resolveContext() {
    Context ctx = appContext != null ? appContext : SettingsStore.getContext();
    if (ctx == null) return null;
    Context application = ctx.getApplicationContext();
    return application != null ? application : ctx;
  }

  private static void requestKeepAlive() {
    String cls = serviceClass;
    Context targetContext = resolveContext();
    if (!isEnabled() || targetContext == null || cls == null || keepAliveActive) {
      return;
    }

    try {
      Intent intent = new Intent(KEEP_ALIVE_ACTION);
      intent.setClassName(targetContext.getPackageName(), cls);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        targetContext.startForegroundService(intent);
      } else {
        targetContext.startService(intent);
      }
      Knot.log("requested LINE foreground keep-alive service");
    } catch (Throwable t) {
      Knot.log("Knot: failed to start LINE foreground keep-alive service: " + t);
    }
  }

  private static void postStart(long delayMs, boolean replaceExisting) {
    if (!isEnabled() || serviceClass == null) return;
    synchronized (LineForegroundKeepAliveHook.class) {
      if (keepAliveActive) return;
      if (pendingStart != null) {
        if (!replaceExisting) return;
        MAIN_HANDLER.removeCallbacks(pendingStart);
      }
      Runnable task =
          () -> {
            synchronized (LineForegroundKeepAliveHook.class) {
              pendingStart = null;
            }
            if (isEnabled()) requestKeepAlive();
          };
      pendingStart = task;
      MAIN_HANDLER.postDelayed(task, delayMs);
    }
  }

  private static void scheduleRestart() {
    if (!isEnabled()) return;
    int attempts = restartAttempts;
    if (attempts >= MAX_RESTART_ATTEMPTS) {
      Knot.log(
          "Knot: LINE foreground keep-alive: max restart attempts ("
              + MAX_RESTART_ATTEMPTS
              + ") reached; relying on START_STICKY only");
      return;
    }

    restartAttempts = attempts + 1;
    long delay = Math.min(RESTART_BASE_DELAY_MS << attempts, RESTART_MAX_DELAY_MS);
    Knot.log(
        "Knot: LINE foreground keep-alive service destroyed; scheduling restart in "
            + delay
            + "ms (attempt "
            + (attempts + 1)
            + "/"
            + MAX_RESTART_ATTEMPTS
            + ")");
    postStart(delay, true);
  }

  private static void stopForegroundAndSelf(Service service) {
    try {
      service.stopForeground(Service.STOP_FOREGROUND_REMOVE);
      service.stopSelf();
    } catch (Throwable t) {
      Knot.log("Knot: failed to stop foreground keep-alive service: " + t);
    }
  }

  private static void stopKeepAlive() {
    boolean shouldStop;
    synchronized (LineForegroundKeepAliveHook.class) {
      shouldStop = keepAliveActive || pendingStart != null;
      if (pendingStart != null) {
        MAIN_HANDLER.removeCallbacks(pendingStart);
        pendingStart = null;
      }
      keepAliveActive = false;
      restartAttempts = 0;
    }
    Service service = activeService != null ? activeService.get() : null;
    activeService = null;
    if (!shouldStop && service == null) return;

    if (service != null) stopForegroundAndSelf(service);

    Context ctx = resolveContext();
    String cls = serviceClass;
    if (ctx != null) {
      if (cls != null) {
        try {
          ctx.stopService(new Intent().setClassName(ctx.getPackageName(), cls));
        } catch (Throwable t) {
          Knot.log("Knot: failed to call stopService for keep-alive: " + t);
        }
      }
      try {
        NotificationManager nm =
            (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(KEEP_ALIVE_NOTIFICATION_ID);
      } catch (Throwable ignored) {
      }
    }
    Knot.log("Knot: LINE foreground keep-alive service stopped");
  }

  public static void syncState() {
    if (!mainProcess || serviceClass == null) return;
    if (isEnabled()) {
      postStart(0L, false);
    } else {
      stopKeepAlive();
    }
  }

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config versionConfig = LineVersion.get();
    if (versionConfig == null || versionConfig.foregroundKeepAlive == null) {
      return;
    }

    final String targetService = versionConfig.foregroundKeepAlive.serviceClass;
    if (targetService.isEmpty()) {
      return;
    }

    serviceClass = targetService;
    mainProcess = lpparam.processName == null || lpparam.packageName.equals(lpparam.processName);
    Context initial = SettingsStore.getContext();
    if (initial != null) appContext = initial.getApplicationContext();

    Knot.module
        .hook(Reflect.findMethodExact(Application.class, "onCreate"))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              if (!(chain.getThisObject() instanceof Application)) return result;
              Application application = (Application) chain.getThisObject();
              appContext = application.getApplicationContext();

              if (mainProcess && isEnabled()) postStart(3000L, false);
              return result;
            });

    Knot.module
        .hook(
            Reflect.findMethodExact(
                targetService,
                lpparam.classLoader,
                "onStartCommand",
                Intent.class,
                int.class,
                int.class))
        .intercept(
            chain -> {
              Intent intent = (Intent) chain.getArg(0);
              if (intent == null || !KEEP_ALIVE_ACTION.equals(intent.getAction())) {
                return chain.proceed();
              }

              Service service = (Service) chain.getThisObject();
              if (!isEnabled()) {
                // Satisfy Android O+'s foreground-start contract if toggled off while starting.
                try {
                  startKeepAlive(service);
                } catch (Throwable ignored) {
                }
                stopForegroundAndSelf(service);
                keepAliveActive = false;
                activeService = null;
                return Service.START_NOT_STICKY;
              }

              try {
                startKeepAlive(service);
                activeService = new WeakReference<>(service);
                keepAliveActive = true;
                restartAttempts = 0;
                Knot.log("Knot: LINE foreground keep-alive service is active");
                return Service.START_STICKY;
              } catch (Throwable t) {
                Knot.log("Knot: failed to activate LINE foreground keep-alive service: " + t);
                return Service.START_NOT_STICKY;
              }
            });

    Knot.module
        .hook(Reflect.findMethodExact(targetService, lpparam.classLoader, "onDestroy"))
        .intercept(
            chain -> {
              Object result = chain.proceed();
              WeakReference<Service> ref = activeService;
              if (ref != null && ref.get() == chain.getThisObject()) {
                activeService = null;
              }
              boolean wasActive = keepAliveActive;
              keepAliveActive = false;
              if (wasActive && isEnabled() && resolveContext() != null) scheduleRestart();
              return result;
            });

    Knot.log("LineForegroundKeepAliveHook installed");
  }
}
