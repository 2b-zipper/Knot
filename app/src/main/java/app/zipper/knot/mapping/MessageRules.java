package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.FieldData;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.UsingFieldData;

final class MessageRules {

  static final Mappings.Section[] SECTIONS = {
    MessageRules::muteMessage,
    MessageRules::scrollPreview,
    MessageRules::readReceipt,
    MessageRules::userAgent,
    MessageRules::messageRow,
    MessageRules::incomingMessage,
    MessageRules::operations,
    MessageRules::squareUnsend,
    MessageRules::premiumBlock
  };

  private MessageRules() {}

  private static void muteMessage(Finder f, LineVersion.Config c) {
    c.muteMessage.silentMessageFeatureClass =
        f.classUsing("https://contact-cc.line.me/labs/detailId/13533");
    c.muteMessage.labFeatureClass = f.superOf(c.muteMessage.silentMessageFeatureClass);
    c.muteMessage.methodIsFeatureEnabled =
        f.method(
            c.muteMessage.labFeatureClass,
            sig("boolean", "android.content.Context")
                .addInvoke("Ljava/lang/Boolean;->booleanValue()Z"));

    c.muteMessage.sendModeEnumClass =
        f.classUsing(
            ClassMatcher.create().addField(FieldMatcher.create().name("isMuteMessageEnabled")),
            "LAB",
            "PREMIUM");
    c.muteMessage.sendModeClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("MuteMessageUtsLogContext(chatType=")),
            ClassMatcher.create()
                .addMethod(sig(c.muteMessage.sendModeEnumClass))
                .methodCount(2)
                .fieldCount(1));
    c.muteMessage.methodSendMode =
        f.method(
            c.muteMessage.sendModeClass,
            MethodMatcher.create().addUsingField(FieldMatcher.create().name("PREMIUM")));
  }

  private static void scrollPreview(Finder f, LineVersion.Config c) {
    c.scrollPreview.planEnumClass = f.classUsing("LYP_MEMBER", "LYP_LITE", "LYP_NON_MEMBER");
    String anchor = f.classUsing("processNotifyDataChangeEvent");
    if (c.scrollPreview.planEnumClass.isEmpty()) return;
    MethodMatcher resolvePlan =
        MethodMatcher.create()
            .returnType("java.lang.Enum")
            .paramCount(1)
            .addUsingField(
                FieldMatcher.create().declaredClass(c.scrollPreview.planEnumClass).name("LABS"));
    c.scrollPreview.availabilityClass =
        f.clsIn(
            Finder.packageOf(anchor),
            ClassMatcher.create().addMethod(resolvePlan).addMethod(sig("boolean")));
    c.scrollPreview.methodResolvePlan = f.method(c.scrollPreview.availabilityClass, resolvePlan);
    c.scrollPreview.methodIsAvailable = f.methodOf(c.scrollPreview.availabilityClass, "boolean");
  }

  private static void readReceipt(Finder f, LineVersion.Config c) {
    // The chat list controller; mark-as-read from its long-press menu runs through it
    c.readReceipt.longPressReadClass =
        Finder.packageOf(f.classUsing("ChatListLoadingStatLogger", "prefetchMention"));

    c.readReceipt.methodReact =
        f.methodOf(c.readReceipt.reactClientClass, null, f.classUsing("ReactRequest(reqSeq:"));
    c.readReceipt.reactRequestMessageIdField =
        f.fieldOf(
            f.paramType(c.readReceipt.reactClientClass, c.readReceipt.methodReact, 0), "long");
    c.readReceipt.reactSuccessResultClass = f.classUsing("Result(result=");

    c.readReceipt.readReceiptManagerClass =
        f.classAmong(
            Finder.constructs(
                f.methodData(
                    c.notification.accessServiceClass,
                    MethodMatcher.create().name("onStartCommand"))),
            ClassMatcher.create()
                .addField(
                    FieldMatcher.create()
                        .type("jp.naver.line.android.thrift.client.TalkServiceClient"))
                .addMethod(
                    MethodMatcher.create().name("<init>").paramTypes("android.content.Context")));
    String manager = c.readReceipt.readReceiptManagerClass;
    c.readReceipt.methodExecuteReadReceiptAsync =
        f.method(
            manager,
            sig(null, "java.lang.String").addNoneOf(MethodMatcher.create().returnType("long")));
    c.readReceipt.methodReadAll = f.methodOf(manager, "java.util.List");
    c.readReceipt.methodResolveReadTarget = f.methodOf(manager, "long", "java.lang.String");
    c.readReceipt.methodSendReadReceipt =
        f.method(
            manager,
            MethodMatcher.create().addUsingField(FieldMatcher.create().name("PROCESSING")));

    c.readReceipt.bottomSheetDialogClass =
        f.clsIn(
            "com.google.android.material.bottomsheet",
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create().name("setContentView").paramTypes("android.view.View")));

    String usageEnum =
        f.classUsing(
            ClassMatcher.create().fieldCount(7),
            "MENTION_SUGGEST",
            "SENDER_PROFILE",
            "CONTACT_MESSAGE",
            "FRIEND_LIST",
            "TALK_MEMBER");
    c.readReceipt.profileAvatarUsageEnumClass = usageEnum;
    List<String> bindParams =
        Arrays.asList(
            "android.widget.ImageView", "java.lang.String", "java.lang.String", usageEnum);
    MethodData cautiousViewCreated =
        f.methodData(
            "com.linecorp.line.chat.ui.impl.header.contact.dialog.CautiousContactHandleDialogFragmentImpl",
            MethodMatcher.create().name("onViewCreated"));
    for (MethodData callee : Finder.invokes(cautiousViewCreated)) {
      if (callee.isMethod()
          && "void".equals(callee.getReturnTypeName())
          && callee.getParamTypeNames().equals(bindParams)) {
        c.readReceipt.profileAvatarBinderClass = callee.getClassName();
        c.readReceipt.profileAvatarBinderMethod = callee.getName();
        break;
      }
    }
    if (c.readReceipt.profileAvatarBinderClass.isEmpty()) {
      FieldData friendList = f.fieldData(usageEnum, FieldMatcher.create().name("FRIEND_LIST"));
      if (friendList != null) {
        for (MethodData reader : friendList.getReaders()) {
          for (MethodData callee : Finder.invokes(reader)) {
            if (callee.isMethod()
                && "void".equals(callee.getReturnTypeName())
                && callee.getParamTypeNames().equals(bindParams)) {
              c.readReceipt.profileAvatarBinderClass = callee.getClassName();
              c.readReceipt.profileAvatarBinderMethod = callee.getName();
              break;
            }
          }
          if (!c.readReceipt.profileAvatarBinderClass.isEmpty()) break;
        }
      }
    }
    String binder = c.readReceipt.profileAvatarBinderClass;
    String loaderInterface = f.fieldType(binder, f.field(binder, FieldMatcher.create()));
    c.readReceipt.profileAvatarLoaderClass =
        f.clsIn(
            Finder.packageOf(loaderInterface), ClassMatcher.create().addInterface(loaderInterface));

    c.readReceipt.talkServiceFactoryClass =
        f.classUsing("Use context.getContext(SecondaryQrCodeLoginPermitServiceClient) instead.");
    c.readReceipt.methodGetTalkServiceClient =
        f.staticMethodOf(
            c.readReceipt.talkServiceFactoryClass,
            "jp.naver.line.android.thrift.client.TalkServiceClient");
    String readRangeClass = f.classUsing("Required field 'ranges' was not present! Struct: ");
    c.readReceipt.readRangeChatIdField = f.thriftField(readRangeClass, "chatId");
    c.readReceipt.readRangeMapField = f.thriftField(readRangeClass, "ranges");
    String readRangeEntryClass = f.classUsing("TMessageReadRangeEntry(startMessageId:");
    c.readReceipt.readRangeEntryStartField = f.thriftField(readRangeEntryClass, "startMessageId");
    c.readReceipt.readRangeEntryEndField = f.thriftField(readRangeEntryClass, "endMessageId");
    c.readReceipt.syncReasonEnumClass =
        f.classUsing(
            ClassMatcher.create()
                .superClass("java.lang.Enum")
                .className(Finder.packageOf(readRangeClass) + ".", StringMatchType.StartsWith),
            "AUTO_REPAIR",
            "MANUAL_REPAIR",
            "FULL_SYNC");
    c.readReceipt.methodGetMessageReadRange =
        f.methodOf(
            "jp.naver.line.android.thrift.client.TalkServiceClient",
            "java.util.List",
            "java.util.List",
            c.readReceipt.syncReasonEnumClass);
  }

  private static void userAgent(Finder f, LineVersion.Config c) {
    c.unsend.appInfoProviderClass = f.classUsing("LA/UK");
    String provider = c.unsend.appInfoProviderClass;
    c.unsend.methodGetFullUserAgentWithContext =
        f.method(provider, MethodMatcher.create().usingEqStrings("	Android OS	"));
    c.unsend.methodGetSimpleUserAgentWithContext =
        f.method(provider, MethodMatcher.create().usingEqStrings("LA/UK"));
    c.unsend.methodGetFullUserAgent =
        f.method(
            provider,
            MethodMatcher.create()
                .addInvoke(
                    MethodMatcher.create()
                        .declaredClass(provider)
                        .name(c.unsend.methodGetFullUserAgentWithContext)));
    c.unsend.methodGetSimpleUserAgent =
        f.method(
            provider,
            MethodMatcher.create()
                .addInvoke(
                    MethodMatcher.create()
                        .declaredClass(provider)
                        .name(c.unsend.methodGetSimpleUserAgentWithContext)));
  }

  private static void messageRow(Finder f, LineVersion.Config c) {
    c.unsend.carouselAdapterClass =
        f.classUsingId(
            MethodMatcher.create().name("onCreateViewHolder"),
            "id",
            "chat_ui_row_carousel_image_check_box");

    c.unsend.chatMessageViewHolderClass =
        f.classUsing(
            ClassMatcher.create()
                .addMethod(sig("boolean", c.message.selectionProviderClass, null, null)),
            "System message type shouldn't be passed in ChatHistoryMessageViewHolderFactory");
    String holder = c.unsend.chatMessageViewHolderClass;
    c.unsend.methodGetItemView =
        f.method(
            holder,
            sig("android.view.View")
                .addUsingField(
                    FieldMatcher.create()
                        .declaredClass(c.androidx.viewHolderClass)
                        .type("android.view.View")));
    c.unsend.methodBind =
        f.methodOf(holder, "boolean", c.message.selectionProviderClass, null, null);
    String row = f.paramType(holder, c.unsend.methodBind, c.unsend.methodBindIndex);
    c.unsend.methodGetCommonData =
        f.methodOf(row, f.classUsing("ChatMessageCommonViewData(chatId="));
    String common = f.returnType(row, c.unsend.methodGetCommonData);
    c.unsend.chatMessageServerIdLongField = f.propertyField(common, "serverMessageId");
    c.unsend.chatMessageIdField = f.propertyField(common, "validServerMessageId");

    c.unsend.chatServiceConfigClass = f.classUsing(", isMuteMessageGuideFloatingChipEnabled=");
    String config = c.unsend.chatServiceConfigClass;
    c.unsend.methodUnsendLimit =
        f.getter(config, f.propertyField(config, "unsendMessageTimelimit"));
    c.unsend.methodUnsendPremiumLimit =
        f.getter(config, f.propertyField(config, "unsendMessagePremiumTimelimit"));
  }

  private static void incomingMessage(Finder f, LineVersion.Config c) {
    c.unsend.incomingMessageTypeEnumClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("OLD_STICON_MAPPING_LAST_UPDATED_TIME_MILLIS")),
            ClassMatcher.create()
                .addField(FieldMatcher.create().name("UNSENT_NO_MARK"))
                .addField(FieldMatcher.create().name("typeId")));
    String incoming = Finder.outer(c.unsend.incomingMessageTypeEnumClass);
    c.unsend.incomingMessageTypeField = f.fieldOf(incoming, c.unsend.incomingMessageTypeEnumClass);
    // The thrift factory writes the message id right after the type
    List<String> written =
        Finder.writes(
            f.methodData(
                incoming,
                MethodMatcher.create()
                    .modifiers(Modifier.STATIC)
                    .returnType(incoming)
                    .addUsingField(FieldMatcher.create().name("E2EE_UNDECRYPTED"))),
            incoming);
    c.unsend.incomingMessageIdField = Finder.after(written, c.unsend.incomingMessageTypeField);
    c.unsend.incomingMessageParamsField = f.fieldOf(incoming, c.message.processorMetadataClass);
    c.unsend.incomingMessageParamsMapField =
        f.fieldOf(
            f.fieldType(incoming, c.unsend.incomingMessageParamsField), "java.util.LinkedHashMap");

    c.unsend.messageConverterClass =
        f.clsIn(
            Finder.packageOf(c.message.dataManagerClass),
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .paramTypes(
                            "android.content.Context",
                            "android.database.sqlite.SQLiteDatabase",
                            null,
                            null,
                            null)));
    c.unsend.methodConvertMessage =
        f.method(
            c.unsend.messageConverterClass,
            MethodMatcher.create()
                .addUsingField(FieldMatcher.create().name("KEY_SILENTLY_UNSENT")));
  }

  // Since 26.17.0 R8 moves a handler's operation type out of its constructor into the registry
  private static void operations(Finder f, LineVersion.Config c) {
    c.unsend.handlerSuccessResultClass = f.classUsing("Success(shouldNotifyListener=");
    String base = Finder.outer(Finder.outer(c.unsend.handlerSuccessResultClass));
    String handlers = Finder.packageOf(c.message.processorClass);
    // NOTIFIED_JOIN_CHAT also buffers TALK_OPERATION reads but holds a dependency
    c.unsend.notifiedReadMessageHandlerClass =
        f.clsIn(
            handlers,
            ClassMatcher.create()
                .superClass(base)
                .fieldCount(0)
                .addMethod(
                    MethodMatcher.create()
                        .addUsingField(FieldMatcher.create().name("TALK_OPERATION"))));
    String readHandler = c.unsend.notifiedReadMessageHandlerClass;
    c.unsend.notifiedSendReactionHandlerClass =
        Finder.outer(
            f.classAnnotatedIn(
                handlers, "jp.naver.line.android.talkop.processor.impl.NOTIFIED_SEND_REACTION"));
    // NOTIFIED_DESTROY_MESSAGE is the default argument; DESTROY_MESSAGE subclasses it
    c.unsend.unsendDestroyHandlerClass =
        f.clsIn(
            handlers,
            ClassMatcher.create()
                .superClass(base)
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .addUsingField(FieldMatcher.create().name("NOTIFIED_DESTROY_MESSAGE"))));
    c.unsend.destroyMessageHandlerClass =
        f.clsIn(handlers, ClassMatcher.create().superClass(c.unsend.unsendDestroyHandlerClass));
    c.unsend.methodDestroyHandler =
        f.method(c.unsend.unsendDestroyHandlerClass, MethodMatcher.create().usingEqStrings(""));

    c.unsend.methodReadBuffer =
        f.method(
            readHandler,
            MethodMatcher.create().addUsingField(FieldMatcher.create().name("TALK_OPERATION")));
    String operation = f.paramType(readHandler, c.unsend.methodReadBuffer, 1);
    c.unsend.operationCreatedTimeField = f.thriftField(operation, "createdTime");
    c.unsend.operationTypeField = f.thriftField(operation, "type");
    c.unsend.operationParam1Field = f.thriftField(operation, "param1");
    c.unsend.operationParam2Field = f.thriftField(operation, "param2");
    c.unsend.operationParam3Field = f.thriftField(operation, "param3");
    String operationType = f.fieldType(operation, c.unsend.operationTypeField);
    c.unsend.methodOperationTypeValueOf = f.staticMethodOf(operationType, operationType, "int");
  }

  private static void squareUnsend(Finder f, LineVersion.Config c) {
    LineVersion.Config.Unsend u = c.unsend;
    u.squareUnsendTaskClass =
        f.classUsing(
            ClassMatcher.create().addMethod(MethodMatcher.create().name("invokeSuspend")),
            "createdTimeMillis should be greater than 0. But it's ");
    // The coroutine reads serverMessageId before senderDisplayName
    MethodData invoke =
        f.methodData(u.squareUnsendTaskClass, MethodMatcher.create().name("invokeSuspend"));
    for (String field : Finder.reads(invoke, u.squareUnsendTaskClass)) {
      if ("java.lang.String".equals(f.fieldType(u.squareUnsendTaskClass, field))) {
        u.squareUnsendMessageIdField = field;
        break;
      }
    }

    String squareEvent = f.classUsing("SquareEvent(createdTime=", ", payload=");
    u.squareEventPayloadField = f.propertyField(squareEvent, "payload");
    String squareNotifiedDestroy = f.classUsing("NotifiedDestroyMessage(chatId=");
    u.squareDestroyMessageIdField = f.propertyField(squareNotifiedDestroy, "messageId");
    // NotifiedDestroyMessage.messageId is read by its event processor
    String squareHandlers = Finder.packageOf(f.classUsing("SQ.MOD.RECEIVE_MESSAGE"));
    MethodData handler =
        f.methodDataIn(
            squareHandlers,
            MethodMatcher.create()
                .addNoneOf(MethodMatcher.create().declaredClass(squareNotifiedDestroy))
                .addUsingField(
                    FieldMatcher.create()
                        .declaredClass(squareNotifiedDestroy)
                        .name(u.squareDestroyMessageIdField)));
    if (handler != null) {
      u.squareDestroyHandlerClass = handler.getClassName();
      u.methodSquareDestroyHandler = handler.getName();
      u.squareDestroyEventField = f.fieldOf(handler.getClassName(), squareEvent);
    }
  }

  private static void premiumBlock(Finder f, LineVersion.Config c) {
    String profileEntity =
        f.classUsing("ProfileEntity(snapshotTimeMillis=", ", shouldHideFromList=");
    String contactEntity = f.classUsing("ContactEntity(mid=", ", profileEntity=");
    String contactRequiredPart = f.classUsing("RequiredPart(mid=", ", profileEntity=");
    String contactProfileUpdate = f.classUsing("Profile(mid=", ", profileEntity=");
    String contactData = f.classUsing("ContactData(mid=", ", shouldHideFromList=");
    String friendEntity = f.classUsing("FriendEntity(updatedTimeMillis=", ", overriddenName=");
    String blockedDetailEntity =
        f.classUsing("BlockedDetailEntity(updatedTimeMillis=", ", isPremiumBlocked=");
    String contactDao = f.classUsing("            AND NOT is_deleted_from_block_list");

    LineVersion.Config.PremiumBlock pb = c.premiumBlock;
    pb.profileEntityClass = profileEntity;
    pb.profileEntityShouldHideField = f.propertyField(profileEntity, "shouldHideFromList");
    pb.profileEntityNameField = f.propertyField(profileEntity, "profileName");
    pb.contactEntityClass = contactEntity;
    pb.contactEntityMidField = f.fieldOf(contactEntity, "java.lang.String");
    pb.contactEntityProfileField = f.fieldOf(contactEntity, profileEntity);
    pb.contactEntityFriendField = f.fieldOf(contactEntity, friendEntity);
    pb.contactEntityBlockedField = f.fieldOf(contactEntity, blockedDetailEntity);
    pb.contactRequiredPartClass = contactRequiredPart;
    pb.contactRequiredPartMidField = f.fieldOf(contactRequiredPart, "java.lang.String");
    pb.contactRequiredPartProfileField = f.fieldOf(contactRequiredPart, profileEntity);
    pb.contactRequiredPartFriendField = f.fieldOf(contactRequiredPart, friendEntity);
    pb.contactRequiredPartBlockedField = f.fieldOf(contactRequiredPart, blockedDetailEntity);
    pb.contactProfileUpdateClass = contactProfileUpdate;
    pb.contactProfileUpdateMidField = f.fieldOf(contactProfileUpdate, "java.lang.String");
    pb.contactProfileUpdateProfileField = f.fieldOf(contactProfileUpdate, profileEntity);
    pb.friendEntityTypeField = f.propertyField(friendEntity, "type");
    pb.blockedDetailTypeField = f.propertyField(blockedDetailEntity, "type");
    pb.contactDataClass = contactData;
    pb.contactDataShouldHideField = f.propertyField(contactData, "shouldHideFromList");

    resolvePremiumBlockAdapters(f, pb, contactDao);
    if (!pb.contactDataClass.isEmpty()) {
      MethodMatcher mapperMatcher = MethodMatcher.create().returnType(pb.contactDataClass);
      pb.contactMapperClass =
          f.clsIn(
              "com.linecorp.line.mainchatdata.contact.local.present",
              ClassMatcher.create().addMethod(mapperMatcher));
      pb.contactMapperMethod = f.method(pb.contactMapperClass, mapperMatcher);
    }

    String handlers = Finder.packageOf(c.message.processorClass);
    pb.notifiedUpdateProfileHandlerClass =
        Finder.outer(
            f.classAnnotatedIn(
                handlers, "jp.naver.line.android.talkop.processor.impl.NOTIFIED_UPDATE_PROFILE"));
    pb.methodNotifiedUpdateProfile =
        f.method(
            pb.notifiedUpdateProfileHandlerClass,
            MethodMatcher.create()
                .paramCount(3)
                .addUsingField(FieldMatcher.create().name("TALK_OPERATION")));
  }

  private static void resolvePremiumBlockAdapters(
      Finder f, LineVersion.Config.PremiumBlock pb, String contactDao) {
    ClassData daoData = f.classData(contactDao);
    if (daoData == null) return;

    String innerPrefix = contactDao + "$";
    List<MethodData> insertMatches = new ArrayList<>();
    List<MethodData> updateRequiredMatches = new ArrayList<>();
    List<MethodData> updateProfileMatches = new ArrayList<>();

    for (FieldData field : daoData.getFields()) {
      String adapterType = field.getTypeName();
      if (!adapterType.startsWith(innerPrefix)) continue;
      ClassData adapterData = f.classData(adapterType);
      if (adapterData == null) continue;
      for (MethodData method : adapterData.getMethods()) {
        if (!method.isMethod()) continue;
        List<String> params = method.getParamTypeNames();
        if (!"void".equals(method.getReturnTypeName())
            || params.size() != 2
            || !"java.lang.Object".equals(params.get(1))) {
          continue;
        }
        Set<String> refs = referencedClasses(method);
        if (!pb.contactEntityClass.isEmpty() && refs.contains(pb.contactEntityClass)) {
          insertMatches.add(method);
        } else if (!pb.contactRequiredPartClass.isEmpty()
            && refs.contains(pb.contactRequiredPartClass)) {
          updateRequiredMatches.add(method);
        } else if (!pb.contactProfileUpdateClass.isEmpty()
            && refs.contains(pb.contactProfileUpdateClass)) {
          updateProfileMatches.add(method);
        }
      }
    }

    MethodData insert = singleOrNull(insertMatches);
    if (insert != null) {
      pb.insertContactAdapterClass = insert.getClassName();
      pb.insertContactAdapterMethod = insert.getName();
    }
    MethodData updateRequired = singleOrNull(updateRequiredMatches);
    if (updateRequired != null) {
      pb.updateRequiredAdapterClass = updateRequired.getClassName();
      pb.updateRequiredAdapterMethod = updateRequired.getName();
    }
    MethodData updateProfile = singleOrNull(updateProfileMatches);
    if (updateProfile != null) {
      pb.updateProfileAdapterClass = updateProfile.getClassName();
      pb.updateProfileAdapterMethod = updateProfile.getName();
    }
  }

  private static Set<String> referencedClasses(MethodData method) {
    Set<String> refs = new HashSet<>();
    for (UsingFieldData u : method.getUsingFields()) refs.add(u.getField().getClassName());
    for (MethodData callee : method.getInvokes()) refs.add(callee.getClassName());
    return refs;
  }

  private static MethodData singleOrNull(List<MethodData> matches) {
    return matches.size() == 1 ? matches.get(0) : null;
  }
}
