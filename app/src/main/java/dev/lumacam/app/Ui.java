package dev.lumacam.app;

import static android.view.ViewGroup.LayoutParams.*;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.core.graphics.Insets;
import androidx.core.graphics.PathParser;
import androidx.core.view.*;

abstract class Ui extends ComponentActivity {
  static final int INK = 0xff0a1015,
      CARD = 0xff141e25,
      SOFT = 0xff202e37,
      LINE = 0xff283842,
      TEXT = 0xfff1f7f4,
      DIM = 0xffa2b3bb,
      MINT = 0xff7df0c7,
      DARK = 0xff09241e,
      RED = 0xffff8178;
  static final int JADE = 0xff153b35, SKY = 0xff85c5ff, AMBER = 0xffffc47d, LILAC = 0xffb4a9ff;
  static final String DISK =
      "M3 5C3 1 21 1 21 5C21 9 3 9 3 5ZM3 5V19C3 23 21 23 21 19V5M3 12C3 16 21 16 21 12";
  static final String HISTORY = "M3 11A9 9 0 1 1 5 18M3 5V11H9M12 7V12L15 14";
  static final String REFRESH =
      "M3 10A9 9 0 0 1 19 6L21 9M21 3V9H15M21 14A9 9 0 0 1 5 18L3 15M3 21V15H9";
  static final String CHECK = "M4 12L9 17L20 6";
  static final String PHONE = "M8 2H16Q19 2 19 5V19Q19 22 16 22H8Q5 22 5 19V5Q5 2 8 2ZM11 18H13";
  static final String SHIELD = "M12 2L21 6V11Q21 18 12 22Q3 18 3 11V6ZM8 12L11 15L16 9";
  static final String PHOTO =
      "M5 3H19Q21 3 21 5V19Q21 21 19 21H5Q3 21 3 19V5Q3 3 5 3ZM3 16L9 10L14 15L17 12L21 16M16 7A1 1"
          + " 0 1 1 14 7A1 1 0 1 1 16 7";
  static final int W = MATCH_PARENT, H = WRAP_CONTENT;
  static final String LENS =
      "M8 3H5Q3 3 3 5V8M16 3H19Q21 3 21 5V8M3 16V19Q3 21 5 21H8M21 16V19Q21 21 19 21H16M16.5 12A4.5"
          + " 4.5 0 1 1 7.5 12A4.5 4.5 0 1 1 16.5 12";
  static final String MONITOR =
      "M4 4H20Q22 4 22 6V15Q22 17 20 17H4Q2 17 2 15V6Q2 4 4 4ZM12 17V21M8 21H16M9 11L11 13L15 9";
  static final String ARCHIVE =
      "M4 7H20Q22 7 22 9V19Q22 21 20 21H4Q2 21 2 19V9Q2 7 4 7ZM5 3H19M10 11L15 14L10 17Z";
  static final String TUNE =
      "M3 6H13M19 6H21M3 12H5M11 12H21M3 18H13M19 18H21M18 6a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0M10"
          + " 12a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0M18 18a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0";
  static final String LIGHT = "M14 2L4 14H11L10 22L20 9H13Z";
  static final String GRID = "M8 3V21M16 3V21M3 8H21M3 16H21";
  static final String FLIP =
      "M20 8A9 9 0 0 0 4 7M20 3V8H15M4 16A9 9 0 0 0 20 17M4 21V16H9M15 12A3 3 0 1 1 9 12A3 3 0 1 1"
          + " 15 12";
  static final String SNAP =
      "M4 6H7L9 3H15L17 6H20Q22 6 22 8V18Q22 20 20 20H4Q2 20 2 18V8Q2 6 4 6ZM16 13A4 4 0 1 1 8 13A4"
          + " 4 0 1 1 16 13";
  static final String MOTION =
      "M3 9V6Q3 3 6 3H9M15 3H18Q21 3 21 6V9M3 15V18Q3 21 6 21H9M15 21H18Q21 21 21 18V15M2 12H7L10"
          + " 8L13 16L16 12H22";
  static final String SIGNAL =
      "M5 5A10 10 0 0 0 5 19M19 5A10 10 0 0 1 19 19M8 8A6 6 0 0 0 8 16M16 8A6 6 0 0 1 16 16M14 12A2"
          + " 2 0 1 1 10 12A2 2 0 1 1 14 12";
  static final String LOCK = "M5 10H19V21H5ZM8 10V7A4 4 0 0 1 16 7V10M12 14V17";
  static final String RIGHT = "M9 6L15 12L9 18",
      BACK = "M15 5L8 12L15 19",
      PLUS = "M4 12H20M12 4V20";
  static final String EXPORT = "M12 15V3M7 8L12 3L17 8M4 13V19Q4 21 6 21H18Q20 21 20 19V13";
  static final String TRASH = "M3 6H21M9 6V3H15V6M6 6L7 21H17L18 6M10 10V17M14 10V17";
  static final String VIDEO = "M3 5H15V19H3ZM15 10L21 6V18L15 14";
  static final String SCAN =
      "M3 3H9V9H3ZM15 3H21V9H15ZM3 15H9V21H3ZM15 15H17V19H21M21 14V16M14 21H15";
  FrameLayout root;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    root = new FrameLayout(this);
    root.setBackground(
        new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xff101b22, INK, INK}));
    setContentView(root);
    ViewCompat.setOnApplyWindowInsetsListener(
        root,
        (v, ins) -> {
          Insets pad =
              ins.getInsets(
                  WindowInsetsCompat.Type.systemBars()
                      | WindowInsetsCompat.Type.displayCutout()
                      | WindowInsetsCompat.Type.ime());
          v.setPadding(pad.left, pad.top, pad.right, pad.bottom);
          return ins;
        });
  }

  int dp(float n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  int size(int n) {
    return n < 0 ? n : dp(n);
  }

  void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  LinearLayout stack(boolean row) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
    l.setGravity(row ? Gravity.CENTER_VERTICAL : Gravity.START);
    return l;
  }

  void put(LinearLayout l, View v, int w, int h) {
    l.addView(v, new LinearLayout.LayoutParams(size(w), size(h)));
  }

  void flex(LinearLayout l, View v) {
    boolean row = l.getOrientation() == LinearLayout.HORIZONTAL;
    l.addView(v, new LinearLayout.LayoutParams(row ? 0 : W, row ? H : 0, 1));
  }

  void gap(LinearLayout l, int n) {
    put(l, new Space(this), n, n);
  }

  void layer(FrameLayout l, View v, int w, int h, int gravity, int margin) {
    FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(size(w), size(h), gravity);
    int m = dp(margin);
    p.setMargins(m, m, m, m);
    l.addView(v, p);
  }

  TextView text(String s, int sp, int tint, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sp);
    t.setTextColor(tint);
    t.setIncludeFontPadding(false);
    if (sp >= 22) t.setLetterSpacing(-.018f);
    t.setGravity(Gravity.CENTER_VERTICAL);
    if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL), Typeface.BOLD);
    return t;
  }

  TextView label(String s) {
    TextView t = text(s, 13, DIM, false);
    t.setLineSpacing(dp(3), 1);
    return t;
  }

  GradientDrawable box(int color, int radius) {
    GradientDrawable b = new GradientDrawable();
    b.setColor(color);
    b.setCornerRadius(dp(radius));
    if (color == CARD || color == SOFT) b.setStroke(Math.max(1, dp(.65f)), 0x13dcf4ff);
    return b;
  }

  void tap(View v, int color, int radius, Runnable action) {
    v.setBackground(
        new RippleDrawable(
            ColorStateList.valueOf(0x30ffffff), box(color, radius), box(0xffffffff, radius)));
    v.setOnClickListener(ignored -> action.run());
    v.setAccessibilityDelegate(
        new View.AccessibilityDelegate() {
          @Override
          public void onInitializeAccessibilityNodeInfo(
              View host, android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
          }
        });
    v.setDefaultFocusHighlightEnabled(true);
    v.setFocusable(true);
  }

  static class Glyph extends View {
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path path;

    public Glyph(Context c) {
      this(c, LENS, TEXT);
    }

    Glyph(Context c, String data, int tint) {
      super(c);
      path = PathParser.createPathFromPathData(data);
      paint.setColor(tint);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeCap(Paint.Cap.ROUND);
      paint.setStrokeJoin(Paint.Join.ROUND);
      paint.setStrokeWidth(1.8f);
    }

    void color(int c) {
      paint.setColor(c);
      invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
      float scale =
          Math.min(
                  getWidth() - getPaddingLeft() - getPaddingRight(),
                  getHeight() - getPaddingTop() - getPaddingBottom())
              / 24f;
      c.translate(getWidth() / 2f - 12 * scale, getHeight() / 2f - 12 * scale);
      c.scale(scale, scale);
      c.drawPath(path, paint);
    }
  }

  Glyph icon(String data, int tint) {
    return new Glyph(this, data, tint);
  }

  Glyph tool(String data, String description, Runnable action) {
    Glyph v = icon(data, TEXT);
    pad(v, 11, 11);
    tap(v, 0x80101619, 30, action);
    v.setContentDescription(description);
    return v;
  }

  LinearLayout button(String name, String symbol, int bg, int color, Runnable run) {
    LinearLayout b = stack(true);
    b.setGravity(Gravity.CENTER);
    pad(b, 12, 0);
    if (symbol != null) {
      put(b, icon(symbol, color), 21, 21);
      gap(b, 9);
    }
    put(b, text(name, 15, color, true), H, H);
    tap(b, bg, 16, run);
    b.setContentDescription(name);
    return b;
  }

  int widthDp() {
    return getResources().getConfiguration().screenWidthDp;
  }

  int heightDp() {
    return getResources().getConfiguration().screenHeightDp;
  }

  boolean split() {
    return widthDp() >= 760 || widthDp() >= 640 && heightDp() < 510;
  }

  int edge() {
    return widthDp() >= 820 ? 28 : widthDp() < 360 ? 14 : 20;
  }

  int fontHeight(int nominal) {
    return nominal + Math.round(20 * Math.max(0, getResources().getConfiguration().fontScale - 1));
  }

  TextView heading(String title) {
    TextView t = text(title, heightDp() < 480 ? 22 : 27, TEXT, true);
    androidx.core.view.ViewCompat.setAccessibilityHeading(t, true);
    return t;
  }

  TextView caption(String title, int tint) {
    TextView t = text(title, 12, tint, true);
    t.setLetterSpacing(.04f);
    return t;
  }

  TextView badge(String title, int tint, int background) {
    TextView t = text(title, 12, tint, true);
    pad(t, 10, 5);
    t.setGravity(Gravity.CENTER);
    t.setBackground(box(background, 20));
    return t;
  }

  LinearLayout headingBar(String title, Runnable back) {
    LinearLayout row = stack(true);
    if (back != null) {
      put(row, tool(BACK, "返回", back), 48, 48);
      gap(row, 9);
    }
    flex(row, heading(title));
    return row;
  }

  LinearLayout panel(int inset) {
    LinearLayout l = stack(false);
    pad(l, inset, inset);
    l.setBackground(box(CARD, 21));
    return l;
  }

  void line(LinearLayout parent) {
    View v = new View(this);
    v.setBackgroundColor(LINE);
    parent.addView(v, new LinearLayout.LayoutParams(W, Math.max(1, dp(.6f))));
  }

  void equal(LinearLayout row, View child, int h) {
    row.addView(child, new LinearLayout.LayoutParams(0, size(h), 1));
  }

  ScrollView scroll(LinearLayout body) {
    ScrollView scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setClipToPadding(false);
    scroll.addView(body);
    return scroll;
  }

  GradientDrawable wash(int start, int end, int radius) {
    GradientDrawable bg =
        new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {start, end});
    bg.setCornerRadius(dp(radius));
    bg.setStroke(Math.max(1, dp(.7f)), 0x24bbf4fa);
    return bg;
  }

  void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
  }

  Dialog sheet(String title, LinearLayout content) {
    Dialog d = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
    d.requestWindowFeature(Window.FEATURE_NO_TITLE);
    Window win = d.getWindow();
    LinearLayout box = stack(false);
    box.setBackground(box(CARD, 25));
    pad(box, 21, 20);
    LinearLayout header = stack(true);
    TextView heading = text(title, 21, TEXT, true);
    ViewCompat.setAccessibilityHeading(heading, true);
    flex(header, heading);
    ViewCompat.setAccessibilityPaneTitle(box, title);
    put(header, tool("M6 6L18 18M6 18L18 6", "关闭", d::dismiss), 48, 48);
    put(box, header, W, H);
    gap(box, 15);
    put(box, content, W, H);
    androidx.core.widget.NestedScrollView scroll = new androidx.core.widget.NestedScrollView(this);
    scroll.addView(box);
    win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    win.setGravity(Gravity.CENTER);
    win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    win.setDimAmount(.68f);
    win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    d.setContentView(scroll);
    d.setCanceledOnTouchOutside(true);
    win.setLayout(Math.min(dp(widthDp() - 28), dp(490)), H);
    return d;
  }
}
