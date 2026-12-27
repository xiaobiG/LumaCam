package dev.lumacam.app;

import android.app.Dialog;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.net.URI;
import java.util.function.Consumer;

/**
 * Entries are scoped to the current foreground activity. No saved state, clipboard or intent
 * extras.
 */
final class TemporaryLogin {
  private static EditText field(Ui a, String label, boolean password) {
    EditText field = new EditText(a);
    field.setSingleLine(true);
    field.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            | (password
                ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
    field.setImeOptions(
        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            | EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | (password ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT));
    field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(password ? 256 : 96)});
    field.setSaveEnabled(false);
    field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    field.setTextSize(15);
    field.setHint(label);
    field.setTextColor(Ui.TEXT);
    field.setHintTextColor(Ui.DIM);
    a.pad(field, 14, 8);
    field.setBackground(a.box(Ui.INK, 14));
    return field;
  }

  static Dialog prompt(Ui a, URI dest, Consumer<SessionLogin> accept) {
    boolean video = dest.getScheme().equalsIgnoreCase("rtsp");
    try {
      Onvif.ipv4(dest.getHost());
    } catch (java.io.IOException e) {
      a.toast("临时登录仅支持私有 IPv4 摄像头");
      return null;
    }
    LinearLayout content = a.stack(false);
    Dialog dialog = a.sheet(video ? "RTSP 临时登录" : "ONVIF 临时登录", content);
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    a.put(content, a.text(dest.getRawAuthority(), 16, Ui.MINT, true), Ui.W, Ui.H);
    a.gap(content, 10);
    a.put(
        content,
        a.label(
            video
                ? "RTSP 未加密，设备可能使用明文认证。只向可信设备登录。离开播放页面后需重新输入。"
                : "使用 WS-Security 用户名令牌，设备时间需准确。HTTP 未加密，请只连接可信设备。凭据仅用于本次读取配置和请求流地址，播放时需单独登录。"),
        Ui.W,
        Ui.H);
    a.gap(content, 16);
    EditText username = field(a, "用户名", false), password = field(a, "密码或临时口令", true);
    a.put(content, username, Ui.W, 52);
    a.gap(content, 10);
    a.put(content, password, Ui.W, 52);
    a.gap(content, 16);
    Runnable submit =
        () -> {
          String name = username.getText().toString().trim();
          if (name.isEmpty()
              || name.contains(":")
              || name.chars().anyMatch(Character::isISOControl)) {
            username.setError("请填写有效用户名");
            return;
          }
          if (password.length() == 0) {
            password.setError("请填写密码");
            return;
          }
          SessionLogin login = new SessionLogin(dest, name, password.getText().toString());
          dialog.dismiss();
          accept.accept(login);
        };
    a.put(content, a.button("本次连接使用", Ui.LOCK, Ui.MINT, Ui.DARK, submit), Ui.W, 50);
    password.setOnEditorActionListener(
        (v, action, event) -> {
          if (action != EditorInfo.IME_ACTION_DONE) return false;
          submit.run();
          return true;
        });
    dialog.setOnDismissListener(
        d -> {
          username.getText().clear();
          password.getText().clear();
        });
    dialog.show();
    return dialog;
  }
}
