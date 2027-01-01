package app.zipper.knot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.Looper;
import androidx.annotation.NonNull;
import app.zipper.knot.hooks.*;
import app.zipper.knot.ui.DebugMenu;
import app.zipper.knot.ui.settings.KnotSettingsDialog;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class Main extends XposedModule {

  public static final String TAG = "Knot";
  public static final KnotConfig options = new KnotConfig();
  private static final String LINE_PKG = "jp.naver.line.android";

  private static volatile boolean initialized;

  public static final class HookResult {
    public final String name;
    public final boolean failed;
    public final List<String> logs;

    HookResult(String name, boolean failed, List<String> logs) {
      this.name = name;
      this.failed = failed;
      this.logs = logs;
    }
  }

  private static final List<HookResult> hookResults = new ArrayList<>();

  public static List<HookResult> hookResults() {
    synchronized (hookResults) {
      return new ArrayList<>(hookResults);
    }
  }

  @Override
  public void onModuleLoaded(@NonNull ModuleLoadedParam param) {
    Knot.module = this;
    Knot.processName = param.getProcessName();
    Knot.log("Knot loaded in " + param.getProcessName());
  }

  @Override
  public void onPackageReady(@NonNull PackageReadyParam param) {
    if (!LINE_PKG.equals(param.getPackageName())) return;
    String proc = Knot.processName;
    if (proc != null
        && (proc.contains(":sandboxed_process") || proc.contains(":privileged_process"))) {
      return;
    }
    Knot.module = this;
    bootstrap(param);
  }

  private static boolean isMainProcess(LoadParam lpparam) {
    return lpparam.processName == null || LINE_PKG.equals(lpparam.processName);
  }

  private void bootstrap(PackageReadyParam param) {
    LoadParam lpparam =
        new LoadParam(param.getClassLoader(), param.getPackageName(), Knot.processName);

    // AOT can inline the small ContextWrapper.attachBaseContext and bypass that hook (issue #39).
    // LINE's own override cannot be: its only caller is Application.attach in the boot image.
    hookAttachBaseContext(applicationClass(param), lpparam);
    hookAttachBaseContext(ContextWrapper.class, lpparam);

    // Non-null only once the application attached, so the hooks above went in too late for it
    Context attached = Knot.currentApplication();
    if (attached != null) initialize(attached, lpparam, "late dispatch");
  }

  private void hookAttachBaseContext(Class<?> owner, LoadParam lpparam) {
    if (owner == null) return;
    Method method;
    try {
      method = owner.getDeclaredMethod("attachBaseContext", Context.class);
    } catch (NoSuchMethodException absent) {
      return;
    }
    try {
      hook(method)
          .intercept(
              chain -> {
                Object result = chain.proceed();
                if (initialized) return result;
                Context context = (Context) chain.getArg(0);
                if (context != null) initialize(context, lpparam, owner.getSimpleName());
                return result;
              });
    } catch (Throwable t) {
      Knot.log("Knot: attachBaseContext hook failed on " + owner.getName() + ": " + t);
    }
  }

  private static Class<?> applicationClass(PackageReadyParam param) {
    ApplicationInfo info = param.getApplicationInfo();
    String name = info == null ? null : info.className;
    if (name == null || name.isEmpty()) return null;
    try {
      return Class.forName(name, false, param.getClassLoader());
    } catch (Throwable t) {
      Knot.log("Knot: application class unavailable: " + t);
      return null;
    }
  }

  // via is logged so a stuck install shows which route reached this, if any
  private void initialize(Context context, LoadParam lpparam, String via) {
    synchronized (Main.class) {
      if (initialized) return;
      initialized = true;
    }
    Knot.log("Knot: bootstrap via " + via);

    ModuleResources.attach(context);
    if (isMainProcess(lpparam)) DebugMenu.install();

    if (LineVersion.load(context, lpparam.classLoader) == null) {
      handleUnsupportedVersion(lpparam);
    } else {
      initializeModule(context, lpparam);
    }
  }

  private void initializeModule(Context context, LoadParam lpparam) {
    SettingsStore.setContext(context);
    SettingsStore.setWriteFailureListener(
        () -> {
          SettingsStore.load(options);
          KnotSettingsDialog.notifySaveFailed();
        });
    SettingsStore.load(options);
    SettingsStore.setLoaded(true);
    // Re-read the language now that the store can serve it
    ModuleResources.invalidate();

    Knot.log("Knot: Initializing Knot hooks...");

    if (!isMainProcess(lpparam)) {
      if (options.reactionNotification.enabled) applyHook(new ReactionNotification(), lpparam);
      if (options.removeNotificationMuteButton.enabled) applyHook(new NotificationHook(), lpparam);
      if (options.stackMessageNotifications.enabled) {
        applyHook(new StackMessageNotificationsHook(), lpparam);
      }
      if (options.notificationMediaPreview.enabled) {
        applyHook(new NotificationMediaSourceHook(), lpparam);
        applyHook(new NotificationMediaPreviewHook(), lpparam);
      }
      if (options.notificationMarkAsRead.enabled) {
        applyHook(new NotificationMarkReadHook(), lpparam);
      }
      applyHook(new LineForegroundKeepAliveHook(), lpparam);
      applyHook(new GmsAvailabilityHook(), lpparam);
      applyHook(new GoogleSignInRedirectHook(), lpparam);
      if (options.experimentalFcmFix.enabled) applyHook(new FcmFixHook(), lpparam);
      if (options.disableCustomRingback.enabled) {
        applyHook(new DisableCustomRingbackHook(), lpparam);
      }
      if (options.useCustomRingtone.enabled) applyHook(new CustomRingtoneHook(), lpparam);
      if (options.silentCallRecording.enabled) applyHook(new SilentCallRecordingHook(), lpparam);
      applyHook(new DisableIncomingCallInCallHook(), lpparam);
      if (options.fixSignatureMismatch.enabled) applyHook(new SignatureSpoofHook(), lpparam);
      if (options.fixDowngradeCrash.enabled) applyHook(new RoomDowngradeHook(), lpparam);
      return;
    }

    // Reached only by user action, so installed after the first frame
    List<Supplier<BaseHook>> later = new ArrayList<>();

    applyHook(new SettingsUIInjector(), lpparam);
    applyHook(new SettingsButtonLongPress(), lpparam);
    applyHook(new ShowConfigWarning(), lpparam);
    applyHook(new ReleaseNotesPopup(), lpparam);
    applyHook(new BrokenFeatureWarning(), lpparam);
    applyHook(new UnsupportedPatcherWarning(), lpparam);
    applyHook(new HomeSettingsTooltip(), lpparam);

    // Always installed; self-gates at runtime to avoid the cold-start settings-load race
    applyHook(new ReadReceiptHandler(), lpparam);
    applyHook(new UnsendProtector(), lpparam);

    if (options.preventMarkAsRead.enabled || options.permanentHideChat.enabled) {
      applyHook(new PlusMenuHook(), lpparam);
      applyHook(new ChatListMoreMenuHook(), lpparam);
    }
    if (options.recordReadHistory.enabled) {
      applyHook(new HeaderButtonInjector(), lpparam);
      applyHook(new MessageReadHistoryHook(), lpparam);
    }
    if (options.markReadUpTo.enabled) applyHook(new MarkReadUpToHook(), lpparam);
    if (options.hideAiIconPermanently.enabled) applyHook(new HideAiIconPermanently(), lpparam);
    if (options.openUrlInDefaultBrowser.enabled) {
      applyHook(new OpenInExternalBrowserHook(), lpparam);
    }
    if (options.highQualityPhoto.enabled) applyHook(new ImageQuality(), lpparam);
    if (options.longVideo.enabled) later.add(LongVideoHook::new);
    if (options.searchByMember.enabled) later.add(SearchByMemberHook::new);
    if (options.keywordAssistInSearchBar.enabled) later.add(KeywordAssistInSearchBarHook::new);
    if (options.keywordAssistLypPath.enabled) {
      applyHook(new KeywordAssistLypPathHook(), lpparam);
    }
    if (options.searchMin1Char.enabled) {
      later.add(SearchMin1CharHook::new);
      later.add(SearchResultCountHook::new);
    }
    later.add(SearchChatScopeHook::new);
    if (options.showSecondsInChatTime.enabled) applyHook(new ChatTimestampSeconds(), lpparam);
    if (options.selectAllInEditMode.enabled) applyHook(new ChatEditSelectAllHook(), lpparam);
    if (options.showEditHistory.enabled) applyHook(new EditHistoryHook(), lpparam);
    if (options.showScheduledMessage.enabled) {
      applyHook(new ScheduledMessageIndicatorHook(), lpparam);
    }
    if (options.showMuteMessage.enabled) {
      applyHook(new MuteMessageIndicatorHook(), lpparam);
    }
    if (options.permanentHideChat.enabled) {
      applyHook(new PermanentHideChatHook(), lpparam);
      applyHook(new UnhideChatHook(), lpparam);
      applyHook(new HiddenChatRowHook(), lpparam);
    }
    if (options.enableMuteMessage.enabled) applyHook(new MuteMessageHook(), lpparam);
    if (options.enableScrollPreview.enabled || options.classicChatListMenu.enabled) {
      applyHook(new ScrollPreviewHook(), lpparam);
    }
    if (options.useDefaultCamera.enabled) applyHook(new UseDefaultCameraHook(), lpparam);
    if (options.isEffective(options.muteCameraShutter)) {
      applyHook(new CameraShutterMuteHook(), lpparam);
    }
    if (options.showProfileTimestamps.enabled) later.add(ProfileTimestampsHook::new);
    if (options.preventPremiumBlock.enabled) applyHook(new PreventPremiumBlockHook(), lpparam);

    if (options.removeAds.enabled) applyHook(new RemoveAds(), lpparam);
    if (options.removeHomeRecommendations.enabled || options.removeHomeServices.enabled) {
      applyHook(new RemoveHomeContents(), lpparam);
    }
    if (options.isEffective(options.removeOpenChatRecommendations)) {
      applyHook(new RemoveOpenChatContents(), lpparam);
    }
    if (options.removeTabNews.enabled
        || options.removeTabMini.enabled
        || options.removeTabCommerce.enabled
        || options.removeTabWallet.enabled
        || options.removeTabOpenChat.enabled
        || options.hideTabText.enabled
        || options.extendTabClickArea.enabled) {
      applyHook(new RemoveTabs(), lpparam);
    }
    if (options.removeAiFriendsButton.enabled
        || options.removeOpenChatButton.enabled
        || options.removeAlbumButton.enabled
        || options.removeCalendarButton.enabled
        || options.removeSearchBarAgentIButton.enabled) {
      applyHook(new RemoveHeaderButtons(), lpparam);
    }
    if (options.removeSearchBarAgentIButton.enabled) {
      applyHook(new RemoveTalkRoomAgentIToggle(), lpparam);
    }
    if (options.homeTabType.value != null && !options.homeTabType.value.isEmpty()) {
      applyHook(new HomeTabTypeHook(), lpparam);
    }
    if (options.useCustomFont.enabled) applyHook(new FontUnlockHook(), lpparam);
    if (options.changeAppIcon.enabled) applyHook(new AppIconHook(), lpparam);
    if (options.useAmoledTheme.enabled) applyHook(new AmoledThemeHook(), lpparam);
    if (options.isEffective(options.forceDarkModeUi)) {
      applyHook(new ForceDarkModeUiHook(), lpparam);
    }
    if (options.showThemeOnSubDevice.enabled) applyHook(new ShowThemeOnSubDeviceHook(), lpparam);

    if (options.reactionNotification.enabled) applyHook(new ReactionNotification(), lpparam);
    if (options.removeNotificationMuteButton.enabled) applyHook(new NotificationHook(), lpparam);
    if (options.stackMessageNotifications.enabled) {
      applyHook(new StackMessageNotificationsHook(), lpparam);
    }
    if (options.notificationMediaPreview.enabled) {
      applyHook(new NotificationMediaSourceHook(), lpparam);
      applyHook(new NotificationMediaPreviewHook(), lpparam);
    }
    if (options.notificationMarkAsRead.enabled) {
      applyHook(new NotificationMarkReadHook(), lpparam);
    }
    applyHook(new LineForegroundKeepAliveHook(), lpparam);
    applyHook(new GmsAvailabilityHook(), lpparam);
    applyHook(new GoogleSignInRedirectHook(), lpparam);
    if (options.experimentalFcmFix.enabled) applyHook(new FcmFixHook(), lpparam);
    if (options.disableCustomRingback.enabled) applyHook(new DisableCustomRingbackHook(), lpparam);
    if (options.useCustomRingtone.enabled) applyHook(new CustomRingtoneHook(), lpparam);
    if (options.silentCallRecording.enabled) applyHook(new SilentCallRecordingHook(), lpparam);
    applyHook(new DisableIncomingCallInCallHook(), lpparam);
    if (options.spoofVersionUnsendOnly.enabled) applyHook(new VersionSpoof(), lpparam);
    if (options.fixSignatureMismatch.enabled) applyHook(new SignatureSpoofHook(), lpparam);
    if (options.fixDowngradeCrash.enabled) applyHook(new RoomDowngradeHook(), lpparam);

    if (later.isEmpty()) return;
    Looper.getMainLooper()
        .getQueue()
        .addIdleHandler(
            () -> {
              for (Supplier<BaseHook> hook : later) applyHook(hook.get(), lpparam);
              return false;
            });
  }

  // Most hooks catch their own failures and only log them, so the log lines are the real outcome
  private void applyHook(BaseHook hook, LoadParam lpparam) {
    String name = hook.getClass().getSimpleName();
    long mark = Knot.logMark();
    boolean failed = false;
    try {
      hook.hook(options, lpparam);
    } catch (Throwable t) {
      failed = true;
      Knot.log("Knot: Hook failed for " + name + ": " + t);
    }
    synchronized (hookResults) {
      hookResults.add(new HookResult(name, failed, Knot.logsSince(mark)));
    }
  }

  private void handleUnsupportedVersion(LoadParam lpparam) {
    final String msg = ModuleResources.get(R.string.unsupported_version_msg);

    try {
      Method onCreate =
          Reflect.findMethodExact(
              "jp.naver.line.android.activity.main.MainActivity",
              lpparam.classLoader,
              "onCreate",
              Bundle.class);
      hook(onCreate)
          .intercept(
              chain -> {
                Object result = chain.proceed();
                Activity activity = (Activity) chain.getThisObject();
                LineTheme.applyDialogColors(
                    new AlertDialog.Builder(activity, LineTheme.dialogTheme(activity))
                        .setTitle(ModuleResources.get(R.string.unsupported_version_title))
                        .setMessage(msg)
                        .setPositiveButton("OK", null)
                        .show(),
                    activity);
                return result;
              });
    } catch (Throwable t) {
      Knot.log("Knot: unsupported-version dialog hook failed: " + t);
    }
  }
}
