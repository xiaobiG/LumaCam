package dev.lumacam.app;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.widget.Toast;
import androidx.camera.core.CameraSelector;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.*;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.Executor;

/**
 * Explicit, notification-controlled local recording. Never starts from boot or a network request.
 */
public final class RecordingService extends Service implements LifecycleOwner {
  static final String CHANNEL = "local-video", STOP = "dev.lumacam.app.STOP_LOCAL_RECORDING";
  private static final int NOTICE = 106;
  private static final long RESERVE = 128L * 1024 * 1024;
  private static volatile boolean running;
  static volatile long elapsedMs;
  static volatile int part;
  static volatile File writing;
  private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
  private final Handler handler = new Handler(Looper.getMainLooper());
  private ProcessCameraProvider provider;
  private VideoCapture<Recorder> capture;
  private Recording recording;
  private CaptureOutput currentOutput;
  private Executor main;
  private boolean stopping, started;
  private long heartbeat, completed;
  private String error;
  private final Runnable watchdog =
      new Runnable() {
        @Override
        public void run() {
          if (stopping) return;
          if (SystemClock.elapsedRealtime() - heartbeat > 15000) {
            end("录制无进度，已停止");
            return;
          }
          if (!canNotify(RecordingService.this)) {
            end("通知已关闭，已停止录像");
            return;
          }
          handler.postDelayed(this, 2000);
        }
      };

  static boolean active() {
    return running;
  }

  static boolean canNotify(Context c) {
    NotificationManager manager = c.getSystemService(NotificationManager.class);
    NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
    return manager.areNotificationsEnabled()
        && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
  }

  static void launch(Activity a, boolean front) {
    if (running) return;
    running = true;
    part = 0;
    elapsedMs = 0;
    try {
      a.startForegroundService(new Intent(a, RecordingService.class).putExtra("front", front));
    } catch (RuntimeException failure) {
      running = false;
      throw failure;
    }
  }

  static void stop(Context context) {
    if (running) context.startService(new Intent(context, RecordingService.class).setAction(STOP));
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public Lifecycle getLifecycle() {
    return lifecycle;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    main = ContextCompat.getMainExecutor(this);
    lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);
  }

  private Notification notice(boolean front) {
    NotificationManager manager = getSystemService(NotificationManager.class);
    manager.createNotificationChannel(
        new NotificationChannel(CHANNEL, "持续录像", NotificationManager.IMPORTANCE_LOW));
    PendingIntent open =
        PendingIntent.getActivity(
            this,
            0,
            new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE);
    PendingIntent stop =
        PendingIntent.getService(
            this,
            1,
            new Intent(this, RecordingService.class).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE);
    Notification.Builder b =
        new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.brand)
            .setContentTitle("镜泊正在使用摄像头")
            .setContentText(
                (front ? "前置" : "后置")
                    + (Vault.enabled(this) ? " · 静音加密录像，仅保存在本机" : " · 静音录像，仅保存在本机"))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                            this, android.R.drawable.ic_media_pause),
                        "停止并保存",
                        stop)
                    .build());
    if (Build.VERSION.SDK_INT >= 31)
      b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
    return b.build();
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    if (intent == null || STOP.equals(intent.getAction()) || !running) {
      end(null);
      return START_NOT_STICKY;
    }
    if (started || stopping) return START_NOT_STICKY;
    started = true;
    boolean front = intent.getBooleanExtra("front", false);
    try {
      Notification notification = notice(front);
      if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
          || !canNotify(this)) {
        end("需要相机和通知权限");
        return START_NOT_STICKY;
      }
      if (Build.VERSION.SDK_INT >= 30)
        startForeground(NOTICE, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA);
      else startForeground(NOTICE, notification);
      lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START);
      heartbeat = SystemClock.elapsedRealtime();
      handler.post(watchdog);
      var future = ProcessCameraProvider.getInstance(this);
      future.addListener(
          () -> {
            if (stopping) return;
            try {
              provider = future.get();
              var quality =
                  QualitySelector.fromOrderedList(
                      Arrays.asList(Quality.HD, Quality.SD),
                      FallbackStrategy.higherQualityOrLowerThan(Quality.SD));
              capture =
                  VideoCapture.withOutput(
                      new Recorder.Builder().setQualitySelector(quality).build());
              provider.bindToLifecycle(
                  this,
                  front ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA,
                  capture);
              record();
            } catch (Exception e) {
              end("无法使用当前镜头进行持续录像");
            }
          },
          main);
    } catch (RuntimeException e) {
      end("系统未允许持续录像，请从取景页重新启动");
    }
    return START_NOT_STICKY;
  }

  private void record() {
    if (stopping) return;
    long free = new StatFs(getFilesDir().getPath()).getAvailableBytes();
    if (free < RESERVE + 32L * 1024 * 1024) {
      end("可用空间不足，持续录像已停止");
      return;
    }
    try {
      File file = LoopStore.allocate(Library.folder(this), Vault.enabled(this), true);
      if (file.exists()) {
        end("文件名冲突，已停止录像");
        return;
      }
      writing = file;
      CaptureOutput output =
          new CaptureOutput(this, file, Math.min(free - RESERVE, 1_900_000_000L), 600000);
      currentOutput = output;
      heartbeat = SystemClock.elapsedRealtime();
      part++;
      recording =
          output
              .prepare(this, capture.getOutput())
              .start(
                  main,
                  event -> {
                    long duration = event.getRecordingStats().getRecordedDurationNanos() / 1000000;
                    if (completed + duration > elapsedMs) {
                      elapsedMs = completed + duration;
                      heartbeat = SystemClock.elapsedRealtime();
                    }
                    if (!(event instanceof VideoRecordEvent.Finalize finish)) return;
                    recording = null;
                    currentOutput = null;
                    if (!output.finish()) {
                      writing = null;
                      if (stopping) {
                        error = "加密文件写入失败";
                        finishService();
                      } else end("加密文件写入失败");
                      return;
                    }
                    if (file.equals(writing)) writing = null;
                    boolean limit =
                        finish.getError() == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                            || finish.getError()
                                == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED;
                    boolean complete =
                        (!finish.hasError() || limit) && duration > 0 && file.length() > 0;
                    if (complete) {
                      try {
                        StorageJobs.check(this, LoopStore.publish(file));
                      } catch (java.io.IOException | SecurityException failed) {
                        complete = false;
                      }
                    }
                    if (stopping) {
                      if (!complete && error == null) error = "持续录像未完成，请检查回看";
                      finishService();
                      return;
                    }
                    if (limit && complete) {
                      completed = elapsedMs;
                      handler.post(this::record);
                    } else end("持续录像中断，请检查相机和可用空间");
                  });
    } catch (java.io.IOException | RuntimeException e) {
      if (currentOutput != null) {
        currentOutput.finish();
        currentOutput = null;
      }
      end("无法开始持续录像");
    }
  }

  private void end(String reason) {
    if (stopping) return;
    stopping = true;
    error = reason;
    handler.removeCallbacksAndMessages(null);
    if (recording == null) {
      finishService();
      return;
    }
    handler.postDelayed(this::finishService, 5000);
    recording.stop();
  }

  private void finishService() {
    handler.removeCallbacksAndMessages(null);
    if (error != null) {
      Toast.makeText(this, error, Toast.LENGTH_LONG).show();
      error = null;
    }
    stopSelf();
  }

  @Override
  public void onDestroy() {
    stopping = true;
    handler.removeCallbacksAndMessages(null);
    if (recording != null) recording.close();
    if (provider != null && capture != null) provider.unbind(capture);
    if (lifecycle.getCurrentState().isAtLeast(Lifecycle.State.STARTED))
      lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP);
    lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY);
    stopForeground(STOP_FOREGROUND_REMOVE);
    running = false;
    writing = null;
    super.onDestroy();
  }
}
