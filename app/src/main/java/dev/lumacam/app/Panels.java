package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.Manifest;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.*;

final class Panels {
  static Dialog share(MainActivity a, StreamServer server) {
    LinearLayout content = a.stack(false);
    content.setGravity(Gravity.CENTER_HORIZONTAL);
    Dialog d = a.sheet("局域网分享", content);
    d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    if (server.voice() != null) {
      a.put(
          content,
          a.button(
              "关闭对讲，保留画面",
              null,
              SOFT,
              MINT,
              () -> {
                server.disableVoice();
                d.dismiss();
                a.update();
                a.toast("已关闭对讲");
              }),
          W,
          44);
      a.gap(content, 10);
    }
    LinearLayout nearby = a.panel(12);
    nearby.setBackground(a.wash(0xff163a37, 0xff17292e, 17));
    a.put(content, nearby, W, H);
    a.gap(content, 12);
    Runnable update =
        new Runnable() {
          @Override
          public void run() {
            nearby.removeAllViews();
            Nearby.Beacon beacon = a.beacon;
            if (beacon != null && beacon.active()) {
              a.put(
                  nearby,
                  a.caption(beacon.visible ? "附近可见  ·  " + beacon.name : "正在开启附近发现…", MINT),
                  W,
                  H);
              a.gap(nearby, 6);
              TextView code = a.text(LanPeer.check(server.fingerprint), 18, TEXT, true);
              code.setTypeface(Typeface.MONOSPACE);
              a.put(nearby, a.label("核对标识"), W, H);
              a.put(nearby, code, W, H);
              a.gap(nearby, 8);
              a.put(
                  nearby,
                  a.button(
                      "停止附近发现",
                      null,
                      SOFT,
                      TEXT,
                      () -> {
                        beacon.close();
                        a.beacon = null;
                        a.update();
                        run();
                      }),
                  W,
                  48);
            } else {
              a.put(
                  nearby,
                  a.label(
                      beacon == null
                          ? "同一网络中的镜泊可找到本机。仅本次分享有效，会公布临时名称和公开证书指纹。"
                          : "附近发现不可用，可重试或使用下方二维码。"),
                  W,
                  H);
              a.gap(nearby, 8);
              a.put(
                  nearby,
                  a.button(
                      "允许附近发现",
                      SIGNAL,
                      SOFT,
                      MINT,
                      () -> {
                        if (a.server != server) return;
                        a.beacon = new Nearby(a).new Beacon();
                        a.beacon.start(server, null);
                        run();
                      }),
                  W,
                  48);
            }
          }
        };
    update.run();
    TextView help = a.label("在「设备」页扫码，或用浏览器打开下方网址。");
    a.put(content, help, W, H);
    a.gap(content, 12);
    try {
      int size = a.dp(148);
      var matrix =
          new QRCodeWriter()
              .encode(PinnedViewer.qrPayload(server), BarcodeFormat.QR_CODE, size, size);
      int[] pixels = new int[size * size];
      for (int y = 0; y < size; y++)
        for (int x = 0; x < size; x++) pixels[y * size + x] = matrix.get(x, y) ? INK : Color.WHITE;
      ImageView qr = new ImageView(a);
      qr.setImageBitmap(Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888));
      qr.setBackground(a.box(Color.WHITE, 14));
      qr.setClipToOutline(true);
      qr.setContentDescription("局域网网址二维码");
      a.put(content, qr, 148, 148);
    } catch (Exception ignored) {
      /* The address below is always available. */
    }
    a.gap(content, 9);
    TextView url = a.text(server.url, 15, MINT, true);
    url.setGravity(Gravity.CENTER);
    url.setTextIsSelectable(true);
    a.put(content, url, W, H);
    a.gap(content, 14);
    LinearLayout codeBox = a.stack(false);
    codeBox.setBackground(a.box(INK, 17));
    a.pad(codeBox, 8, 12);
    TextView code = a.text("", 26, TEXT, true);
    code.setGravity(Gravity.CENTER);
    code.setTypeface(Typeface.MONOSPACE);
    code.setLetterSpacing(a.getResources().getConfiguration().fontScale > 1.3f ? .03f : .13f);
    TextView ttl = a.label("");
    ttl.setGravity(Gravity.CENTER);
    a.put(codeBox, code, W, H);
    a.gap(codeBox, 5);
    a.put(codeBox, ttl, W, H);
    a.tap(codeBox, INK, 17, server.pairing::rotate);
    a.put(content, codeBox, W, H);
    a.gap(content, 12);
    TextView helpCert = a.label("扫码自动核对证书。浏览器请先核对 SHA-256 指纹，无法核对时请勿输入配对码。");
    a.put(content, helpCert, W, H);
    TextView fp =
        a.text(
            a.getString(
                R.string.fingerprint,
                server.fingerprint.substring(0, 32),
                server.fingerprint.substring(32)),
            11,
            0xffc6d4d4,
            false);
    fp.setTypeface(Typeface.MONOSPACE);
    fp.setTextIsSelectable(true);
    a.gap(content, 5);
    a.put(content, fp, W, H);
    a.gap(content, 12);
    a.put(content, a.button("停止分享并断开全部连接", null, 0xff392729, RED, a::stopShare), W, 50);
    a.gap(content, 10);
    TextView info = a.label("关闭面板可继续分享，离开取景页即停止。");
    info.setGravity(Gravity.CENTER);
    a.put(content, info, W, H);
    Runnable timer =
        new Runnable() {
          private String last;

          @Override
          public void run() {
            if (!d.isShowing() || a.server != server) return;
            String state =
                a.beacon == null ? "off" : a.beacon.name + a.beacon.visible + a.beacon.active();
            if (!state.equals(last)) {
              update.run();
              last = state;
            }
            String raw = server.pairing.code();
            if (raw.length() == 8)
              code.setText(a.getString(R.string.pin, raw.substring(0, 4), raw.substring(4)));
            long sec = server.pairing.secondsLeft();
            String count =
                String.format(
                    Locale.CHINA,
                    "已配对 %d 台  ·  %d 路观看  ·  离开取景页即停止",
                    server.pairing.count(),
                    server.viewerCount());
            Intercom active = server.voice();
            info.setText(
                active == null
                    ? count
                    : (server.rtc.listening()
                            ? "实时收音中 · 手机麦克风已开启"
                            : active.busy() ? "对讲中 · 手机麦克风已开启" : "已允许对讲")
                        + "\n"
                        + count);
            ttl.setText(
                server.pairing.blockedSeconds() > 0
                    ? "请在 " + server.pairing.blockedSeconds() + " 秒后重试"
                    : String.format(Locale.CHINA, "一次有效  ·  %d:%02d  ·  点按换码", sec / 60, sec % 60));
            a.ui.postDelayed(this, 500);
          }
        };
    d.setOnShowListener(ignored -> timer.run());
    d.setOnDismissListener(ignored -> a.ui.removeCallbacks(timer));
    return d;
  }

  private static void option(
      MainActivity a,
      LinearLayout parent,
      String title,
      String note,
      String key,
      boolean selected,
      Runnable onChange) {
    LinearLayout row = a.stack(true);
    a.pad(row, 0, 10);
    LinearLayout desc = a.stack(false);
    a.put(desc, a.text(title, 15, TEXT, true), W, H);
    a.gap(desc, 4);
    a.put(desc, a.label(note), W, H);
    a.flex(row, desc);
    a.gap(row, 10);
    Switch toggle = new Switch(a);
    toggle.setContentDescription(title);
    toggle.setChecked(selected);
    toggle.setThumbTintList(
        new android.content.res.ColorStateList(
            new int[][] {{android.R.attr.state_checked}, {}}, new int[] {MINT, DIM}));
    toggle.setTrackTintList(
        new android.content.res.ColorStateList(
            new int[][] {{android.R.attr.state_checked}, {}}, new int[] {0xff347c6b, LINE}));
    toggle.setMinHeight(a.dp(48));
    a.put(row, toggle, H, H);
    toggle.setOnCheckedChangeListener(
        (btn, on) -> {
          if (key.equals("audio")
              && on
              && a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                  != PackageManager.PERMISSION_GRANTED) {
            onChange.run();
            return;
          }
          a.prefs.edit().putBoolean(key, on).apply();
          onChange.run();
          a.update();
        });
    row.setOnClickListener(v -> toggle.toggle());
    a.put(parent, row, W, H);
  }

  private static void category(MainActivity a, LinearLayout content, String title) {
    TextView t = a.caption(title, MINT);
    androidx.core.view.ViewCompat.setAccessibilityHeading(t, true);
    a.put(content, t, W, H);
    a.gap(content, 8);
  }

  static void settings(MainActivity a) {
    LinearLayout content = a.stack(false);
    Dialog d = a.sheet("拍摄设置", content);
    SharedPreferences p = a.prefs;
    boolean sealed = Vault.enabled(a);
    category(a, content, "本机存储");
    a.put(
        content,
        a.button(
            sealed ? "已开启加密 · 管理" : "开启本机加密",
            LOCK,
            SOFT,
            MINT,
            () -> {
              if (a.cam.recording() || a.cam.detecting()) {
                a.toast("请先停止录像与侦测");
                return;
              }
              new AlertDialog.Builder(a)
                  .setTitle(sealed ? "停止加密新文件？" : "加密新照片与录像？")
                  .setMessage(
                      sealed
                          ? "之后的拍摄将保存为普通文件，已加密的文件仍可回看。"
                          : "仅影响之后的新照片和录像，包括事件、循环与持续录像。密钥绑定本机应用，卸载、清除应用数据或密钥丢失后将无法恢复。需要保留的内容请在回看中导出。")
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      sealed ? "停止加密" : "启用加密",
                      (dialog, which) -> {
                        d.dismiss();
                        a.io.execute(
                            () -> {
                              try {
                                if (!sealed) Vault.master(true);
                                a.runOnUiThread(
                                    () -> {
                                      if (a.isDestroyed() || a.cam.recording() || a.cam.detecting())
                                        return;
                                      a.prefs.edit().putBoolean("vault", !sealed).apply();
                                      a.update();
                                      a.toast(sealed ? "新文件不再加密" : "新文件将使用本机密钥加密");
                                    });
                              } catch (Exception error) {
                                a.runOnUiThread(() -> a.toast("本机密钥不可用，未开启加密"));
                              }
                            });
                      })
                  .show();
            }),
        W,
        a.fontHeight(48));
    a.gap(content, 9);
    a.put(
        content,
        a.label(sealed ? "新照片和录像将使用本机密钥加密。请在卸载前导出需要保留的记录。" : "照片和录像仅存于本机应用目录。可在回看页管理空间和清理规则。"),
        W,
        H);
    a.gap(content, 18);
    category(a, content, "拍摄与声音");
    option(
        a,
        content,
        "离线人形侦测",
        "开启后点取景页「人形」。连续两次识别后记录一次，持续在场不重复提醒。关闭时使用移动侦测。",
        "people",
        p.getBoolean("people", false),
        a.cam::detectorChanged);
    option(
        a,
        content,
        "录像收音",
        "仅用于前台本机录像。网页收音需单独允许，持续录像始终静音。",
        "audio",
        p.getBoolean("audio", false)
            && a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED,
        () -> {
          if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
              != PackageManager.PERMISSION_GRANTED) {
            d.dismiss();
            a.requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 11);
          }
        });
    if (a.server == null) {
      a.gap(content, 8);
      a.put(
          content,
          a.button(
              a.allowVoice ? "取消下次对讲" : "允许下次网页对讲",
              null,
              SOFT,
              MINT,
              () -> {
                d.dismiss();
                if (a.allowVoice) {
                  a.allowVoice = false;
                  a.update();
                  return;
                }
                new android.app.AlertDialog.Builder(a)
                    .setTitle("允许下次分享进行对讲？")
                    .setMessage(
                        "仅一名已配对的浏览器用户可加入对讲或开启 WebRTC"
                            + " 实时收音。届时手机麦克风会开启。对讲模式下网页按住说话可回传语音。对讲不会保存，允许对讲时本机录像将静音。停止分享后授权失效。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton(
                        "允许本次",
                        (dialog, id) -> {
                          if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                              == PackageManager.PERMISSION_GRANTED) {
                            a.allowVoice = true;
                            a.update();
                          } else
                            a.requestPermissions(
                                new String[] {Manifest.permission.RECORD_AUDIO}, 13);
                        })
                    .show();
              }),
          W,
          48);
    }
    a.gap(content, 18);
    category(a, content, "画质与带宽");
    if (!a.cam.recording()
        && a.server == null
        && a.rtsp == null
        && a.publisher == null
        && !a.cam.detecting())
      option(
          a,
          content,
          "高清取帧",
          "尝试 1280 × 720，适用于抓拍和分享",
          "hd",
          p.getBoolean("hd", false),
          a.cam::refresh);
    else {
      a.put(content, a.label("结束录像、分享和侦测后可调整取帧尺寸。"), W, H);
    }
    option(
        a, content, "节省流量", "降低 JPEG 质量，限制在每秒约 4 帧", "eco", p.getBoolean("eco", false), () -> {});
    a.gap(content, 16);
    category(a, content, "侦测设置");
    option(
        a,
        content,
        "智能过滤",
        "仅用于移动模式。分析相邻区域和连续移动，过滤画面噪点与短暂闪烁。关闭后使用全局变化比例。",
        "smart",
        p.getBoolean("smart", true),
        () -> {});
    option(
        a,
        content,
        "只检测中心区域",
        "忽略画面边缘的变化",
        "center",
        p.getBoolean("center", false),
        a.cam::detectorChanged);
    a.gap(content, 8);
    a.put(content, a.text("触发灵敏度", 15, TEXT, true), W, H);
    a.gap(content, 12);
    LinearLayout choose = a.stack(true);
    a.put(content, choose, W, a.fontHeight(48));
    String[] types = {"低", "标准", "高"};
    Runnable refresh =
        new Runnable() {
          @Override
          public void run() {
            choose.removeAllViews();
            for (int i = 0; i < 3; i++) {
              int index = i;
              boolean selected = p.getInt("sensitivity", 1) == index;
              if (i > 0) a.gap(choose, 7);
              LinearLayout btn =
                  a.button(
                      types[i],
                      null,
                      selected ? MINT : SOFT,
                      selected ? DARK : TEXT,
                      () -> {
                        p.edit().putInt("sensitivity", index).apply();
                        run();
                      });
              btn.setSelected(selected);
              a.pad(btn, 1, 0);
              choose.addView(btn, new LinearLayout.LayoutParams(0, -1, 1));
            }
          }
        };
    refresh.run();
    a.gap(content, 15);
    a.put(content, a.label("连续检测到变化后，保存一张照片。若镜头支持且未在录像，同时录制约 10 秒。切换应用或锁屏会停止侦测和分享。"), W, H);
    a.gap(content, 19);
    a.put(content, a.button("完成", null, SOFT, TEXT, d::dismiss), W, 50);
    d.show();
  }
}
