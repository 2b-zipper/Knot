package app.zipper.knot.ui.settings;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import app.zipper.knot.Knot;
import app.zipper.knot.KnotConfig;
import app.zipper.knot.LineVersion;
import app.zipper.knot.Main;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.RestartActivity;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.hooks.LineForegroundKeepAliveHook;
import app.zipper.knot.hooks.PermanentHideChatHook;
import app.zipper.knot.hooks.SettingsUIInjector;
import app.zipper.knot.ui.DebugMenu;
import app.zipper.knot.utils.ContributorProfiles;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class KnotSettingsDialog {

  private static final long OPEN_ANIM_MS = 300;
  private static final long SEARCH_DEBOUNCE_MS = 100L;

  private static volatile KnotSettingsDialog active = null;

  private final Activity host;
  private final Dialog dialog;
  private final Handler uiHandler = new Handler(Looper.getMainLooper());
  private final List<Runnable> stateRefreshers = new ArrayList<>();

  private View navHeader;
  private FrameLayout pageContainer;
  private FrameLayout itemHost;
  private SettingsSearchBar searchBar;
  private View currentPage;
  private View searchPage;
  private String searchPageQuery = "";
  private Runnable pendingSearch;
  private boolean showingSearchPage;
  private View aboutView;
  private KnotConfig.Category currentCategory;
  private boolean aboutActive;
  private boolean closing;
  private boolean cleanedUp;
  private String baselineSnapshot;
  private boolean mappingsReset;

  public static void show(Context ctx) {
    KnotSettingsDialog current = active;
    if (current != null && current.dialog.isShowing()) return;
    Activity host = SettingsViews.activityOf(ctx);
    if (host == null) return;
    try {
      ContributorProfiles.prefetch(host, AboutPage.contributorHandles());
      LineTheme.invalidate();
      SettingsStore.init(host);
      SettingsStore.load(Main.options);
      new KnotSettingsDialog(host).open();
    } catch (Throwable e) {
      Knot.log("Knot: Dialog display failed: " + e.getMessage());
    }
  }

  public static void onActivityResumed(Activity activity) {
    RingtoneEditor.onActivityResumed(activity);
    KnotSettingsDialog current = active;
    if (current != null && current.host != activity) current.dismissNow();
  }

  public static void onActivityDestroyed(Activity activity) {
    RingtoneEditor.onActivityDestroyed(activity);
    KnotSettingsDialog current = active;
    if (current != null && current.host == activity) current.dismissNow();
  }

  static void notifyConfigChanged() {
    KnotSettingsDialog current = active;
    if (current != null) current.onConfigChanged();
  }

  public static void notifySaveFailed() {
    KnotSettingsDialog current = active;
    if (current != null) {
      current.host.runOnUiThread(
          () -> {
            showSaveFailedToast(current.host);
            current.onConfigChanged();
          });
      return;
    }
    Context ctx = SettingsStore.getContext();
    if (ctx != null) new Handler(Looper.getMainLooper()).post(() -> showSaveFailedToast(ctx));
  }

  private static void showSaveFailedToast(Context ctx) {
    Toast.makeText(
            ctx.getApplicationContext(),
            ModuleResources.get(R.string.settings_save_failed),
            Toast.LENGTH_SHORT)
        .show();
  }

  private KnotSettingsDialog(Activity host) {
    this.host = host;
    this.baselineSnapshot = captureRestartSnapshot();
    this.dialog =
        new Dialog(host, android.R.style.Theme_DeviceDefault_NoActionBar) {
          @Override
          public void onBackPressed() {
            if (aboutActive) {
              closeAbout(host);
            } else if (currentCategory != null) {
              backToTopLevel(host);
            } else if (isTopLevelSearching()) {
              clearSearch();
            } else {
              close();
            }
          }
        };
  }

  private void open() {
    active = this;
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

    View content = buildContent();
    dialog.setContentView(content);
    SettingsViews.applyFullScreenWindow(dialog, host);

    content.setTranslationX(host.getResources().getDisplayMetrics().widthPixels);
    dialog.setOnDismissListener(d -> cleanup());
    dialog.show();
    SettingsViews.slide(content, 0, OPEN_ANIM_MS, null);
  }

  void close() {
    if (!dialog.isShowing() || closing) return;
    if (searchBar != null) searchBar.hideKeyboard();

    if (isRestartNeeded()) {
      promptPendingRestart();
      return;
    }

    closing = true;
    View topHeader = dialog.findViewById(LineVersion.get().res.idHeader);
    if (topHeader == null) {
      dismissNow();
      return;
    }
    View rootPane = topHeader.getRootView();
    SettingsViews.slide(rootPane, rootPane.getWidth(), this::dismissNow);
  }

  private void promptPendingRestart() {
    showRestartDialog(
        R.string.restart_message,
        R.string.restart_later,
        () -> {
          mappingsReset = false;
          baselineSnapshot = captureRestartSnapshot();
          close();
        });
  }

  void promptRestart() {
    showRestartDialog(R.string.restart_now_confirm, R.string.settings_cancel, null);
  }

  void onMappingsReset() {
    mappingsReset = true;
    promptRestart();
  }

  private void showRestartDialog(int messageRes, int negativeRes, Runnable onNegative) {
    SettingsDialogs.showConfirm(
        dialogContext(),
        ModuleResources.get(R.string.restart_title),
        ModuleResources.get(messageRes),
        ModuleResources.get(R.string.restart_ok),
        ModuleResources.get(negativeRes),
        false,
        this::restartLine,
        onNegative);
  }

  private void restartLine() {
    RestartActivity.restartNow(host);
  }

  private void dismissNow() {
    try {
      if (dialog.isShowing()) dialog.dismiss();
    } catch (Throwable ignored) {
    }
    cleanup();
  }

  private void cleanup() {
    if (cleanedUp) return;
    cleanedUp = true;
    cancelPendingSearch();
    stateRefreshers.clear();
    if (active == this) active = null;
    // Re-hides chats shown by the toggle if permanent hide was turned off
    PermanentHideChatHook.refreshChatList();
  }

  Context dialogContext() {
    return dialog.getContext();
  }

  void addStateRefresher(Runnable refresher) {
    stateRefreshers.add(refresher);
  }

  void onItemToggled() {
    for (Runnable r : stateRefreshers) r.run();
    DebugMenu.refreshRegistration();
    LineForegroundKeepAliveHook.syncState();
    if (!showingSearchPage) {
      searchPage = null;
      searchPageQuery = "";
    }
  }

  void onConfigChanged() {
    DebugMenu.refreshRegistration();
    LineForegroundKeepAliveHook.syncState();
    reloadItems();
  }

  private boolean isRestartNeeded() {
    return mappingsReset || !captureRestartSnapshot().equals(baselineSnapshot);
  }

  private static String captureRestartSnapshot() {
    StringBuilder sb = new StringBuilder();
    String dirUri = SettingsStore.getSettingsDirUri();
    sb.append("dir=").append(dirUri != null ? dirUri : "").append(';');

    for (KnotConfig.Item item : Main.options.items) {
      if (item.immediate) continue;
      boolean enabled = !SettingsPage.isDisabled(item) && SettingsStore.get(item.key, item.enabled);
      String val = SettingsStore.getString(item.key, item.defaultValue);
      sb.append(item.key).append('=').append(enabled).append(':').append(val);
      if (item.fileBacked) {
        File f = val.isEmpty() ? null : new File(val);
        sb.append('@').append(f != null && f.isFile() ? f.lastModified() : 0L);
      }
      sb.append(';');
    }
    return sb.toString();
  }

  // Knot's own views are rebuilt on demand, so a language switch needs no LINE restart
  void onLanguageChanged() {
    reloadItems();
    SettingsUIInjector.refreshInjectedRow();
  }

  private void refreshNavHeader() {
    if (navHeader == null) return;
    Context ctx = dialogContext();
    if (aboutActive) {
      setNavHeader(ctx, ModuleResources.get(R.string.opt_about_label), v -> closeAbout(ctx));
      return;
    }
    setNavHeader(
        ctx,
        currentCategory == null
            ? ModuleResources.get(R.string.settings_title)
            : currentCategory.label(),
        backListener(ctx));
  }

  private void reloadItems() {
    if (itemHost == null || searchBar == null) return;
    cancelPendingSearch();
    host.runOnUiThread(
        () -> {
          searchPage = null;
          searchBar.refreshHint();
          refreshNavHeader();
          String trimmed = searchBar.query().trim();
          int scrollY = currentPage != null ? currentPage.getScrollY() : 0;
          boolean expanded = !trimmed.isEmpty() && currentCategory == null;
          showingSearchPage = expanded;
          searchPageQuery = expanded ? trimmed : "";
          View page =
              expanded ? buildSearchPage(host, trimmed) : buildCategoryPage(host, currentCategory);
          if (expanded) searchPage = page;
          showPage(page);
          if (aboutActive) page.setOnTouchListener((v, e) -> true);
          if (!expanded) SettingsPage.filter(page, trimmed);
          restoreScroll(page, scrollY);
        });
  }

  private static void restoreScroll(View page, int scrollY) {
    if (scrollY == 0) return;
    page.addOnLayoutChangeListener(
        new View.OnLayoutChangeListener() {
          @Override
          public void onLayoutChange(
              View v,
              int left,
              int top,
              int right,
              int bottom,
              int oldLeft,
              int oldTop,
              int oldRight,
              int oldBottom) {
            v.removeOnLayoutChangeListener(this);
            v.scrollTo(0, scrollY);
          }
        });
  }

  private View buildContent() {
    try {
      LineVersion.Config cfg = LineVersion.get();
      ViewGroup container =
          (ViewGroup) LayoutInflater.from(host).inflate(cfg.res.layoutSettingsMain, null);
      container.setClickable(true);
      container.setFocusable(true);
      container.setPadding(0, 0, 0, 0);
      stateRefreshers.clear();

      removeComposeHeader(container);

      navHeader = container.findViewById(cfg.res.idHeader);
      if (navHeader != null) setupNavHeader(cfg);

      View itemListView = container.findViewById(cfg.res.idSettingList);
      if (itemListView != null) installBody(container, itemListView);

      return container;
    } catch (Throwable t) {
      TextView errorLabel = new TextView(host);
      errorLabel.setText("Error: " + t.getMessage());
      return errorLabel;
    }
  }

  private void removeComposeHeader(ViewGroup container) {
    try {
      int composeHeaderId =
          host.getResources().getIdentifier("compose_header", "id", "jp.naver.line.android");
      if (composeHeaderId == 0) return;
      View composeHeader = container.findViewById(composeHeaderId);
      if (composeHeader != null && composeHeader.getParent() instanceof ViewGroup) {
        ((ViewGroup) composeHeader.getParent()).removeView(composeHeader);
      }
    } catch (Throwable ignored) {
    }
  }

  private void setupNavHeader(LineVersion.Config cfg) {
    fitNavHeaderToWindow();
    try {
      Reflect.callMethod(navHeader, cfg.main.methodHeaderSetButtonVisibility, true);
    } catch (Throwable ignored) {
    }
    setNavHeader(host, ModuleResources.get(R.string.settings_title), backListener(host));
  }

  private void fitNavHeaderToWindow() {
    Reflect.callMethod(
        navHeader, LineVersion.get().main.methodRefreshNavHeader, dialog.getWindow());
  }

  private void setNavHeader(Context ctx, String title, View.OnClickListener back) {
    LineVersion.Config cfg = LineVersion.get();
    Reflect.callMethod(navHeader, cfg.main.methodHeaderSetTitle, title);
    Reflect.callMethod(navHeader, cfg.main.methodHeaderSetButtonListener, back);
    navHeader.setBackgroundColor(LineTheme.backgroundColor(ctx));
    LineTheme.tintTextAndIcons(navHeader, LineTheme.primaryTextColor(ctx));
  }

  private View.OnClickListener backListener(Context ctx) {
    return v -> {
      if (currentCategory != null) {
        backToTopLevel(ctx);
      } else if (isTopLevelSearching()) {
        clearSearch();
      } else {
        close();
      }
    };
  }

  private void backToTopLevel(Context ctx) {
    switchPage(ctx, null);
  }

  private void installBody(ViewGroup container, View itemListView) {
    ViewGroup listParent = (ViewGroup) itemListView.getParent();
    int listIndex = listParent.indexOfChild(itemListView);
    ViewGroup.LayoutParams listLp = itemListView.getLayoutParams();
    listParent.removeView(itemListView);

    itemHost = new FrameLayout(host);
    currentPage = buildCategoryPage(host, null);
    itemHost.addView(currentPage);
    searchBar = new SettingsSearchBar(host, this::applySearchQuery);

    LinearLayout settingsRoot = new LinearLayout(host);
    settingsRoot.setOrientation(LinearLayout.VERTICAL);
    settingsRoot.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
    settingsRoot.addView(searchBar.view());
    settingsRoot.addView(itemHost, new LinearLayout.LayoutParams(-1, -1));

    pageContainer = new FrameLayout(host);
    SettingsViews.padHorizontalForSystemBars(pageContainer);
    pageContainer.addView(settingsRoot);
    listParent.addView(pageContainer, listIndex, listLp);

    container.setBackgroundColor(LineTheme.backgroundColor(host));
  }

  private boolean isTopLevelSearching() {
    return currentCategory == null
        && (showingSearchPage || (searchBar != null && !searchBar.query().trim().isEmpty()));
  }

  private void clearSearch() {
    cancelPendingSearch();
    if (searchBar != null && !searchBar.query().isEmpty()) {
      searchBar.clear();
    } else {
      applySearchQuery("");
    }
  }

  private void cancelPendingSearch() {
    if (pendingSearch != null) {
      uiHandler.removeCallbacks(pendingSearch);
      pendingSearch = null;
    }
  }

  private void applySearchQuery(String query) {
    if (itemHost == null) return;
    cancelPendingSearch();

    String trimmed = query == null ? "" : query.trim();
    if (trimmed.isEmpty()) {
      if (showingSearchPage) {
        showingSearchPage = false;
        searchPage = null;
        searchPageQuery = "";
        showPage(buildCategoryPage(host, currentCategory));
      } else if (currentPage != null) {
        SettingsPage.filter(currentPage, "");
      }
      return;
    }

    if (currentCategory != null) {
      if (currentPage != null) SettingsPage.filter(currentPage, trimmed);
      return;
    }

    if (showingSearchPage && searchPage != null && isRefinement(searchPageQuery, trimmed)) {
      SettingsPage.filter(searchPage, trimmed);
      return;
    }

    pendingSearch =
        () -> {
          pendingSearch = null;
          if (cleanedUp || aboutActive || itemHost == null || currentCategory != null) return;
          searchPage = buildSearchPage(host, trimmed);
          searchPageQuery = trimmed;
          showingSearchPage = true;
          showPage(searchPage);
        };
    uiHandler.postDelayed(pendingSearch, SEARCH_DEBOUNCE_MS);
  }

  private static boolean isRefinement(String prevQuery, String nextQuery) {
    if (prevQuery == null || prevQuery.isEmpty()) return false;
    String[] prevTokens = prevQuery.toLowerCase(Locale.ROOT).split("\\s+");
    String[] nextTokens = nextQuery.toLowerCase(Locale.ROOT).split("\\s+");
    for (String prev : prevTokens) {
      boolean matched = false;
      for (String next : nextTokens) {
        if (next.contains(prev)) {
          matched = true;
          break;
        }
      }
      if (!matched) return false;
    }
    return true;
  }

  private View buildCategoryPage(Context ctx, KnotConfig.Category category) {
    stateRefreshers.clear();
    return SettingsPage.build(ctx, this, category);
  }

  private View buildSearchPage(Context ctx, String query) {
    stateRefreshers.clear();
    return SettingsPage.buildSearch(ctx, this, query);
  }

  private void showPage(View page) {
    for (int i = 0; i < itemHost.getChildCount(); i++) {
      itemHost.getChildAt(i).animate().cancel();
    }
    itemHost.removeAllViews();
    itemHost.addView(page);
    currentPage = page;
  }

  void openCategory(Context ctx, KnotConfig.Category category) {
    switchPage(ctx, category);
  }

  private void switchPage(Context ctx, KnotConfig.Category category) {
    if (itemHost == null || navHeader == null) return;
    cancelPendingSearch();
    if (searchBar != null) searchBar.clearQuietly();

    for (int i = itemHost.getChildCount() - 1; i >= 0; i--) {
      View child = itemHost.getChildAt(i);
      if (child != currentPage) {
        child.animate().cancel();
        itemHost.removeViewAt(i);
      }
    }

    final View oldView = currentPage;
    showingSearchPage = false;
    searchPage = null;
    searchPageQuery = "";
    boolean forward = (category != null && currentCategory == null);
    currentCategory = category;

    View newView = buildCategoryPage(ctx, category);
    currentPage = newView;

    if (oldView == null) {
      showPage(newView);
    } else {
      oldView.animate().cancel();
      float width = itemHost.getWidth();
      newView.setTranslationX(forward ? width : -width);
      itemHost.addView(newView);

      oldView.setOnTouchListener((v, e) -> true);
      SettingsViews.slide(oldView, forward ? -width : width);
      SettingsViews.slide(newView, 0, () -> itemHost.removeView(oldView));
    }

    fitNavHeaderToWindow();
    setNavHeader(
        ctx,
        category == null ? ModuleResources.get(R.string.settings_title) : category.label(),
        backListener(ctx));
  }

  void openAbout(Context ctx) {
    if (aboutActive || pageContainer == null || itemHost == null || navHeader == null) return;
    cancelPendingSearch();
    if (searchBar != null) searchBar.hideKeyboard();
    final View settingsPage = (View) itemHost.getParent();
    if (settingsPage == null) return;
    aboutActive = true;

    final View about = AboutPage.build(ctx);
    float width = pageContainer.getWidth();
    about.setTranslationX(width);
    pageContainer.addView(about, new FrameLayout.LayoutParams(-1, -1));
    aboutView = about;

    if (currentPage != null) currentPage.setOnTouchListener((v, e) -> true);
    SettingsViews.slide(settingsPage, -width);
    SettingsViews.slide(about, 0, () -> settingsPage.setVisibility(View.GONE));

    fitNavHeaderToWindow();
    setNavHeader(ctx, ModuleResources.get(R.string.opt_about_label), v -> closeAbout(ctx));
  }

  private void closeAbout(Context ctx) {
    if (!aboutActive || pageContainer == null || itemHost == null) return;
    aboutActive = false;

    final View settingsPage = (View) itemHost.getParent();
    final View about = aboutView;
    aboutView = null;

    float width = pageContainer.getWidth();
    if (settingsPage != null) {
      settingsPage.setVisibility(View.VISIBLE);
      settingsPage.setTranslationX(-width);
      if (currentPage != null) currentPage.setOnTouchListener(null);
      SettingsViews.slide(settingsPage, 0);
    }
    if (about != null) {
      about.setOnTouchListener((v, e) -> true);
      SettingsViews.slide(about, width, () -> pageContainer.removeView(about));
    }

    fitNavHeaderToWindow();
    setNavHeader(
        ctx,
        currentCategory == null
            ? ModuleResources.get(R.string.settings_title)
            : currentCategory.label(),
        backListener(ctx));
  }
}
