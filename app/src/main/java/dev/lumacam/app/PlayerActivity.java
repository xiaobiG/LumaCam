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
  private File local, held;
  private String address;
  private Dialog prompt;
  private final androidx.activity.result.ActivityResultLauncher<Intent> save =
      registerForActivityResult(
          new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
          result -> {
            if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
            Uri target = result.getData().getData();
            if (target == null
                || local == null
                || !Vault.sealed(local)
                || !"content".equals(target.getScheme())) return;
            File original = local;
            LoopStore.hold(original);
            new Thread(
                    () -> {
                      try (VaultFile reader = Vault.open(original);
                          java.io.OutputStream out =
                              getContentResolver().openOutputStream(target, "w")) {
                        if (out == null) throw new java.io.IOException();
                        byte[] buffer = new byte[65536];
                        long pos = 0;
                        while (pos < reader.size()) {
                          int n = reader.read(pos, buffer, 0, buffer.length);
                          if (n <= 0) throw new java.io.EOFException();
                          out.write(buffer, 0, n);
                          pos += n;
                        }
                      } catch (Exception failure) {
                        runOnUiThread(() -> toast("导出未完成，请检查目标文件与剩余空间"));
                        return;
                      } finally {
                        LoopStore.release(original);
                      }
                      runOnUiThread(() -> toast("已导出明文副本"));
                    },
                    "Luma export")
                .start();
          });

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    String file = getIntent().getStringExtra("file");
    address = getIntent().getStringExtra("url");
    if (file != null) {
      synchronized (LoopStore.class) {
        local = new File(Library.folder(this), file);
        if (Vault.sealed(local)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (!Library.valid(local) || !local.getName().equals(file)) {
          finish();
          return;
        }
        held = local;
        LoopStore.hold(held);
      }
    } else if (address == null || !"rtsp".equalsIgnoreCase(Uri.parse(address).getScheme())) {
      finish();
      return;
    }
    LinearLayout l = stack(false), bar = stack(true);
    pad(bar, 12, 6);
    put(bar, tool(BACK, "返回", this::finish), 48, 48);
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
          48,
          48);
    } else {
      if (LoopStore.segment(local) || LoopStore.continuous(local)) {
        put(
            bar,
            tool(
                SHIELD,
                "保护片段",
                () -> {
                  try {
                    local = LoopStore.protect(local);
                    getIntent().putExtra("file", local.getName());
                    toast("已保护，不参与轮换和自动清理");
                    recreate();
                  } catch (java.io.IOException e) {
                    toast("保护失败，文件可能已变动");
                  }
                }),
            48,
            48);
      }
      put(bar, tool(EXPORT, "导出", this::export), 48, 48);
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
          48,
          48);
    }
    put(l, bar, W, H);
    if (local != null && !Library.video(local)) {
      ImageView photo = new ImageView(this);
      if (Vault.sealed(local)) {
        new Thread(
                () -> {
                  try (VaultFile reader = Vault.open(local)) {
                    if (reader.size() > 16777216) throw new java.io.IOException();
                    byte[] bytes = new byte[(int) reader.size()];
                    if (reader.read(0, bytes, 0, bytes.length) != bytes.length)
                      throw new java.io.IOException();
                    android.graphics.Bitmap b =
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    java.util.Arrays.fill(bytes, (byte) 0);
                    if (b == null) throw new java.io.IOException();
                    runOnUiThread(
                        () -> {
                          if (!isDestroyed()) photo.setImageBitmap(b);
                        });
                  } catch (Exception e) {
                    runOnUiThread(() -> toast("密钥不可用或照片已损坏"));
                  }
                },
                "Luma photo")
            .start();
      } else photo.setImageBitmap(BitmapFactory.decodeFile(local.getPath()));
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
    if (Vault.sealed(local)) {
      new AlertDialog.Builder(this)
          .setTitle("导出未加密的副本？")
          .setMessage("原文件保持加密。你选择的位置将得到普通文件，其他应用或云盘可能读取和同步它。")
          .setNegativeButton("取消", null)
          .setPositiveButton(
              "选择位置",
              (dialog, id) -> {
                boolean video = Library.video(local);
                save.launch(
                    new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(video ? "video/mp4" : "image/jpeg")
                        .putExtra(
                            Intent.EXTRA_TITLE,
                            "LumaCam-" + local.lastModified() + (video ? ".mp4" : ".jpg")));
              })
          .show();
      return;
    }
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
            status.setText(
                local == null
                    ? "连接失败，点此重试。需要登录请点右上角的锁。"
                    : Vault.sealed(local) ? "密钥不可用或录像不完整" : "此视频无法解码或录像尚未完成");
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
    } else if (Vault.sealed(local)) {
      File encrypted = local;
      player.setMediaSource(
          new androidx.media3.exoplayer.source.ProgressiveMediaSource.Factory(
                  () -> new VaultSource(encrypted))
              .createMediaSource(MediaItem.fromUri(Uri.fromFile(encrypted))),
          position);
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
  protected void onDestroy() {
    if (held != null) LoopStore.release(held);
    super.onDestroy();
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
