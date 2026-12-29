package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.app.*;
import android.view.*;
import android.widget.*;

final class StreamControls {
  static final String REPEAT = "M18 2L21 5L18 8M21 5H8Q3 5 3 10M6 22L3 19L6 16M3 19H16Q21 19 21 14";
  static final String CAST =
      "M3 12V6Q3 4 5 4H19Q21 4 21 6V17Q21 19 19 19H13M3 18V19H4M3 14Q8 14 8 19M3 10Q12 10 12 19";

  private static LinearLayout choices(MainActivity a, String[] names, int[] index) {
    LinearLayout row = a.stack(true);
    new Object() {
      void render() {
        row.removeAllViews();
        for (int i = 0; i < names.length; i++) {
          int k = i;
          if (i > 0) a.gap(row, 6);
          boolean chosen = index[0] == i;
          LinearLayout option =
              a.button(
                  names[i],
                  null,
                  chosen ? MINT : SOFT,
                  chosen ? DARK : TEXT,
                  () -> {
                    index[0] = k;
                    render();
                  });
          a.pad(option, 0, 0);
          option.setSelected(chosen);
          row.addView(option, new LinearLayout.LayoutParams(0, -1, 1));
        }
      }
    }.render();
    return row;
  }

  static void loop(MainActivity a) {
    if (a.cam.looping()) {
      a.cam.stopRecording();
      return;
    }
    if (a.cam.recording() || !a.cam.ready) {
      a.toast("请等待相机就绪并完成当前录像");
      return;
    }
    LinearLayout l = a.stack(false);
    Dialog d = a.sheet("循环录像", l);
    int[] length = {a.prefs.getInt("loop_duration", 1)}, count = {a.prefs.getInt("loop_count", 1)};
    String[] durations = {"15 秒", "1 分", "3 分", "5 分"};
    a.put(l, a.text("每段时长", 14, TEXT, true), W, H);
    a.gap(l, 10);
    a.put(l, choices(a, durations, length), W, 45);
    a.gap(l, 20);
    a.put(l, a.text("最多保留", 14, TEXT, true), W, H);
    a.gap(l, 10);
    a.put(l, choices(a, new String[] {"3 段", "12 段", "30 段", "60 段"}, count), W, 45);
    a.gap(l, 16);
    a.put(l, a.label("录满后，最早的未保护循环片段会被永久删除。手动录像、侦测事件和已保护片段不参与。请先在「回看」中保护重要片段。"), W, H);
    if (StorageJobs.rule(a).enabled()) {
      a.gap(l, 8);
      a.put(l, a.text("自动清理已开启，片段可能在达到段数上限前被删除。", 13, AMBER, true), W, H);
    }
    a.gap(l, 12);
    a.put(l, a.label("仅在前台运行。分段之间可能有短暂间隔，空间不足会自动停止。"), W, H);
    a.gap(l, 18);
    a.put(
        l,
        a.button(
            "确认保留规则",
            REPEAT,
            MINT,
            DARK,
            () -> {
              int seconds = LoopStore.LENGTHS[length[0]], keep = LoopStore.COUNTS[count[0]];
              new AlertDialog.Builder(a)
                  .setTitle("开始循环录像？")
                  .setMessage(
                      "每段 "
                          + durations[length[0]]
                          + "，保留最近 "
                          + keep
                          + " 段。包括此前的循环录像，超出上限的旧片段会在新片段保存成功后删除。")
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      "同意并开始",
                      (dlg, w) -> {
                        a.prefs
                            .edit()
                            .putInt("loop_duration", length[0])
                            .putInt("loop_count", count[0])
                            .apply();
                        d.dismiss();
                        a.cam.startLoop(seconds, keep);
                      })
                  .show();
            }),
        W,
        50);
    d.show();
  }

  static Dialog rtsp(MainActivity a, RtspServer s) {
    LinearLayout l = a.stack(false);
    Dialog d = a.sheet("RTSP 服务", l);
    d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    if (s == null) {
      a.put(l, a.label("可让同一局域网的录像机、VLC 或其他 RTSP 客户端读取本机实时视频。使用 H.264 和 TCP，不含音频。"), W, H);
      a.gap(l, 15);
      TextView risk =
          a.text("RTSP 不加密视频或登录信息。请仅在可信的私有网络中开启，离开取景页即停止。需要加密观看请用局域网分享。", 14, 0xffffc78f, false);
      risk.setLineSpacing(a.dp(3), 1);
      a.put(l, risk, W, H);
      a.gap(l, 19);
      a.put(
          l,
          a.button(
              "开启并生成临时口令",
              CAST,
              MINT,
              DARK,
              () -> {
                d.dismiss();
                a.startRtsp();
              }),
          W,
          52);
    } else {
      TextView state = a.text("", 14, MINT, true);
      a.put(l, state, W, H);
      a.gap(l, 18);
      a.put(l, a.label("播放地址"), W, H);
      a.gap(l, 4);
      TextView url = a.text(s.url, 16, TEXT, true);
      url.setTextIsSelectable(true);
      a.put(l, url, W, H);
      a.gap(l, 15);
      a.put(l, a.label("用户名   viewer"), W, H);
      a.gap(l, 8);
      TextView key = a.text(s.passcode, 21, MINT, true);
      key.setTypeface(android.graphics.Typeface.MONOSPACE);
      key.setBackground(a.box(INK, 14));
      key.setSaveEnabled(false);
      a.pad(key, 14, 13);
      a.put(l, key, W, H);
      a.gap(l, 12);
      a.put(l, a.label("在播放器的登录窗口输入上方用户名和口令，传输选择 TCP。口令仅本次有效，重新启动服务会更换。"), W, H);
      a.gap(l, 18);
      a.put(l, a.button("停止 RTSP 服务", null, 0xff392729, RED, a::stopRtsp), W, 50);
      Runnable status =
          new Runnable() {
            public void run() {
              if (!d.isShowing() || a.rtsp != s) return;
              state.setText(s.ready() ? "●  H.264    ·    " + s.viewers() + " 路观看" : "正在准备编码器…");
              a.ui.postDelayed(this, 1000);
            }
          };
      d.setOnShowListener(v -> status.run());
      d.setOnDismissListener(v -> a.ui.removeCallbacks(status));
    }
    return d;
  }
}
