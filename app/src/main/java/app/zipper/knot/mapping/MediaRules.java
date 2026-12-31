package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.enums.UsingType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.MethodData;

final class MediaRules {

  static final Mappings.Section[] SECTIONS = {
    MediaRules::callTone,
    MediaRules::callRecording,
    MediaRules::callIncoming,
    MediaRules::camera,
    MediaRules::font,
    MediaRules::imageQuality,
    MediaRules::media,
    MediaRules::videoDuration,
    MediaRules::nightMode,
    MediaRules::profile
  };

  private MediaRules() {}

  private static void callTone(Finder f, LineVersion.Config c) {
    String player = f.classUsing("android.resource", "vibrator", "audio");
    c.callTone.toneSourceClass =
        Finder.param(
            f.methodData(
                player, sig("void", "android.content.Context", null, null, "int", "boolean")),
            2);
    String source = c.callTone.toneSourceClass;
    c.callTone.uriToneSourceClass =
        f.clsIn(
            Finder.packageOf(source),
            ClassMatcher.create()
                .superClass(source)
                .addMethod(MethodMatcher.create().name("<init>").paramTypes("android.net.Uri")));

    c.callTone.remoteRingbackClass =
        f.cls(
            ClassMatcher.create()
                .superClass(source)
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .paramTypes("android.content.Context", "java.lang.String", null)));
    String ringback = c.callTone.remoteRingbackClass;
    c.callTone.remoteRingbackContextField = f.fieldOf(ringback, "android.content.Context");
    c.callTone.remoteRingbackFallbackField =
        f.ctorField(ringback, 2, ClassMatcher.create().addInterface(c.kotlin.function1Class));
    c.callTone.methodToneUri =
        f.method(
            ringback,
            MethodMatcher.create()
                .addInvoke("Ljava/io/FileOutputStream;-><init>(Ljava/io/File;)V"));
    c.callTone.ringtoneWrapperClass =
        f.clsIn(
            Finder.packageOf(ringback),
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .paramTypes("android.content.Context", source)));
  }

  private static void callRecording(Finder f, LineVersion.Config c) {
    if (!f.hasResource("raw", "recording_jp_start")) return;

    c.callRecording.stateShareClass =
        f.classUsing(
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .addUsingField(FieldMatcher.create().name("FEATURE_STATE_SHARE"))),
            "modelImpl");
    String share = c.callRecording.stateShareClass;
    // R8 drops the state argument from 26.18.2, leaving a setter for "record" only
    List<MethodData> recordOnly =
        f.declaredMethods(
            share,
            sig("void")
                .modifiers(Modifier.PUBLIC)
                .usingEqStrings("record", "modelImpl")
                .addInvoke(MethodMatcher.create().declaredClass("java.util.Map").name("put")));
    c.callRecording.methodSetState =
        recordOnly.size() == 1
            ? recordOnly.get(0).getName()
            : f.method(
                share,
                MethodMatcher.create()
                    .modifiers(Modifier.PUBLIC)
                    .returnType("void")
                    .paramCount(1)
                    .addUsingString("modelImpl")
                    .addInvoke(
                        MethodMatcher.create().name("getName").returnType("java.lang.String")));

    String player =
        f.classUsing(
            ClassMatcher.create()
                .addField(FieldMatcher.create().type("android.media.AudioAttributes"))
                .addMethod(
                    MethodMatcher.create().name("<init>").paramTypes("android.content.Context")),
            "TW",
            "TH",
            "JP");
    if (player.isEmpty()) return;
    c.callRecording.voiceGuideClass =
        f.clsIn(
            Finder.packageOf(player),
            ClassMatcher.create()
                .addMethod(MethodMatcher.create().name("<init>").paramTypes(player))
                .addMethod(MethodMatcher.create().name("getState")));
    // The start and end guides have the same shape, so which is which is left unresolved
    List<MethodData> guides =
        f.declaredMethods(c.callRecording.voiceGuideClass, sig("void").modifiers(Modifier.PUBLIC));
    if (guides.size() == 2) {
      c.callRecording.methodGuideA = guides.get(0).getName();
      c.callRecording.methodGuideB = guides.get(1).getName();
    }
  }

  private static void callIncoming(Finder f, LineVersion.Config c) {
    String manager = f.classUsing("_key_voip_state_");
    if (!manager.isEmpty()) {
      c.callIncoming.stateObserverClass =
          f.clsIn(
              Finder.packageOf(manager),
              ClassMatcher.create()
                  .className(manager + "$", StringMatchType.StartsWith)
                  .addInterface(c.kotlin.function2Class));
      c.callIncoming.stateObserverMethod =
          f.method(
              c.callIncoming.stateObserverClass,
              sig("java.lang.Object", "java.lang.Object", "java.lang.Object"));
    }

    String connected = f.classUsing("Connected(callId=", ", service=", ", isVideo=");
    c.callIncoming.connectingStateClass =
        f.classUsing("Connecting(callId=", ", service=", ", isVideo=");
    c.callIncoming.connectedStateClass = connected;
    c.callIncoming.idleStateClass = resolveIdleStateClass(f, manager, connected);

    String receiveCall = f.classUsing("common.receive-call");
    resolveVoipSetting(f, c, receiveCall);
  }

  private static String resolveIdleStateClass(Finder f, String manager, String connected) {
    String stateBase = Finder.outer(connected);
    MethodData init = f.initializer(manager);
    if (stateBase.isEmpty() || init == null) return "";

    String match = "";
    for (String owner : Finder.fieldOwners(init)) {
      if (owner.equals(manager) || owner.equals(connected)) continue;
      if (!stateBase.equals(f.superOf(owner))) continue;
      if (!match.isEmpty()) return "";
      match = owner;
    }
    return match;
  }

  private static void resolveVoipSetting(Finder f, LineVersion.Config c, String receiveCall) {
    ClassData root = f.classData(receiveCall);
    if (root == null) return;

    Map<String, MethodData> setters = new LinkedHashMap<>();
    for (MethodData m : root.getMethods()) {
      for (MethodData callee : m.getInvokes()) {
        if (callee.isMethod()
            && "boolean".equals(callee.getReturnTypeName())
            && callee.getParamTypeNames().equals(Collections.singletonList("boolean"))) {
          setters.putIfAbsent(callee.getClassName() + "#" + callee.getName(), callee);
        }
      }
    }
    if (setters.size() != 1) return;

    MethodData setter = setters.values().iterator().next();
    String iface = setter.getClassName();
    c.callIncoming.voipSettingInterfaceClass = iface;
    c.callIncoming.methodSetAllowVoiceCall = setter.getName();
    c.callIncoming.voipSettingKeyField =
        f.field(iface, FieldMatcher.create().modifiers(Modifier.STATIC));

    String pkg = Finder.packageOf(receiveCall);
    Set<String> visited = new HashSet<>();
    Deque<String> queue = new ArrayDeque<>();
    Deque<Integer> depths = new ArrayDeque<>();
    visited.add(receiveCall);
    queue.add(receiveCall);
    depths.add(0);

    Map<String, MethodData> getters = new LinkedHashMap<>();
    while (!queue.isEmpty()) {
      String clsName = queue.removeFirst();
      int depth = depths.removeFirst();
      ClassData clsData = f.classData(clsName);
      if (clsData == null) continue;
      for (MethodData m : clsData.getMethods()) {
        for (MethodData callee : m.getInvokes()) {
          if (callee.isMethod()
              && iface.equals(callee.getClassName())
              && callee.getParamCount() == 0
              && "boolean".equals(callee.getReturnTypeName())) {
            getters.putIfAbsent(callee.getClassName() + "#" + callee.getName(), callee);
          } else if (depth < 3 && callee.isConstructor()) {
            String inner = callee.getClassName();
            if (Finder.packageOf(inner).equals(pkg) && visited.add(inner)) {
              queue.addLast(inner);
              depths.addLast(depth + 1);
            }
          }
        }
      }
    }
    if (getters.size() == 1) {
      c.callIncoming.methodIsAllowVoiceCall = getters.values().iterator().next().getName();
    }
  }

  private static void camera(Finder f, LineVersion.Config c) {
    c.camera.cameraModuleClass = f.classUsing("nelo_enable");
    String module = c.camera.cameraModuleClass;
    // A Lazy by its shape, as R8 may rename kotlin.Lazy and narrow the field to its implementation
    ClassMatcher lazy =
        ClassMatcher.create().addMethod(sig("java.lang.Object")).addMethod(sig("boolean"));
    c.camera.methodUseExternalCamera = f.getter(module, f.ctorField(module, 2, lazy));

    c.camera.launchSourceClass = f.classUsing("PROFILE_FOR_SETTING");
    c.camera.cameraLauncherClass = Finder.outer(c.camera.launchSourceClass);
    MethodData launch =
        f.methodData(
            c.camera.cameraLauncherClass,
            MethodMatcher.create().addUsingField(FieldMatcher.create().name("URL_SCHEME")));
    c.camera.methodLaunchCamera = Finder.name(launch);
    // 26.19.0 inlines the 5-arg overload into the 3-arg (Activity, callback, source) wrapper
    List<String> launchParams = Finder.params(launch);
    c.camera.launchCallbackClass =
        launchParams.size() == 3 ? Finder.at(launchParams, 1) : Finder.at(launchParams, 3);
    c.camera.captureChoiceClass =
        f.classAmong(
            Finder.constructs(launch),
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .paramTypes(
                            "android.app.Activity",
                            c.camera.launchCallbackClass,
                            c.camera.launchSourceClass)));

    c.camera.captureChooserClass =
        f.classAmong(
            Finder.invokedClasses(launch),
            ClassMatcher.create()
                .addMethod(
                    sig("void", "android.content.Context", null).modifiers(Modifier.STATIC)));
    c.camera.methodShowCaptureChooser =
        f.staticMethodOf(c.camera.captureChooserClass, "void", "android.content.Context", null);
  }

  private static void font(Finder f, LineVersion.Config c) {
    String blocking = "Fallbacks with blocking fetches are not supported for performance reasons";
    c.font.fontConfigClass = f.classUsing(blocking);
    c.font.methodGetFontConfig =
        f.method(c.font.fontConfigClass, MethodMatcher.create().usingEqStrings(blocking));
    c.font.fontCallbackClass = f.paramType(c.font.fontConfigClass, c.font.methodGetFontConfig, 6);
    c.font.methodOnFontChanged =
        f.methodOf(c.font.fontCallbackClass, "void", "android.graphics.Typeface");

    c.font.fontManagerClass = f.classUsing("TypefaceCompat.createFromFontInfoWithFallback");
    c.font.methodGetFontSettings =
        f.method(
            c.font.fontManagerClass,
            MethodMatcher.create().addInvoke("Landroid/os/Handler;-><init>()V"));
    c.font.fontRequestExecutorClass =
        f.paramType(c.font.fontManagerClass, c.font.methodGetFontSettings, 3);
    c.font.fontCallbackWithHandlerClass =
        f.paramType(c.font.fontManagerClass, c.font.methodGetFontSettings, 4);
  }

  private static void imageQuality(Finder f, LineVersion.Config c) {
    c.imageQuality.imageUtilClass = f.classUsing("AutoPinChatAnalyzer");
    c.imageQuality.qualityProfileHighClass = f.classUsing("High(maxDimension=");
    c.imageQuality.qualityProfileMediumClass = f.classUsing("Medium(maxDimension=");
    String high = c.imageQuality.qualityProfileHighClass;
    c.imageQuality.methodGetMaxDimension = f.getter(high, f.propertyField(high, "maxDimension"));
    c.imageQuality.methodGetQuality = f.getter(high, f.propertyField(high, "quality"));
  }

  private static void media(Finder f, LineVersion.Config c) {
    c.media.droppedMediaPreprocessorClass =
        f.classAnnotatedIn(
            Finder.packageOf(f.classUsing("INVALID_VIDEO")),
            "com.linecorp.line.chat.draganddrop.ChatHistoryDroppedMediaContentPreprocessor$createDroppedMediaSendMessageRequest$2");
    c.media.galleryViewClass = f.classUsing("GalleryViewController.MuteMessageAgreement");
    // long until 26.16.0, int from 26.17.0
    c.media.fieldGalleryDurationLimit =
        f.field(
            c.media.galleryViewClass,
            FieldMatcher.create()
                .modifiers(Modifier.STATIC)
                .anyOf(FieldMatcher.create().type("long"), FieldMatcher.create().type("int")));
    c.media.mediaPickerParamsClass = f.classUsing(", isPopupErrorToastOriginalOption=");
    c.media.fieldMediaPickerMaxVideoDuration =
        f.field(
            c.media.mediaPickerParamsClass,
            FieldMatcher.create()
                .type("long")
                .addNoneOf(FieldMatcher.create().modifiers(Modifier.FINAL)));

    c.media.selectionValidatorClass =
        f.classUsing("\n     applyTrimmingData:\n     startPointInUs : ");
    c.media.selectionValidatorMethod =
        f.method(
            c.media.selectionValidatorClass,
            MethodMatcher.create().addUsingField(FieldMatcher.create().name("SECONDS")));
    c.media.selectionValidatorParamClass =
        f.paramType(c.media.selectionValidatorClass, c.media.selectionValidatorMethod, 0);

    // onCreate reads the length limit from the intent right before the mute flag
    String trimmer = c.media.videoProfileTrimmerActivityClass;
    List<String> written =
        Finder.writes(
            f.methodData(
                trimmer,
                MethodMatcher.create()
                    .name("onCreate")
                    .usingEqStrings("extra_video_profile_max_length_sec")),
            trimmer);
    for (int i = 1; i < written.size(); i++) {
      if (!f.fieldType(trimmer, written.get(i)).equals("boolean")) continue;
      if (f.fieldType(trimmer, written.get(i - 1)).equals("int")) {
        c.media.fieldVideoProfileTrimmerLimit = written.get(i - 1);
      }
      break;
    }
  }

  private static void videoDuration(Finder f, LineVersion.Config c) {
    c.media.videoDurationCheckClass =
        f.classUsing(
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create().name("<init>").paramTypes("android.content.Context"))
                .addMethod(
                    MethodMatcher.create()
                        .addUsingField(
                            FieldMatcher.create().name("EXCEED_DURATION"), UsingType.Read)
                        .addUsingField(
                            FieldMatcher.create().name("EXCEED_FILE_SIZE"), UsingType.Read)),
            "url",
            "length",
            "fileSize");
    String check = c.media.videoDurationCheckClass;
    c.media.videoDurationCheckMethod =
        f.method(check, MethodMatcher.create().usingEqStrings("fileSize"));
    // The (uri) overloads pass checkFileSize to c(uri, map, boolean) as a constant
    c.media.videoDurationCheckWithSizeMethod =
        f.method(check, sig(null, "android.net.Uri").usingNumbers(1));
    c.media.videoDurationCheckWithoutSizeMethod =
        f.method(check, sig(null, "android.net.Uri").usingNumbers(0));

    c.media.videoDurationSuccessClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("EXCEED_FILE_SIZE")),
            ClassMatcher.create()
                .superClass(f.returnType(check, c.media.videoDurationCheckMethod))
                .fieldCount(1)
                .addMethod(MethodMatcher.create().name("<clinit>")));
    c.media.fieldVideoDurationSuccess =
        f.fieldOf(c.media.videoDurationSuccessClass, c.media.videoDurationSuccessClass);
  }

  private static void nightMode(Finder f, LineVersion.Config c) {
    c.nightMode.darkThemeManagerClass = f.classUsing("Error while loading ");
    String manager = c.nightMode.darkThemeManagerClass;
    c.nightMode.methodIsDarkTheme =
        f.method(
            manager, sig("boolean").addInvoke("Ljava/lang/Object;->getClass()Ljava/lang/Class;"));
    // Compares with the default theme's id, without the dark theme check
    c.nightMode.methodIsDefaultTheme =
        f.method(
            manager,
            sig("boolean")
                .usingEqStrings("3e261192-3a69-4849-b35d-35aeddd5a368")
                .addNoneOf(
                    MethodMatcher.create().addUsingField(FieldMatcher.create().name("DARK"))));
    c.nightMode.methodThemeMode =
        f.method(
            manager,
            MethodMatcher.create()
                .paramCount(0)
                .returnType(
                    ClassMatcher.create()
                        .addField(FieldMatcher.create().name("LIGHT"))
                        .addField(FieldMatcher.create().name("DARK"))));
    String themeManager = Finder.outer(f.returnType(manager, c.nightMode.methodThemeMode));
    if (!themeManager.isEmpty()) {
      String schedPkg =
          Finder.packageOf(f.classUsing("DeleteScheduledMessagesConfirmPopupDialogFragment"));
      List<String> themeCreators =
          f.classesIn(
              schedPkg,
              ClassMatcher.create()
                  .addInterface(c.kotlin.function0Class)
                  .addMethod(
                      MethodMatcher.create()
                          .name("invoke")
                          .addUsingField(FieldMatcher.create().declaredClass(themeManager))));
      Set<String> candidates = new LinkedHashSet<>();
      for (String creator : themeCreators) {
        for (MethodData inv : f.declaredMethods(creator, sig("java.lang.Object").name("invoke"))) {
          candidates.addAll(Finder.constructs(inv));
        }
      }
      if (!candidates.isEmpty()) {
        c.nightMode.scheduledMessageThemeManagerClass =
            f.classAmong(
                candidates,
                ClassMatcher.create()
                    .addInterface(themeManager)
                    .addField(FieldMatcher.create().type(themeManager)));
        c.nightMode.scheduledMessageThemeDelegateField =
            f.fieldOf(c.nightMode.scheduledMessageThemeManagerClass, themeManager);
      }
    }

    // LINE sets AppCompat's default night mode from its ConfigureNightModeTask
    MethodMatcher applyNightMode = sig("void", "boolean").modifiers(Modifier.STATIC);
    c.nightMode.nightModeConfiguratorClass =
        f.classAmong(
            Finder.invokedClasses(
                f.methodData(
                    f.classUsing("ConfigureNightModeTask"),
                    MethodMatcher.create().addInvoke(applyNightMode))),
            ClassMatcher.create().fieldCount(1).addMethod(applyNightMode));
    c.nightMode.fieldSystemDarkMode = f.fieldOf(c.nightMode.nightModeConfiguratorClass, "boolean");
    c.nightMode.methodApplyNightMode =
        f.staticMethodOf(c.nightMode.nightModeConfiguratorClass, "void", "boolean");
  }

  private static void profile(Finder f, LineVersion.Config c) {
    c.profile.h13baClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("InconsistencyProfileSyncResult(mismatchFieldIds=")),
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .addMethod(
                    MethodMatcher.create()
                        .name("getProfile")
                        .returnType(f.classUsing("Profile(authTokenV1=")))
                .addField(FieldMatcher.create().modifiers(Modifier.STATIC)));
    c.profile.fieldH3 =
        f.field(c.profile.h13baClass, FieldMatcher.create().modifiers(Modifier.STATIC));
    String profileCls = f.returnType(c.profile.h13baClass, c.profile.methodGetProfile);
    c.profile.fieldMid = f.propertyField(profileCls, "mid");
    c.profile.fieldName = f.propertyField(profileCls, "name");
    c.profile.fieldPicturePath = f.propertyField(profileCls, "picturePath");
    c.profile.fieldPictureStatus = f.propertyField(profileCls, "pictureStatus");
  }
}
