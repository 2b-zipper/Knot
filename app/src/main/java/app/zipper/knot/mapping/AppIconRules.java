package app.zipper.knot.mapping;

import static app.zipper.knot.mapping.Finder.sig;

import app.zipper.knot.LineVersion;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.FieldMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;

final class AppIconRules {

  static final Mappings.Section[] SECTIONS = {AppIconRules::appIcon};

  private AppIconRules() {}

  private static void appIcon(Finder f, LineVersion.Config c) {
    c.appIcon.iconEnumClass =
        f.classUsing(
            ClassMatcher.create()
                .addField(FieldMatcher.create().name("aliasName"))
                .addField(FieldMatcher.create().name("iconName"))
                .addMethod(MethodMatcher.create().name("values")),
            "basic_default",
            "basic_1");
    String iconEnum = c.appIcon.iconEnumClass;

    c.appIcon.fieldIconName = f.field(iconEnum, FieldMatcher.create().name("iconName"));
    c.appIcon.fieldAliasName = f.field(iconEnum, FieldMatcher.create().name("aliasName"));
    // Synthetic classes share "appIconRepository", so narrow by method shape.
    c.appIcon.facadeImplClass =
        f.classUsing(
            ClassMatcher.create().addMethod(sig("boolean")).addMethod(sig("void")),
            "appIconRepository");

    String facade = c.appIcon.facadeImplClass;
    if (facade.isEmpty()) return;
    String facadePkg = Finder.packageOf(facade);
    c.appIcon.methodRollbackToDefaultIcon =
        facadeCoroutineLauncher(
            f,
            facade,
            facadePkg,
            "com.linecorp.line.settings.impl.customappicon.LineUserSettingsCustomAppIconFacadeImpl$rollbackToDefaultIconIfNeed$1");
    c.appIcon.methodVerifyGssData =
        facadeCoroutineLauncher(
            f,
            facade,
            facadePkg,
            "com.linecorp.line.settings.impl.customappicon.LineUserSettingsCustomAppIconFacadeImpl$verifyGssData$1");
  }

  private static String facadeCoroutineLauncher(
      Finder f, String facade, String facadePkg, String coroutineName) {
    String coro = f.classAnnotatedIn(facadePkg, coroutineName);
    if (coro.isEmpty()) return "";
    return f.method(
        facade, sig("void").addInvoke(MethodMatcher.create().declaredClass(coro).name("<init>")));
  }
}
