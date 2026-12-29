package app.zipper.knot.hooks;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.utils.ModuleResources;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

public class HeaderButtonInjector implements BaseHook {

  private static final int ICON_ID = 0x64000012;
  private static final int PENDING_INJECT_TAG = 0x7f7a0021;
  private static final String ICON_DRAWABLE = "ic_book";
  private static final String APPCOMPAT_IMAGE_VIEW = "androidx.appcompat.widget.AppCompatImageView";

  private static final ThreadLocal<Boolean> sCreating = new ThreadLocal<>();
  private static final ThreadLocal<ImageView> sInjectedIconView = new ThreadLocal<>();
  private static final Map<Object, WeakReference<Object>> sHelperToControllerMap =
      Collections.synchronizedMap(new WeakHashMap<>());
  private static final Map<Object, WeakReference<ImageView>> sControllerToIconMap =
      Collections.synchronizedMap(new WeakHashMap<>());
  private static volatile int editExecBtnId = -1;
  private static volatile int editToggleBtnId = -1;

  @Override
  public void hook(KnotConfig options, LoadParam lpparam) throws Throwable {
    LineVersion.Config config = LineVersion.get();
    if (config == null || config.chatHeader.headerController.isEmpty()) return;

    try {
      hookIcon(lpparam.classLoader);

      Class<?> headerControllerClass =
          Reflect.findClass(config.chatHeader.headerController, lpparam.classLoader);
      Class<?> headerHelperClass =
          Reflect.findClass(config.chatHeader.headerHelper, lpparam.classLoader);
      Class<?> headerButtonTypeEnum =
          Reflect.findClass(config.main.headerButtonTypeClass, lpparam.classLoader);
      final Object slotFarLeft =
          Reflect.getStaticObjectField(headerButtonTypeEnum, config.main.slotFarLeft);

      Constructor<?> ctor = findHeaderControllerConstructor(headerControllerClass);
      if (ctor != null) {
        Knot.module
            .hook(ctor)
            .intercept(
                chain -> {
                  Object result = chain.proceed();
                  if (SettingsStore.get("record_read_history", false)) {
                    Object controller = chain.getThisObject();
                    try {
                      View headerView = (View) chain.getArg(3);
                      if (headerView != null) {
                        headerView.addOnLayoutChangeListener(
                            (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                              if (v.getVisibility() == View.VISIBLE
                                  && !isButtonVisible(controller)) {
                                scheduleInjectionWithRetry(v, controller, slotFarLeft, config, 0);
                              }
                            });
                      }
                    } catch (Throwable ignored) {
                    }
                    injectButton(controller, slotFarLeft, config);
                  }
                  return result;
                });
      } else {
        Knot.log("Knot: headerController constructor not found");
      }

      Knot.module
          .hook(
              Reflect.findMethodExact(
                  headerControllerClass,
                  config.main.methodSetHeaderButton,
                  headerButtonTypeEnum,
                  config.main.headerInterfaceA))
          .intercept(
              chain -> {
                Object result = chain.proceed();
                if (SettingsStore.get("record_read_history", false)
                    && !Boolean.TRUE.equals(sCreating.get())) {
                  injectButton(chain.getThisObject(), slotFarLeft, config);
                }
                return result;
              });

      try {
        Knot.module
            .hook(
                Reflect.findMethodExact(
                    headerHelperClass,
                    config.main.methodSetHeaderButtonVisibility,
                    headerButtonTypeEnum,
                    int.class))
            .intercept(
                chain -> {
                  Object result = chain.proceed();
                  if (SettingsStore.get("record_read_history", false)
                      && !Boolean.TRUE.equals(sCreating.get())) {
                    WeakReference<Object> ref = sHelperToControllerMap.get(chain.getThisObject());
                    Object controller = ref != null ? ref.get() : null;
                    if (controller != null) {
                      injectButton(controller, slotFarLeft, config);
                    }
                  }
                  return result;
                });
      } catch (Throwable ignored) {
      }

    } catch (Throwable t) {
      Knot.log("Knot: init error: " + t.getMessage());
    }
  }

  // Param 3 changed from View to ViewGroup in 26.20.0
  private static Constructor<?> findHeaderControllerConstructor(Class<?> cls) {
    for (Constructor<?> ctor : cls.getDeclaredConstructors()) {
      Class<?>[] params = ctor.getParameterTypes();
      if (params.length >= 4
          && params[2] == Window.class
          && View.class.isAssignableFrom(params[3])) {
        return ctor;
      }
    }
    return null;
  }

  private static void hookIcon(ClassLoader cl) {
    try {
      Knot.module
          .hook(Reflect.findMethodExact(APPCOMPAT_IMAGE_VIEW, cl, "setImageResource", int.class))
          .intercept(
              chain -> {
                if ((int) chain.getArg(0) != ICON_ID) {
                  View view = (View) chain.getThisObject();
                  if (view.getTag(ICON_ID) != null) view.setTag(ICON_ID, null);
                  return chain.proceed();
                }
                ImageView view = (ImageView) chain.getThisObject();
                if (Boolean.TRUE.equals(sCreating.get())) sInjectedIconView.set(view);
                Drawable tagged = taggedDrawable(view);
                if (tagged != null && view.getDrawable() == tagged) {
                  return null;
                }
                Drawable icon = ModuleResources.drawable(view.getContext(), ICON_DRAWABLE);
                if (icon == null) return chain.proceed();
                view.setImageDrawable(icon);
                view.setTag(ICON_ID, new WeakReference<>(icon));
                return null;
              });
    } catch (Throwable t) {
      Knot.log("Knot: header icon hook failed: " + t.getMessage());
    }
  }

  private static Drawable taggedDrawable(ImageView view) {
    Object tag = view.getTag(ICON_ID);
    return tag instanceof WeakReference ? (Drawable) ((WeakReference<?>) tag).get() : null;
  }

  private static boolean isButtonVisible(Object controller) {
    WeakReference<ImageView> ref = sControllerToIconMap.get(controller);
    ImageView view = ref != null ? ref.get() : null;
    if (view == null || !view.isShown()) return false;
    Drawable tagged = taggedDrawable(view);
    return tagged != null && view.getDrawable() == tagged;
  }

  private void scheduleInjectionWithRetry(
      View headerView, Object controller, Object slot, LineVersion.Config config, int attempt) {
    if (attempt >= 5) return;
    Object prev = headerView.getTag(PENDING_INJECT_TAG);
    if (prev instanceof Runnable) headerView.removeCallbacks((Runnable) prev);
    Runnable[] taskRef = new Runnable[1];
    Runnable task =
        () -> {
          if (headerView.getTag(PENDING_INJECT_TAG) == taskRef[0]) {
            headerView.setTag(PENDING_INJECT_TAG, null);
          }
          if (isInEditMode(controller, config)) {
            scheduleInjectionWithRetry(headerView, controller, slot, config, attempt + 1);
          } else {
            injectButton(controller, slot, config);
          }
        };
    taskRef[0] = task;
    headerView.setTag(PENDING_INJECT_TAG, task);
    headerView.postDelayed(task, 200);
  }

  private static boolean isInEditMode(Object controller, LineVersion.Config config) {
    try {
      Activity activity =
          (Activity) Reflect.getObjectField(controller, config.main.fieldChatActivity);
      if (activity == null) return false;
      int execBtnId = editExecBtnId;
      if (execBtnId == -1) {
        execBtnId =
            activity
                .getResources()
                .getIdentifier(
                    "chat_ui_edit_mode_bottom_execution_button", "id", activity.getPackageName());
        editExecBtnId = execBtnId;
      }
      if (isViewShown(activity, execBtnId)) return true;
      int toggleBtnId = editToggleBtnId;
      if (toggleBtnId == -1) {
        toggleBtnId =
            activity
                .getResources()
                .getIdentifier(
                    "chat_ui_edit_mode_bottom_option_toggle_button",
                    "id",
                    activity.getPackageName());
        editToggleBtnId = toggleBtnId;
      }
      return isViewShown(activity, toggleBtnId);
    } catch (Throwable t) {
      return false;
    }
  }

  private static boolean isViewShown(Activity activity, int id) {
    if (id == 0) return false;
    View view = activity.findViewById(id);
    return view != null && view.isShown();
  }

  private void injectButton(Object controller, Object slot, LineVersion.Config config) {
    if (Boolean.TRUE.equals(sCreating.get())) return;
    if (isInEditMode(controller, config)) return;
    if (config.main.methodSetHeaderButtonImage.isEmpty()) return;
    try {
      sCreating.set(Boolean.TRUE);
      sInjectedIconView.remove();
      Object headerHelper = Reflect.getObjectField(controller, config.main.fieldHeaderHelper);
      if (headerHelper == null) return;
      sHelperToControllerMap.put(headerHelper, new WeakReference<>(controller));

      Object headerButton =
          Reflect.callMethod(
              headerHelper, config.main.methodSetHeaderButtonImage, slot, ICON_ID, true);
      ImageView iconView = sInjectedIconView.get();
      if (iconView != null) sControllerToIconMap.put(controller, new WeakReference<>(iconView));
      if (headerButton == null) return;

      Reflect.callMethod(
          headerHelper,
          config.main.methodSetHeaderLabel,
          slot,
          ModuleResources.get(R.string.read_receipt_viewer));

      Reflect.callMethod(
          headerHelper,
          config.main.methodSetHeaderOnClickListener,
          slot,
          new View.OnClickListener() {
            @Override
            public void onClick(View v) {
              try {
                Activity activity =
                    (Activity) Reflect.getObjectField(controller, config.main.fieldChatActivity);
                if (activity == null) return;

                String chatId = activity.getIntent().getStringExtra("chatId");
                if (chatId == null || chatId.isEmpty()) {
                  chatId = activity.getIntent().getStringExtra("chat_id");
                }

                if (chatId == null || chatId.isEmpty()) {
                  Object request =
                      Reflect.getObjectField(activity, config.chatActivity.chatIdField);
                  if (request != null) {
                    chatId =
                        (String) Reflect.callMethod(request, config.chatActivity.methodGetChatId);
                  }
                }

                if (chatId != null && !chatId.isEmpty()) {
                  app.zipper.knot.ui.ReadHistoryViewer.show(activity, chatId);
                } else {
                  android.widget.Toast.makeText(
                          activity, "ChatId not found", android.widget.Toast.LENGTH_SHORT)
                      .show();
                }
              } catch (Throwable t) {
                Knot.log("Knot: click error: " + t.toString());
              }
            }
          });

      Reflect.callMethod(headerHelper, config.main.methodSetHeaderButtonVisibility, slot, 0);

    } catch (Throwable t) {
      Knot.log("Knot: injection error: " + t.getMessage());
    } finally {
      sInjectedIconView.remove();
      sCreating.remove();
    }
  }
}
