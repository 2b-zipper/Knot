package app.zipper.knot.utils;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import app.zipper.knot.LineVersion;
import app.zipper.knot.Reflect;
import java.util.EnumMap;

public final class TimestampBadges {

  public enum Slot {
    UNSEND(0x7f7a0010),
    SCHEDULED(0x7f7a0011),
    MUTE(0x7f7a0015);

    final int tagId;

    Slot(int tagId) {
      this.tagId = tagId;
    }
  }

  private static final int BUBBLE_ON_RIGHT_TAG = 0x7f7a0013;
  private static final int HOLDER_TAG = 0x7f7a0014;
  private static final int ICON_DP = 14;
  private static final int ICON_PAD_H_DP = 2;
  private static final int ICON_PAD_V_DP = 1;
  private static final int TEXT_GAP_DP = 1;

  private static final class Entry {
    final Drawable icon;
    final String toastText;

    Entry(Drawable icon, String toastText) {
      this.icon = icon;
      this.toastText = toastText;
    }
  }

  private static final Slot[] DISPLAY_ORDER_LEFT = {Slot.UNSEND, Slot.SCHEDULED, Slot.MUTE};
  private static final Slot[] DISPLAY_ORDER_RIGHT = {Slot.MUTE, Slot.SCHEDULED, Slot.UNSEND};

  private static final class BadgeHolder {
    final LinearLayout wrapper;
    final EnumMap<Slot, ImageView> iconViews;
    boolean bubbleOnRight;

    BadgeHolder(LinearLayout wrapper, EnumMap<Slot, ImageView> iconViews, boolean bubbleOnRight) {
      this.wrapper = wrapper;
      this.iconViews = iconViews;
      this.bubbleOnRight = bubbleOnRight;
    }
  }

  private static Toast currentToast;

  private TimestampBadges() {}

  public static void setBubbleOnRight(TextView tsView, boolean bubbleOnRight) {
    if (tsView == null) return;
    tsView.setTag(BUBBLE_ON_RIGHT_TAG, bubbleOnRight);
  }

  public static boolean resolveBubbleOnRight(
      Object commonData, LineVersion.Config cfg, TextView tsView) {
    if (commonData != null
        && cfg != null
        && cfg.messageEditHistory.menuIsMyMessageField != null
        && !cfg.messageEditHistory.menuIsMyMessageField.isEmpty()) {
      try {
        Object val =
            Reflect.getObjectField(commonData, cfg.messageEditHistory.menuIsMyMessageField);
        if (val instanceof Boolean) return (Boolean) val;
      } catch (Throwable ignored) {
      }
    }
    if (tsView != null) {
      BadgeHolder holder = (BadgeHolder) tsView.getTag(HOLDER_TAG);
      ViewParent parent = holder != null ? holder.wrapper.getParent() : tsView.getParent();
      if (parent instanceof View) {
        int id = ((View) parent).getId();
        if (id != View.NO_ID && id != 0) {
          try {
            String name = tsView.getResources().getResourceEntryName(id);
            if ("chat_ui_linear_layout_meta_data".equals(name)) return true;
            if ("chat_ui_row_layout_metadata".equals(name)) return false;
          } catch (Throwable ignored) {
          }
        }
      }
    }
    return true;
  }

  public static void set(TextView tsView, Slot slot, Drawable icon, String toastText) {
    if (tsView == null || icon == null) return;
    tsView.setTag(slot.tagId, new Entry(icon, toastText));
    render(tsView);
  }

  public static void clear(TextView tsView, Slot slot) {
    if (tsView == null) return;
    if (tsView.getTag(slot.tagId) == null) return;
    tsView.setTag(slot.tagId, null);
    render(tsView);
  }

  private static boolean isBubbleOnRight(TextView tsView) {
    Object tagged = tsView.getTag(BUBBLE_ON_RIGHT_TAG);
    if (tagged instanceof Boolean) return (Boolean) tagged;
    return resolveBubbleOnRight(null, null, tsView);
  }

  private static BadgeHolder ensureHolder(TextView tsView, boolean bubbleOnRight) {
    BadgeHolder existing = (BadgeHolder) tsView.getTag(HOLDER_TAG);
    if (existing != null) return existing;

    ViewParent parent = tsView.getParent();
    if (!(parent instanceof LinearLayout)) return null;

    LinearLayout parentLayout = (LinearLayout) parent;
    int index = parentLayout.indexOfChild(tsView);
    if (index < 0) return null;

    Context ctx = tsView.getContext();
    ViewGroup.LayoutParams origLp = tsView.getLayoutParams();

    LinearLayout wrapper = new LinearLayout(ctx);
    wrapper.setOrientation(LinearLayout.HORIZONTAL);
    wrapper.setGravity(Gravity.CENTER_VERTICAL | (bubbleOnRight ? Gravity.END : Gravity.START));

    parentLayout.removeViewAt(index);
    parentLayout.addView(wrapper, index, origLp);

    LinearLayout.LayoutParams tsLp =
        new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    tsLp.gravity = Gravity.CENTER_VERTICAL;

    EnumMap<Slot, ImageView> iconViews = new EnumMap<>(Slot.class);
    for (Slot slot : Slot.values()) {
      iconViews.put(slot, createIconView(ctx));
    }

    wrapper.addView(tsView, tsLp);
    addOrderedIconViews(wrapper, iconViews, bubbleOnRight);

    BadgeHolder holder = new BadgeHolder(wrapper, iconViews, bubbleOnRight);
    tsView.setTag(HOLDER_TAG, holder);
    return holder;
  }

  private static ImageView createIconView(Context ctx) {
    int iconPx = dp(ctx, ICON_DP);
    int padH = dp(ctx, ICON_PAD_H_DP);
    int padV = dp(ctx, ICON_PAD_V_DP);
    ImageView view = new ImageView(ctx);
    view.setScaleType(ImageView.ScaleType.FIT_CENTER);
    view.setPadding(padH, padV, padH, padV);
    LinearLayout.LayoutParams lp =
        new LinearLayout.LayoutParams(iconPx + padH * 2, iconPx + padV * 2);
    lp.gravity = Gravity.CENTER_VERTICAL;
    view.setLayoutParams(lp);
    view.setVisibility(View.GONE);
    return view;
  }

  private static void render(TextView tsView) {
    EnumMap<Slot, Entry> entries = new EnumMap<>(Slot.class);
    Entry firstEntry = null;
    for (Slot slot : Slot.values()) {
      Entry entry = (Entry) tsView.getTag(slot.tagId);
      if (entry != null) {
        entries.put(slot, entry);
        if (firstEntry == null) firstEntry = entry;
      }
    }
    int activeCount = entries.size();
    boolean bubbleOnRight = isBubbleOnRight(tsView);
    BadgeHolder holder = (BadgeHolder) tsView.getTag(HOLDER_TAG);

    if (activeCount == 0) {
      if (holder != null) {
        for (ImageView view : holder.iconViews.values()) bindIconView(view, null);
        updateTextMargins(tsView, 0, 0);
        clearClickListener(tsView);
      } else {
        tsView.setCompoundDrawables(null, null, null, null);
        tsView.setCompoundDrawablePadding(0);
        clearClickListener(tsView);
      }
      return;
    }

    holder = ensureHolder(tsView, bubbleOnRight);
    if (holder == null) {
      tsView.setCompoundDrawables(
          bubbleOnRight ? null : firstEntry.icon,
          null,
          bubbleOnRight ? firstEntry.icon : null,
          null);
      tsView.setCompoundDrawablePadding(dp(tsView.getContext(), 3));
      bindClickToast(tsView, firstEntry.toastText);
      return;
    }

    // Reorder only the icon views so tsView stays attached inside wrapper across rebinds
    if (holder.bubbleOnRight != bubbleOnRight) {
      for (ImageView view : holder.iconViews.values()) holder.wrapper.removeView(view);
      addOrderedIconViews(holder.wrapper, holder.iconViews, bubbleOnRight);
      holder.wrapper.setGravity(
          Gravity.CENTER_VERTICAL | (bubbleOnRight ? Gravity.END : Gravity.START));
      holder.bubbleOnRight = bubbleOnRight;
    }

    int gapPx = dp(tsView.getContext(), TEXT_GAP_DP);
    updateTextMargins(tsView, bubbleOnRight ? 0 : gapPx, bubbleOnRight ? gapPx : 0);

    for (Slot slot : Slot.values()) {
      bindIconView(holder.iconViews.get(slot), entries.get(slot));
    }

    if (activeCount == 1) {
      bindClickToast(tsView, firstEntry.toastText);
    } else {
      clearClickListener(tsView);
    }
  }

  private static void addOrderedIconViews(
      LinearLayout wrapper, EnumMap<Slot, ImageView> iconViews, boolean bubbleOnRight) {
    if (bubbleOnRight) {
      for (Slot slot : DISPLAY_ORDER_RIGHT) wrapper.addView(iconViews.get(slot));
    } else {
      for (int i = 0; i < DISPLAY_ORDER_LEFT.length; i++) {
        wrapper.addView(iconViews.get(DISPLAY_ORDER_LEFT[i]), i);
      }
    }
  }

  private static void bindIconView(ImageView view, Entry entry) {
    if (entry == null) {
      view.setImageDrawable(null);
      view.setVisibility(View.GONE);
      clearClickListener(view);
      return;
    }
    view.setImageDrawable(entry.icon);
    view.setVisibility(View.VISIBLE);
    bindClickToast(view, entry.toastText);
  }

  private static void bindClickToast(View view, String toastText) {
    if (toastText == null || toastText.isEmpty()) {
      clearClickListener(view);
      return;
    }
    view.setOnClickListener(v -> showToast(v.getContext(), toastText));
  }

  private static void clearClickListener(View view) {
    view.setOnClickListener(null);
    view.setClickable(false);
  }

  private static void updateTextMargins(TextView tsView, int marginStart, int marginEnd) {
    ViewGroup.LayoutParams rawLp = tsView.getLayoutParams();
    if (!(rawLp instanceof LinearLayout.LayoutParams)) return;
    LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) rawLp;
    if (lp.getMarginStart() == marginStart && lp.getMarginEnd() == marginEnd) return;
    lp.setMarginStart(marginStart);
    lp.setMarginEnd(marginEnd);
    tsView.setLayoutParams(lp);
  }

  private static void showToast(Context context, String message) {
    Context appContext = context.getApplicationContext();
    if (currentToast != null) currentToast.cancel();
    currentToast =
        Toast.makeText(appContext != null ? appContext : context, message, Toast.LENGTH_SHORT);
    currentToast.show();
  }

  public static Bitmap tintIcon(String drawableName, int sizePx, int color) {
    Bitmap raw = ModuleResources.bitmap(drawableName, sizePx);
    if (raw == null) return null;
    Bitmap out = Bitmap.createBitmap(raw.getWidth(), raw.getHeight(), Bitmap.Config.ARGB_8888);
    out.setDensity(raw.getDensity());
    Canvas canvas = new Canvas(out);
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    p.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
    canvas.drawBitmap(raw, 0, 0, p);
    return out;
  }
}
