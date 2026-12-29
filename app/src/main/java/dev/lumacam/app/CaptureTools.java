package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.app.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.net.URI;

final class CaptureTools {
  static final String EXTRA = "M3 8H21M3 16H21M8 3V21M16 3V21";

  static void open(MainActivity a) {
    LinearLayout list = a.stack(false);
    Dialog dialog = a.sheet("录像与推流", list);
    a.put(list, a.text("持续录像", 16, TEXT, true), W, H);
    a.gap(list, 7);
    Retention.Rule policy = StorageJobs.rule(a);
    a.put(list, a.label("离开应用后继续使用当前镜头。通知栏可随时停止。静音，每 10 分钟或接近 1.9 GB 换一段，空间不足时停止。"), W, H);
    boolean enabled = policy.enabled() && policy.continuous;
    a.gap(list, 7);
    a.put(
        list,
        a.text(
            enabled ? "持续录像已纳入自动清理，可在回看中保护重要片段。" : "持续录像未纳入自动清理。",
            13,
            enabled ? AMBER : MINT,
            false),
        W,
        H);
    a.gap(list, 14);
    a.put(
        list,
        a.button(
            "开启持续录像",
            VIDEO,
            SOFT,
            TEXT,
            () -> {
              dialog.dismiss();
              a.backgroundRequest();
            }),
        W,
        50);
    a.gap(list, 23);
    a.put(list, a.text("RTMP / SRT 推流", 16, TEXT, true), W, H);
    a.gap(list, 7);
    if (a.publisher != null) {
      a.put(list, a.label(a.publisher.label()), W, H);
      a.gap(list, 12);
      a.put(
          list,
          a.button(
              "停止推流",
              null,
              0xff392729,
              RED,
              () -> {
                a.stopPublisher();
                dialog.dismiss();
              }),
          W,
          50);
    } else {
      dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
      a.put(
          list,
          a.label("将实时视频直接发送到你指定的服务器。仅前台 H.264 视频，不含声音。两种协议均未加密，只在可信网络使用，不要在地址中填入密钥或密码。"),
          W,
          H);
      a.gap(list, 12);
      EditText addr = new EditText(a);
      addr.setTextSize(14);
      addr.setHint("rtmp://主机/live/名称");
      addr.setSingleLine(true);
      addr.setTextColor(TEXT);
      addr.setHintTextColor(DIM);
      addr.setBackground(a.box(INK, 12));
      a.pad(addr, 12, 6);
      addr.setInputType(
          InputType.TYPE_CLASS_TEXT
              | InputType.TYPE_TEXT_VARIATION_URI
              | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
      addr.setSaveEnabled(false);
      addr.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
      addr.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_ACTION_DONE);
      a.put(list, addr, W, 52);
      a.gap(list, 8);
      a.put(list, a.label("SRT 格式为 srt://主机:端口/流名，也支持 ?streamid= 参数。地址仅本次有效。"), W, H);
      a.gap(list, 15);
      a.put(
          list,
          a.button(
              "确认推流目标",
              StreamControls.CAST,
              MINT,
              DARK,
              () -> {
                try {
                  URI dest = PushAddress.parse(addr.getText().toString());
                  new AlertDialog.Builder(a)
                      .setTitle("发送实时画面？")
                      .setMessage("接收端 " + dest.getRawAuthority() + " 可以查看并保存画面。请确认你有权拍摄并分享。")
                      .setNegativeButton("取消", null)
                      .setPositiveButton(
                          "开始推流",
                          (d, id) -> {
                            dialog.dismiss();
                            a.startPublisher(dest);
                          })
                      .show();
                } catch (IllegalArgumentException invalid) {
                  addr.setError("请核对地址、端口和流名，不支持登录信息");
                }
              }),
          W,
          50);
    }
    dialog.show();
  }
}
