package dev.lumacam.app;

import android.app.Dialog;
import android.content.*;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import java.net.URI;
import java.util.*;
import org.json.JSONObject;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class WallActivity extends Ui {
  static final String WALL = "M3 3H10V10H3ZM14 3H21V10H14ZM3 14H10V21H3ZM14 14H21V21H14Z";
  private static final String EXPAND = "M3 9V3H9M15 3H21V9M3 15V21H9M15 21H21V15";
  private static final String SPEAKER = "M3 9H7L12 5V19L7 15H3ZM15 9Q18 12 15 15M18 6Q24 12 18 18";
  private final List<Tile> tiles = new ArrayList<>();
  private final List<LinearLayout> rows = new ArrayList<>();
  private Tile focus, sound;
  private TextView title, summary, hint;
  private Glyph layoutControl;
  private LinearLayout stage;
  private boolean wide, grid;
  private Glyph audio;
  private Dialog prompt;

  static void select(MainActivity app, Set<String> entries) {
    LinearLayout list = app.stack(false);
    Dialog dialog = app.sheet("选择画面", list);
    app.put(list, app.label("同时观看 2 到 4 路 RTSP 视频，默认静音。进入后长按单路画面可临时登录。建议使用子码流。"), W, H);
    app.gap(list, 12);
    Map<String, String> chosen = new LinkedHashMap<>();
    TextView count = app.text("已选 0 路", 14, MINT, true);
    for (String item : entries) {
      try {
        JSONObject data = new JSONObject(item);
        String name = data.getString("name"), url = data.getString("url");
        URI uri = StreamAddress.validate(url);
        CheckBox check = new CheckBox(app);
        check.setText(app.getString(R.string.wall_choice, name, uri.getHost()));
        check.setTextColor(TEXT);
        check.setTextSize(15);
        check.setButtonTintList(android.content.res.ColorStateList.valueOf(MINT));
        check.setMinHeight(app.dp(50));
        check.setOnCheckedChangeListener(
            (btn, checked) -> {
              if (checked) {
                if (chosen.size() >= 4 || chosen.containsKey(url)) {
                  btn.setChecked(false);
                  app.toast("最多选择 4 个不同的地址");
                  return;
                }
                chosen.put(url, name);
              } else chosen.remove(url);
              count.setText(app.getString(R.string.wall_selected, chosen.size()));
            });
        app.put(list, check, W, H);
      } catch (Exception ignored) {
      }
    }
    app.gap(list, 12);
    app.put(list, count, W, H);
    app.gap(list, 12);
    app.put(
        list,
        app.button(
            "开始预览",
            WALL,
            MINT,
            DARK,
            () -> {
              if (chosen.size() < 2) {
                app.toast("请至少选择两台设备");
                return;
              }
              dialog.dismiss();
              app.startActivity(
                  new Intent(app, WallActivity.class)
                      .putExtra("urls", chosen.keySet().toArray(new String[0]))
                      .putExtra("names", chosen.values().toArray(new String[0])));
            }),
        W,
        52);
    dialog.show();
  }

  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    String[] urls = getIntent().getStringArrayExtra("urls"),
        names = getIntent().getStringArrayExtra("names");
    if (urls == null
        || names == null
        || urls.length < 2
        || urls.length > 4
        || urls.length != names.length) {
      finish();
      return;
    }
    LinearLayout page = stack(false), header = stack(true);
    pad(page, 10, 6);
    root.addView(page);
    put(header, tool(BACK, "返回", this::back), 46, 46);
    gap(header, 9);
    title = text("多路预览", 20, TEXT, true);
    title.setSingleLine();
    title.setEllipsize(TextUtils.TruncateAt.END);
    flex(header, title);
    layoutControl =
        tool(
            WALL,
            "切换宫格与列表",
            () -> {
              grid = !grid;
              arrange();
            });
    put(header, layoutControl, 46, 46);
    audio = tool(SPEAKER, "收听当前画面", this::toggleSound);
    put(header, audio, 46, 46);
    wide =
        getResources().getConfiguration().screenWidthDp
            > getResources().getConfiguration().screenHeightDp;
    grid = state != null && state.getBoolean("grid");
    put(page, header, W, wide ? 46 : 52);
    stage = stack(false);
    flex(page, stage);
    for (int i = 0; i < urls.length; i++) tiles.add(new Tile(names[i], urls[i]));
    arrange();
    LinearLayout foot = stack(true);
    pad(foot, 7, 0);
    summary = text("", 13, MINT, true);
    flex(foot, summary);
    hint = label("点画面放大");

    put(foot, hint, H, H);
    put(page, foot, W, wide ? 29 : 40);
    getOnBackPressedDispatcher()
        .addCallback(
            this,
            new OnBackPressedCallback(true) {
              @Override
              public void handleOnBackPressed() {
                back();
              }
            });
    setFocus(
        state == null
            ? null
            : tiles.stream()
                .filter(t -> t.url.equals(state.getString("focus")))
                .findFirst()
                .orElse(null));
  }

  private void arrange() {
    for (LinearLayout old : rows) old.removeAllViews();
    stage.removeAllViews();
    rows.clear();
    layoutControl.color(grid ? MINT : TEXT);
    int columns = wide || grid && tiles.size() > 2 ? 2 : 1;
    LinearLayout row = null;
    for (int i = 0; i < tiles.size(); i++) {
      if (i % columns == 0) {
        row = stack(true);
        rows.add(row);
        flex(stage, row);
      }
      Tile tile = tiles.get(i);
      tile.row = row;
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, W, 1);
      int gap = dp(4);
      p.setMargins(gap, gap, gap, gap);
      row.addView(tile.panel, p);
      tile.reflow();
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putBoolean("grid", grid);
    if (focus != null) state.putString("focus", focus.url);
    super.onSaveInstanceState(state);
  }

  private void back() {
    if (focus == null) finish();
    else setFocus(null);
  }

  private void setFocus(Tile tile) {
    sound = null;
    focus = tile;
    title.setText(tile == null ? "多路预览" : tile.name);
    for (LinearLayout row : rows)
      row.setVisibility(tile == null || tile.row == row ? View.VISIBLE : View.GONE);
    for (Tile item : tiles) {
      item.reflow();
      item.panel.setVisibility(tile == null || tile == item ? View.VISIBLE : View.GONE);
      if (item.player != null) item.player.setVolume(0);
    }
    boolean canSwitch = !wide && tiles.size() > 2 && tile == null;
    layoutControl.setVisibility(canSwitch ? View.VISIBLE : View.GONE);
    hint.setText(tile != null ? "点按恢复 · 长按登录" : "点按放大 · 长按登录");
    audio.setContentDescription("收听当前画面");
    audio.setVisibility(tile == null ? View.GONE : View.VISIBLE);
    audio.color(DIM);
    updateCount();
  }

  private void toggleSound() {
    if (focus == null || focus.player == null) return;
    if (!focus.player.getCurrentTracks().isTypeSelected(C.TRACK_TYPE_AUDIO)) {
      toast("当前画面没有可用音轨");
      return;
    }
    sound = sound == null ? focus : null;
    focus.player.setVolume(sound == null ? 0f : 1f);
    audio.color(sound == null ? DIM : MINT);
    audio.setContentDescription(sound == null ? "收听当前画面" : "静音");
    updateCount();
  }

  private void updateCount() {
    int live = 0;
    for (Tile t : tiles) if (t.live) live++;
    summary.setText(
        getString(R.string.wall_status, live, tiles.size(), sound == null ? "静音" : "收听中"));
  }

  @Override
  protected void onStart() {
    super.onStart();
    for (Tile t : tiles) t.start();
  }

  @Override
  protected void onStop() {
    if (prompt != null) {
      prompt.dismiss();
      prompt = null;
    }
    for (Tile t : tiles) {
      t.stop();
      t.login = null;
    }
    sound = null;
    if (audio != null) {
      audio.color(DIM);
      audio.setContentDescription("收听当前画面");
    }
    super.onStop();
  }

  private final class Tile {
    final String name, url;
    final LinearLayout panel = stack(false), meta = stack(true), desc = stack(false);
    final Glyph expand = icon(EXPAND, DIM);
    LinearLayout row;
    final PlayerView video = new PlayerView(WallActivity.this);
    final TextView status = text("", 12, MINT, false);
    private ExoPlayer player;
    private SessionLogin login;
    boolean failed, live;

    Tile(String name, String url) {
      this.name = name;
      this.url = url;
      panel.setBackground(box(CARD, 16));
      panel.setClipToOutline(true);
      video.setUseController(false);
      video.setKeepScreenOn(true);
      flex(panel, video);
      pad(meta, 12, 5);
      TextView label = text(name, 15, TEXT, true);
      label.setSingleLine();
      label.setEllipsize(TextUtils.TruncateAt.END);
      put(desc, label, W, H);
      gap(desc, 3);
      put(desc, status, W, H);
      flex(meta, desc);
      put(meta, expand, 18, 18);
      put(panel, meta, W, 58);
      View.OnClickListener click =
          v -> {
            if (failed) start();
            else setFocus(focus == this ? null : this);
          };
      panel.setOnClickListener(click);
      video.setOnClickListener(click);
      View.OnLongClickListener auth =
          v -> {
            prompt =
                TemporaryLogin.prompt(
                    WallActivity.this,
                    URI.create(url),
                    session -> {
                      login = session;
                      start();
                    });
            return true;
          };
      video.setOnLongClickListener(auth);
      panel.setOnLongClickListener(auth);
    }

    void reflow() {
      boolean side = focus == null && tiles.size() > 2 && (wide || !grid);
      boolean single = focus == this;
      panel.setOrientation(side ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
      meta.setVisibility(single && !failed ? View.GONE : View.VISIBLE);
      meta.setOrientation(side ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
      desc.setGravity(Gravity.CENTER_VERTICAL);
      desc.setLayoutParams(new LinearLayout.LayoutParams(side ? W : 0, side ? 0 : H, 1));
      expand.setVisibility(side ? View.GONE : View.VISIBLE);
      video.setLayoutParams(new LinearLayout.LayoutParams(side ? 0 : W, side ? W : 0, 1));
      meta.setLayoutParams(new LinearLayout.LayoutParams(side ? dp(105) : W, side ? W : dp(54)));
    }

    void stop() {
      live = false;
      if (player == null) return;
      ExoPlayer old = player;
      player = null;
      video.setPlayer(null);
      old.release();
    }

    void show(boolean ready, boolean error) {
      live = ready;
      failed = error;
      if (focus == this) reflow();
      status.setText(error ? "已断开 · 重试" : ready ? "●  直播" : "连接中…");
      status.setTextColor(error ? RED : ready ? MINT : DIM);
      updateCount();
    }

    void start() {
      stop();
      show(false, false);
      try {
        player = new ExoPlayer.Builder(WallActivity.this).build();
        final ExoPlayer current = player;
        video.setPlayer(player);
        player.setVolume(sound == this ? 1 : 0);
        player.addListener(
            new Player.Listener() {
              @Override
              public void onPlayerError(PlaybackException e) {
                if (player == current) show(false, true);
              }

              @Override
              public void onPlaybackStateChanged(int state) {
                if (player != current || state == Player.STATE_IDLE) return;
                show(state == Player.STATE_READY, state == Player.STATE_ENDED);
              }
            });
        player.setMediaSource(RtspPlayback.source(url, login));
        player.prepare();
        player.play();
      } catch (RuntimeException failure) {
        stop();
        show(false, true);
      }
    }
  }
}
