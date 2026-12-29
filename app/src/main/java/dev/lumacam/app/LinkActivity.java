package dev.lumacam.app;

import android.graphics.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.camera.core.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;

/** Point a second phone at the public QR on the sharing phone. No account or cloud relay. */
public final class LinkActivity extends Ui {
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final AtomicBoolean drawing = new AtomicBoolean();
  private volatile boolean scanning = true, closing;
  private long checked;
  private PinnedViewer viewer;
  private ProcessCameraProvider provider;
  private FrameLayout area;
  private TextView status;
  private ImageView picture;
  private LinearLayout pinBox;
  private EditText pin;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    getWindow()
        .addFlags(
            WindowManager.LayoutParams.FLAG_SECURE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    LinearLayout layout = stack(false), header = headingBar("连接镜泊", this::finish);
    pad(layout, edge(), heightDp() < 480 ? 5 : 10);
    put(layout, header, W, fontHeight(52));
    gap(layout, heightDp() < 480 ? 6 : 14);
    area = new FrameLayout(this);
    area.setBackground(box(CARD, 21));
    area.setClipToOutline(true);
    flex(layout, area);
    status = label("在同一 Wi-Fi 下，扫描另一台手机「局域网分享」中的二维码。");
    pad(status, 10, heightDp() < 480 ? 8 : 16);
    put(layout, status, W, H);
    root.addView(layout);
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(
        layout,
        (view, insets) -> {
          boolean editing =
              insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
                  && heightDp() < 520;
          header.setVisibility(editing ? View.GONE : View.VISIBLE);
          status.setVisibility(editing ? View.GONE : View.VISIBLE);
          return insets;
        });
    String candidate = getIntent().getStringExtra("nearby");
    if (candidate != null) {
      scanning = false;
      try {
        verify(candidate);
      } catch (Exception invalid) {
        toast("设备信息无效，请重新搜索");
        finish();
      }
      return;
    }
    PreviewView preview = new PreviewView(this);
    preview.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
    layer(area, preview, W, W, Gravity.CENTER, 0);
    int width = Math.min(235, getResources().getConfiguration().screenWidthDp - 70);
    var target = new View(this);
    var border = box(0, 25);
    border.setStroke(dp(2), MINT);
    target.setBackground(border);
    layer(area, target, width, width, Gravity.CENTER, 0);
    var init = ProcessCameraProvider.getInstance(this);
    init.addListener(
        () -> {
          if (closing) return;
          try {
            provider = init.get();
            Preview feed = new Preview.Builder().build();
            feed.setSurfaceProvider(preview.getSurfaceProvider());
            ImageAnalysis reader =
                new ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build();
            reader.setAnalyzer(worker, this::decode);
            provider.bindToLifecycle(
                this,
                provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    ? CameraSelector.DEFAULT_BACK_CAMERA
                    : CameraSelector.DEFAULT_FRONT_CAMERA,
                feed,
                reader);
          } catch (Exception e) {
            status.setText("无法启用相机，请返回检查权限。");
          }
        },
        ContextCompat.getMainExecutor(this));
  }

  private void decode(ImageProxy frame) {
    try {
      long now = SystemClock.elapsedRealtime();
      if (closing || !scanning || now - checked < 240) return;
      checked = now;
      var y = frame.getPlanes()[0];
      String data =
          ScanCode.read(
              y.getBuffer(),
              frame.getWidth(),
              frame.getHeight(),
              y.getRowStride(),
              y.getPixelStride());
      if (data == null) return;
      PinnedViewer found = new PinnedViewer(data);
      scanning = false;
      runOnUiThread(
          () -> {
            if (!closing) enter(found);
          });
    } catch (Exception e) {
      runOnUiThread(() -> status.setText("请扫描镜泊的局域网分享码。"));
    } finally {
      frame.close();
    }
  }

  private void verify(String payload) throws Exception {
    PinnedViewer target = new PinnedViewer(payload);
    String fp = payload.substring(payload.lastIndexOf('#') + 1);
    LinearLayout check = stack(false);
    pad(check, 20, 20);
    put(check, icon(SHIELD, MINT), 36, 36);
    gap(check, 15);
    put(check, text("核对两台手机", 22, TEXT, true), W, H);
    gap(check, 8);
    put(check, label("在取景手机的分享面板查看「核对标识」。只在两边的四组字符完全一致时继续。"), W, H);
    gap(check, 18);
    TextView digest = text(LanPeer.check(fp), 19, MINT, true);
    digest.setGravity(Gravity.CENTER);
    digest.setTypeface(Typeface.MONOSPACE);
    digest.setBackground(box(INK, 14));
    pad(digest, 4, 15);
    put(check, digest, W, H);
    gap(check, 9);
    put(check, label("连接地址  " + target.host), W, H);
    TextView full = label("查看完整 SHA-256 指纹");
    full.setTextColor(MINT);
    full.setMinimumHeight(dp(48));
    tap(
        full,
        0,
        10,
        () -> {
          full.setTypeface(Typeface.MONOSPACE);
          full.setText(getString(R.string.fingerprint, fp.substring(0, 32), fp.substring(32)));
        });
    put(check, full, W, H);
    gap(check, 12);
    put(check, button("标识一致，继续", CHECK, MINT, DARK, () -> enter(target)), W, fontHeight(52));
    gap(check, 9);
    put(check, button("返回设备", null, SOFT, TEXT, this::finish), W, fontHeight(48));
    layer(area, scroll(check), W, H, Gravity.CENTER, 0);
    status.setText("附近设备尚未验证。标识不一致时请勿输入配对码。");
  }

  private void enter(PinnedViewer found) {
    viewer = found;
    if (provider != null) provider.unbindAll();
    area.removeAllViews();
    picture = new ImageView(this);
    picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
    layer(area, picture, W, W, Gravity.CENTER, 0);
    pinBox = stack(false);
    pad(pinBox, 24, 18);
    put(pinBox, text("一次性配对码", 23, TEXT, true), W, H);
    gap(pinBox, 10);
    put(pinBox, label("在 " + viewer.host + " 上查看最新的 8 位数字。"), W, H);
    gap(pinBox, 17);
    pin = new EditText(this);
    pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    pin.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8)});
    pin.setBackground(box(INK, 13));
    pin.setSaveEnabled(false);
    pin.setContentDescription("8 位一次性配对码");
    pin.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    pin.setSingleLine(true);
    pin.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
    pin.setOnEditorActionListener(
        (v, action, event) -> {
          if (action == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
            connect();
            return true;
          }
          return false;
        });
    pin.setGravity(Gravity.CENTER);
    pin.setTextSize(23);
    pin.setLetterSpacing(
        widthDp() < 360 || getResources().getConfiguration().fontScale > 1.3f ? .06f : .21f);
    put(pinBox, pin, W, fontHeight(59));
    gap(pinBox, 12);
    View start = button("开始观看", LOCK, MINT, DARK, this::connect);
    put(pinBox, start, W, fontHeight(52));
    ScrollView scroll = new ScrollView(this);
    scroll.addView(pinBox);
    layer(area, scroll, W, H, Gravity.CENTER, 0);
    status.setText("连接时将自动比对手机证书。配对码不会保存在本机。");
  }

  private void connect() {
    if (!pin.isEnabled()) return;
    String code = pin.getText().toString();
    if (code.length() != 8) {
      pin.setError("请输入 8 位数字");
      return;
    }
    pin.setText("");
    pin.setEnabled(false);
    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(pin.getWindowToken(), 0);
    status.setText("正在核对证书…");
    worker.execute(
        () -> {
          try {
            if (!viewer.pair(code)) {
              runOnUiThread(
                  () -> {
                    pin.setEnabled(true);
                    status.setText("配对失败，请查看最新配对码或稍后重试。");
                  });
              return;
            }
            runOnUiThread(
                () -> {
                  pinBox.setVisibility(View.GONE);
                  status.setText("已核对证书，等待画面…");
                });
            viewer.watch(this::receive);
            ended("分享已结束");
          } catch (SSLException e) {
            ended("无法验证设备证书。请返回并重新核对设备。");
          } catch (Exception e) {
            ended("连接已中断，请检查分享状态后重新连接。");
          }
        });
  }

  private boolean receive(byte[] bytes) {
    if (closing) return false;
    if (!drawing.compareAndSet(false, true)) return true;
    BitmapFactory.Options options = new BitmapFactory.Options();
    options.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    if (options.outHeight <= 0
        || options.outWidth <= 0
        || (long) options.outHeight * options.outWidth > 4_000_000) return false;
    Bitmap frame = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
    if (frame == null) return false;
    runOnUiThread(
        () -> {
          if (!closing) {
            picture.setImageBitmap(frame);
            status.setText(
                getString(
                    R.string.viewer_connected, viewer.host, frame.getWidth(), frame.getHeight()));
          }
          drawing.set(false);
        });
    return true;
  }

  private void ended(String message) {
    if (!closing)
      runOnUiThread(
          () -> {
            picture.setImageDrawable(null);
            pinBox.setVisibility(View.GONE);
            status.setText(message);
            area.removeAllViews();
            layer(
                area, button("返回设备", BACK, SOFT, TEXT, this::finish), 180, 52, Gravity.CENTER, 12);
          });
  }

  @Override
  protected void onStop() {
    closing = true;
    if (provider != null) provider.unbindAll();
    if (viewer != null) {
      new Thread(viewer::close, "Close viewer").start();
      worker.execute(viewer::signOut);
    }
    worker.shutdown();
    super.onStop();
    finish();
  }
}
