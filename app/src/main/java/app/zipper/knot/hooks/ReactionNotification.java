package app.zipper.knot.hooks;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.StatusBarNotification;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.ModuleResources;
import io.github.libxposed.api.XposedInterface;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

public class ReactionNotification implements BaseHook {

  public static final String TARGET_ALL = "all";
  public static final String TARGET_OWN = "own";

  private static final String CHANNEL_ID = "knot_reaction";
  private static final int NOTIFICATION_BASE_ID = 8000;
  private static final String OP_TYPE_REACTION = "NOTIFIED_SEND_REACTION";
  private static final String PKG_LINE = "jp.naver.line.android";

  private static final ExecutorService reactionExecutor =
      Executors.newSingleThreadExecutor(
          r -> {
            Thread t = new Thread(r, "Knot-ReactionNotif");
            t.setDaemon(true);
            return t;
          });
  private static volatile String currentChatMid = null;

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    if (!config.reactionNotification.enabled) return;

    LineVersion.Config cfg = LineVersion.get();

    XposedInterface.Hooker activityTracker =
        chain -> {
          Object result = chain.proceed();
          boolean isChat =
              chain.getThisObject().getClass().getName().equals(cfg.chatHeader.chatHistoryActivity);

          if (chain.getExecutable().getName().equals("onResume")) {
            if (isChat) {
              try {
                android.app.Activity activity = (android.app.Activity) chain.getThisObject();
                String chatId = activity.getIntent().getStringExtra("chatId");
                if (chatId == null) chatId = activity.getIntent().getStringExtra("chat_id");

                if (chatId == null) {
                  Object request = Reflect.getObjectField(activity, cfg.chatActivity.chatIdField);
                  if (request != null) {
                    chatId = (String) Reflect.callMethod(request, cfg.chatActivity.methodGetChatId);
                  }
                }
                currentChatMid = chatId;
                clearChatNotifications(activity, chatId);
              } catch (Throwable ignored) {
              }
            } else {
              currentChatMid = null;
            }
          } else if (isChat) {
            currentChatMid = null;
          }
          return result;
        };

    try {
      Knot.module
          .hook(Reflect.findMethodExact(android.app.Activity.class, "onResume"))
          .intercept(activityTracker);
      Knot.module
          .hook(Reflect.findMethodExact(android.app.Activity.class, "onPause"))
          .intercept(activityTracker);
    } catch (Throwable t) {
      Knot.log("Knot: Chat tracking hook failed: " + t.getMessage());
    }

    try {
      Knot.hookAll(
          Reflect.findClass(cfg.unsend.notifiedSendReactionHandlerClass, lpparam.classLoader),
          cfg.unsend.methodReadBuffer,
          chain -> {
            Object result = chain.proceed();
            if (Main.options.reactionNotification.enabled) {
              try {
                processOperation(chain);
              } catch (Exception ignored) {
              }
            }
            return result;
          });
    } catch (Throwable t) {
      Knot.log("Knot: Reaction hook failed: " + t.getMessage());
    }
  }

  private void processOperation(XposedInterface.Chain chain) throws Exception {
    LineVersion.Config cfg = LineVersion.get();
    Object op = chain.getArg(1);
    if (op == null || op.getClass().getName().startsWith("java.")) return;

    Object type = Reflect.getObjectField(op, cfg.unsend.operationTypeField);
    if (type == null || !OP_TYPE_REACTION.equals(type.toString())) return;

    String messageId = (String) Reflect.getObjectField(op, cfg.unsend.operationParam1Field);
    String dataJson = (String) Reflect.getObjectField(op, cfg.unsend.operationParam2Field);
    String reactorMid = (String) Reflect.getObjectField(op, cfg.unsend.operationParam3Field);

    if (dataJson == null || reactorMid == null) return;

    JSONObject json = new JSONObject(dataJson);
    String chatMid = json.optString("chatMid");
    if (chatMid.isEmpty() || chatMid.equals(currentChatMid)) return;

    JSONObject curr = json.optJSONObject("curr");
    if (curr == null || curr.length() == 0) return;

    boolean hasReaction =
        curr.optInt("predefinedReactionType") > 0
            || !curr.optString("externalReactionType").isEmpty()
            || !curr.optString("productId").isEmpty()
            || !curr.optString("sticonId").isEmpty()
            || !curr.optString("emojiId").isEmpty()
            || curr.has("paidReactionType")
            || curr.has("paidReaction");
    if (!hasReaction) return;

    long timestamp = Reflect.getLongField(op, cfg.unsend.operationCreatedTimeField);
    Context context = Knot.currentApplication();
    if (context == null) return;
    Context appContext =
        context.getApplicationContext() != null ? context.getApplicationContext() : context;
    JSONObject currCopy = curr;
    reactionExecutor.execute(
        () -> {
          try {
            if (TARGET_OWN.equals(Main.options.reactionNotificationTarget.value)
                && !LineDBUtils.isOwnMessage(messageId)) {
              return;
            }
            if (chatMid.equals(currentChatMid)) return;

            Bitmap reactionIcon = resolveReactionIcon(appContext, currCopy);
            if (reactionIcon == null) {
              reactionIcon = loadBitmapFromResource(appContext, "chat_ui_ic_reaction_fallback");
            }

            String reactorName = LineDBUtils.resolveMemberName(reactorMid);
            if (reactorName == null) reactorName = reactorMid;

            String messageSnippet = LineDBUtils.resolveMessageContent(messageId);
            if (messageSnippet == null || messageSnippet.isEmpty()) {
              messageSnippet = ModuleResources.get(R.string.read_history_unknown_msg);
            }

            int notifId = NOTIFICATION_BASE_ID + (chatMid + messageId + reactorMid).hashCode();
            String title = ModuleResources.get(R.string.reaction_notif_title, reactorName);

            if (!Main.options.reactionNotification.enabled || chatMid.equals(currentChatMid)) {
              return;
            }
            issueNotification(
                appContext, title, messageSnippet, chatMid, reactionIcon, notifId, timestamp);
          } catch (Throwable ignored) {
          }
        });
  }

  private Bitmap resolveReactionIcon(Context context, JSONObject curr) {
    if (curr == null) return null;

    String productId = curr.optString("productId");
    String sticonId = curr.optString("sticonId", curr.optString("emojiId"));

    JSONObject paid = curr.optJSONObject("paidReactionType");
    if (paid == null) paid = curr.optJSONObject("paidReaction");

    if (paid != null) {
      if (productId.isEmpty()) productId = paid.optString("productId");
      if (sticonId.isEmpty()) sticonId = paid.optString("sticonId", paid.optString("emojiId"));
    }

    if (!productId.isEmpty() && !sticonId.isEmpty()) {
      Bitmap sticon = loadSticonBitmap(context, productId, sticonId);
      if (sticon != null) return sticon;
    }

    String external = curr.optString("externalReactionType");
    if (external != null && external.startsWith("PAID_")) {
      String[] parts = external.split("_");
      if (parts.length >= 3) {
        Bitmap sticon = loadSticonBitmap(context, parts[1], parts[2]);
        if (sticon != null) return sticon;
      }
    }

    int reactionType = curr.optInt("predefinedReactionType");
    Bitmap bitmap = loadRawBitmapFromResource(context, getReactionRawResourceName(reactionType));
    if (bitmap != null) return bitmap;
    return loadBitmapFromResource(context, getReactionResourceName(reactionType));
  }

  private Bitmap loadSticonBitmap(Context context, String productId, String sticonId) {
    String[] paths = {
      "/sdcard/Android/data/"
          + PKG_LINE
          + "/files/sticon/"
          + productId
          + "/sticon/android/"
          + sticonId
          + ".png",
      "/sdcard/Android/data/"
          + PKG_LINE
          + "/files/sticon/"
          + productId
          + "/android/"
          + sticonId
          + ".png",
      context.getFilesDir().getParent() + "/app_sticon/" + productId + "/" + sticonId + ".png"
    };

    for (String path : paths) {
      File f = new File(path);
      if (f.exists()) {
        Bitmap b = BitmapFactory.decodeFile(path);
        if (b != null) return b;
      }
    }

    String[] urls = {
      "https://stickershop.line-scdn.net/sticonshop/v1/"
          + productId
          + "/sticon/android/"
          + sticonId
          + ".png",
      "https://stickershop.line-scdn.net/sticonshop/v1/product/android/"
          + productId
          + "/"
          + sticonId
          + ".png",
      "https://stickershop.line-scdn.net/sticon/"
          + productId
          + "/ANDROID/sticon/"
          + sticonId
          + ".png"
    };

    return downloadBitmap(context, urls);
  }

  private Bitmap downloadBitmap(Context context, String[] urls) {
    String ua = "Line/26.6.0";
    try {
      String verName = LineVersion.getVersionName(context);
      if (verName != null && !verName.isEmpty()) ua = "Line/" + verName;
    } catch (Throwable ignored) {
    }

    for (String urlStr : urls) {
      HttpURLConnection conn = null;
      try {
        conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(3000);
        conn.setRequestProperty("User-Agent", ua);

        if (conn.getResponseCode() == 200) {
          try (InputStream is = new BufferedInputStream(conn.getInputStream())) {
            Bitmap b = BitmapFactory.decodeStream(is);
            if (b != null) return b;
          }
        }
      } catch (Exception ignored) {
      } finally {
        if (conn != null) conn.disconnect();
      }
    }
    return null;
  }

  private Bitmap loadRawBitmapFromResource(Context context, String resName) {
    if (resName == null) return null;
    try {
      Resources res = context.getResources();
      int resId = res.getIdentifier(resName, "raw", PKG_LINE);
      if (resId == 0) return null;
      try (InputStream is = res.openRawResource(resId)) {
        return BitmapFactory.decodeStream(is);
      }
    } catch (Exception ignored) {
    }
    return null;
  }

  private Bitmap loadBitmapFromResource(Context context, String resName) {
    if (resName == null) return null;
    try {
      Resources res = context.getResources();
      int resId = res.getIdentifier(resName, "drawable", PKG_LINE);
      if (resId == 0) return null;
      Bitmap bitmap = BitmapFactory.decodeResource(res, resId);
      if (bitmap != null) return bitmap;
      Drawable drawable = res.getDrawable(resId, context.getTheme());
      if (drawable == null) return null;
      int w = drawable.getIntrinsicWidth() > 0 ? drawable.getIntrinsicWidth() : 96;
      int h = drawable.getIntrinsicHeight() > 0 ? drawable.getIntrinsicHeight() : 96;
      Bitmap rendered = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(rendered);
      drawable.setBounds(0, 0, w, h);
      drawable.draw(canvas);
      return rendered;
    } catch (Exception ignored) {
    }
    return null;
  }

  private String getReactionRawResourceName(int type) {
    switch (type) {
      case 2:
        return "great";
      case 3:
        return "favourite";
      case 4:
        return "hilarious";
      case 5:
        return "envious";
      case 6:
        return "sad";
      case 7:
        return "shocked";
      default:
        return null;
    }
  }

  private String getReactionResourceName(int type) {
    switch (type) {
      case 2:
        return "chat_ui_reaction_sheet_like";
      case 3:
        return "chat_ui_reaction_sheet_love";
      case 4:
        return "chat_ui_reaction_sheet_fun";
      case 5:
        return "chat_ui_reaction_sheet_envy";
      case 6:
        return "chat_ui_reaction_sheet_sad";
      case 7:
        return "chat_ui_reaction_sheet_surprise";
      default:
        return null;
    }
  }

  private void issueNotification(
      Context context,
      String title,
      String body,
      String chatMid,
      Bitmap icon,
      int notifId,
      long timestamp) {
    NotificationManager nm =
        (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    if (nm == null) return;

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      nm.createNotificationChannel(
          new NotificationChannel(CHANNEL_ID, "Reactions", NotificationManager.IMPORTANCE_DEFAULT));
    }

    Intent intent = new Intent();
    try {
      ClassLoader cl = context.getClassLoader();
      Class<?> reqCls = cl.loadClass(LineVersion.get().notification.chatHistoryRequestClass);
      boolean isGroup = chatMid.startsWith("g") || chatMid.startsWith("c");
      Object request = Reflect.newInstance(reqCls, chatMid, isGroup);

      intent.setClassName(
          PKG_LINE, LineVersion.get().notification.chatHistoryActivityLaunchActivityClass);
      intent.putExtra("chatHistoryRequest", (Parcelable) request);
    } catch (Exception e) {
      intent.setClassName(PKG_LINE, LineVersion.get().main.mainActivity);
      intent.putExtra("chatId", chatMid);
    }
    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

    PendingIntent pi =
        PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

    Notification.Builder builder =
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            ? new Notification.Builder(context, CHANNEL_ID)
            : new Notification.Builder(context);

    int knotIconId = ModuleResources.drawableId("ic_knot");
    if (knotIconId != 0) {
      builder.setSmallIcon(Icon.createWithResource(ModuleResources.MODULE_PACKAGE, knotIconId));
    } else {
      builder.setSmallIcon(android.R.drawable.ic_dialog_info);
    }

    builder
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(new Notification.BigTextStyle().bigText(body))
        .setAutoCancel(true)
        .setContentIntent(pi);

    Bundle extras = new Bundle();
    extras.putString("chatMid", chatMid);
    builder.addExtras(extras);

    if (timestamp > 0) {
      builder.setWhen(timestamp);
      builder.setShowWhen(true);
    }

    String timeStr =
        new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
            .format(new Date(timestamp));
    builder.setSubText(timeStr);

    if (icon != null) builder.setLargeIcon(icon);
    nm.notify(notifId, builder.build());
  }

  private void clearChatNotifications(Context context, String chatMid) {
    if (chatMid == null || chatMid.isEmpty()) return;
    Context appCtx =
        context.getApplicationContext() != null ? context.getApplicationContext() : context;
    reactionExecutor.execute(
        () -> {
          NotificationManager nm =
              (NotificationManager) appCtx.getSystemService(Context.NOTIFICATION_SERVICE);
          if (nm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
          try {
            for (StatusBarNotification sbn : nm.getActiveNotifications()) {
              Notification n = sbn.getNotification();
              if (n != null && CHANNEL_ID.equals(n.getChannelId())) {
                String mid = n.extras.getString("chatMid");
                if (chatMid.equals(mid)) {
                  nm.cancel(sbn.getId());
                }
              }
            }
          } catch (Throwable ignored) {
          }
        });
  }
}
