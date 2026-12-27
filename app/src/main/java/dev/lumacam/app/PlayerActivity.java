package dev.lumacam.app;

import android.app.*;
import android.content.*;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.core.content.FileProvider;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import java.io.File;
import java.net.URI;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class PlayerActivity extends Ui {
  private ExoPlayer player;
  private PlayerView output;
  private TextView status;
  private long position;
  private File local;
  private String address;
  private Dialog prompt;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    String file = getIntent().getStringExtra("file");
    address = getIntent().getStringExtra("url");
    if (file != null) {
      local = new File(Library.folder(this), file);
      if (!Library.valid(local) || !local.getName().equals(file)) {
        finish();
        return;
      }
    } else if (address == null || !"rtsp".equalsIgnoreCase(Uri.parse(address).getScheme())) {
      finish();
      return;
    }
    LinearLayout l = stack(false), bar = stack(true);
    pad(bar, 12, 6);
    put(bar, tool(BACK, "返回", this::finish), 46, 46);
    gap(bar, 6);
    flex(
        bar,
        text(
            local == null ? getIntent().getStringExtra("name") : Library.type(local),
            19,
            TEXT,
            true));
    if (local == null) {
      put(
          bar,
          tool(
              LOCK,
              "临时登录",
              () -> prompt = TemporaryLogin.prompt(this, URI.create(address), this::play)),
          46,
          46);
    } else {
      if (LoopStore.segment(local)) {
        put(
            bar,
            tool(
                LOCK,
                "保护片段",
                () -> {
                  try {
                    local = LoopStore.protect(local);
                    getIntent().putExtra("file", local.getName());
                    toast("已保护，不会被循环录像覆盖");
                    recreate();
                  } catch (java.io.IOException e) {
                    toast("保护失败，文件可能已变动");
                  }
                }),
            46,
            46);
      }
      put(bar, tool(EXPORT, "导出", this::export), 46, 46);
      gap(bar, 4);
      put(
          bar,
          tool(
              TRASH,
              "删除",
              () ->
                  new AlertDialog.Builder(this)
                      .setTitle("删除这条记录？")
                      .setMessage("将从本机永久删除此文件。")
                      .setNegativeButton("取消", null)
                      .setPositiveButton(
                          "删除",
                          (d, w) -> {
                            release();
                            if (local.delete()) finish();
                            else toast("删除失败");
                          })
                      .show()),
          46,
          46);
    }
    put(l, bar, W, H);
    if (local != null && !Library.video(local)) {
      ImageView photo = new ImageView(this);
      photo.setImageBitmap(BitmapFactory.decodeFile(local.getPath()));
      photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
      flex(l, photo);
    } else {
      output = new PlayerView(this);
      output.setKeepScreenOn(true);
      flex(l, output);
    }
    status = label(local == null ? "正在连接…" : Library.stamp(local));
    status.setGravity(Gravity.CENTER);
    pad(status, 14, 15);
    put(l, status, W, H);
    root.addView(l);
  }

  void export() {
    Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".archive", local);
    Intent intent =
        new Intent(Intent.ACTION_SEND)
            .setType(Library.video(local) ? "video/mp4" : "image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    startActivity(Intent.createChooser(intent, "导出到"));
  }

  @Override
  protected void onStart() {
    super.onStart();
    if (output == null) return;
    play(null);
  }

  private void play(SessionLogin login) {
    release();
    if (local == null) {
      status.setText("正在连接…");
      status.setTextColor(DIM);
    }
    player = new ExoPlayer.Builder(this).build();
    output.setPlayer(player);
    player.addListener(
        new Player.Listener() {
          @Override
          public void onPlayerError(PlaybackException e) {
            status.setText(local == null ? "连接失败，点此重试。需要登录请点右上角的锁。" : "此视频无法解码或录像尚未完成");
            status.setTextColor(RED);
            status.setOnClickListener(
                v -> {
                  if (player != null) player.prepare();
                });
          }

          @Override
          public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY) {
              status.setTextColor(DIM);
              status.setText(local == null ? "RTSP  ·  TCP" : Library.stamp(local));
            }
          }
        });
    if (local == null) {
      player.setMediaSource(RtspPlayback.source(address, login));
    } else player.setMediaItem(MediaItem.fromUri(Uri.fromFile(local)), position);
    player.prepare();
    player.play();
  }

  private void release() {
    if (player == null) return;
    position = player.getCurrentPosition();
    output.setPlayer(null);
    player.release();
    player = null;
  }

  @Override
  protected void onStop() {
    if (prompt != null) {
      prompt.dismiss();
      prompt = null;
    }
    release();
    super.onStop();
  }
}
