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
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

public class HeaderButtonInjector implements BaseHook {

  private static final int ICON_ID = 0x64000012;
  private static final String ICON_DRAWABLE = "ic_book";
  private static final String APPCOMPAT_IMAGE_VIEW = "androidx.appcompat.widget.AppCompatImageView";

  private static final ThreadLocal<Boolean> sCreating = new ThreadLocal<>();
  private static final WeakHashMap<Object, Object> sHelperToControllerMap = new WeakHashMap<>();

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

      List<Object> ctorParams = new ArrayList<>();
      ctorParams.add(config.chatHeader.chatHistoryActivity);
      ctorParams.add(config.chatHeader.chatHistoryActivity);
      ctorParams.add(Window.class);
      ctorParams.add(View.class);
      ctorParams.add(config.chatHeader.controllerParam4Class);
      ctorParams.add(config.chatHeader.controllerParam5Class);
      ctorParams.add(config.chatHeader.controllerParam6Class);
      ctorParams.add(headerHelperClass);
      ctorParams.add(config.chatHeader.controllerParam8Class);
      ctorParams.add(config.chatHeader.controllerParam9Class);
      ctorParams.add(config.chatHeader.controllerParam10Class);

      Knot.module
          .hook(Reflect.findConstructorExact(headerControllerClass, ctorParams.toArray()))
          .intercept(
              chain -> {
                Object result = chain.proceed();
                if (SettingsStore.get("record_read_history", false)) {
                  Object controller = chain.getThisObject();
                  try {
                    View headerView = (View) chain.getArgs().get(3);
                    if (headerView != null) {
                      headerView.addOnLayoutChangeListener(
                          (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                            if (v.getVisibility() == View.VISIBLE) {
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
                    Object controller = sHelperToControllerMap.get(chain.getThisObject());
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

  private static void hookIcon(ClassLoader cl) {
    try {
      Knot.module
          .hook(Reflect.findMethodExact(APPCOMPAT_IMAGE_VIEW, cl, "setImageResource", int.class))
          .intercept(
              chain -> {
                if ((int) chain.getArg(0) != ICON_ID) return chain.proceed();
                ImageView view = (ImageView) chain.getThisObject();
                Drawable icon = ModuleResources.drawable(view.getContext(), ICON_DRAWABLE);
                if (icon == null) return chain.proceed();
                view.setImageDrawable(icon);
                return null;
              });
    } catch (Throwable t) {
      Knot.log("Knot: header icon hook failed: " + t.getMessage());
    }
  }

  private void scheduleInjectionWithRetry(
      View headerView, Object controller, Object slot, LineVersion.Config config, int attempt) {
    if (attempt >= 5) return;
    headerView.postDelayed(
        () -> {
          if (isInEditMode(controller, config)) {
            scheduleInjectionWithRetry(headerView, controller, slot, config, attempt + 1);
          } else {
            injectButton(controller, slot, config);
          }
        },
        200);
  }

  private static boolean isInEditMode(Object controller, LineVersion.Config config) {
    try {
      Activity activity =
          (Activity) Reflect.getObjectField(controller, config.main.fieldChatActivity);
      if (activity == null) return false;
      int execBtnId =
          activity
              .getResources()
              .getIdentifier(
                  "chat_ui_edit_mode_bottom_execution_button", "id", activity.getPackageName());
      if (execBtnId != 0) {
        View execBtn = activity.findViewById(execBtnId);
        if (execBtn != null && execBtn.isShown()) return true;
      }
      int toggleBtnId =
          activity
              .getResources()
              .getIdentifier(
                  "chat_ui_edit_mode_bottom_option_toggle_button", "id", activity.getPackageName());
      if (toggleBtnId != 0) {
        View toggleBtn = activity.findViewById(toggleBtnId);
        if (toggleBtn != null && toggleBtn.isShown()) return true;
      }
      return false;
    } catch (Throwable t) {
      return false;
    }
  }

  private void injectButton(Object controller, Object slot, LineVersion.Config config) {
    if (Boolean.TRUE.equals(sCreating.get())) return;
    if (isInEditMode(controller, config)) return;
    if (config.main.methodSetHeaderButtonImage.isEmpty()) return;
    try {
      sCreating.set(Boolean.TRUE);
      Object headerHelper = Reflect.getObjectField(controller, config.main.fieldHeaderHelper);
      if (headerHelper == null) return;
      sHelperToControllerMap.put(headerHelper, controller);

      Object headerButton =
          Reflect.callMethod(
              headerHelper, config.main.methodSetHeaderButtonImage, slot, ICON_ID, true);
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
      sCreating.remove();
    }
  }
}
