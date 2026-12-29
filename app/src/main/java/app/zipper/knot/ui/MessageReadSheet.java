package app.zipper.knot.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import app.zipper.knot.Knot;
import app.zipper.knot.LineVersion;
import app.zipper.knot.R;
import app.zipper.knot.Reflect;
import app.zipper.knot.SettingsStore;
import app.zipper.knot.utils.LineDBUtils;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

public final class MessageReadSheet {

  private static final String LINE_PKG = LineBottomSheets.LINE_PKG;
  private static final String STORED_TIME_FMT = "yyyy-MM-dd HH:mm:ss";
  private static final int TIME_VIEW_ID = 0x64010020;

  private static final class StoredReader {
    final String mid;
    final String name;
    final String rawTime;

    StoredReader(String mid, String name, String rawTime) {
      this.mid = mid;
      this.name = name;
      this.rawTime = rawTime;
    }
  }

  private static final class ReaderRow {
    final String mid;
    final String name;
    final String picturePath;
    final String rawTime;
    final String displayTime;

    ReaderRow(String mid, String name, String picturePath, String rawTime, String displayTime) {
      this.mid = mid;
      this.name = name;
      this.picturePath = picturePath;
      this.rawTime = rawTime;
      this.displayTime = displayTime;
    }
  }

  private static final class AvatarBinder {
    private final Object binder;
    private final String bindMethod;
    private final Object friendListUsage;

    private AvatarBinder(Object binder, String bindMethod, Object friendListUsage) {
      this.binder = binder;
      this.bindMethod = bindMethod;
      this.friendListUsage = friendListUsage;
    }

    static AvatarBinder create(Context context, LineVersion.Config cfg) {
      if (cfg == null) return null;
      LineVersion.Config.ReadReceipt rr = cfg.readReceipt;
      if (rr.profileAvatarBinderClass.isEmpty()
          || rr.profileAvatarBinderMethod.isEmpty()
          || rr.profileAvatarUsageEnumClass.isEmpty()
          || rr.profileAvatarLoaderClass.isEmpty()
          || cfg.notification.glideClass.isEmpty()) {
        return null;
      }
      try {
        ClassLoader cl = context.getClassLoader();
        Object usage =
            Reflect.getStaticObjectField(
                Reflect.findClass(rr.profileAvatarUsageEnumClass, cl), "FRIEND_LIST");
        if (usage == null) return null;

        Class<?> glideCls = Reflect.findClass(cfg.notification.glideClass, cl);
        Object requestManager =
            Reflect.callStaticMethod(glideCls, cfg.notification.glideWithContextMethod, context);
        if (requestManager == null) return null;

        Class<?> loaderCls = Reflect.findClass(rr.profileAvatarLoaderClass, cl);
        Constructor<?> loaderCtor = loaderCls.getDeclaredConstructors()[0];
        loaderCtor.setAccessible(true);
        Object glideLoader = loaderCtor.newInstance(requestManager);

        Class<?> binderCls = Reflect.findClass(rr.profileAvatarBinderClass, cl);
        Constructor<?> ctor = binderCls.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        return new AvatarBinder(ctor.newInstance(glideLoader), rr.profileAvatarBinderMethod, usage);
      } catch (Throwable t) {
        Knot.log("Knot: MessageReadSheet avatar binder init failed: " + t);
        return null;
      }
    }

    boolean bind(ImageView avatar, String mid, String picturePath) {
      try {
        Reflect.callMethod(
            binder,
            bindMethod,
            avatar,
            mid != null ? mid : "",
            picturePath != null ? picturePath : "",
            friendListUsage);
        return true;
      } catch (Throwable t) {
        Knot.log("Knot: MessageReadSheet avatar bind failed: " + t);
        return false;
      }
    }
  }

  private final Context context;
  private final LayoutInflater inflater;
  private final Dialog dialog;
  private final boolean materialSheet;
  private final int bgColor;
  private final int primaryColor;
  private final int secondaryColor;
  private final int itemLayoutId;
  private final int avatarId;
  private final int nameId;
  private final int reactionId;
  private final int peekHeight;
  private final int topMargin;
  private final int titleHeight;
  private final AvatarBinder avatarBinder;
  private TextView titleView;
  private FrameLayout bodyContainer;
  private View listContainer;
  private Runnable syncBoundsAction;
  private int readerCount;
  private volatile boolean dismissed;
  private int insetTop;
  private int insetBottom;

  public static void show(Context context, String chatId, String msgId, boolean isMyMessage) {
    if (context == null || chatId == null || msgId == null) return;
    WeakReference<Context> ctxRef = new WeakReference<>(context);
    Handler mainHandler = new Handler(Looper.getMainLooper());
    Thread loader =
        new Thread(
            () -> {
              SettingsStore.ensureReadHistoryLoaded();
              List<ReaderRow> initial =
                  loadReaders(chatId, msgId, isMyMessage, Collections.emptyList());
              mainHandler.post(
                  () -> {
                    Context ctx = ctxRef.get();
                    if (ctx == null || isActivityGone(ctx)) return;
                    try {
                      LineTheme.invalidate();
                      new MessageReadSheet(ctx).present(chatId, msgId, isMyMessage, initial);
                    } catch (Throwable t) {
                      Knot.log("Knot: MessageReadSheet show failed: " + t);
                    }
                  });
            },
            "Knot-ReadSheetLoad");
    loader.setDaemon(true);
    loader.start();
  }

  private static boolean isActivityGone(Context context) {
    Context c = context;
    while (c instanceof ContextWrapper) {
      if (c instanceof Activity) {
        Activity a = (Activity) c;
        return a.isFinishing() || a.isDestroyed();
      }
      c = ((ContextWrapper) c).getBaseContext();
    }
    return false;
  }

  private MessageReadSheet(Context context) {
    this.context = context;
    this.inflater = LayoutInflater.from(context);
    LineVersion.Config cfg = LineVersion.get();
    Dialog sheetDialog = LineBottomSheets.createMaterialDialog(context);
    this.materialSheet = sheetDialog != null;
    this.dialog =
        sheetDialog != null ? sheetDialog : LineBottomSheets.createFallbackDialog(context);
    this.bgColor = LineTheme.backgroundColor(context);
    this.primaryColor = LineTheme.primaryTextColor(context);
    this.secondaryColor = LineTheme.secondaryTextColor(context);
    this.itemLayoutId = resId("chat_ui_reaction_sheet_item", "layout");
    this.avatarId = resId("chat_ui_reactionsheet_item_avatar", "id");
    this.nameId = resId("chat_ui_reactionsheet_item_name", "id");
    this.reactionId = resId("chat_ui_reactionsheet_item_reaction", "id");
    this.peekHeight = dimenPx("chat_ui_reactionsheet_peek_height", dp(336));
    this.topMargin = dimenPx("chat_ui_reactionsheet_expanded_top_margin", dp(24));
    this.titleHeight = dimenPx("chat_ui_reactionsheet_title_height", dp(55));
    this.avatarBinder = AvatarBinder.create(context, cfg);
  }

  private void present(
      String chatId, String msgId, boolean isMyMessage, List<ReaderRow> initialReaders) {
    this.readerCount = initialReaders.size();
    View sheet = buildSheetView(initialReaders);
    if (sheet == null) return;
    int maxHeight = Math.max(peekHeight, usableDisplayHeight() - topMargin);
    int sheetHeight = computeSheetHeight(maxHeight, 0, readerCount);
    dialog.setContentView(
        sheet, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sheetHeight));
    configureBottomSheet(sheet);
    dialog.show();
    refreshFromServerAsync(chatId, msgId, isMyMessage, initialReaders);
  }

  private void refreshFromServerAsync(
      String chatId, String msgId, boolean isMyMessage, List<ReaderRow> initialReaders) {
    long msgIdLong = parsePositiveLong(msgId);
    if (msgIdLong <= 0) return;
    Set<String> initialMids = new HashSet<>(initialReaders.size());
    for (ReaderRow row : initialReaders) initialMids.add(row.mid);
    Handler mainHandler = new Handler(Looper.getMainLooper());
    Thread thread =
        new Thread(
            () -> {
              List<String> serverMids = LineDBUtils.fetchServerMessageReaderMids(chatId, msgIdLong);
              if (serverMids.isEmpty() || dismissed) return;
              List<ReaderRow> updated = loadReaders(chatId, msgId, isMyMessage, serverMids);
              if (sameReaderMids(initialMids, updated)) return;
              mainHandler.post(
                  () -> {
                    if (dismissed || !dialog.isShowing()) return;
                    renderReaders(updated);
                    if (syncBoundsAction != null) syncBoundsAction.run();
                  });
            },
            "Knot-ReadRange");
    thread.setDaemon(true);
    thread.start();
  }

  private static boolean sameReaderMids(Set<String> initialMids, List<ReaderRow> updated) {
    if (initialMids.size() != updated.size()) return false;
    for (ReaderRow row : updated) {
      if (!initialMids.contains(row.mid)) return false;
    }
    return true;
  }

  private View buildSheetView(List<ReaderRow> readers) {
    int sheetLayoutId = resId("chat_ui_reaction_sheet", "layout");
    if (sheetLayoutId == 0) return null;

    View root = inflater.inflate(sheetLayoutId, null);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(bgColor);
    float radius = dp(14);
    bg.setCornerRadii(new float[] {radius, radius, radius, radius, 0f, 0f, 0f, 0f});
    root.setBackground(bg);

    titleView = root.findViewById(resId("chat_ui_reactionsheet_title", "id"));
    if (titleView != null) titleView.setTextColor(primaryColor);

    ImageView close = root.findViewById(resId("chat_ui_reactionsheet_close", "id"));
    if (close != null) {
      close.setColorFilter(primaryColor);
      close.setOnClickListener(v -> dialog.dismiss());
    }

    View recycler = root.findViewById(resId("chat_ui_reactionsheet_recycler_view", "id"));
    if (recycler != null && recycler.getParent() instanceof ViewGroup) {
      ViewGroup parent = (ViewGroup) recycler.getParent();
      int index = parent.indexOfChild(recycler);
      ViewGroup.LayoutParams lp = recycler.getLayoutParams();
      parent.removeViewAt(index);
      bodyContainer = new FrameLayout(context);
      parent.addView(bodyContainer, index, lp);
    }
    renderReaders(readers);
    return root;
  }

  private void renderReaders(List<ReaderRow> readers) {
    readerCount = readers.size();
    if (titleView != null) {
      titleView.setText(ModuleResources.get(R.string.read_receipt_sheet_title, readerCount));
    }
    if (bodyContainer == null) return;
    bodyContainer.removeAllViews();
    listContainer = null;
    bodyContainer.addView(
        readers.isEmpty() ? buildEmptyView() : buildReaderList(readers),
        new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
  }

  private TextView buildEmptyView() {
    TextView empty = new TextView(context);
    empty.setText(ModuleResources.get(R.string.read_receipt_sheet_empty));
    empty.setTextColor(secondaryColor);
    empty.setTextSize(14);
    empty.setGravity(Gravity.CENTER);
    return empty;
  }

  // NestedScrollView implements AndroidX NestedScrollingChild3, unlike framework ListView,
  // so Material BottomSheetBehavior coordinates expand/collapse and vertical scrolling natively.
  private ViewGroup buildReaderList(List<ReaderRow> readers) {
    ViewGroup scrollView = LineBottomSheets.createScrollContainer(context);
    LinearLayout list = new LinearLayout(context);
    list.setOrientation(LinearLayout.VERTICAL);
    list.setPadding(0, 0, 0, dp(16));
    listContainer = list;
    for (ReaderRow reader : readers) {
      list.addView(createReaderRow(list, reader));
    }
    scrollView.addView(
        list,
        new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    return scrollView;
  }

  private View createReaderRow(ViewGroup parent, ReaderRow reader) {
    View row = inflater.inflate(itemLayoutId, parent, false);
    View reactionView = row.findViewById(reactionId);
    if (reactionView != null) reactionView.setVisibility(View.GONE);

    TextView nameView = row.findViewById(nameId);
    if (nameView != null) {
      nameView.setText(reader.name);
      nameView.setTextColor(primaryColor);
    }

    if (row instanceof RelativeLayout && !reader.displayTime.isEmpty()) {
      attachTimeView((RelativeLayout) row, nameView).setText(reader.displayTime);
    }

    ImageView avatar = row.findViewById(avatarId);
    if (avatar != null) bindAvatar(avatar, reader);

    return row;
  }

  private TextView attachTimeView(RelativeLayout row, View nameView) {
    TextView timeView = new TextView(context);
    timeView.setId(TIME_VIEW_ID);
    timeView.setTextSize(12);
    timeView.setTextColor(secondaryColor);
    timeView.setSingleLine(true);

    RelativeLayout.LayoutParams timeLp =
        new RelativeLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    timeLp.addRule(RelativeLayout.ALIGN_PARENT_END);
    timeLp.addRule(RelativeLayout.CENTER_VERTICAL);
    timeLp.setMarginStart(dp(12));
    row.addView(timeView, timeLp);

    if (nameView != null && nameView.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
      RelativeLayout.LayoutParams nameLp = (RelativeLayout.LayoutParams) nameView.getLayoutParams();
      nameLp.addRule(RelativeLayout.START_OF, TIME_VIEW_ID);
      nameLp.addRule(RelativeLayout.LEFT_OF, TIME_VIEW_ID);
      nameView.setLayoutParams(nameLp);
    }
    return timeView;
  }

  private void bindAvatar(ImageView avatar, ReaderRow reader) {
    if (avatarBinder != null && avatarBinder.bind(avatar, reader.mid, reader.picturePath)) {
      return;
    }
    GradientDrawable circle = new GradientDrawable();
    circle.setShape(GradientDrawable.OVAL);
    circle.setColor(LineTheme.cardColor(context));
    avatar.setImageDrawable(circle);
  }

  private int usableDisplayHeight() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
      if (wm != null) {
        WindowMetrics metrics = wm.getCurrentWindowMetrics();
        Insets bars =
            metrics.getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
        return Math.max(0, metrics.getBounds().height() - bars.top - bars.bottom);
      }
    }
    return context.getResources().getDisplayMetrics().heightPixels;
  }

  private int computeSheetHeight(int maxHeight, int bottomInset, int readerCount) {
    int minHeight = Math.min(maxHeight, peekHeight + bottomInset);
    if (readerCount <= 0) return minHeight;
    int estimated = titleHeight + readerCount * dp(56) + dp(24) + bottomInset;
    return Math.min(maxHeight, Math.max(minHeight, estimated));
  }

  private void configureBottomSheet(View sheet) {
    Window window = dialog.getWindow();
    if (window != null) {
      window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
      window.setDimAmount(0.4f);
      if (!materialSheet) {
        window.setGravity(Gravity.BOTTOM);
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
      }
    }

    dialog.setOnDismissListener(d -> dismissed = true);
    dialog.setOnShowListener(
        d -> {
          try {
            int sheetId = resId("design_bottom_sheet", "id");
            if (sheetId == 0) return;
            View bottomSheet = dialog.findViewById(sheetId);
            if (bottomSheet == null) return;
            bottomSheet.setBackgroundColor(Color.TRANSPARENT);
            Object behavior = LineBottomSheets.behaviorOf(bottomSheet);
            Runnable syncBounds = () -> syncSheetBounds(sheet, bottomSheet, behavior);
            syncBoundsAction = syncBounds;

            sheet.setOnApplyWindowInsetsListener(
                (v, insets) -> {
                  readSystemInsets(insets);
                  syncBounds.run();
                  return insets;
                });
            if (bottomSheet.getParent() instanceof View) {
              ((View) bottomSheet.getParent())
                  .addOnLayoutChangeListener(
                      (v, l, t, r, b, ol, ot, or_, ob) -> {
                        if ((b - t) != (ob - ot)) syncBounds.run();
                      });
            }
            sheet.requestApplyInsets();
            syncBounds.run();
          } catch (Throwable ignored) {
          }
        });
  }

  @SuppressWarnings("deprecation")
  private void readSystemInsets(WindowInsets insets) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
      insetTop = bars.top;
      insetBottom = bars.bottom;
    } else {
      insetTop = insets.getSystemWindowInsetTop();
      insetBottom = insets.getSystemWindowInsetBottom();
    }
  }

  private void syncSheetBounds(View sheet, View bottomSheet, Object behavior) {
    if (listContainer != null) {
      int bottomPad = dp(16) + insetBottom;
      if (listContainer.getPaddingBottom() != bottomPad) {
        listContainer.setPadding(0, 0, 0, bottomPad);
      }
    }

    int parentHeight =
        bottomSheet.getParent() instanceof View ? ((View) bottomSheet.getParent()).getHeight() : 0;
    int maxHeight =
        parentHeight > 0
            ? Math.max(dp(160), parentHeight - insetTop - topMargin)
            : Math.max(peekHeight, usableDisplayHeight() - topMargin);
    int targetHeight = computeSheetHeight(maxHeight, insetBottom, readerCount);
    ViewGroup.LayoutParams lp = sheet.getLayoutParams();
    if (lp != null && lp.height != targetHeight) {
      lp.height = targetHeight;
      sheet.setLayoutParams(lp);
    }
    if (behavior != null) {
      try {
        Reflect.callMethod(
            behavior, "setPeekHeight", Math.min(peekHeight + insetBottom, maxHeight));
      } catch (Throwable ignored) {
      }
    }
  }

  private int resId(String name, String type) {
    return context.getResources().getIdentifier(name, type, LINE_PKG);
  }

  private int dimenPx(String name, int fallback) {
    try {
      int id = resId(name, "dimen");
      if (id != 0) return context.getResources().getDimensionPixelSize(id);
    } catch (Resources.NotFoundException ignored) {
    }
    return fallback;
  }

  private int dp(int value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
  }

  private static List<ReaderRow> loadReaders(
      String chatId, String msgId, boolean isMyMessage, Collection<String> extraMids) {
    List<StoredReader> stored = new ArrayList<>();
    if (isMyMessage) {
      stored.addAll(readStoredReaders(chatId, msgId));
      Set<String> seen = new HashSet<>(stored.size());
      for (StoredReader reader : stored) seen.add(reader.mid);
      for (StoredReader reader : readDbReaders(chatId, msgId, true, extraMids)) {
        if (seen.add(reader.mid)) stored.add(reader);
      }
    } else {
      stored.addAll(readDbReaders(chatId, msgId, false, extraMids));
    }
    if (stored.isEmpty()) return Collections.emptyList();

    List<String> mids = new ArrayList<>(stored.size());
    for (StoredReader reader : stored) mids.add(reader.mid);
    Map<String, LineDBUtils.MemberProfile> profiles = LineDBUtils.resolveMemberProfiles(mids);
    fillSelfProfileIfMissing(profiles, mids);

    Locale locale = Locale.getDefault();
    SimpleDateFormat parser = new SimpleDateFormat(STORED_TIME_FMT, locale);
    SimpleDateFormat todayFmt = new SimpleDateFormat("HH:mm:ss", locale);
    SimpleDateFormat yearFmt = new SimpleDateFormat("MM/dd HH:mm:ss", locale);
    SimpleDateFormat fullFmt = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss", locale);
    Calendar today = Calendar.getInstance();

    List<ReaderRow> rows = new ArrayList<>(stored.size());
    for (StoredReader reader : stored) {
      LineDBUtils.MemberProfile profile = profiles.get(reader.mid);
      String name =
          profile != null && profile.name != null && !profile.name.isEmpty()
              ? profile.name
              : reader.name;
      String picturePath = profile != null ? profile.picturePath : null;
      String displayTime =
          formatDisplayTime(reader.rawTime, parser, todayFmt, yearFmt, fullFmt, today);
      rows.add(new ReaderRow(reader.mid, name, picturePath, reader.rawTime, displayTime));
    }
    // Sort dated entries first so empty DB-only timestamps do not precede them lexicographically
    Collections.sort(
        rows,
        (a, b) -> {
          boolean aDated = !a.rawTime.isEmpty();
          boolean bDated = !b.rawTime.isEmpty();
          if (aDated != bDated) return aDated ? -1 : 1;
          return aDated ? a.rawTime.compareTo(b.rawTime) : a.name.compareToIgnoreCase(b.name);
        });
    return rows;
  }

  private static List<StoredReader> readDbReaders(
      String chatId, String msgId, boolean isMyMessage, Collection<String> extraMids) {
    long msgIdLong = parsePositiveLong(msgId);
    if (msgIdLong <= 0) return Collections.emptyList();

    Set<String> mids = new LinkedHashSet<>(LineDBUtils.getMessageReaderMids(chatId, msgIdLong));
    if (extraMids != null) {
      for (String mid : extraMids) {
        if (mid != null && !mid.isEmpty()) mids.add(mid);
      }
    }

    String myMid = LineDBUtils.getMyMid();
    String senderMid = isMyMessage ? null : LineDBUtils.resolveMessageSenderMid(chatId, msgId);
    if (!isMyMessage
        && myMid != null
        && !myMid.equals(senderMid)
        && LineDBUtils.isMessageAlreadyRead(chatId, msgIdLong)) {
      mids.add(myMid);
    }
    if (mids.isEmpty()) return Collections.emptyList();

    String excludedMid = isMyMessage ? myMid : senderMid;
    List<StoredReader> list = new ArrayList<>(mids.size());
    for (String mid : mids) {
      if (mid.equals(excludedMid)) continue;
      list.add(new StoredReader(mid, mid, ""));
    }
    return list;
  }

  private static void fillSelfProfileIfMissing(
      Map<String, LineDBUtils.MemberProfile> profiles, Collection<String> mids) {
    String myMid = LineDBUtils.getMyMid();
    if (myMid == null || !mids.contains(myMid)) return;
    LineDBUtils.MemberProfile existing = profiles.get(myMid);
    boolean hasName = existing != null && existing.name != null && !existing.name.isEmpty();
    boolean hasPic =
        existing != null && existing.picturePath != null && !existing.picturePath.isEmpty();
    if (hasName && hasPic) return;
    LineDBUtils.MemberProfile loaded = LineDBUtils.getMyProfile();
    if (loaded == null) return;
    profiles.put(
        myMid,
        new LineDBUtils.MemberProfile(
            firstNonEmpty(existing != null ? existing.name : null, loaded.name),
            firstNonEmpty(existing != null ? existing.picturePath : null, loaded.picturePath)));
  }

  private static String firstNonEmpty(String primary, String fallback) {
    return primary != null && !primary.isEmpty() ? primary : fallback;
  }

  private static long parsePositiveLong(String value) {
    if (value == null || value.isEmpty()) return 0L;
    try {
      long parsed = Long.parseLong(value);
      return parsed > 0 ? parsed : 0L;
    } catch (NumberFormatException e) {
      return 0L;
    }
  }

  private static List<StoredReader> readStoredReaders(String chatId, String msgId) {
    List<StoredReader> list = new ArrayList<>();
    try {
      if (Looper.myLooper() != Looper.getMainLooper()) {
        SettingsStore.ensureReadHistoryLoaded();
      }
      synchronized (SettingsStore.readHistoryLock()) {
        JSONObject root = SettingsStore.getCachedReadHistory();
        if (root == null) return list;
        JSONObject chats = root.optJSONObject("c");
        if (chats == null) return list;
        JSONObject chatObj = chats.optJSONObject(chatId);
        if (chatObj == null) return list;
        JSONObject messages = chatObj.optJSONObject("m");
        if (messages == null) return list;
        JSONObject msgObj = messages.optJSONObject(msgId);
        if (msgObj == null) return list;
        JSONObject readers = msgObj.optJSONObject("r");
        if (readers == null) return list;

        Iterator<String> keys = readers.keys();
        while (keys.hasNext()) {
          String mid = keys.next();
          JSONObject entry = readers.optJSONObject(mid);
          if (entry == null) continue;
          String name = entry.optString("n", mid);
          String time = entry.optString("t", "");
          list.add(new StoredReader(mid, name, time));
        }
      }
    } catch (Throwable t) {
      Knot.log("Knot: MessageReadSheet read history parse failed: " + t);
    }
    return list;
  }

  private static String formatDisplayTime(
      String raw,
      SimpleDateFormat parser,
      SimpleDateFormat todayFmt,
      SimpleDateFormat yearFmt,
      SimpleDateFormat fullFmt,
      Calendar today) {
    if (raw == null || raw.isEmpty()) return "";
    try {
      Date date = parser.parse(raw);
      if (date == null) return raw;
      Calendar cal = Calendar.getInstance();
      cal.setTime(date);
      if (cal.get(Calendar.YEAR) == today.get(Calendar.YEAR)
          && cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)) {
        return todayFmt.format(date);
      }
      if (cal.get(Calendar.YEAR) == today.get(Calendar.YEAR)) {
        return yearFmt.format(date);
      }
      return fullFmt.format(date);
    } catch (Throwable ignored) {
      return raw;
    }
  }
}
