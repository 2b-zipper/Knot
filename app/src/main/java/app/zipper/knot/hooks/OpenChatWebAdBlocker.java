package app.zipper.knot.hooks;

import android.graphics.Bitmap;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import app.zipper.knot.Knot;
import io.github.libxposed.api.XposedInterface.Hooker;
import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONObject;

final class OpenChatWebAdBlocker {

  private static final String OPENCHAT_ORIGIN = "https://square-api.line.me";
  private static final String OPENCHAT_SF_PREFIX = OPENCHAT_ORIGIN + "/sf/";
  private static final byte[] EMPTY_JSON_BYTES = "{}".getBytes(StandardCharsets.UTF_8);
  private static final Map<String, String> EMPTY_AD_HEADERS = createEmptyAdHeaders();

  private static final Set<String> hookedClientClasses = ConcurrentHashMap.newKeySet();
  private static final Set<String> hookedClientMethods = ConcurrentHashMap.newKeySet();
  private static final Map<WebView, Boolean> openChatWebViews =
      Collections.synchronizedMap(new WeakHashMap<>());

  private static final String HIDE_ADS_CSS =
      "[class*=\"MainLad_lad__\"],"
          + "[class*=\"MySquareTab_lad__\"],"
          + "[class*=\"Lad_lad__\"],"
          + "[class*=\"Lad_banner__\"],"
          + "[class*=\"Lad_card__\"],"
          + "[data-lc-ad-element-inventory-key],"
          + ".lc__ad_root,"
          + ".lc__ad_wrapper"
          + "{display:none!important;height:0!important;min-height:0!important;"
          + "margin:0!important;padding:0!important;overflow:hidden!important;}";
  private static final String HIDE_ADS_JS =
      "(function(){var id='knot-oc-hide-ads';if(document.getElementById(id))return;"
          + "var s=document.createElement('style');s.id=id;s.textContent="
          + JSONObject.quote(HIDE_ADS_CSS)
          + ";(document.head||document.documentElement).appendChild(s);})();";

  private OpenChatWebAdBlocker() {}

  private static Map<String, String> createEmptyAdHeaders() {
    Map<String, String> headers = new HashMap<>();
    headers.put("Access-Control-Allow-Origin", OPENCHAT_ORIGIN);
    headers.put("Access-Control-Allow-Credentials", "true");
    headers.put("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
    headers.put("Access-Control-Allow-Headers", "*");
    return Collections.unmodifiableMap(headers);
  }

  static void install() {
    try {
      Hooker loadUrlHooker =
          chain -> {
            WebView wv = (WebView) chain.getThisObject();
            String url = chain.getArg(0) instanceof String ? (String) chain.getArg(0) : null;
            trackWebViewUrl(wv, url);
            return chain.proceed();
          };
      Knot.module
          .hook(WebView.class.getDeclaredMethod("loadUrl", String.class))
          .intercept(loadUrlHooker);
      Knot.module
          .hook(WebView.class.getDeclaredMethod("loadUrl", String.class, Map.class))
          .intercept(loadUrlHooker);
      Knot.module
          .hook(WebView.class.getDeclaredMethod("setWebViewClient", WebViewClient.class))
          .intercept(
              chain -> {
                Object client = chain.getArg(0);
                if (client != null) hookWebViewClient(client.getClass());
                return chain.proceed();
              });
    } catch (Throwable t) {
      Knot.log("Knot: OpenChatWebAdBlocker hook failed: " + t);
    }
  }

  private static void hookWebViewClient(Class<?> cls) {
    if (!hookedClientClasses.add(cls.getName())) return;

    hookClientMethod(
        cls,
        "shouldInterceptRequest",
        new Class<?>[] {WebView.class, WebResourceRequest.class},
        chain -> {
          WebView wv = (WebView) chain.getArg(0);
          WebResourceRequest req = (WebResourceRequest) chain.getArg(1);
          // Avoid WebView.getUrl() here; shouldInterceptRequest runs off the UI thread.
          if (req != null && isOpenChatRequest(wv, req) && isBlockedAdUrl(req.getUrl())) {
            return emptyAdResponse();
          }
          return chain.proceed();
        });

    hookClientMethod(
        cls,
        "onPageStarted",
        new Class<?>[] {WebView.class, String.class, Bitmap.class},
        chain -> {
          trackWebViewUrl((WebView) chain.getArg(0), (String) chain.getArg(1));
          return chain.proceed();
        });

    Hooker injectHooker =
        chain -> {
          WebView wv = (WebView) chain.getArg(0);
          boolean isOc = trackWebViewUrl(wv, (String) chain.getArg(1));
          Object result = chain.proceed();
          if (wv != null && isOc) injectHideAdsCss(wv);
          return result;
        };

    hookClientMethod(
        cls, "onPageCommitVisible", new Class<?>[] {WebView.class, String.class}, injectHooker);
    hookClientMethod(
        cls, "onPageFinished", new Class<?>[] {WebView.class, String.class}, injectHooker);
    hookClientMethod(
        cls,
        "doUpdateVisitedHistory",
        new Class<?>[] {WebView.class, String.class, boolean.class},
        injectHooker);
  }

  private static void hookClientMethod(
      Class<?> cls, String name, Class<?>[] params, Hooker hooker) {
    Class<?> cur = cls;
    while (cur != null && cur != Object.class) {
      try {
        Method m = cur.getDeclaredMethod(name, params);
        String key = cur.getName() + "#" + name;
        if (hookedClientMethods.add(key)) {
          m.setAccessible(true);
          Knot.module.hook(m).intercept(hooker);
        }
        return;
      } catch (NoSuchMethodException ignored) {
        if (cur == WebViewClient.class) return;
        cur = cur.getSuperclass();
      } catch (Throwable t) {
        Knot.log(
            "Knot: OpenChatWebAdBlocker client hook failed "
                + cur.getName()
                + "#"
                + name
                + ": "
                + t);
        return;
      }
    }
  }

  private static boolean trackWebViewUrl(WebView wv, String url) {
    boolean isOc = url != null && url.startsWith(OPENCHAT_SF_PREFIX);
    if (wv != null && url != null && !url.startsWith("javascript:")) {
      openChatWebViews.put(wv, isOc);
    }
    return isOc;
  }

  private static boolean isOpenChatRequest(WebView wv, WebResourceRequest req) {
    if (wv != null && Boolean.TRUE.equals(openChatWebViews.get(wv))) return true;
    Map<String, String> headers = req.getRequestHeaders();
    if (headers == null) return false;
    for (Map.Entry<String, String> entry : headers.entrySet()) {
      String key = entry.getKey();
      String val = entry.getValue();
      if (key != null
          && val != null
          && (key.equalsIgnoreCase("Referer") || key.equalsIgnoreCase("Origin"))
          && val.startsWith(OPENCHAT_ORIGIN)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isBlockedAdUrl(Uri uri) {
    if (uri == null) return false;
    String host = uri.getHost();
    if (host == null) return false;
    host = host.toLowerCase(Locale.ROOT);
    String path = uri.getPath();
    if ("a.line.me".equals(host) && path != null && path.startsWith("/lgfp/lad")) return true;
    return matchesDomain(host, "doubleverify.com")
        || matchesDomain(host, "googlesyndication.com")
        || matchesDomain(host, "doubleclick.net")
        || matchesDomain(host, "googleadservices.com");
  }

  private static boolean matchesDomain(String host, String domain) {
    return host.equals(domain) || host.endsWith("." + domain);
  }

  private static WebResourceResponse emptyAdResponse() {
    return new WebResourceResponse(
        "application/json",
        "UTF-8",
        200,
        "OK",
        EMPTY_AD_HEADERS,
        new ByteArrayInputStream(EMPTY_JSON_BYTES));
  }

  private static void injectHideAdsCss(WebView wv) {
    try {
      wv.evaluateJavascript(HIDE_ADS_JS, null);
    } catch (Throwable ignored) {
    }
  }
}
