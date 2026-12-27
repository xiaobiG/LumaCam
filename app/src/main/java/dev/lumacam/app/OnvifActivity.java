package dev.lumacam.app;

import android.app.*;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Deliberate, foreground-only camera setup. A discovery reply never starts a video connection. */
public final class OnvifActivity extends Ui {
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private Future<?> request;
  private int generation;
  private TextView state;
  private LinearLayout results;
  private EditText input;
  private ScrollView scroll;
  private boolean busy;
  private Dialog confirm, loginDialog;
  private SessionLogin login;

  private interface Job {
    Runnable run(InetAddress local, Onvif client) throws IOException;
  }

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    LinearLayout page = stack(false), header = stack(true);
    root.addView(page);
    pad(header, 14, 5);
    put(header, tool(BACK, "返回", this::finish), 46, 46);
    gap(header, 8);
    flex(header, text("ONVIF 接入", 21, TEXT, true));
    put(page, header, W, H);
    scroll = new ScrollView(this);
    flex(page, scroll);
    LinearLayout fields = stack(false);
    pad(fields, 19, 12);
    scroll.addView(fields);
    put(fields, label("仅在你管理的可信局域网中使用。搜索会向本地网络发送一次设备发现请求，选中后才会读取配置。"), W, H);
    gap(fields, 15);
    put(fields, button("搜索局域网摄像头", SIGNAL, MINT, DARK, this::discover), W, 52);
    gap(fields, 24);
    put(fields, text("手动接入", 16, TEXT, true), W, H);
    gap(fields, 10);
    input = field("私有 IPv4、IP:端口或完整服务地址");
    input.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_VARIATION_URI
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    put(fields, input, W, 52);
    gap(fields, 10);
    put(
        fields,
        button(
            "读取视频配置",
            TUNE,
            SOFT,
            TEXT,
            () -> {
              try {
                readDevice(Onvif.manual(input.getText().toString()));
              } catch (IOException e) {
                input.setError("请填写私有 IPv4 地址，例如 192.168.1.20:80");
              }
            }),
        W,
        48);
    gap(fields, 9);
    put(
        fields,
        button(
            "临时登录并读取",
            LOCK,
            CARD,
            TEXT,
            () -> {
              if (busy) return;
              try {
                URI device = Onvif.manual(input.getText().toString());
                loginDialog = TemporaryLogin.prompt(this, device, auth -> readDevice(device, auth));
              } catch (IOException invalid) {
                input.setError("请填写私有 IPv4 地址");
              }
            }),
        W,
        48);
    gap(fields, 12);
    put(
        fields,
        label(
            "默认使用 HTTP 和 /onvif/device_service。HTTP 与 RTSP 均未加密。支持 Media v1 和 WS-Security"
                + " 用户名令牌。HTTPS 需证书受信。"),
        W,
        H);
    gap(fields, 23);
    state = text("尚未连接设备", 15, DIM, true);
    put(fields, state, W, H);
    gap(fields, 10);
    results = stack(false);
    put(fields, results, W, H);
    gap(fields, 15);
  }

  private EditText field(String hint) {
    EditText field = new EditText(this);
    field.setTextSize(15);
    field.setTextColor(TEXT);
    field.setHintTextColor(DIM);
    field.setSingleLine(true);
    field.setHint(hint);
    field.setBackground(box(CARD, 14));
    field.setSaveEnabled(false);
    pad(field, 13, 10);
    return field;
  }

  private void status(String value, int tint) {
    state.setText(value);
    state.setTextColor(tint);
    scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, state.getTop() - dp(20))));
  }

  private void run(String progress, Job job) {
    if (busy) {
      toast("正在连接，请稍候");
      return;
    }
    InetAddress local = LocalTls.address(this);
    if (local == null) {
      status("请连接具有私有 IPv4 地址的 Wi-Fi 或有线网络。", RED);
      return;
    }
    getSystemService(android.view.inputmethod.InputMethodManager.class)
        .hideSoftInputFromWindow(input.getWindowToken(), 0);
    busy = true;
    int id = ++generation;
    status(progress, MINT);
    SessionLogin current = login;
    request =
        worker.submit(
            () -> {
              try {
                Runnable result =
                    job.run(
                        local,
                        new Onvif(
                            new OnvifTransport(() -> LocalTls.address(this), local), current));
                runOnUiThread(
                    () -> {
                      if (id != generation) return;
                      busy = false;
                      if (!local.equals(LocalTls.address(this))) {
                        results.removeAllViews();
                        status("网络发生变化，请重试。", RED);
                        return;
                      }
                      result.run();
                    });
              } catch (IOException | RuntimeException e) {
                String message = e.getMessage();
                runOnUiThread(
                    () -> {
                      if (id != generation) return;
                      busy = false;
                      if (results.getChildCount() == 0) login = null;
                      status(
                          e instanceof IOException
                                  && message != null
                                  && message.matches("^[\\u4e00-\\u9fff].*")
                              ? message
                              : "请求未完成，请核对地址、网络及设备支持情况。",
                          RED);
                    });
              }
            });
  }

  private void choice(String name, String description, Runnable action) {
    LinearLayout row = stack(true), info = stack(false);
    pad(row, 16, 15);
    put(row, icon(MONITOR, MINT), 24, 24);
    gap(row, 12);
    put(info, text(name, 16, TEXT, true), W, H);
    if (!description.isEmpty()) {
      gap(info, 5);
      put(info, label(description), W, H);
    }
    flex(row, info);
    put(row, icon(RIGHT, DIM), 20, 20);
    tap(row, CARD, 16, action);
    put(results, row, W, H);
    gap(results, 10);
  }

  private void discover() {
    if (busy) return;
    login = null;
    results.removeAllViews();
    run(
        "正在搜索，约需 3 秒…",
        (local, client) -> {
          List<URI> cameras = Onvif.discover(local);
          return () -> {
            for (URI camera : cameras)
              choice(
                  camera.getRawAuthority(),
                  camera.getScheme().toUpperCase(Locale.ROOT) + "   ·   读取配置",
                  () -> {
                    if (busy) return;
                    input.setText(camera.toString());
                    readDevice(camera);
                  });
            status(
                cameras.isEmpty()
                    ? "未发现设备，请检查是否开启 ONVIF，或手动输入地址。"
                    : "发现 " + cameras.size() + " 个设备地址，请选择",
                cameras.isEmpty() ? DIM : MINT);
          };
        });
  }

  private void readDevice(URI dest) {
    readDevice(dest, null);
  }

  private void readDevice(URI dest, SessionLogin auth) {
    if (busy) return;
    login = auth;
    results.removeAllViews();
    run(
        "正在读取 " + dest.getRawAuthority() + " 的视频配置…",
        (local, client) -> {
          URI media = client.media(dest);
          List<Onvif.Profile> profiles = client.profiles(media);
          return () -> {
            for (Onvif.Profile profile : profiles)
              choice(
                  profile.name,
                  profile.details,
                  () -> {
                    if (!local.equals(LocalTls.address(this))) {
                      status("网络已改变，请重新读取配置。", RED);
                      return;
                    }
                    run(
                        "正在获取 RTSP 地址…",
                        (address, next) -> {
                          URI stream = next.stream(media, profile);
                          return () -> {
                            status("已获取 " + profile.name + " 的播放地址", MINT);
                            save(profile, stream);
                          };
                        });
                  });
            status(dest.getHost() + "  ·  选择视频配置", MINT);
          };
        });
  }

  private void save(Onvif.Profile profile, URI stream) {
    LinearLayout form = stack(false);
    confirm = sheet("添加到我的设备", form);
    EditText name = field("设备名称");
    name.setFilters(new InputFilter[] {new InputFilter.LengthFilter(30)});
    name.setBackground(box(INK, 14));
    name.setText(profile.name);
    put(form, name, W, 52);
    gap(form, 14);
    put(form, label(stream.toASCIIString()), W, H);
    gap(form, 10);
    put(form, label("只保存名称和播放地址。点击设备后才开始播放。"), W, H);
    gap(form, 18);
    put(
        form,
        button(
            "保存设备",
            PLUS,
            MINT,
            DARK,
            () -> {
              var prefs = getSharedPreferences("local", MODE_PRIVATE);
              Set<String> items =
                  new HashSet<>(prefs.getStringSet("devices", Collections.emptySet()));
              if (Library.duplicate(items, null, stream)) {
                toast("该地址已添加");
                return;
              }
              String title = name.getText().toString().trim();
              try {
                items.add(
                    new JSONObject()
                        .put("name", title.isEmpty() ? stream.getHost() : title)
                        .put("url", stream.toASCIIString())
                        .toString());
                prefs.edit().putStringSet("devices", items).apply();
                confirm.dismiss();
                toast("已添加设备");
                finish();
              } catch (Exception e) {
                toast("无法保存设备");
              }
            }),
        W,
        52);
    confirm.show();
  }

  @Override
  protected void onStop() {
    generation++;
    if (request != null) request.cancel(true);
    if (busy) {
      busy = false;
      status("请求已取消", DIM);
    }
    if (confirm != null) confirm.dismiss();
    if (loginDialog != null) {
      loginDialog.dismiss();
      loginDialog = null;
    }
    if (login != null) {
      login = null;
      results.removeAllViews();
      status("临时登录已结束，请重新连接。", DIM);
    }
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    worker.shutdownNow();
    super.onDestroy();
  }
}
