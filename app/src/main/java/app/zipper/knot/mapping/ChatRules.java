package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.UsingFieldData;

final class ChatRules {

  static final Mappings.Section[] SECTIONS = {
    ChatRules::search,
    ChatRules::searchQuery,
    ChatRules::searchResults,
    ChatRules::editSelectAll,
    ChatRules::messageMenu,
    ChatRules::plusMenu,
    ChatRules::chatListMoreMenu,
    ChatRules::misc
  };

  private ChatRules() {}

  private static void search(Finder f, LineVersion.Config c) {
    c.chat.searchBoxEditTextField = f.fieldOf(c.chat.searchBoxViewClass, "android.widget.EditText");
    c.chat.searchBoxIconField = f.fieldOf(c.chat.searchBoxViewClass, "android.widget.ImageView");

    c.chat.searchHeaderHelperClass = f.classUsing("postKeywordChangedEvent(Ljava/lang/String;)V");
    String header = c.chat.searchHeaderHelperClass;
    c.chat.searchHeaderShowMethod =
        f.method(header, MethodMatcher.create().addUsingField(FieldMatcher.create().name("TRUE")));
    // LINE 26.20.0 declares the header root as ViewGroup.
    c.chat.searchHeaderViewField =
        f.field(
            header,
            FieldMatcher.create()
                .anyOf(
                    FieldMatcher.create().type("android.view.View"),
                    FieldMatcher.create().type("android.view.ViewGroup")));
    c.chat.searchHeaderEventBusField = f.fieldOf(header, c.eventBus.busClass);
    c.chat.searchHeaderControllerField =
        f.field(
            header,
            FieldMatcher.create()
                .type(
                    ClassMatcher.create()
                        .modifiers(Modifier.INTERFACE)
                        .addMethod(MethodMatcher.create().name("isVisible"))
                        .addMethod(sig("android.view.View"))));
    c.chat.searchControllerSearchBoxMethod =
        f.methodOf(f.fieldType(header, c.chat.searchHeaderControllerField), "android.view.View");

    c.chat.searchKeywordEventClass = f.classUsing("SearchInChatKeywordChangedEvent(keyword=");
    c.chat.searchKeywordEventKeywordField =
        f.fieldOf(c.chat.searchKeywordEventClass, "java.lang.String");
    c.chat.searchKeywordTypeClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("MainChatMemberSearchRequestParam(entireMemberList=")),
            ClassMatcher.create()
                .addField(FieldMatcher.create().name("minimumAcceptableKeywordLength")));
    c.chat.searchKeywordTypeMethod =
        f.methodOf(c.chat.searchKeywordTypeClass, "boolean", "java.lang.String");

    c.chat.searchPresenterClass = f.classUsing("'Loading' cannot be selected.");
    c.chat.searchPresenterKeywordSubjectField =
        f.fieldReadIn(c.chat.searchPresenterClass, c.chat.searchPresenterKeywordChangedMethod);
    c.chat.searchKeywordSubjectValueMethod =
        f.methodOf(
            f.fieldType(c.chat.searchPresenterClass, c.chat.searchPresenterKeywordSubjectField),
            "java.lang.Object");
  }

  private static void searchQuery(Finder f, LineVersion.Config c) {
    c.chat.searchFtsInChatQueryClass =
        f.classUsing(
            "\n        SELECT fts_message.rowid, fts_message.formatted_message, message_chat_relation.chat_id\n        FROM fts_message\n        CROSS JOIN message_chat_relation\n            ON fts_message.rowid = message_chat_relation.message_id\n        WHERE fts_message.formatted_message MATCH ?\n            AND message_chat_relation.chat_id = ?\n        ORDER BY fts_message.rowid DESC\n        LIMIT ?\n        ");
    String query = c.chat.searchFtsInChatQueryClass;
    c.chat.searchFtsQueryField = f.ctorField(query, 0, "java.lang.String");
    c.chat.searchFtsChatIdField = f.ctorField(query, 1, "java.lang.String");
    c.chat.searchFtsLimitField = f.fieldOf(query, "int");

    MethodData invoke = f.methodData(query, MethodMatcher.create().name("invoke"));
    for (MethodData call : Finder.invokes(invoke)) {
      List<String> p = call.getParamTypeNames();
      if (p.size() == 1 && p.get(0).equals("java.lang.String")) {
        if (c.chat.searchFtsPrepareMethod.isEmpty()) c.chat.searchFtsPrepareMethod = call.getName();
      } else if (p.size() == 2 && p.get(0).equals("int") && p.get(1).equals("java.lang.String")) {
        c.chat.searchFtsBindTextMethod = call.getName();
      } else if (p.isEmpty() && call.getReturnTypeName().equals("boolean")) {
        c.chat.searchFtsStepMethod = call.getName();
      }
    }

    c.chat.ftsWorkerSchedulerClass =
        f.classUsing(
            ClassMatcher.create().addMethod(sig("void", "boolean")),
            "UpdateChatHistoryTextSearcherWorkerName");
    c.chat.methodScheduleFtsWorker = f.methodOf(c.chat.ftsWorkerSchedulerClass, "void", "boolean");
  }

  private static void searchResults(Finder f, LineVersion.Config c) {
    c.chat.searchResultClass = f.classUsing("MessageSearchInChatResult(chatId=");
    c.chat.searchResultCountField = f.fieldOf(c.chat.searchResultClass, "int");
    c.chat.searchResultWrapperClass = f.classUsing("SearchInChatResult(chatId=");
    c.chat.searchResultWrapperResultOptionalField =
        f.propertyField(c.chat.searchResultWrapperClass, "messageSearchResult");

    c.chat.searchResultHeaderItemClass = f.classUsing("Title(titleText=");
    c.chat.searchResultHeaderTitleField =
        f.fieldOf(c.chat.searchResultHeaderItemClass, "java.lang.String");
    c.chat.searchResultHeaderCountField = f.fieldOf(c.chat.searchResultHeaderItemClass, "int");

    // "+" between U+202D and U+202C
    String ltr = "‭+‬";
    c.chat.searchResultTitleViewHolderClass = f.classUsing(ltr);
    String title = c.chat.searchResultTitleViewHolderClass;
    c.chat.searchResultTitleBindMethod =
        f.method(title, MethodMatcher.create().usingEqStrings(ltr));
    c.chat.searchResultTitleBindingField = f.fieldReadIn(title, c.chat.searchResultTitleBindMethod);
    c.chat.searchResultTitleTextViewField =
        f.fieldOf(
            f.fieldType(title, c.chat.searchResultTitleBindingField), "android.widget.TextView");
  }

  private static void editSelectAll(Finder f, LineVersion.Config c) {
    String state = c.message.selectionStateClass;
    c.chatEditSelectAll.methodGetSelectedIds = f.methodOf(state, "java.util.Set");
    c.chatEditSelectAll.methodToggleItem = f.methodOf(state, "void", (String) null);
    String item = f.paramType(state, c.chatEditSelectAll.methodToggleItem, 0);
    c.chatEditSelectAll.methodIsItemSelected = f.method(state, sig("boolean", item));
    c.chatEditSelectAll.methodGetSelectionState =
        f.methodOf(c.message.selectionProviderClass, state);
    String providerImpl =
        f.clsIn(
            Finder.packageOf(f.classUsing("RangeSelectionMessageInfo(localMessageId=")),
            ClassMatcher.create().addInterface(c.message.selectionProviderClass));
    // Of the two (int) -> item getters, the one falling back to a placeholder item
    c.chatEditSelectAll.methodGetItem =
        f.method(
            providerImpl,
            sig(item, "int")
                .addUsingField(
                    FieldMatcher.create().declaredClass(item + "$", StringMatchType.StartsWith)));
  }

  private static void messageMenu(Finder f, LineVersion.Config c) {
    c.messageEditHistory.editRequestClass = f.classUsing(", editedChatHistoryParameters=");
    c.messageEditHistory.editRequestIdField =
        f.propertyField(c.messageEditHistory.editRequestClass, "serverMessageId");
    c.messageEditHistory.editRequestTextField =
        f.propertyField(c.messageEditHistory.editRequestClass, "editedMessageContent");

    c.messageEditHistory.menuItemEnumClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("ContextMenuMessageViewData(messageViewType=")),
            ClassMatcher.create()
                .superClass("java.lang.Enum")
                .addField(FieldMatcher.create().name("UNSEND_SQUARE_MESSAGE"))
                .addField(FieldMatcher.create().name("PROCESS_TEXT"))
                .addNoneOf(
                    ClassMatcher.create().addField(FieldMatcher.create().name("buttonAction"))));
    c.messageEditHistory.menuPresentationEnumClass =
        f.classUsing(
            ClassMatcher.create().addField(FieldMatcher.create().name("buttonAction")),
            "UNSEND_SQUARE_MESSAGE");
    String presentation = c.messageEditHistory.menuPresentationEnumClass;
    c.messageEditHistory.methodMenuIcon =
        f.method(
            presentation,
            MethodMatcher.create()
                .paramCount(0)
                .addUsingField(FieldMatcher.create().name("contextIconRes")));
    c.messageEditHistory.methodMenuLabel =
        f.method(
            presentation,
            sig("java.lang.String", "android.content.Context")
                .addUsingField(FieldMatcher.create().name("contextButtonTextRes")));

    String action = f.fieldType(presentation, "buttonAction");
    c.messageEditHistory.methodMenuActionAccessor = f.method(presentation, sig(action));
    c.messageEditHistory.menuActionLambdaClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("ButtonUiModel(buttonColor=")),
            ClassMatcher.create()
                .superClass(action)
                .addField(
                    FieldMatcher.create()
                        .type(
                            ClassMatcher.create()
                                .addInterface(f.interfaceOf(c.kotlin.function0Class))
                                .addMethod(
                                    sig(
                                        "java.lang.Object",
                                        "java.lang.Object",
                                        "java.lang.Object",
                                        "java.lang.Object")))));

    String params = f.classUsing("ContextMenuDialogParams(messageViewType=");
    c.messageEditHistory.menuListBuilderClass =
        f.clsIn(
            Finder.packageOf(presentation),
            ClassMatcher.create()
                .addMethod(
                    sig("java.util.List", null, null, params)
                        .addUsingField(FieldMatcher.create().name("DELETE"))));
    c.messageEditHistory.menuListMethod =
        f.method(
            c.messageEditHistory.menuListBuilderClass, sig("java.util.List", null, null, params));

    String context =
        f.paramType(
            c.messageEditHistory.menuListBuilderClass, c.messageEditHistory.menuListMethod, 2);
    c.messageEditHistory.menuContextMessageField = f.propertyField(context, "messageViewData");
    String message = f.fieldType(context, c.messageEditHistory.menuContextMessageField);
    c.messageEditHistory.menuMessageDataField =
        f.propertyField(message, "chatMessageCommonViewData");
    String data = f.fieldType(message, c.messageEditHistory.menuMessageDataField);
    c.messageEditHistory.menuMessageIdField = f.propertyField(data, "serverMessageId");
    c.messageEditHistory.menuMessageChatIdField = f.propertyField(data, "chatId");
    c.messageEditHistory.menuIsMyMessageField = f.propertyField(data, "isMyMessage");
    c.messageEditHistory.menuEditedFlagField = f.propertyField(data, "isEditedMessage");
  }

  private static void plusMenu(Finder f, LineVersion.Config c) {
    c.plusMenu.plusMenuCallbackClass = c.kotlin.function0Class;
    c.plusMenu.plusMenuComponentClass =
        f.classUsingIdIn(
            Finder.packageOf(f.classUsing("MARK_ALL_AS_READ")),
            MethodMatcher.create().modifiers(Modifier.STATIC).returnType("void"),
            "drawable",
            "chat_tab_ui_header_plusmenu_addchat");
    c.plusMenu.methodAddMenuItem =
        f.method(
            c.plusMenu.plusMenuComponentClass,
            MethodMatcher.create().usingEqStrings("invalid weight; must be greater than zero"));
    // The composable's parameter order changes between versions; the count does not
    c.plusMenu.methodCreateMenu =
        f.method(
            c.plusMenu.plusMenuComponentClass,
            MethodMatcher.create().returnType("void").modifiers(Modifier.STATIC).paramCount(6));
  }

  private static void chatListMoreMenu(Finder f, LineVersion.Config c) {
    c.chatListMoreMenu.clickListenerClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("CreateChatButtonStatus(visibility=")),
            ClassMatcher.create()
                .addInterface("android.widget.AdapterView$OnItemClickListener")
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .anyOf(
                            MethodMatcher.create().paramTypes(null, "java.util.List"),
                            MethodMatcher.create().paramTypes(null, "java.util.ArrayList"))));
    c.chatListMoreMenu.fieldListView =
        f.fieldOf(c.chatListMoreMenu.popupListViewClass, "android.widget.ListView");
    c.chatListMoreMenu.methodAddItem =
        f.methodOf(
            c.chatListMoreMenu.popupListViewClass, "void", "java.lang.String", "int", "boolean");
    c.chatListMoreMenu.popupListAdapterClass =
        f.clsIn(
            "jp.naver.line.android.common.view.listview",
            ClassMatcher.create()
                .superClass("android.widget.BaseAdapter")
                .addMethod(
                    MethodMatcher.create().addUsingField(FieldMatcher.create().name("second"))));
    c.chatListMoreMenu.fieldPopupItems =
        f.fieldOf(c.chatListMoreMenu.popupListAdapterClass, "java.util.ArrayList");
  }

  private static void misc(Finder f, LineVersion.Config c) {
    String message = f.classUsing("Message(createdTimeMillis=");
    c.chatTimestamp.displayTimeInterface = f.interfaceOf(message);
    c.chatTimestamp.methodCreatedMillis =
        f.getter(message, f.propertyField(message, "createdTimeMillis"));

    // R8 keeps the setters of View subclasses
    c.keywordAssist.toggleViewClass =
        f.clsIn(
            Finder.packageOf(c.chat.searchHeaderHelperClass),
            ClassMatcher.create()
                .superClass("android.widget.FrameLayout")
                .addMethod(MethodMatcher.create().name("setOnPopupAction")));

    c.keywordAssist.aiConfigClass =
        f.classUsing("AiConfiguration(mid=", ", isAgentiSubscriptionEnabled=");
    c.keywordAssist.methodIsAgentiSubscriptionEnabled =
        f.getter(
            c.keywordAssist.aiConfigClass,
            f.propertyField(c.keywordAssist.aiConfigClass, "isAgentiSubscriptionEnabled"));

    MethodMatcher eligibility =
        MethodMatcher.create()
            .returnType("java.lang.Enum")
            .addUsingField(FieldMatcher.create().name("ALLOWED"))
            .addUsingField(FieldMatcher.create().name("NOT_ALLOWED"))
            .addUsingField(FieldMatcher.create().name("CHECK_FAILED"));
    MethodData inChat = f.methodData(c.chat.searchPresenterClass, eligibility);
    c.keywordAssist.inChatEligibilityMethod = Finder.name(inChat);
    // From 26.19.0, both toggle and execution checks delegate to a shared checker class.
    for (MethodData callee : Finder.invokes(inChat)) {
      if (callee.getClassName().equals(c.chat.searchPresenterClass)) continue;
      if (!"java.lang.Object".equals(callee.getReturnTypeName())) continue;
      if (!callee
          .getParamTypeNames()
          .equals(Collections.singletonList("kotlin.coroutines.Continuation"))) {
        continue;
      }
      if (!f.declaredMethods(
              callee.getClassName(),
              MethodMatcher.create()
                  .name(callee.getName())
                  .addUsingField(FieldMatcher.create().name("AGENT_I_BASIC")))
          .isEmpty()) {
        c.keywordAssist.subscriptionCheckClass = callee.getClassName();
        c.keywordAssist.subscriptionCheckMethod = callee.getName();
        break;
      }
    }
    c.keywordAssist.globalSearchViewModelClass =
        f.returnTypeWhere(
            c.keywordAssist.globalSearchPageFragmentClass,
            ClassMatcher.create()
                .addField(
                    FieldMatcher.create()
                        .type(
                            "com.linecorp.line.search.impl.model.result.collapse.SearchResultCollapseState")));
    c.keywordAssist.globalSearchEligibilityMethod =
        f.method(c.keywordAssist.globalSearchViewModelClass, eligibility);

    String globalVm = c.keywordAssist.globalSearchViewModelClass;
    String tabViewType = "com.linecorp.line.search.impl.model.result.view.SearchResultTabViewType";
    c.keywordAssist.globalSearchPageViewModelMethod =
        f.methodOf(c.keywordAssist.globalSearchPageFragmentClass, globalVm);

    MethodData globalToggle =
        f.methodData(
            globalVm,
            MethodMatcher.create()
                .returnType("void")
                .paramTypes("boolean")
                .addUsingField(FieldMatcher.create().type(tabViewType).name("CONTENT")));
    c.keywordAssist.globalSearchToggleMethod = Finder.name(globalToggle);

    MethodData globalUpdate =
        f.methodData(
            globalVm,
            MethodMatcher.create()
                .returnType("void")
                .addUsingField(
                    FieldMatcher.create().type(tabViewType).name("EMPTY_AI_KEYWORD_EXPANSION")));
    c.keywordAssist.globalSearchUpdateMethod = Finder.name(globalUpdate);

    List<MethodData> stateSetters = new ArrayList<>();
    for (MethodData callee : Finder.invokes(globalToggle)) {
      if (callee.getClassName().equals(globalVm)) continue;
      if (!"void".equals(callee.getReturnTypeName())) continue;
      if (!callee.getParamTypeNames().equals(Collections.singletonList("boolean"))) continue;
      stateSetters.add(callee);
    }
    if (stateSetters.size() == 1) {
      MethodData setter = stateSetters.get(0);
      c.keywordAssist.globalSearchStateClass = setter.getClassName();
      c.keywordAssist.globalSearchStateSetCheckedMethod = setter.getName();
    }
    c.keywordAssist.globalSearchViewModelStateField =
        f.fieldOf(globalVm, c.keywordAssist.globalSearchStateClass);

    c.keywordAssist.globalSearchViewTypeField =
        uniqueFieldName(globalToggle, globalVm, t -> t.startsWith("androidx.lifecycle."));

    Set<String> updateLiveData =
        usedFieldNames(globalUpdate, globalVm, t -> t.startsWith("androidx.lifecycle."));
    MethodData pageOnResume =
        f.methodData(
            c.keywordAssist.globalSearchPageFragmentClass,
            MethodMatcher.create().name("onResume").paramCount(0));
    Set<String> resumeVmFields = usedFieldNames(pageOnResume, globalVm, t -> true);
    updateLiveData.retainAll(resumeVmFields);
    c.keywordAssist.globalSearchItemsField =
        updateLiveData.size() == 1 ? updateLiveData.iterator().next() : "";

    String stateClass = c.keywordAssist.globalSearchStateClass;
    String stateSetter = c.keywordAssist.globalSearchStateSetCheckedMethod;
    if (!stateClass.isEmpty() && !stateSetter.isEmpty() && !c.kotlin.stateFlowImplClass.isEmpty()) {
      MethodData setChecked =
          f.methodData(stateClass, MethodMatcher.create().name(stateSetter).paramTypes("boolean"));
      c.keywordAssist.globalSearchStateFlowField =
          uniqueFieldName(setChecked, stateClass, c.kotlin.stateFlowImplClass::equals);
    }
  }

  private static Set<String> usedFieldNames(
      MethodData method, String owner, Predicate<String> typePredicate) {
    Set<String> names = new LinkedHashSet<>();
    if (method == null || owner.isEmpty()) return names;
    for (UsingFieldData use : method.getUsingFields()) {
      FieldData field = use.getField();
      if (owner.equals(field.getClassName()) && typePredicate.test(field.getTypeName())) {
        names.add(field.getName());
      }
    }
    return names;
  }

  private static String uniqueFieldName(
      MethodData method, String owner, Predicate<String> typePredicate) {
    Set<String> names = usedFieldNames(method, owner, typePredicate);
    return names.size() == 1 ? names.iterator().next() : "";
  }
}
