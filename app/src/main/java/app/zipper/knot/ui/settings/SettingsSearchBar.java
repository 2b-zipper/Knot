package app.zipper.knot.ui.settings;

import static app.zipper.knot.ui.settings.SettingsViews.dp;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import app.zipper.knot.R;
import app.zipper.knot.utils.LineTheme;
import app.zipper.knot.utils.ModuleResources;
import java.util.Locale;
import java.util.function.Consumer;

final class SettingsSearchBar {

  private final RelativeLayout container;
  private final EditText input;
  private final ImageView clearButton;
  private boolean suppressQueryCallback;

  SettingsSearchBar(Context ctx, Consumer<String> onQueryChanged) {
    container = new RelativeLayout(ctx);
    LinearLayout.LayoutParams containerLp = new LinearLayout.LayoutParams(-1, -2);
    int margin = dp(ctx, 12);
    containerLp.setMargins(margin, margin / 2, margin, margin / 2);
    container.setLayoutParams(containerLp);

    input = buildInput(ctx);
    container.addView(input);

    clearButton = buildClearButton(ctx);
    container.addView(clearButton);
    clearButton.setOnClickListener(v -> input.setText(""));

    input.setOnEditorActionListener(
        (v, actionId, event) -> {
          if (actionId == EditorInfo.IME_ACTION_SEARCH) {
            hideKeyboard();
            return true;
          }
          return false;
        });

    input.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {
            String query = s.toString().toLowerCase(Locale.ROOT);
            clearButton.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
            if (suppressQueryCallback) return;
            onQueryChanged.accept(query);
          }

          @Override
          public void afterTextChanged(Editable s) {}
        });
  }

  View view() {
    return container;
  }

  String query() {
    return input.getText().toString().toLowerCase(Locale.ROOT);
  }

  void refreshHint() {
    input.setHint(ModuleResources.get(R.string.settings_search_hint));
  }

  void clear() {
    hideKeyboard();
    if (input.getText().length() > 0) input.setText("");
  }

  void clearQuietly() {
    hideKeyboard();
    if (input.getText().length() == 0) return;
    suppressQueryCallback = true;
    try {
      input.setText("");
    } finally {
      suppressQueryCallback = false;
    }
  }

  void hideKeyboard() {
    input.clearFocus();
    InputMethodManager imm =
        (InputMethodManager) input.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
    if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
  }

  private static EditText buildInput(Context ctx) {
    EditText input = new EditText(ctx);
    input.setHint(ModuleResources.get(R.string.settings_search_hint));
    input.setSingleLine(true);
    input.setTextSize(14);
    input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    input.setPaddingRelative(dp(ctx, 16), dp(ctx, 8), dp(ctx, 40), dp(ctx, 8));

    GradientDrawable background = new GradientDrawable();
    background.setColor(LineTheme.fieldColor(ctx));
    background.setCornerRadius(dp(ctx, 20));
    input.setBackground(background);

    input.setTextColor(LineTheme.primaryTextColor(ctx));
    input.setHintTextColor(LineTheme.secondaryTextColor(ctx));
    input.setLayoutParams(new RelativeLayout.LayoutParams(-1, -2));
    return input;
  }

  private static ImageView buildClearButton(Context ctx) {
    ImageView clearButton = new ImageView(ctx);
    clearButton.setContentDescription(ModuleResources.get(R.string.common_close));
    clearButton.setImageDrawable(buildClearIcon(ctx));
    clearButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
    clearButton.setVisibility(View.GONE);

    int size = dp(ctx, 32);
    int padding = dp(ctx, 11);
    clearButton.setPadding(padding, padding, padding, padding);
    RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(size, size);
    lp.addRule(RelativeLayout.ALIGN_PARENT_END);
    lp.addRule(RelativeLayout.CENTER_VERTICAL);
    lp.setMarginEnd(dp(ctx, 6));
    clearButton.setLayoutParams(lp);
    return clearButton;
  }

  private static Drawable buildClearIcon(Context ctx) {
    Path cross = new Path();
    cross.moveTo(0, 0);
    cross.lineTo(10, 10);
    cross.moveTo(10, 0);
    cross.lineTo(0, 10);

    ShapeDrawable icon = new ShapeDrawable(new PathShape(cross, 10, 10));
    icon.setIntrinsicWidth(dp(ctx, 10));
    icon.setIntrinsicHeight(dp(ctx, 10));

    Paint paint = icon.getPaint();
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(1.2f);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setAntiAlias(true);
    paint.setColor(LineTheme.secondaryTextColor(ctx));
    return icon;
  }
}
