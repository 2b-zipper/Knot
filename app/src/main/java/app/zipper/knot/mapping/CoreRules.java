package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

final class CoreRules {

  static final String CHAT_ACTIVITY =
      "jp.naver.line.android.activity.chathistory.ChatHistoryActivity";

  static final Mappings.Section[] SECTIONS = {
    CoreRules::eventBus,
    CoreRules::services,
    CoreRules::chatActivity,
    CoreRules::message,
    CoreRules::thrift,
    CoreRules::commonDialog
  };

  private CoreRules() {}

  private static void eventBus(Finder f, LineVersion.Config c) {
    MethodData post =
        f.methodDataIn(
            "com.linecorp.rxeventbus",
            sig("void", "java.lang.Object")
                .addUsingField(FieldMatcher.create().name("STICKY_TYPES")));
    c.eventBus.busClass = f.interfaceOf(Finder.declaring(post));
    c.eventBus.methodPost = Finder.name(post);
    c.eventBus.providerField =
        f.field(c.eventBus.busClass, FieldMatcher.create().modifiers(Modifier.STATIC));
  }

  private static void services(Finder f, LineVersion.Config c) {
    c.services.keyClass =
        f.clsIn(
            Finder.packageOf(f.classUsing("Service implementation is not found.")),
            ClassMatcher.create()
                .modifiers(Modifier.ABSTRACT)
                .addField(
                    FieldMatcher.create()
                        .type("java.util.concurrent.atomic.AtomicReferenceFieldUpdater"))
                .addMethod(sig("java.lang.Object", "android.content.Context")));
    String key = c.services.keyClass;
    c.services.locatorClass =
        f.clsIn(
            Finder.packageOf(key),
            ClassMatcher.create()
                .addMethod(
                    sig("java.lang.Object", "android.content.Context", key)
                        .modifiers(Modifier.STATIC)));
    c.services.methodLocate =
        f.staticMethodOf(
            c.services.locatorClass, "java.lang.Object", "android.content.Context", key);
  }

  private static void chatActivity(Finder f, LineVersion.Config c) {
    c.chatActivity.chatIdField =
        f.field(
            CHAT_ACTIVITY,
            FieldMatcher.create()
                .type(
                    ClassMatcher.create()
                        .className("com.linecorp.line.chat.request.", StringMatchType.StartsWith)));
    c.chatActivity.methodGetChatId =
        f.methodOf(f.fieldType(CHAT_ACTIVITY, c.chatActivity.chatIdField), "java.lang.String");
  }

  private static void message(Finder f, LineVersion.Config c) {
    c.message.processorClass =
        Finder.outer(
            f.classAnnotatedIn(
                Finder.packageOf(f.classUsing("Decrypted(decryptedMessage=")),
                "jp.naver.line.android.talkop.processor.impl.RECEIVE_MESSAGE$receiveMessage$1"));
    c.message.processorMetadataClass = f.classUsing("AB", "NT");
    c.message.dataManagerClass = f.classUsing("before_registering_e2ee_public_key");

    c.message.selectionProviderClass =
        f.returnTypeWhere(
            CHAT_ACTIVITY,
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .addMethod(MethodMatcher.create().name("getCount")));
    c.message.selectionStateClass =
        f.returnTypeWhere(
            c.message.selectionProviderClass,
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .addMethod(sig("java.util.Set"))
                .addMethod(sig("boolean", "java.util.Collection"))
                .addMethod(sig("boolean", "long")));
  }

  private static void thrift(Finder f, LineVersion.Config c) {
    String outOfSequence = "%s failed: out of sequence response: expected %d but got %d";
    c.thrift.protocolClass = f.classUsing(outOfSequence);
    c.thrift.methodReadMessageBegin =
        f.method(c.thrift.protocolClass, MethodMatcher.create().usingEqStrings(outOfSequence));
    c.thrift.messageClass = f.paramType(c.thrift.protocolClass, c.thrift.methodReadMessageBegin, 1);
    c.thrift.methodWriteMessageBegin =
        f.method(
            c.thrift.protocolClass,
            sig("void", "java.lang.String", c.thrift.messageClass)
                .addInvoke(MethodMatcher.create().name("write")));
    c.thrift.v1 =
        f.methodOf(
            c.thrift.talkServiceClientImplClass,
            "void",
            "int",
            "java.lang.String",
            "java.lang.String");
  }

  private static void commonDialog(Finder f, LineVersion.Config c) {
    c.commonDialog.builderClass =
        f.classUsingIdIn(
            Finder.packageOf(f.classUsing("LineDialogItem(labelResourceId=")),
            "dimen",
            "common_dialog_title_bottom_margin");
    String builder = c.commonDialog.builderClass;

    // create() shows the title before the message, and the positive button before the negative
    List<String> shown =
        Finder.reads(
            f.methodData(
                builder,
                MethodMatcher.create().usingNumbers(f.id("id", "common_dialog_background"))),
            builder);
    Comparator<MethodData> byShown = Comparator.comparingInt(m -> shown.indexOf(textField(f, m)));
    // From 26.17.0 R8 drops the String setters; only the resource id ones remain
    List<MethodData> texts = new ArrayList<>();
    for (MethodData m : f.declaredMethods(builder, sig("void", "int"))) {
      String field = textField(f, m);
      if (!field.isEmpty() && shown.contains(field)) texts.add(m);
    }
    if (texts.size() >= 2) {
      c.commonDialog.fieldTitle = textField(f, Collections.min(texts, byShown));
      c.commonDialog.fieldMessage = textField(f, Collections.max(texts, byShown));
    } else if (texts.size() == 1) {
      c.commonDialog.fieldMessage = textField(f, texts.get(0));
    }
    List<MethodData> buttons =
        f.declaredMethods(
            builder, sig("void", "int", "android.content.DialogInterface$OnClickListener"));
    if (buttons.size() == 2) {
      buttons.sort(byShown);
      MethodData positive = buttons.get(0);
      MethodData negative = buttons.get(1);
      c.commonDialog.methodPositive = positive.getName();
      c.commonDialog.fieldPositiveText = textField(f, positive);
      c.commonDialog.fieldPositiveListener =
          writtenField(f, positive, "android.content.DialogInterface$OnClickListener");
      c.commonDialog.methodNegative = negative.getName();
      c.commonDialog.fieldNegativeText = textField(f, negative);
      c.commonDialog.fieldNegativeListener =
          writtenField(f, negative, "android.content.DialogInterface$OnClickListener");
    }

    c.commonDialog.methodShow =
        f.getter(builder, f.field(builder, FieldMatcher.create().type("android.content.Context")));
  }

  private static String textField(Finder f, MethodData setter) {
    return writtenField(f, setter, "java.lang.CharSequence");
  }

  private static String writtenField(Finder f, MethodData setter, String type) {
    String builder = setter.getClassName();
    for (String field : Finder.writes(setter, builder)) {
      if (f.fieldType(builder, field).equals(type)) return field;
    }
    return "";
  }
}
