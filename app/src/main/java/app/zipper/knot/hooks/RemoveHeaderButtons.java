package app.zipper.knot.hooks;

import android.content.Context;
import android.view.View;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.LoadParam;
import app.zipper.knot.Main;
import app.zipper.knot.Reflect;
import io.github.libxposed.api.XposedInterface;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

public class RemoveHeaderButtons implements BaseHook {

  private static final String COMMERCE_AGENT_I = "AGENT_I";
  private static final String MESSAGE_MENU_AGENT_I = "LINE_AI";
  private static final Map<Set<?>, Set<Object>> commerceActionCache = new WeakHashMap<>();

  @Override
  public void hook(KnotConfig config, LoadParam lpparam) throws Throwable {
    LineVersion.Config cfg = LineVersion.get();
    if (cfg == null) return;

    if (!config.removeAiFriendsButton.enabled
        && !config.removeSearchBarAgentIButton.enabled
        && !config.removeOpenChatButton.enabled
        && !config.removeAlbumButton.enabled
        && !config.removeCalendarButton.enabled) return;

    if (config.removeSearchBarAgentIButton.enabled) {
      hookHomeSearchBarAiButton(cfg, lpparam.classLoader);
      hookMiniTabAgentButton(cfg, lpparam.classLoader);
      hookHome26AgentButton(cfg, lpparam.classLoader);
      hookCommerceTabAgentButton(cfg, lpparam.classLoader);
      hookImageViewerAgentButton(cfg, lpparam.classLoader);
      hookChatImageAgentButton(cfg, lpparam.classLoader);
      hookMessageContextMenuAgentItem(cfg, lpparam.classLoader);
      hookSquareAiSummaryButton(cfg, lpparam.classLoader);
    }

    if (!cfg.talkTabHeader.subDeviceOpenChatButtonClass.isEmpty()) {
      hookSubDeviceHeaderButton(
          cfg.talkTabHeader.subDeviceOpenChatButtonClass,
          lpparam.classLoader,
          () -> Main.options.removeOpenChatButton.enabled);
    }

    if (!cfg.talkTabHeader.subDeviceAlbumButtonClass.isEmpty()) {
      hookSubDeviceHeaderButton(
          cfg.talkTabHeader.subDeviceAlbumButtonClass,
          lpparam.classLoader,
          () -> Main.options.removeAlbumButton.enabled);
    }

    if (cfg.talkTabHeader.chatTabHeaderStateClass.isEmpty()) return;
    Class<?> cls =
        Reflect.findClass(cfg.talkTabHeader.chatTabHeaderStateClass, lpparam.classLoader);
    if (config.removeSearchBarAgentIButton.enabled) {
      hookSearchBarAiButton(cfg, cls);
    }

    if (cfg.talkTabHeader.iconTypeClass.isEmpty()
        || cfg.talkTabHeader.iconTypeFieldInButton.isEmpty()
        || cfg.talkTabHeader.iconListStateField.isEmpty()
        || cfg.talkTabHeader.buttonListStateField.isEmpty()) return;

    Class<?> iconTypeCls = Reflect.findClass(cfg.talkTabHeader.iconTypeClass, lpparam.classLoader);
    final Object aiFriend = firstAvailableValueOf(iconTypeCls, "AI_FRIEND", "AI_FRIENDS");
    Object album = safeValueOf(iconTypeCls, "ALBUM");
    Object openChat = safeValueOf(iconTypeCls, "OPEN_CHAT");
    Object calendar = safeValueOf(iconTypeCls, "CALENDAR");

    Knot.hookAllCtors(
        cls,
        chain -> {
          Object result = chain.proceed();
          if (Main.options.removeAiFriendsButton.enabled
              || Main.options.removeOpenChatButton.enabled
              || Main.options.removeCalendarButton.enabled) {
            try {
              patchState(
                  chain.getThisObject(), cfg, hiddenTypes(aiFriend, album, openChat, calendar));
            } catch (Exception e) {
              Knot.log("Knot: RemoveHeaderButtons constructor error: " + e);
            }
          }
          return result;
        });
  }

  private static void patchState(Object instance, LineVersion.Config cfg, Set<Object> hiddenTypes) {
    Object iconState = Reflect.getObjectField(instance, cfg.talkTabHeader.iconListStateField);
    List<?> icons = (List<?>) Reflect.callMethod(iconState, "getValue");
    if (icons != null) {
      Reflect.callMethod(iconState, "setValue", filterByType(icons, icon -> icon, hiddenTypes));
    }

    Object btnState = Reflect.getObjectField(instance, cfg.talkTabHeader.buttonListStateField);
    List<?> buttons = (List<?>) Reflect.callMethod(btnState, "getValue");
    if (buttons != null) {
      Function<Object, Object> typeOfButton =
          btn -> Reflect.getObjectField(btn, cfg.talkTabHeader.iconTypeFieldInButton);
      Reflect.callMethod(btnState, "setValue", filterByType(buttons, typeOfButton, hiddenTypes));
    }
  }

  private static Set<Object> hiddenTypes(
      Object aiFriend, Object album, Object openChat, Object calendar) {
    Set<Object> hidden = new HashSet<>();
    if (Main.options.removeAiFriendsButton.enabled) {
      addIfPresent(hidden, aiFriend);
      addIfPresent(hidden, album);
    }
    if (Main.options.removeOpenChatButton.enabled) addIfPresent(hidden, openChat);
    if (Main.options.removeCalendarButton.enabled) addIfPresent(hidden, calendar);
    return hidden;
  }

  private static void addIfPresent(Set<Object> set, Object value) {
    if (value != null) set.add(value);
  }

  private static List<Object> filterByType(
      List<?> items, Function<Object, Object> typeOf, Set<Object> hiddenTypes) {
    List<Object> out = new ArrayList<>();
    for (Object item : items) {
      if (!hiddenTypes.contains(typeOf.apply(item))) out.add(item);
    }
    return out;
  }

  private static Object safeValueOf(Class<?> cls, String name) {
    try {
      return Reflect.callStaticMethod(cls, "valueOf", name);
    } catch (Exception e) {
      return null;
    }
  }

  private static Object firstAvailableValueOf(Class<?> cls, String... names) {
    for (String name : names) {
      Object value = safeValueOf(cls, name);
      if (value != null) return value;
    }
    return null;
  }

  private static void hookSearchBarAiButton(LineVersion.Config cfg, Class<?> cls) {
    Method visible = findZeroArgMethod(cls, cfg.searchBarAgentI.talkVisibleMethod, boolean.class);
    Method click = findZeroArgMethod(cls, cfg.searchBarAgentI.talkClickMethod, void.class);

    if (visible == null) {
      Knot.log("Knot: RemoveHeaderButtons could not find search bar AI visibility method.");
    }
    if (click == null) {
      Knot.log("Knot: RemoveHeaderButtons could not find search bar AI click method.");
    }

    hookWhenSearchBarAiDisabled(visible, false);
    hookWhenSearchBarAiDisabled(click, null);

    if (visible != null || click != null) {
      Knot.log("Knot: RemoveHeaderButtons hooked Talk search bar Agent i button.");
    }
  }

  private static void hookWhenSearchBarAiDisabled(Method method, Object disabledResult) {
    if (method == null) return;
    Knot.module
        .hook(method)
        .intercept(
            chain -> {
              if (Main.options.removeSearchBarAgentIButton.enabled) return disabledResult;
              return chain.proceed();
            });
  }

  private static void hookSubDeviceHeaderButton(
      String className, ClassLoader classLoader, BooleanSupplier shouldRemove) {
    try {
      Class<?> subCls = Reflect.findClass(className, classLoader);
      Knot.hookAll(
          subCls,
          "getVisibility",
          chain -> shouldRemove.getAsBoolean() ? View.GONE : chain.proceed());
      Knot.log("Knot: RemoveHeaderButtons hooked sub-device button " + className);
    } catch (Throwable t) {
      Knot.log(
          "Knot: RemoveHeaderButtons could not hook sub-device button " + className + ": " + t);
    }
  }

  private static Method findZeroArgMethod(Class<?> cls, String methodName, Class<?> returnType) {
    if (methodName == null || methodName.isEmpty()) return null;
    try {
      Method method = cls.getDeclaredMethod(methodName);
      if (method.getReturnType() == returnType) {
        method.setAccessible(true);
        return method;
      }
    } catch (NoSuchMethodException e) {
    }
    return null;
  }

  private static void hookHomeSearchBarAiButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.searchBarAgentI.homeSearchBarClass.isEmpty()
        || cfg.searchBarAgentI.homeRefreshMethod.isEmpty()) return;

    Class<?> cls;
    try {
      cls = Reflect.findClass(cfg.searchBarAgentI.homeSearchBarClass, classLoader);
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not find Home search bar class.");
      return;
    }

    XposedInterface.Hooker patchHook =
        chain -> {
          Object result = chain.proceed();
          if (Main.options.removeSearchBarAgentIButton.enabled) {
            try {
              patchHomeSearchBarAiButton(cfg, chain.getThisObject());
            } catch (Exception e) {
              Knot.log("Knot: RemoveHeaderButtons Home search bar error: " + e);
            }
          }
          return result;
        };

    Knot.hookAllCtors(cls, patchHook);
    Knot.hookAll(cls, cfg.searchBarAgentI.homeRefreshMethod, patchHook);
    Knot.log("Knot: RemoveHeaderButtons hooked Home search bar Agent i button.");
  }

  private static void hookMiniTabAgentButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.searchBarAgentI.miniTabHeaderClass.isEmpty()
        || cfg.searchBarAgentI.miniTabAgentMethod.isEmpty()) return;

    try {
      Class<?> cls = Reflect.findClass(cfg.searchBarAgentI.miniTabHeaderClass, classLoader);
      Knot.hookAll(
          cls,
          cfg.searchBarAgentI.miniTabAgentMethod,
          chain -> {
            if (Main.options.removeSearchBarAgentIButton.enabled) return null;
            return chain.proceed();
          });
      Knot.log("Knot: RemoveHeaderButtons hooked mini-app tab Agent i button.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook mini-app tab Agent i button: " + t);
    }
  }

  private static void hookCommerceTabAgentButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.searchBarAgentI.commerceHeaderClass.isEmpty()
        || cfg.searchBarAgentI.commerceHeaderMethod.isEmpty()) return;

    try {
      Class<?> cls = Reflect.findClass(cfg.searchBarAgentI.commerceHeaderClass, classLoader);
      Knot.hookAll(
          cls,
          cfg.searchBarAgentI.commerceHeaderMethod,
          chain -> {
            if (!Main.options.removeSearchBarAgentIButton.enabled) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            if (args.length == 0 || !(args[0] instanceof Set)) return chain.proceed();

            Set<Object> filtered = withoutAgentI((Set<?>) args[0]);
            if (filtered == null) return chain.proceed();

            args[0] = filtered;
            return chain.proceed(args);
          });
      Knot.log("Knot: RemoveHeaderButtons hooked shopping tab Agent i button.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook shopping tab Agent i button: " + t);
    }
  }

  private static void hookImageViewerAgentButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.searchBarAgentI.imageViewerAiButtonClass.isEmpty()) return;

    try {
      Class<?> cls = Reflect.findClass(cfg.searchBarAgentI.imageViewerAiButtonClass, classLoader);
      Knot.hookAll(
          cls,
          "invoke",
          chain -> {
            if (!Main.options.removeSearchBarAgentIButton.enabled) return chain.proceed();
            return chain.proceed(new Object[] {Boolean.FALSE});
          });
      Knot.log("Knot: RemoveHeaderButtons hooked image viewer Agent i button.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook image viewer Agent i button: " + t);
    }
  }

  private static void hookChatImageAgentButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.searchBarAgentI.chatImageAiButtonClass.isEmpty()
        || cfg.searchBarAgentI.chatImageAiButtonMethod.isEmpty()) return;

    try {
      Knot.module
          .hook(
              Reflect.findMethodExact(
                  cfg.searchBarAgentI.chatImageAiButtonClass,
                  classLoader,
                  cfg.searchBarAgentI.chatImageAiButtonMethod,
                  Integer.class))
          .intercept(
              chain -> {
                if (!Main.options.removeSearchBarAgentIButton.enabled) return chain.proceed();
                // LINE hides the button when the image height is unknown.
                return chain.proceed(new Object[] {null});
              });
      Knot.log("Knot: RemoveHeaderButtons hooked chat image Agent i button.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook chat image Agent i button: " + t);
    }
  }

  private static void hookSquareAiSummaryButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.searchBarAgentI.squareAiSummaryInitClass.isEmpty()
        || cfg.searchBarAgentI.squareAiSummaryInitMethod.isEmpty()) return;

    try {
      Class<?> cls = Reflect.findClass(cfg.searchBarAgentI.squareAiSummaryInitClass, classLoader);
      Knot.hookAll(
          cls,
          cfg.searchBarAgentI.squareAiSummaryInitMethod,
          chain -> {
            if (Main.options.removeSearchBarAgentIButton.enabled) return null;
            return chain.proceed();
          });
      Knot.log("Knot: RemoveHeaderButtons hooked OpenChat AI summary button.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook OpenChat AI summary button: " + t);
    }
  }

  private static void hookMessageContextMenuAgentItem(
      LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.messageEditHistory.menuListBuilderClass.isEmpty()
        || cfg.messageEditHistory.menuListMethod.isEmpty()
        || cfg.messageEditHistory.menuItemEnumClass.isEmpty()) return;

    try {
      Class<?> builderCls =
          Reflect.findClass(cfg.messageEditHistory.menuListBuilderClass, classLoader);
      Class<?> itemEnumCls =
          Reflect.findClass(cfg.messageEditHistory.menuItemEnumClass, classLoader);
      Object lineAi = safeValueOf(itemEnumCls, MESSAGE_MENU_AGENT_I);
      if (lineAi == null) return;

      Knot.hookAll(
          builderCls,
          cfg.messageEditHistory.menuListMethod,
          chain -> {
            Object result = chain.proceed();
            if (!Main.options.removeSearchBarAgentIButton.enabled || !(result instanceof List)) {
              return result;
            }
            List<?> items = (List<?>) result;
            if (!items.contains(lineAi)) return result;
            List<Object> filtered = new ArrayList<>(items.size());
            for (Object item : items) {
              if (item != lineAi) filtered.add(item);
            }
            return filtered;
          });
      Knot.log("Knot: RemoveHeaderButtons hooked message context menu Agent i item.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook message context menu Agent i item: " + t);
    }
  }

  // Compose skips recomposition on argument identity, so keep one filtered set per source set.
  private static Set<Object> withoutAgentI(Set<?> actions) {
    synchronized (commerceActionCache) {
      Set<Object> cached = commerceActionCache.get(actions);
      if (cached != null) return cached;
    }

    Set<Object> remaining = new LinkedHashSet<>();
    for (Object action : actions) {
      if (action instanceof Enum<?> && COMMERCE_AGENT_I.equals(((Enum<?>) action).name())) continue;
      remaining.add(action);
    }
    if (remaining.size() == actions.size()) return null;

    synchronized (commerceActionCache) {
      commerceActionCache.put(actions, remaining);
    }
    return remaining;
  }

  private static void hookHome26AgentButton(LineVersion.Config cfg, ClassLoader classLoader) {
    if (cfg.home26NavIcon.rendererClass.isEmpty()
        || cfg.home26NavIcon.rendererMethod.isEmpty()
        || cfg.home26NavIcon.agentDrawableId == 0) return;

    final int agentDrawableId = cfg.home26NavIcon.agentDrawableId;
    try {
      Class<?> cls = Reflect.findClass(cfg.home26NavIcon.rendererClass, classLoader);
      Knot.hookAll(
          cls,
          cfg.home26NavIcon.rendererMethod,
          chain -> {
            if (Main.options.removeSearchBarAgentIButton.enabled
                && chain.getArgs().contains(agentDrawableId)) {
              return null;
            }
            return chain.proceed();
          });
      Knot.log("Knot: RemoveHeaderButtons hooked HOME26 Agent i button.");
    } catch (Throwable t) {
      Knot.log("Knot: RemoveHeaderButtons could not hook HOME26 Agent i button: " + t);
    }
  }

  private static void patchHomeSearchBarAiButton(LineVersion.Config cfg, Object instance) {
    if (!isHomeSearchBar(cfg, instance)) return;

    View rootView = (View) Reflect.getObjectField(instance, cfg.searchBarAgentI.homeRootViewField);
    if (rootView == null) return;

    Context context = rootView.getContext();
    int aiContainerId = cfg.searchBarAgentI.homeAiContainerId;
    if (aiContainerId == 0) return;

    View aiContainer = rootView.findViewById(aiContainerId);
    if (aiContainer == null) return;

    aiContainer.setOnClickListener(null);
    aiContainer.setClickable(false);
    aiContainer.setVisibility(View.GONE);

    int guidelineId = cfg.searchBarAgentI.homeGuidelineId;
    View guidelineView = guidelineId != 0 ? rootView.findViewById(guidelineId) : null;
    if (guidelineView != null && cfg.searchBarAgentI.homeGuidelineEndDp > 0) {
      if (cfg.searchBarAgentI.homeGuidelineClass.equals(guidelineView.getClass().getName())) {
        try {
          Reflect.callMethod(
              guidelineView,
              "setGuidelineEnd",
              dpToPx(context, cfg.searchBarAgentI.homeGuidelineEndDp));
        } catch (Throwable t) {
          Knot.log("Knot: RemoveHeaderButtons guideline error: " + t);
        }
      }
    }
  }

  private static boolean isHomeSearchBar(LineVersion.Config cfg, Object instance) {
    if (cfg.searchBarAgentI.homeTabTypeField.isEmpty()) return false;

    Object tabType = Reflect.getObjectField(instance, cfg.searchBarAgentI.homeTabTypeField);
    if (!(tabType instanceof Enum<?>)) return false;
    String name = ((Enum<?>) tabType).name();
    return name.equals(cfg.searchBarAgentI.homeTabName)
        || name.equals(cfg.searchBarAgentI.homeTabV2Name)
        || name.equals(cfg.searchBarAgentI.chatTabName)
        || name.equals(cfg.searchBarAgentI.newsTabName);
  }

  private static int dpToPx(Context context, int dp) {
    return Math.round(dp * context.getResources().getDisplayMetrics().density);
  }
}
