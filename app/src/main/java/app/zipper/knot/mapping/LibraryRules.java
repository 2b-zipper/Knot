package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.enums.UsingType;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

final class LibraryRules {

  static final Mappings.Section[] SECTIONS = {
    LibraryRules::kotlin,
    LibraryRules::compose,
    LibraryRules::androidx,
    LibraryRules::room,
    LibraryRules::credentials
  };

  private LibraryRules() {}

  private static void kotlin(Finder f, LineVersion.Config c) {
    // UnsafeLazyImpl holds only the Function0 initializer and the cached value
    String lazy =
        f.classUsing(ClassMatcher.create().fieldCount(2), "Lazy value not initialized yet.");
    c.kotlin.function0Class =
        f.fieldTypeWhere(
            lazy,
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .methodCount(1)
                .addMethod(sig("java.lang.Object")));
    String functions = Finder.packageOf(c.kotlin.function0Class);
    String marker = f.interfaceOf(c.kotlin.function0Class);
    c.kotlin.function1Class =
        f.clsIn(
            functions,
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .methodCount(1)
                .addMethod(sig("java.lang.Object", "java.lang.Object"))
                .addInterface(marker));
    c.kotlin.function2Class =
        f.clsIn(
            functions,
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .methodCount(1)
                .addMethod(sig("java.lang.Object", "java.lang.Object", "java.lang.Object"))
                .addInterface(marker));

    c.kotlin.unitClass =
        f.classUsing(ClassMatcher.create().methodCount(3).fieldCount(1), "kotlin.Unit");
    c.kotlin.fieldUnitInstance = f.fieldOf(c.kotlin.unitClass, c.kotlin.unitClass);

    // ContinuationImpl kept its property names
    String suspendBase = f.classUsing("create(Continuation) has not been overridden");
    c.kotlin.continuationImplClass =
        f.clsIn(
            Finder.packageOf(suspendBase),
            ClassMatcher.create()
                .superClass(suspendBase)
                .addField(FieldMatcher.create().name("_context")));

    // R8 narrows MutableStateFlow fields to this class
    c.kotlin.stateFlowImplClass =
        f.classUsing("MutableStateFlow.resetReplayCache is not supported");
  }

  private static void compose(Finder f, LineVersion.Config c) {
    c.compose.layoutCoordinatesClass =
        f.classUsing("localPositionOf is not implemented on this LayoutCoordinates");
    c.compose.methodCoordinatesSize = f.methodOf(c.compose.layoutCoordinatesClass, "long");

    // NodeCoordinator.localToWindow calls localToRoot, which checks isAttached
    String attached = "LayoutCoordinate operations are only valid when isAttached is true";
    String coordinator =
        f.classUsing(
            ClassMatcher.create()
                .className("androidx.compose.ui.node.", StringMatchType.StartsWith)
                .addInterface(c.compose.layoutCoordinatesClass),
            attached);
    if (!coordinator.isEmpty()) {
      List<MethodData> longMethods = f.declaredMethods(coordinator, sig("long", "long"));
      Set<String> attachedMethods = new HashSet<>();
      for (MethodData m : longMethods) {
        if (m.getUsingStrings().contains(attached)) attachedMethods.add(m.getName());
      }
      List<String> hits = new ArrayList<>();
      for (MethodData m : longMethods) {
        if (!attachedMethods.contains(m.getName())
            && !Collections.disjoint(Finder.calls(m, coordinator), attachedMethods)) {
          hits.add(m.getName());
        }
      }
      c.compose.methodLocalToWindow = f.oneName(hits);
    }

    // OnGloballyPositionedNode, its element and Modifier.onGloballyPositioned share a package
    String layout = Finder.packageOf(c.compose.layoutCoordinatesClass);
    String node =
        f.clsIn(
            layout,
            ClassMatcher.create()
                .addField(FieldMatcher.create().type(c.kotlin.function1Class))
                // The onPlaced node also takes a coordinator in 26.20, but its interface
                // declares a second callback for size changes.
                .addInterface(
                    ClassMatcher.create().methodCount(1).addMethod(sig("void", coordinator))));
    String element =
        f.classAmong(
            f.classesIn(
                layout,
                ClassMatcher.create()
                    .addMethod(
                        MethodMatcher.create().name("<init>").paramTypes(c.kotlin.function1Class))),
            ClassMatcher.create()
                .addMethod(
                    sig("void", (String) null)
                        .addUsingField(
                            FieldMatcher.create().declaredClass(node), UsingType.Write)));
    MethodData positioned =
        f.methodDataIn(
            layout,
            MethodMatcher.create()
                .modifiers(Modifier.STATIC)
                .paramCount(2)
                .addInvoke(MethodMatcher.create().declaredClass(element).name("<init>")));
    c.compose.onGloballyPositionedClass = Finder.declaring(positioned);
    c.compose.methodOnGloballyPositioned = Finder.name(positioned);

    // ComposerImpl extends an abstract base that implements Composer
    c.compose.composerImplClass =
        f.classUsing("A call to createNode(), emitNode() or useNode() expected");
    c.compose.composerClass = f.interfaceOf(f.superOf(c.compose.composerImplClass));
    String scope =
        f.returnTypeWhere(
            c.compose.composerImplClass,
            ClassMatcher.create().addMethod(MethodMatcher.create().name("invalidate")));
    // endRestartGroup() is the only no-argument method that writes to the scope it returns
    c.compose.methodEndRestartGroup =
        f.method(
            c.compose.composerImplClass,
            MethodMatcher.create()
                .paramCount(0)
                .returnType(scope)
                .addUsingField(FieldMatcher.create().declaredClass(scope), UsingType.Write));

    // clickable$default(modifier, enabled, onClickLabel, role, source, onClick, mask)
    c.compose.clickableClass =
        f.clsIn(
            Finder.packageOf(
                f.classUsing(", animationMode=Immediately, delayMillis=0, initialDelayMillis=")),
            ClassMatcher.create()
                .addMethod(
                    sig(
                        null,
                        null,
                        "boolean",
                        "java.lang.String",
                        null,
                        null,
                        c.kotlin.function0Class,
                        "int")));
    // clickable(modifier, source, indication, enabled, role, onClick); 26.17.0 adds onClickLabel
    for (MethodData m :
        f.declaredMethods(
            c.compose.clickableClass, MethodMatcher.create().modifiers(Modifier.STATIC))) {
      List<String> params = m.getParamTypeNames();
      if (params.size() > 3
          && params.get(3).equals("boolean")
          && params.indexOf(c.kotlin.function0Class) == params.size() - 1
          && !params.contains("int")) {
        c.compose.methodClickable = m.getName();
      }
    }
    // combinedClickable$default(modifier, source, enabled, role, onLongClick, onClick, mask)
    c.compose.methodCombinedClickable =
        f.staticMethodOf(
            c.compose.clickableClass,
            null,
            null,
            null,
            "boolean",
            null,
            c.kotlin.function0Class,
            c.kotlin.function0Class,
            "int");
  }

  private static void androidx(Finder f, LineVersion.Config c) {
    c.androidx.lifecycleEventClass = f.classUsing(" has no target state");
    c.androidx.lifecycleOwnerClass =
        f.clsIn(
            "androidx.lifecycle",
            ClassMatcher.create()
                .modifiers(Modifier.INTERFACE)
                .methodCount(1)
                .addMethod(MethodMatcher.create().name("getLifecycle").paramCount(0)));

    c.androidx.viewHolderClass =
        f.classUsing(". ViewHolders should be fully detached before resetting.");
    c.androidx.viewHolderViewField = f.fieldOf(c.androidx.viewHolderClass, "android.view.View");
  }

  private static void room(Finder f, LineVersion.Config c) {
    String migration = "A migration from ";
    // In 26.20 the migration check moved into an SQLiteOpenHelper callback. The config
    // still receives the helper factory in its constructor, unlike the builder.
    String factory = "androidx.sqlite.db.SupportSQLiteOpenHelper$b";
    String roomPkg =
        Finder.packageOf(
            f.classUsing(
                "Cannot return a SupportSQLiteOpenHelper since no SupportSQLiteOpenHelper.Factory was configured with Room."));
    c.room.databaseConfigClass =
        f.clsIn(
            roomPkg,
            ClassMatcher.create()
                .addField(FieldMatcher.create().type(factory))
                .addMethod(
                    MethodMatcher.create()
                        .name("<init>")
                        .addUsingField(FieldMatcher.create().type(factory), UsingType.Write)));

    String room3 =
        f.classUsing(
            ClassMatcher.create()
                .addMethod(
                    MethodMatcher.create()
                        .modifiers(Modifier.STATIC)
                        .usingEqStrings(
                            "call to 'resume' before 'invoke' with coroutine", migration)),
            migration);
    c.room.room3DatabaseConfigClass =
        f.returnTypeWhere(
            room3,
            ClassMatcher.create().addField(FieldMatcher.create().type("android.content.Context")));
  }

  private static void credentials(Finder f, LineVersion.Config c) {
    String providerKey = "androidx.credentials.CREDENTIAL_PROVIDER_KEY";
    c.credentials.providerFactoryClass = f.classUsing(providerKey);
    c.credentials.methodPlayServicesProvider =
        f.method(
            c.credentials.providerFactoryClass,
            MethodMatcher.create().paramCount(0).usingEqStrings(providerKey));
    c.credentials.methodBestProvider =
        f.method(
            c.credentials.providerFactoryClass,
            MethodMatcher.create()
                .usingEqStrings("androidx.credentials.TYPE_CLEAR_RESTORE_CREDENTIAL"));
    c.credentials.getRequestClass = f.classUsing("credentialOptions should not be empty");
    c.credentials.getRequestOptionsField =
        f.fieldOf(c.credentials.getRequestClass, "java.util.List");
    c.credentials.optionClass = f.classUsing("androidx.credentials.BUNDLE_KEY_TYPE_PRIORITY_VALUE");
    c.credentials.optionTypeField = f.fieldOf(c.credentials.optionClass, "java.lang.String");
  }
}
