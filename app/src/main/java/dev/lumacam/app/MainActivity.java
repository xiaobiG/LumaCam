package dev.lumacam.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.camera.view.PreviewView;
import java.io.IOException;
import java.net.InetAddress;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Ui {
  final Handler ui = new Handler(Looper.getMainLooper());
  final ExecutorService io = Executors.newSingleThreadExecutor();
  private final ExecutorService network = Executors.newSingleThreadExecutor();
  private final DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm:ss");
  SharedPreferences prefs;
  volatile StreamServer server;
  Nearby.Beacon beacon;
  Nearby.Search search;

  void stopSearch() {
    if (search != null) {
      search.close();
      search = null;
    }
  }

  boolean allowVoice;
  CameraSession cam;
  volatile RtspServer rtsp;
  volatile Publisher publisher;
  private boolean servicePage, wasRecording;
  private TextView backgroundStatus;
  private boolean rtspStarting;
  private volatile int rtspRequest;
  private Dialog rtspPanel;
  private LinearLayout rtspAction, loopAction;
  private int page;
  private volatile int shareRequest;
  private boolean started, opening, activeUi;
  private FrameLayout content, finder;
  private PreviewView preview;
  private TextView state, details, recordLabel, clock, motionLabel, shareLabel;
  private View shareButton, indicator, flashEffect;
  private Glyph light, grid, motionIcon;
  private Guides guides;

  private Dialog sharing;
  private long lastError;
  private Runnable afterCameraPermission;
  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!started) return;
          if (search != null) search.checkNetwork();
          if (wasRecording != RecordingService.active()) {
            wasRecording = RecordingService.active();
            if (page == 0 || page == 2) render();
          }
          if (publisher != null && (!publisher.active() || publisher.stalled())) {
            stopPublisher();
            toast("推流已中断，请检查地址和网络");
          }
          if (activeUi && cam.stalled()) cameraError("相机或录像编码器已停止输出，分享与录制已中止。");
          RtspServer r = rtsp;
          if (r != null
              && (!r.active()
                  || r.stalled()
                  || !r.address.equals(LocalTls.address(MainActivity.this)))) {
            stopRtsp();
            toast("RTSP 服务已停止，请检查网络和编码器");
          }
          StreamServer s = server;
          if (s != null
              && (!s.active() || !s.address.equals(LocalTls.address(MainActivity.this)))) {
            stopShare();
            toast("网络发生变化，已停止分享");
          }
          update();
          ui.postDelayed(this, 1000);
        }
      };

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    prefs = getSharedPreferences("local", MODE_PRIVATE);
    cam = new CameraSession(this);
    if (saved == null) StorageJobs.check(this);
    if (saved != null) page = saved.getInt("page");
    getOnBackPressedDispatcher()
        .addCallback(
            this,
            new OnBackPressedCallback(true) {
              public void handleOnBackPressed() {
                if (page != 0) navigate(0);
                else if (busy()) confirmStop(MainActivity.this::finish);
                else finish();
              }
            });
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    b.putInt("page", page);
    super.onSaveInstanceState(b);
  }

  @Override
  protected void onStart() {
    super.onStart();
    started = true;
    wasRecording = RecordingService.active();
    render();
    ui.post(tick);
  }

  @Override
  protected void onPause() {
    // Do not keep serving while Android waits for a transition to complete.
    stopPublisher();
    if (rtsp != null || rtspStarting) stopRtsp();
    if (opening || server != null) stopShare();
    super.onPause();
  }

  @Override
  protected void onStop() {
    started = false;
    stopSearch();
    allowVoice = false;
    activeUi = false;
    ui.removeCallbacks(tick);
    stopShare();
    stopRtsp();
    cam.detach();
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    cam.destroy();
    io.shutdown();
    network.shutdown();
    super.onDestroy();
  }

  private boolean busy() {
    return publisher != null
        || server != null
        || opening
        || rtsp != null
        || rtspStarting
        || cam.recording()
        || cam.detecting();
  }

  private void confirmStop(Runnable then) {
    new AlertDialog.Builder(this)
        .setTitle("结束当前取景？")
        .setMessage("离开取景页将停止 HTTPS 分享、推流和 RTSP 服务，保存正在录制的视频，并停止侦测。")
        .setPositiveButton("结束并离开", (d, w) -> then.run())
        .setNegativeButton("返回", null)
        .show();
  }

  private void navigate(int target) {
    if (page == target) return;
    Runnable go =
        () -> {
          if (page == 0) {
            activeUi = false;
            allowVoice = false;
            stopPublisher();
            stopShare();
            stopRtsp();
            cam.detach();
          }
          page = target;
          render();
        };
    if (page == 0 && busy()) confirmStop(go);
    else go.run();
  }

  private void render() {
    stopSearch();
    activeUi = false;
    servicePage = false;
    root.removeAllViews();
    preview = null;
    LinearLayout column = stack(false);
    root.addView(column, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
    boolean shortScreen = getResources().getConfiguration().screenHeightDp < 550;
    LinearLayout header = stack(true);
    pad(header, 19, 0);
    ImageView logo = new ImageView(this);
    logo.setImageResource(R.drawable.brand);
    logo.setBackground(box(0xff11201f, 10));
    logo.setClipToOutline(true);
    put(header, logo, 33, 33);
    gap(header, 9);
    put(header, text("镜泊", 21, TEXT, true), H, H);
    gap(header, 9);
    TextView brand = text("LumaCam", 15, DIM, false);
    flex(header, brand);
    if (page == 0 && !RecordingService.active()) {
      if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
        LinearLayout tools = button("更多", null, SOFT, TEXT, () -> CaptureTools.open(this));
        tools.setContentDescription("更多 · 持续录像与推流");
        put(header, tools, H, 41);
        gap(header, 8);
      }
      Glyph options = tool(TUNE, "拍摄设置", () -> Panels.settings(this));
      tap(options, CARD, 25, () -> Panels.settings(this));
      put(header, options, 45, 45);
    }
    put(column, header, W, shortScreen ? 52 : 68);
    content = new FrameLayout(this);
    flex(column, content);
    View divider = new View(this);
    divider.setBackgroundColor(0x15ffffff);
    put(column, divider, W, 1);
    LinearLayout tabs = stack(true);
    pad(tabs, 12, 0);
    String[] names = {"取景", "设备", "回看"}, icons = {LENS, MONITOR, ARCHIVE};
    for (int n = 0; n < 3; n++) {
      int i = n;
      boolean selected = page == i;
      LinearLayout tab = stack(shortScreen);
      tab.setGravity(Gravity.CENTER);
      tab.setContentDescription(names[i]);
      tab.setSelected(selected);
      put(tab, icon(icons[n], selected ? MINT : DIM), 24, 24);
      gap(tab, shortScreen ? 8 : 4);
      put(tab, text(names[n], 12, selected ? MINT : DIM, selected), H, H);
      tap(tab, 0, 16, () -> navigate(i));
      tabs.addView(tab, new LinearLayout.LayoutParams(0, -1, 1));
    }
    put(column, tabs, W, shortScreen ? 50 : 72);
    if (page == 1) Library.devices(this, content);
    else if (page == 2) Library.archive(this, content);
    else if (RecordingService.active()) backgroundPage();
    else if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
      welcome(null);
    else capturePage(shortScreen);
    update();
  }

  private void welcome(String issue) {
    activeUi = false;
    content.removeAllViews();
    LinearLayout wrap = stack(false);
    pad(wrap, 19, 12);
    boolean small = getResources().getConfiguration().screenHeightDp < 550;
    FrameLayout art = new FrameLayout(this);
    art.setBackground(box(CARD, 28));
    art.setClipToOutline(true);
    layer(art, new Scenery(this), W, W, Gravity.CENTER, 0);
    LinearLayout intro = stack(false);
    pad(intro, 23, small ? 12 : 28);
    TextView tag = text("L O C A L   C A M E R A", 11, MINT, true);
    put(intro, tag, H, H);
    gap(intro, 10);
    put(intro, text(issue == null ? "把手机变成摄像头" : "相机暂不可用", small ? 22 : 27, TEXT, true), W, H);
    if (!small) {
      gap(intro, 10);
      TextView desc = label(issue == null ? "在同一 Wi-Fi 下，用浏览器看实时画面。\n所有记录只保存在这台手机。" : issue);
      desc.setTextColor(0xffb1c5c3);
      desc.setTextSize(14);
      put(intro, desc, W, H);
    }
    layer(art, intro, W, H, Gravity.BOTTOM, 0);
    flex(wrap, art);
    gap(wrap, small ? 8 : 20);
    put(
        wrap,
        button(
            issue == null ? "启用相机" : "重新连接",
            SNAP,
            MINT,
            DARK,
            () -> {
              if (checkSelfPermission(Manifest.permission.CAMERA)
                  == PackageManager.PERMISSION_GRANTED) {
                cam.detach();
                render();
              } else requestCamera(this::render);
            }),
        W,
        54);
    if (!small) {
      gap(wrap, 15);
      LinearLayout note = stack(true);
      note.setGravity(Gravity.CENTER);
      put(note, icon(LOCK, DIM), 15, 15);
      gap(note, 6);
      put(note, text("仅本机预览，分享需手动开启", 12, DIM, false), H, H);
      put(wrap, note, W, 22);
    }
    content.addView(wrap);
  }

  void requestCamera(Runnable after) {
    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
      after.run();
      return;
    }
    afterCameraPermission = after;
    requestPermissions(new String[] {Manifest.permission.CAMERA}, 10);
  }

  @Override
  public void onRequestPermissionsResult(int id, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(id, permissions, results);
    boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
    if (id == 12) {
      if (ok && started) startBackground();
      else toast("持续录像需要允许通知，便于随时停止");
      return;
    }
    if (id == 13) {
      allowVoice = ok;
      toast(ok ? "下次分享允许一名配对用户使用对讲" : "未允许麦克风，对讲保持关闭");
      return;
    }
    if (id == 10) {
      if (ok && afterCameraPermission != null) afterCameraPermission.run();
      afterCameraPermission = null;
    } else if (id == 11) {
      prefs.edit().putBoolean("audio", ok).apply();
      if (ok) toast("下次录像将收录声音");
    } else return;
    if (!ok)
      new AlertDialog.Builder(this)
          .setTitle("权限尚未开启")
          .setMessage(id == 10 ? "仍可在「设备」中观看 RTSP 画面，或在系统设置中允许相机。" : "不影响拍摄，录像将保持静音。")
          .setPositiveButton(
              "系统设置",
              (d, w) ->
                  startActivity(
                      new Intent(
                          Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                          Uri.parse("package:" + getPackageName()))))
          .setNegativeButton("知道了", null)
          .show();
  }

  void cameraError(String message) {
    if (!started || page != 0) return;
    activeUi = false;
    stopPublisher();
    stopShare();
    stopRtsp();
    cam.detach();
    welcome(message);
  }

  void frameError() {
    long now = SystemClock.elapsedRealtime();
    if (now - lastError > 8000) {
      lastError = now;
      toast("画面处理失败，请检查存储和镜头");
    }
  }

  private void capturePage(boolean small) {
    boolean wide =
        getResources().getConfiguration().screenWidthDp
            > getResources().getConfiguration().screenHeightDp;
    LinearLayout body = stack(wide);
    pad(body, wide ? 12 : 16, small ? 4 : 8);
    finder = new FrameLayout(this);
    finder.setBackground(box(0xff05090c, 24));
    finder.setClipToOutline(true);
    preview = new PreviewView(this);
    preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
    preview.setScaleType(PreviewView.ScaleType.FILL_CENTER);
    layer(finder, preview, W, W, Gravity.CENTER, 0);
    guides = new Guides(this);
    layer(finder, guides, W, W, Gravity.CENTER, 0);
    flashEffect = new View(this);
    flashEffect.setBackgroundColor(0xffffffff);
    flashEffect.setAlpha(0);
    layer(finder, flashEffect, W, W, Gravity.CENTER, 0);
    LinearLayout top = stack(true);
    state = text("", 12, MINT, true);
    pad(state, 11, 7);
    state.setBackground(box(0xb310191b, 20));
    put(top, state, H, H);
    flex(top, new Space(this));
    grid =
        tool(
            GRID,
            "构图网格",
            () -> {
              prefs.edit().putBoolean("grid", !prefs.getBoolean("grid", false)).apply();
              guides.invalidate();
              update();
            });
    light = tool(LIGHT, "补光灯", cam::toggleLight);
    put(top, grid, 43, 43);
    gap(top, 8);
    put(top, light, 43, 43);
    layer(finder, top, W, H, Gravity.TOP, 13);
    LinearLayout bottom = stack(false);
    bottom.setBackground(
        new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[] {0, 0xb5090f12}));
    pad(bottom, 19, 16);
    clock = text("", 21, TEXT, true);
    clock.setTypeface(Typeface.MONOSPACE);
    put(bottom, clock, W, H);
    gap(bottom, 4);
    details = text("", 12, 0xffdae5e4, false);
    put(bottom, details, W, H);
    layer(finder, bottom, W, H, Gravity.BOTTOM, 0);
    if (wide) body.addView(finder, new LinearLayout.LayoutParams(0, -1, 1));
    else flex(body, finder);
    LinearLayout tray = stack(false);
    tray.setGravity(Gravity.CENTER);
    LinearLayout actions = stack(true);
    actions.setGravity(Gravity.CENTER);
    String[] symbols = {MOTION, SNAP, "", FLIP}, names = {"侦测", "抓拍", "录像", "翻转"};
    for (int n = 0; n < 4; n++) {
      int num = n;
      LinearLayout item = stack(false);
      item.setGravity(Gravity.CENTER);
      item.setContentDescription(names[n]);
      FrameLayout circle = new FrameLayout(this);
      circle.setBackground(box(n == 2 ? 0xff332426 : CARD, 30));
      if (n == 2) {
        indicator = new View(this);
        indicator.setBackground(box(RED, 25));
        layer(circle, indicator, 28, 28, Gravity.CENTER, 0);
      } else {
        Glyph g = icon(symbols[n], TEXT);
        if (n == 0) motionIcon = g;
        layer(circle, g, 24, 24, Gravity.CENTER, 0);
      }
      put(item, circle, small ? 46 : 52, small ? 46 : 52);
      gap(item, 6);
      TextView label = text(names[n], 12, num == 2 ? RED : TEXT, false);
      put(item, label, H, H);
      if (n == 0) motionLabel = label;
      if (n == 2) recordLabel = label;
      tap(
          item,
          0,
          20,
          () -> {
            if (!cam.ready && !cam.recording()) {
              toast("请等待相机就绪");
              return;
            }
            switch (num) {
              case 0 -> cam.arm();
              case 1 -> cam.photo();
              case 2 -> cam.record(false);
              case 3 -> cam.flip();
            }
          });
      flex(actions, item);
    }
    put(tray, actions, W, small ? 80 : 99);
    LinearLayout services = stack(true);
    loopAction = button("循环录像", StreamControls.REPEAT, CARD, TEXT, () -> StreamControls.loop(this));
    rtspAction = button("RTSP 服务", StreamControls.CAST, CARD, TEXT, this::rtspMenu);
    services.addView(loopAction, new LinearLayout.LayoutParams(0, -1, 1));
    gap(services, 9);
    services.addView(rtspAction, new LinearLayout.LayoutParams(0, -1, 1));
    put(tray, services, W, small ? 42 : 48);
    gap(tray, small ? 6 : 10);
    LinearLayout shareRow = stack(true);
    shareRow.setGravity(Gravity.CENTER);
    pad(shareRow, 16, 0);
    shareButton = shareRow;
    tap(shareRow, MINT, 18, this::share);
    put(shareRow, icon(SIGNAL, DARK), 23, 23);
    gap(shareRow, 11);
    shareLabel = text("", 16, DARK, true);
    flex(shareRow, shareLabel);
    put(shareRow, icon(RIGHT, DARK), 21, 21);
    put(tray, shareRow, W, 54);
    gap(tray, small ? 0 : 10);
    if (wide) {
      gap(body, 15);
      put(body, tray, Math.min(350, getResources().getConfiguration().screenWidthDp / 2 - 12), W);
    } else put(body, tray, W, H);
    content.addView(body);
    activeUi = true;
    cam.attach(preview);
  }

  void update() {
    if (started && page == 0 && busy())
      getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    if (servicePage && backgroundStatus != null) {
      long t = RecordingService.elapsedMs / 1000;
      backgroundStatus.setText(
          String.format(
              Locale.ROOT,
              "第 %d 段   ·   %02d:%02d:%02d",
              Math.max(1, RecordingService.part),
              t / 3600,
              t / 60 % 60,
              t % 60));
    }
    if (!activeUi) return;
    serviceButton(loopAction, cam.looping(), cam.looping() ? "结束循环" : "循环录像");
    serviceButton(
        rtspAction,
        rtsp != null || publisher != null,
        publisher != null
            ? "停止推流"
            : rtspStarting
                ? "准备中"
                : rtsp == null ? "RTSP 服务" : "RTSP  ·  " + rtsp.viewers() + " 路");
    StreamServer s = server;
    String status =
        cam.recording()
            ? (cam.looping() ? cam.clipLabel() : cam.recordingEvent() ? "事件  " : "录像  ")
                + cam.timer()
            : !cam.ready
                ? "启动中"
                : s != null
                    ? "分享中  ·  " + s.viewerCount() + " 路"
                    : rtsp != null ? "RTSP 服务中" : "本机预览";
    if (publisher != null)
      status = publisher.label() + (cam.recording() ? " · " + cam.timer() : "");
    state.setText(getString(R.string.camera_status, status));
    state.setTextColor(cam.recording() ? RED : MINT);
    clock.setText(LocalTime.now().format(time));
    boolean audio =
        (s == null || s.voice() == null)
            && prefs.getBoolean("audio", false)
            && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    Intercom call = s == null ? null : s.voice();
    String sound = call != null && call.busy() ? "网页收音中" : audio ? "录像收音" : "静音";
    details.setText(
        getString(
            R.string.camera_details,
            cam.lens(),
            cam.resolution,
            sound + (Vault.enabled(this) ? " · 加密" : ""),
            cam.detecting()
                ? prefs.getBoolean("people", false)
                    ? (cam.confidence < 0 ? " · 模型预热" : " · 人形 " + cam.confidence + "%")
                    : "   ·   变化 " + cam.motionLevel + "%"
                : ""));
    light.color(cam.torch() ? MINT : cam.flash() ? TEXT : 0x88ffffff);
    grid.color(prefs.getBoolean("grid", false) ? MINT : TEXT);
    motionIcon.color(cam.detecting() ? MINT : TEXT);
    motionLabel.setText(
        prefs.getBoolean("people", false)
            ? cam.detecting() ? "识别中" : "人形"
            : cam.detecting() ? "侦测中" : "侦测");
    ((View) motionLabel.getParent()).setContentDescription(motionLabel.getText());
    motionLabel.setTextColor(cam.detecting() ? MINT : TEXT);
    guides.setArmed(cam.detecting() && prefs.getBoolean("center", false));
    String rec = cam.recording() ? "停止" : "录像";
    if (!recordLabel.getText().toString().equals(rec)) {
      recordLabel.setText(rec);
      int size = dp(cam.recording() ? 21 : 28);
      indicator.getLayoutParams().width = size;
      indicator.getLayoutParams().height = size;
      indicator.setBackground(box(RED, cam.recording() ? 5 : 25));
      indicator.requestLayout();
      ((View) recordLabel.getParent()).setContentDescription(rec);
    }
    String title =
        s != null ? "管理分享  ·  " + s.viewerCount() + " 路观看" : opening ? "正在创建加密连接…" : "开启局域网分享";
    if (s != null && s.rtc.listening()) title = "实时收音中 · 管理分享";
    else if (call != null) title = call.busy() ? "对讲中  ·  管理分享" : "管理分享  ·  允许对讲";
    else if (s == null && allowVoice && !opening) title = "开启局域网分享及对讲";
    shareLabel.setText(title);
    shareButton.setContentDescription(title);
    shareButton.setAlpha(cam.ready ? 1f : .6f);
  }

  private void serviceButton(LinearLayout parent, boolean active, String name) {
    TextView title = (TextView) parent.getChildAt(2);
    if (!title.getText().toString().equals(name)) {
      title.setText(name);
      parent.setContentDescription(name);
    }
    title.setTextColor(active ? MINT : TEXT);
    ((Glyph) parent.getChildAt(0)).color(active ? MINT : TEXT);
  }

  void startPublisher(java.net.URI dest) {
    if (!started || page != 0 || !cam.ready || publisher != null || rtsp != null || rtspStarting) {
      toast("请等待相机就绪并停止 RTSP 服务");
      return;
    }
    try {
      publisher = new Publisher(dest);
      update();
    } catch (RuntimeException fail) {
      toast("无法初始化推流");
    }
  }

  void stopPublisher() {
    Publisher p = publisher;
    publisher = null;
    if (p != null) {
      p.close();
      cam.releaseAvc();
      update();
    }
  }

  void backgroundRequest() {
    if (!cam.ready || busy()) {
      toast("请等待相机就绪，并先结束已有的录像、侦测、分享或推流");
      return;
    }
    new AlertDialog.Builder(this)
        .setTitle("开启持续录像？")
        .setMessage("回到桌面或锁屏后摄像头仍将工作。请确保拍摄对象知情同意。通知栏和取景页都可以停止，系统也可能中断录制。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确认并开始",
            (d, id) -> {
              if (Build.VERSION.SDK_INT >= 33
                  && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                      != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 12);
              else startBackground();
            })
        .show();
  }

  private void startBackground() {
    if (!started || page != 0 || busy() || !cam.ready || RecordingService.active()) return;
    if (!RecordingService.canNotify(this)) {
      toast("请在系统设置中允许持续录像通知");
      return;
    }
    activeUi = false;
    cam.detach();
    try {
      RecordingService.launch(this, cam.front());
      wasRecording = true;
    } catch (RuntimeException fail) {
      toast("无法启动，请检查相机和通知权限");
    }
    render();
  }

  private void backgroundPage() {
    servicePage = true;
    LinearLayout box = stack(false);
    box.setGravity(Gravity.CENTER);
    pad(box, 24, 12);
    put(box, icon(VIDEO, RED), 48, 48);
    gap(box, 14);
    put(box, text("持续录像", 25, TEXT, true), H, H);
    gap(box, 10);
    backgroundStatus = text("", 17, MINT, true);
    put(box, backgroundStatus, H, H);
    gap(box, 16);
    TextView note =
        label("摄像头正在使用中 · 静音" + (Vault.enabled(this) ? " · 加密" : "") + "\n锁屏后继续录像，通知栏可随时停止。");
    note.setGravity(Gravity.CENTER);
    put(box, note, W, H);
    gap(box, 22);
    put(box, button("停止并保存", null, 0xff412327, RED, () -> RecordingService.stop(this)), W, 54);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.addView(box);
    content.addView(scroll);
  }

  private void rtspMenu() {
    if (publisher != null) {
      stopPublisher();
      return;
    }
    if (rtspStarting) return;
    if (!cam.ready) {
      toast("请等待相机就绪");
      return;
    }
    rtspPanel = StreamControls.rtsp(this, rtsp);
    rtspPanel.show();
  }

  void startRtsp() {
    if (rtspStarting || rtsp != null || !cam.ready || !started) return;
    InetAddress ip = LocalTls.address(this);
    if (ip == null) {
      toast("请连接私有 Wi-Fi 或有线网络");
      return;
    }
    int id = ++rtspRequest;
    rtspStarting = true;
    update();
    network.execute(
        () -> {
          try {
            if (id != rtspRequest) return;
            RtspServer s = new RtspServer(ip, 8554);
            ui.post(
                () -> {
                  if (id != rtspRequest
                      || !started
                      || page != 0
                      || !ip.equals(LocalTls.address(this))) {
                    s.close();
                    if (id == rtspRequest) stopRtsp();
                    return;
                  }
                  rtsp = s;
                  rtspStarting = false;
                  update();
                  rtspMenu();
                });
          } catch (IOException | RuntimeException failed) {
            ui.post(
                () -> {
                  if (id == rtspRequest) {
                    stopRtsp();
                    toast("无法开启 RTSP，请检查端口 8554");
                  }
                });
          }
        });
  }

  void stopRtsp() {
    ++rtspRequest;
    rtspStarting = false;
    if (rtspPanel != null) {
      rtspPanel.dismiss();
      rtspPanel = null;
    }
    RtspServer r = rtsp;
    rtsp = null;
    if (r != null) {
      r.close();
      cam.releaseAvc();
    }
    update();
  }

  void focusAt(float x, float y) {
    View square = new View(this);
    var edge = box(0, 15);
    edge.setStroke(dp(2), MINT);
    square.setBackground(edge);
    layer(finder, square, 60, 60, Gravity.TOP | Gravity.START, 0);
    square.setX(x - dp(30));
    square.setY(y - dp(30));
    FrameLayout parent = finder;
    square
        .animate()
        .scaleX(.75f)
        .scaleY(.75f)
        .alpha(0)
        .setDuration(950)
        .withEndAction(() -> parent.removeView(square));
  }

  void recordingFinished() {
    update();
    if (started && page == 2) Library.archive(this, content);
  }

  void captureFeedback(boolean event) {
    if (!activeUi) return;
    if (!event) {
      flashEffect.setAlpha(.8f);
      flashEffect.animate().alpha(0).setDuration(210);
    }
    toast(event ? "已记录移动事件" : "已保存到回看");
  }

  private void share() {
    if (server != null) {
      showShare();
      return;
    }
    if (opening || !cam.ready) return;
    if (allowVoice && cam.recording() && prefs.getBoolean("audio", false)) {
      toast("请先结束收音录像或关闭对讲");
      return;
    }
    InetAddress ip = LocalTls.address(this);
    if (ip == null) {
      toast("请先连接具有私有 IPv4 地址的 Wi-Fi 或有线网络");
      return;
    }
    opening = true;
    update();
    int request = ++shareRequest;
    network.execute(
        () -> {
          try {
            if (shareRequest != request) return;
            StreamServer s = LocalTls.start(getApplicationContext(), ip);
            if (shareRequest != request) {
              s.close();
              return;
            }
            ui.post(
                () -> {
                  if (request != shareRequest
                      || !started
                      || page != 0
                      || !ip.equals(LocalTls.address(this))) {
                    s.close();
                    if (request == shareRequest) {
                      opening = false;
                      update();
                    }
                    return;
                  }
                  if (allowVoice
                      && !(cam.recording() && prefs.getBoolean("audio", false))
                      && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                          == PackageManager.PERMISSION_GRANTED)
                    s.enableVoice(new Intercom(getApplicationContext(), s.pairing));
                  allowVoice = false;
                  server = s;
                  opening = false;
                  update();
                  showShare();
                });
          } catch (Exception failed) {
            ui.post(
                () -> {
                  if (request == shareRequest) {
                    opening = false;
                    update();
                    toast("无法开启 HTTPS 分享，请检查本机证书或端口 8443");
                  }
                });
          }
        });
  }

  private void showShare() {
    if (server == null) return;
    sharing = Panels.share(this, server);
    sharing.show();
  }

  void stopShare() {
    if (beacon != null) {
      beacon.close();
      beacon = null;
    }
    ++shareRequest;
    opening = false;
    if (sharing != null) {
      sharing.dismiss();
      sharing = null;
    }
    StreamServer s = server;
    server = null;
    if (s != null) s.close();
    update();
  }

  private class Guides extends View {
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    boolean area = false;

    Guides(Context ctx) {
      super(ctx);
      p.setStyle(Paint.Style.STROKE);
    }

    void setArmed(boolean value) {
      if (area != value) {
        area = value;
        invalidate();
      }
    }

    @Override
    protected void onDraw(Canvas c) {
      int w = getWidth(), h = getHeight();
      if (prefs.getBoolean("grid", false)) {
        p.setStrokeWidth(1.5f);
        p.setColor(0x7affffff);
        for (int i = 1; i <= 2; i++) {
          c.drawLine(w * i / 3f, 0, w * i / 3f, h, p);
          c.drawLine(0, h * i / 3f, w, h * i / 3f, p);
        }
      }
      if (area) {
        p.setStrokeWidth(dp(1));
        p.setColor(0xb68df1ce);
        c.drawRoundRect(.25f * w, .25f * h, .75f * w, .75f * h, dp(9), dp(9), p);
      }
    }
  }
}
