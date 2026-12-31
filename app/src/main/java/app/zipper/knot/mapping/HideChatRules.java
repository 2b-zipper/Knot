package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import java.lang.reflect.Modifier;
import java.util.LinkedHashSet;
import java.util.Set;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

final class HideChatRules {

  static final Mappings.Section[] SECTIONS = {
    HideChatRules::chatList,
    HideChatRules::chatTab,
    HideChatRules::hidePopup,
    HideChatRules::chatData
  };

  private HideChatRules() {}

  private static void chatList(Finder f, LineVersion.Config c) {
    c.permanentHideChat.chatListRowBinderClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("Unknown checked argument: ")),
            ClassMatcher.create()
                .addMethod(sig("void", null, c.androidx.viewHolderClass, "boolean", null)));
    c.permanentHideChat.methodChatListRowBind =
        f.method(
            c.permanentHideChat.chatListRowBinderClass,
            MethodMatcher.create().addUsingField(FieldMatcher.create().name("APPLY_THEME")));

    c.permanentHideChat.chatListMenuActionClass = c.kotlin.function0Class;
    c.permanentHideChat.chatListMenuItemClass = f.classUsing("LineDialogItem(labelResourceId=");
    c.permanentHideChat.chatListHideItemClass = f.classUsing("ArchiveDialogItemCreator(item=");
    String creator = c.permanentHideChat.chatListHideItemClass;
    c.permanentHideChat.chatListHideItemField = f.propertyField(creator, "item");
    c.permanentHideChat.chatListHideListenerField = f.propertyField(creator, "itemClickListener");
    c.permanentHideChat.methodChatListMenuItem =
        f.methodOf(creator, c.permanentHideChat.chatListMenuItemClass);

    String item = f.fieldType(creator, c.permanentHideChat.chatListHideItemField);
    String common = f.classUsing("ChatCommonItem(chatId=");
    c.permanentHideChat.methodChatListItemInfo = f.methodOf(item, common);
    c.permanentHideChat.chatListItemChatIdField = f.propertyField(common, "chatId");
    // The confirmation method was inlined into the dialog's positive listener in 26.20.
    c.permanentHideChat.chatListHideConfirmClass =
        f.clsIn(
            Finder.packageOf(creator),
            ClassMatcher.create()
                .addInterface("android.content.DialogInterface$OnClickListener")
                .addMethod(MethodMatcher.create().name("<init>").paramTypes(null, item)));
    c.permanentHideChat.chatListHideDialogClass =
        Finder.at(f.ctorParams(c.permanentHideChat.chatListHideConfirmClass, 2), 0);

    c.permanentHideChat.chatPreviewItemClass = f.classUsing("ChatPreviewItemData(chatId=");
    String preview = c.permanentHideChat.chatPreviewItemClass;
    c.permanentHideChat.chatPreviewChatIdField = f.fieldOf(preview, "java.lang.String");
    c.permanentHideChat.chatMenuHideItemClass =
        Finder.declaring(
            f.methodDataAnywhere(
                MethodMatcher.create()
                    .returnType("int")
                    .paramTypes(preview)
                    .usingNumbers(f.id("string", "chatlist_label_hide"))));
    c.permanentHideChat.methodChatMenuItemLabel =
        f.methodOf(c.permanentHideChat.chatMenuHideItemClass, "int", preview);
  }

  private static void chatTab(Finder f, LineVersion.Config c) {
    c.permanentHideChat.chatTabItemClass =
        Finder.outer(
            f.classAnnotatedIn(
                Finder.packageOf(
                    f.classUsing(
                        "onClick(Lcom/linecorp/line/chat/tab/ui/subtab/chat/ActivityModuleSlot;)V")),
                "com.linecorp.line.chat.tab.ui.subtab.chat.ChatListKt$ChatList$1$1"));
    c.permanentHideChat.chatTabRowDataClass =
        f.classUsing("ComposeChatListChatCommonViewData(chatId=");
    String rows = Finder.packageOf(c.permanentHideChat.chatTabRowDataClass);
    c.permanentHideChat.chatTabRowClass =
        f.clsIn(
            rows,
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .addMethod(MethodMatcher.create().name("getKey")));
    c.permanentHideChat.methodChatTabItem =
        f.methodTaking(c.permanentHideChat.chatTabItemClass, c.permanentHideChat.chatTabRowClass);
    // The row layout composable's Compose group key; nothing else in it is named
    MethodData rowLayout =
        f.methodDataIn(
            rows,
            MethodMatcher.create()
                .modifiers(Modifier.STATIC)
                .returnType("void")
                .usingNumbers(696642897));
    c.permanentHideChat.chatTabRowLayoutClass = Finder.declaring(rowLayout);
    c.permanentHideChat.methodChatTabRowLayout = Finder.name(rowLayout);

    c.permanentHideChat.updateViewEventClass = f.classUsing("HIDDEN_CHAT_LIST");
    c.permanentHideChat.chatTabBadgeEventClass =
        f.clsIn(
            Finder.packageOf(c.permanentHideChat.updateViewEventClass),
            ClassMatcher.create()
                .fieldCount(1)
                .methodCount(1)
                .addMethod(MethodMatcher.create().name("<clinit>")));
    c.permanentHideChat.chatTabBadgeEventField =
        f.fieldOf(
            c.permanentHideChat.chatTabBadgeEventClass, c.permanentHideChat.chatTabBadgeEventClass);

    String modifier =
        f.returnType(c.compose.onGloballyPositionedClass, c.compose.methodOnGloballyPositioned);
    // Modifier.alpha: graphicsLayer(alpha = ...) with default mask 520187, 1044475 from 26.17.0
    MethodData alpha =
        f.methodDataAnywhere(
            sig(modifier, modifier, "float")
                .modifiers(Modifier.STATIC)
                .anyOf(
                    MethodMatcher.create().usingNumbers(520187),
                    MethodMatcher.create().usingNumbers(1044475)));
    c.permanentHideChat.alphaModifierClass = Finder.declaring(alpha);
    c.permanentHideChat.methodAlphaModifier = Finder.name(alpha);

    Set<String> stringResCandidates = new LinkedHashSet<>();
    for (MethodData m :
        f.declaredMethods(c.agentIInChat.toggleComposableClass, MethodMatcher.create())) {
      stringResCandidates.addAll(Finder.invokedClasses(m));
    }
    c.permanentHideChat.stringResourceClass =
        f.classAmong(
            stringResCandidates,
            ClassMatcher.create()
                .addMethod(
                    sig(
                        "java.lang.String",
                        "int",
                        "int",
                        "java.lang.Object[]",
                        c.compose.composerClass)));
    c.permanentHideChat.methodStringResource =
        f.staticMethodOf(c.permanentHideChat.stringResourceClass, "java.lang.String", null, null);
  }

  private static void hidePopup(Finder f, LineVersion.Config c) {
    c.permanentHideChat.hidePopupRequestClass =
        f.classUsing("ChatSubTabHideConfirmationPopupRequest(mid=");
    String request = c.permanentHideChat.hidePopupRequestClass;
    c.permanentHideChat.hidePopupChatIdField = f.fieldOf(request, "java.lang.String");
    String popups =
        Finder.packageOf(f.classUsing("ChatSubTabDeleteAndReportConfirmationPopupRequest(item="));
    MethodData popup =
        f.methodDataIn(
            popups,
            sig(
                    "void",
                    request,
                    c.kotlin.function0Class,
                    c.kotlin.function0Class,
                    null,
                    c.compose.composerClass,
                    "int")
                .modifiers(Modifier.STATIC));
    c.permanentHideChat.hidePopupClass = Finder.declaring(popup);
    c.permanentHideChat.methodHidePopup = Finder.name(popup);

    String modifier =
        f.returnType(c.compose.onGloballyPositionedClass, c.compose.methodOnGloballyPositioned);
    Set<String> buttonCandidates = new LinkedHashSet<>();
    for (String lambda : Finder.constructs(popup)) {
      for (MethodData inv : f.declaredMethods(lambda, MethodMatcher.create().name("invoke"))) {
        buttonCandidates.addAll(Finder.invokedClasses(inv));
      }
    }
    // TextButton(onClick, modifier, content), by its Compose group key
    c.permanentHideChat.textButtonClass =
        f.classAmong(
            buttonCandidates,
            ClassMatcher.create()
                .addMethod(
                    sig(
                            "void",
                            c.kotlin.function0Class,
                            modifier,
                            c.kotlin.function2Class,
                            c.compose.composerClass,
                            "int")
                        .modifiers(Modifier.STATIC)
                        .usingNumbers(-2074112678)));
    c.permanentHideChat.methodTextButton =
        f.method(
            c.permanentHideChat.textButtonClass,
            MethodMatcher.create().addInvoke("Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;"));
    // Reads the request's chat type; R8 merges it with unrelated lambdas from 26.17.0
    c.permanentHideChat.hidePopupMessageClass =
        f.classAmong(
            Finder.constructs(popup),
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create()
                        .addUsingField(FieldMatcher.create().declaredClass(request))));

    // By a label's Compose group key (R8 may inline the labels); the confirm label comes first
    c.permanentHideChat.hidePopupLabelsClass =
        f.clsIn(
            popups,
            ClassMatcher.create()
                .addMethod(MethodMatcher.create().name("<clinit>").usingNumbers(1236328262)));
    String labels = c.permanentHideChat.hidePopupLabelsClass;
    c.permanentHideChat.hidePopupConfirmLabelField =
        Finder.at(Finder.writes(f.initializer(labels), labels), 0);
  }

  private static void chatData(Finder f, LineVersion.Config c) {
    c.permanentHideChat.chatDaoClass =
        f.classUsing("\n            ORDER BY c.last_created_time DESC\n        ");
    c.permanentHideChat.methodUpdateChatOnMessage =
        f.method(
            c.permanentHideChat.chatDaoClass,
            MethodMatcher.create().usingEqStrings("\n            SET\n                "));
    c.permanentHideChat.methodUpdateArchived =
        f.method(
            c.message.dataManagerClass,
            MethodMatcher.create()
                .anyOf(
                    sig("java.lang.Object", null, null, "boolean", "boolean"),
                    sig(
                        "java.lang.Object",
                        "java.lang.String",
                        "boolean",
                        "boolean",
                        c.kotlin.continuationClass)));

    c.permanentHideChat.chatOpenLoaderClass =
        f.classUsing("This function should be used by base chat only.");
    c.permanentHideChat.methodChatOpenLoad =
        f.staticMethodOf(
            c.permanentHideChat.chatOpenLoaderClass,
            "void",
            "android.content.Context",
            null,
            null,
            c.eventBus.busClass,
            null,
            null);
    // The chat screen's loader checks only whether the chat is archived
    String archived =
        Finder.at(
            Finder.calls(
                f.methodData(
                    c.permanentHideChat.chatOpenLoaderClass,
                    MethodMatcher.create().name(c.permanentHideChat.methodChatOpenLoad)),
                c.permanentHideChat.chatDataClass),
            0);
    c.permanentHideChat.methodChatDataArchived =
        f.method(c.permanentHideChat.chatDataClass, sig("boolean").name(archived));

    c.permanentHideChat.squareChatColumnClass =
        f.classUsing("NEW_MEMBER_NOTIFICATION_SETTING_STATE");
    c.permanentHideChat.squareChatDaoClass =
        f.classUsing(
            "\n                    WHERE c.group_mid=?\n                    AND c.is_joined=1\n                    AND c.chat_type=");
    String dao = c.permanentHideChat.squareChatDaoClass;
    c.permanentHideChat.methodGetSquareChat =
        f.method(dao, MethodMatcher.create().usingEqStrings(" WHERE c.chat_mid=?"));
    c.permanentHideChat.methodUpdateSquareChat = f.methodOf(dao, "int", null, null);
    String squareChat = f.paramType(dao, c.permanentHideChat.methodUpdateSquareChat, 0);
    c.permanentHideChat.squareChatIdField = f.propertyField(squareChat, "chatId");
    c.permanentHideChat.squareChatArchiveTypeField = f.propertyField(squareChat, "archivedType");
    c.permanentHideChat.squareArchiveTypeClass =
        f.fieldType(squareChat, c.permanentHideChat.squareChatArchiveTypeField);
    c.permanentHideChat.methodSetSquareArchiveType =
        f.methodOf(dao, "void", "java.lang.String", c.permanentHideChat.squareArchiveTypeClass);
  }
}
