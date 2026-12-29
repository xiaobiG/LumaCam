package dev.lumacam.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.*;
import android.util.Size;
import android.view.*;
import androidx.camera.core.*;
import androidx.camera.core.resolutionselector.*;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

final class CameraSession {
  private final MainActivity app;
  private final Executor main;
  private final ExecutorService frames = Executors.newSingleThreadExecutor();
  private final AtomicBoolean snapshot = new AtomicBoolean();
  private final Handler handler = new Handler(Looper.getMainLooper());
  private ProcessCameraProvider provider;
  private PreviewView view;
  private Camera camera;
  private VideoCapture<Recorder> video;
  private Recording recording;
  private File pendingSegment;

  File writingSegment() {
    return pendingSegment;
  }

  private AvcEncoder encoder;
  private boolean loopActive;
  private int loopSeconds, loopKeep, loopNumber, loopSession;

  private final Runnable nextSegment =
      () -> {
        if (loopActive && recording == null) begin(false, true);
      };

  boolean looping() {
    return loopActive;
  }

  String clipLabel() {
    return "循环 " + loopNumber + "  ·  ";
  }

  void startLoop(int seconds, int keep) {
    if (!ready || video == null || recording() || seconds <= 0 || keep < 1) {
      app.toast("当前无法开始循环录像");
      return;
    }
    loopSeconds = seconds;
    loopKeep = keep;
    loopNumber = 0;
    loopSession++;
    loopActive = true;
    begin(false, true);
  }

  void releaseAvc() {
    if (frames.isShutdown()) return;
    frames.execute(
        () -> {
          if (encoder != null) {
            encoder.close();
            encoder = null;
          }
        });
  }

  private void encode(ImageProxy image) {
    AvcTarget s = app.publisher;
    if (s == null) s = app.rtsp;
    final AvcTarget target = s;
    if (s == null || !s.active()) return;
    try {
      if (encoder == null || encoder.server != s) {
        if (encoder != null) encoder.close();
        encoder = new AvcEncoder(s);
      }
      encoder.offer(image, front);
    } catch (IOException | RuntimeException failure) {
      s.close();
      main.execute(
          () -> {
            if (target == app.publisher) {
              app.stopPublisher();
              app.toast("无法编码或建立推流");
            } else if (target == app.rtsp) {
              app.stopRtsp();
              app.toast("H.264 编码不可用，请尝试关闭高清取帧或录像");
            }
          });
    }
  }

  private volatile int generation;
  private volatile boolean front;
  private long lastSample, lastSent;
  private final Motion motion = new Motion();
  private long recordStart, recordedMs, lastProgress;
  private volatile long heartbeat;

  boolean stalled() {
    long now = SystemClock.elapsedRealtime();
    return view != null
        && ((heartbeat != 0 && now - heartbeat > 12_000)
            || (recording != null && lastProgress != 0 && now - lastProgress > 12_000));
  }

  private boolean automatic, ending;
  private boolean humanEvent;
  private CaptureOutput currentOutput;
  private final ExecutorService inference = Executors.newSingleThreadExecutor();
  private final AtomicBoolean recognizing = new AtomicBoolean();
  private volatile int detectorEpoch;
  private PersonDetector detector;
  private PersonGate gate = new PersonGate();
  volatile int confidence = -1;
  private long lastHuman;

  private boolean personMode() {
    return app.prefs.getBoolean("people", false);
  }

  void detectorChanged() {
    detectorEpoch++;
    confidence = -1;
    if (!inference.isShutdown())
      inference.execute(
          () -> {
            gate = new PersonGate();
            if (detector != null) {
              detector.close();
              detector = null;
            }
          });
    if (!frames.isShutdown()) frames.execute(motion::reset);
  }

  private void detectPerson(Bitmap frame, int id, int epoch) {
    try {
      if (id != generation || !armed || epoch != detectorEpoch) return;
      if (detector == null) detector = new PersonDetector(app.getApplicationContext());
      float score = detector.score(frame, app.prefs.getBoolean("center", false));
      if (id != generation || !armed || epoch != detectorEpoch) return;
      confidence = Math.round(score * 100);
      if (!gate.sample(score, app.prefs.getInt("sensitivity", 1), SystemClock.elapsedRealtime()))
        return;
      if (!room()) throw new IOException("Not enough space");
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      if (!frame.compress(Bitmap.CompressFormat.JPEG, 93, data))
        throw new IOException("Cannot encode");
      if (id != generation || !armed || epoch != detectorEpoch) return;
      Vault.photo(
          Library.next(app, "person", Vault.enabled(app) ? ".lci" : ".jpg"), data.toByteArray());
      main.execute(
          () -> {
            if (id != generation || !armed || epoch != detectorEpoch) return;
            app.toast("已记录人形事件");
            if (!recording() && video != null) record(true);
          });
    } catch (Exception | LinkageError e) {
      main.execute(
          () -> {
            if (id != generation || epoch != detectorEpoch) return;
            armed = false;
            detectorChanged();
            app.update();
            app.toast("已暂停人形侦测，请检查模型、设备支持或剩余空间");
          });
    } finally {
      frame.recycle();
      recognizing.set(false);
    }
  }

  private volatile boolean armed;
  volatile boolean ready;
  volatile String resolution = "";
  volatile int motionLevel;
  private final Runnable finishClip =
      () -> {
        if (automatic) stopRecording();
      };

  CameraSession(MainActivity app) {
    this.app = app;
    main = ContextCompat.getMainExecutor(app);
  }

  boolean recording() {
    return recording != null || loopActive;
  }

  boolean recordingEvent() {
    return recording() && automatic;
  }

  boolean detecting() {
    return armed;
  }

  boolean torch() {
    return camera != null
        && Integer.valueOf(TorchState.ON).equals(camera.getCameraInfo().getTorchState().getValue());
  }

  boolean flash() {
    return camera != null && camera.getCameraInfo().hasFlashUnit();
  }

  boolean front() {
    return front;
  }

  String lens() {
    return front ? "前置" : "后置";
  }

  String timer() {
    if (ending) return "写入中";
    if (recordStart == 0 || recordedMs == 0) return "准备中";
    long t = recordedMs / 1000;
    return String.format(Locale.ROOT, "%02d:%02d", t / 60, t % 60);
  }

  void attach(PreviewView target) {
    if (view == target && (camera != null || provider == null)) return;
    view = target;
    int id = ++generation;
    var init = ProcessCameraProvider.getInstance(app);
    init.addListener(
        () -> {
          if (generation != id) return;
          try {
            provider = init.get();
            if (!provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) front = true;
            bind();
          } catch (Exception e) {
            app.cameraError("相机初始化失败，请检查相机权限后重试");
          }
        },
        main);
  }

  private void bind() {
    int id = ++generation;
    ready = false;
    heartbeat = SystemClock.elapsedRealtime();
    resolution = "";
    snapshot.set(false);
    if (app.server != null) app.server.resetFrame();
    releaseBindings();
    camera = null;
    frames.execute(
        () -> {
          motion.reset();
          lastSample = lastSent = 0;
        });
    CameraSelector selector =
        front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
    Preview preview = new Preview.Builder().build();
    preview.setSurfaceProvider(view.getSurfaceProvider());
    Size target = app.prefs.getBoolean("hd", false) ? new Size(1280, 720) : new Size(640, 480);
    ResolutionSelector sizing =
        new ResolutionSelector.Builder()
            .setResolutionStrategy(
                new ResolutionStrategy(
                    target, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .setAspectRatioStrategy(
                app.prefs.getBoolean("hd", false)
                    ? AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
                    : AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build();
    ImageAnalysis analysis =
        new ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(sizing)
            .build();
    analysis.setAnalyzer(frames, image -> analyze(image, id));
    try {
      QualitySelector qualities =
          QualitySelector.fromOrderedList(
              Arrays.asList(Quality.HD, Quality.SD),
              FallbackStrategy.higherQualityOrLowerThan(Quality.SD));
      video = VideoCapture.withOutput(new Recorder.Builder().setQualitySelector(qualities).build());
      camera = provider.bindToLifecycle(app, selector, preview, analysis, video);
    } catch (RuntimeException unsupported) {
      provider.unbindAll();
      video = null;
      try {
        camera = provider.bindToLifecycle(app, selector, preview, analysis);
      } catch (RuntimeException e) {
        app.cameraError("当前镜头暂时不可用");
        return;
      }
      app.toast("此镜头不支持同时录像，移动事件将保存为照片");
    }
    camera
        .getCameraInfo()
        .getCameraState()
        .observe(
            app,
            s -> {
              if (generation != id || s.getError() == null) return;
              ready = false;
              app.cameraError("相机被占用或已断开，请重试");
            });
    if (generation != id || camera == null) return;
    camera
        .getCameraInfo()
        .getTorchState()
        .observe(
            app,
            on -> {
              if (id == generation) app.update();
            });
    gestures();
    app.update();
  }

  private void gestures() {
    ScaleGestureDetector zoom =
        new ScaleGestureDetector(
            app,
            new ScaleGestureDetector.SimpleOnScaleGestureListener() {
              @Override
              public boolean onScale(ScaleGestureDetector detector) {
                if (camera == null) return false;
                ZoomState z = camera.getCameraInfo().getZoomState().getValue();
                if (z == null) return false;
                float ratio =
                    Math.max(
                        z.getMinZoomRatio(),
                        Math.min(
                            z.getMaxZoomRatio(), z.getZoomRatio() * detector.getScaleFactor()));
                camera.getCameraControl().setZoomRatio(ratio);
                return true;
              }
            });
    GestureDetector focus =
        new GestureDetector(
            app,
            new GestureDetector.SimpleOnGestureListener() {
              @Override
              public boolean onDown(MotionEvent e) {
                return true;
              }

              @Override
              public boolean onSingleTapUp(MotionEvent e) {
                if (camera == null || view == null) return false;
                MeteringPoint p = view.getMeteringPointFactory().createPoint(e.getX(), e.getY());
                FocusMeteringAction action =
                    new FocusMeteringAction.Builder(p)
                        .setAutoCancelDuration(3, TimeUnit.SECONDS)
                        .build();
                if (camera.getCameraInfo().isFocusMeteringSupported(action)) {
                  camera.getCameraControl().startFocusAndMetering(action);
                  app.focusAt(e.getX(), e.getY());
                }
                return true;
              }
            });
    view.setOnTouchListener(
        (v, e) -> {
          zoom.onTouchEvent(e);
          focus.onTouchEvent(e);
          if (e.getActionMasked() == MotionEvent.ACTION_UP) v.performClick();
          return true;
        });
  }

  void flip() {
    if (!ready || camera == null) return;
    if (recording() || app.rtsp != null || app.publisher != null) {
      app.toast("请先结束录像、推流或 RTSP 服务");
      return;
    }
    try {
      if (!provider.hasCamera(
          front ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA)) {
        app.toast("没有可切换的镜头");
        return;
      }
      front = !front;
      bind();
    } catch (CameraInfoUnavailableException e) {
      app.toast("无法切换镜头");
    }
  }

  void toggleLight() {
    if (!flash()) {
      app.toast("此镜头不支持补光");
      return;
    }
    var light = camera.getCameraControl().enableTorch(!torch());
    light.addListener(
        () -> {
          try {
            light.get();
          } catch (Exception e) {
            app.toast("补光灯不可用");
          }
        },
        main);
  }

  void arm() {
    if (!ready) return;
    armed = !armed;
    detectorChanged();
    motionLevel = 0;
    if (!armed && recordingEvent()) stopRecording();
    app.update();
    app.toast(armed ? personMode() ? "已开启离线人形侦测" : "移动侦测已开启，事件保存在本机" : "已停止侦测");
  }

  void photo() {
    if (ready) snapshot.set(true);
  }

  private void analyze(ImageProxy image, int id) {
    try {
      if (id != generation) return;
      long now = SystemClock.elapsedRealtime();
      heartbeat = now;
      if (!ready) {
        boolean rotated = image.getImageInfo().getRotationDegrees() % 180 != 0;
        resolution =
            rotated
                ? image.getHeight() + "×" + image.getWidth()
                : image.getWidth() + "×" + image.getHeight();
        ready = true;
        main.execute(
            () -> {
              if (id == generation) app.update();
            });
      }
      encode(image);
      StreamServer dest = app.server;
      if (dest != null) dest.rtc.frame(image, front);
      boolean send =
          dest != null
              && dest.pairing.count() > 0
              && (now - lastSent
                  >= (dest.viewers.get() > 0
                      ? (app.prefs.getBoolean("eco", false) ? 250 : 110)
                      : 1400));
      boolean event = false;
      boolean human = armed && personMode();
      if (armed && !human && now - lastSample >= 150) {
        lastSample = now;
        ImageProxy.PlaneProxy y = image.getPlanes()[0];
        event =
            motion.sample(
                y.getBuffer(),
                image.getWidth(),
                image.getHeight(),
                y.getRowStride(),
                y.getPixelStride(),
                now,
                app.prefs.getInt("sensitivity", 1),
                app.prefs.getBoolean("center", false),
                app.prefs.getBoolean("smart", true));
        motionLevel = app.prefs.getBoolean("smart", true) ? motion.cluster : motion.percent;
      }
      boolean shot = snapshot.getAndSet(false);
      boolean inspect = human && now - lastHuman >= 650 && !recognizing.get();
      if (!send && !shot && !event && !inspect) return;
      Bitmap raw = image.toBitmap();
      Matrix matrix = new Matrix();
      matrix.postRotate(image.getImageInfo().getRotationDegrees());
      if (front) matrix.postScale(-1, 1);
      Bitmap rotated =
          Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), matrix, true);
      if (raw != rotated) raw.recycle();
      if (inspect && !inference.isShutdown()) {
        Bitmap input = send || shot ? rotated.copy(Bitmap.Config.ARGB_8888, false) : rotated;
        int epoch = detectorEpoch;
        recognizing.set(true);
        lastHuman = now;
        try {
          inference.execute(() -> detectPerson(input, id, epoch));
        } catch (RejectedExecutionException closed) {
          input.recycle();
          recognizing.set(false);
        }
        if (input == rotated) return;
      }
      ByteArrayOutputStream data = new ByteArrayOutputStream(65536);
      boolean encoded =
          rotated.compress(
              Bitmap.CompressFormat.JPEG,
              shot || event ? 93 : app.prefs.getBoolean("eco", false) ? 62 : 78,
              data);
      rotated.recycle();
      if (!encoded || id != generation) return;
      byte[] bytes = data.toByteArray();
      if (send && dest == app.server) {
        lastSent = now;
        dest.publish(bytes);
      }
      if (shot || event) {
        boolean trigger = event;
        if (!room()) {
          main.execute(
              () -> {
                armed = false;
                app.update();
                app.toast("剩余空间不足 128 MB，已暂停保存");
              });
          return;
        }
        File f =
            Library.next(app, event ? "motion" : "photo", Vault.enabled(app) ? ".lci" : ".jpg");
        Vault.photo(f, bytes);
        main.execute(
            () -> {
              if (id != generation) return;
              app.captureFeedback(trigger);
              if (trigger && armed && !recording() && video != null) record(true);
            });
      }
    } catch (IOException | RuntimeException e) {
      if (id == generation) main.execute(() -> app.frameError());
    } finally {
      image.close();
    }
  }

  // Avoid requesting eviction of other applications' caches.
  private long freeSpace() {
    return new StatFs(app.getFilesDir().getAbsolutePath()).getAvailableBytes();
  }

  private boolean room() {
    return freeSpace() > 128L * 1024 * 1024;
  }

  void record(boolean event) {
    if (recording()) {
      if (!event) stopRecording();
      return;
    }
    begin(event, false);
  }

  private void begin(boolean event, boolean segment) {
    if (!ready || video == null) {
      loopActive = false;
      app.update();
      app.toast("此镜头暂不支持录像");
      return;
    }
    if (!room()) {
      loopActive = false;
      app.update();
      app.toast("剩余空间不足 128 MB");
      return;
    }
    try {
      boolean secure = Vault.enabled(app);
      humanEvent = event && personMode();
      final File file =
          segment
              ? LoopStore.allocate(Library.folder(app), secure)
              : Library.next(
                  app,
                  humanEvent ? "person" : event ? "motion" : "video",
                  secure ? ".lcv" : ".mp4");
      long bytes = Math.min(2_000_000_000L, freeSpace() - 96L * 1024 * 1024);
      CaptureOutput output =
          new CaptureOutput(app, file, bytes, segment ? loopSeconds * 1000L : 0L);
      currentOutput = output;
      if (segment) loopNumber++;
      int id = generation, keep = loopKeep;
      PendingRecording request = output.prepare(app, video.getOutput());
      if ((app.server == null || app.server.voice() == null)
          && app.prefs.getBoolean("audio", false)
          && app.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
              == PackageManager.PERMISSION_GRANTED) request = request.withAudioEnabled();
      automatic = event;
      ending = false;
      recordStart = 0;
      recordedMs = 0;
      lastProgress = SystemClock.elapsedRealtime();
      pendingSegment = file;
      recording =
          request.start(
              main,
              e -> {
                long duration = e.getRecordingStats().getRecordedDurationNanos() / 1_000_000;
                if (duration > recordedMs) {
                  recordedMs = duration;
                  lastProgress = SystemClock.elapsedRealtime();
                }
                if (e instanceof VideoRecordEvent.Start) {
                  recordStart = SystemClock.elapsedRealtime();
                  if (event) handler.postDelayed(finishClip, 10_000);
                  app.update();
                } else if (e instanceof VideoRecordEvent.Finalize finished) {
                  boolean saved = output.finish();
                  currentOutput = null;
                  recording = null;
                  pendingSegment = null;
                  recordStart = 0;
                  ending = false;
                  automatic = false;
                  handler.removeCallbacks(finishClip);
                  boolean timed =
                      finished.getError() == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED;
                  boolean capped =
                      finished.getError()
                          == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED;
                  boolean valid =
                      saved
                          && (!finished.hasError() || timed || capped)
                          && finished.getRecordingStats().getRecordedDurationNanos() > 0;
                  if (valid && !segment) StorageJobs.check(app);
                  if (segment && valid) {
                    try {
                      File complete = LoopStore.publish(file);
                      int session = loopSession;
                      StorageJobs.maintain(
                          app,
                          complete,
                          keep,
                          () ->
                              handler.post(
                                  () -> {
                                    if (id != generation
                                        || session != loopSession
                                        || app.isDestroyed()) return;
                                    if (loopActive) stopRecording();
                                    app.toast("循环片段整理失败，请检查存储空间");
                                  }));
                    } catch (IOException | SecurityException failure) {
                      loopActive = false;
                      if (!app.isDestroyed()) {
                        app.recordingFinished();
                        app.toast("无法整理循环片段，已停止录像");
                      }
                      return;
                    }
                    if (loopActive && timed && id == generation && !app.isDestroyed()) {
                      handler.post(nextSegment);
                      app.update();
                      return;
                    }
                  }
                  if (segment) loopActive = false;
                  if (app.isDestroyed()) return;
                  app.recordingFinished();
                  if (!valid) {
                    app.toast("录像中断，请在回看中检查文件");
                    return;
                  }
                  app.toast(
                      segment ? "循环录像已结束" : event ? humanEvent ? "人形片段已保存" : "移动片段已保存" : "录像已保存");
                }
              });
      app.update();
    } catch (IOException | RuntimeException e) {
      if (currentOutput != null) {
        currentOutput.finish();
        currentOutput = null;
      }
      pendingSegment = null;
      if (segment) loopActive = false;
      app.update();
      app.toast("未能开始录像，请检查相机和录音权限");
    }
  }

  void stopRecording() {
    loopActive = false;
    handler.removeCallbacks(nextSegment);
    if (recording != null && !ending) {
      ending = true;
      handler.removeCallbacks(finishClip);
      recording.stop();
    }
    app.update();
  }

  void refresh() {
    if (camera != null && !recording()) bind();
  }

  private void releaseBindings() {
    if (camera != null) {
      camera.getCameraInfo().getCameraState().removeObservers(app);
      camera.getCameraInfo().getTorchState().removeObservers(app);
    }
    if (provider != null && camera != null) provider.unbindAll();
  }

  void detach() {
    generation++;
    armed = false;
    detectorChanged();
    ready = false;
    stopRecording();
    snapshot.set(false);
    releaseBindings();
    view = null;
    camera = null;
    video = null;
    handler.removeCallbacks(finishClip);
  }

  void destroy() {
    detach();
    releaseAvc();
    inference.shutdown();
    frames.shutdown();
  }
}
