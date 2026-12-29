package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.app.*;
import android.content.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONObject;

final class Library {
  static File folder(Context c) {
    File root = new File(c.getFilesDir(), "archive");
    root.mkdirs();
    return root;
  }

  static File next(Context c, String prefix, String ext) {
    return new File(folder(c), prefix + "_" + System.currentTimeMillis() + ext);
  }

  static boolean valid(File f) {
    return f.isFile()
        && f.length() > 0
        && (f.getName().matches("(video|photo|motion|person)_[0-9]+\\.(jpg|mp4|lci|lcv)")
            || LoopStore.continuous(f)
            || LoopStore.segment(f)
            || LoopStore.protectedClip(f)
            || LoopStore.pending(f));
  }

  static boolean video(File f) {
    return f.getName().endsWith(".mp4") || f.getName().endsWith(".lcv");
  }

  static boolean event(File f) {
    return f.getName().startsWith("motion_") || f.getName().startsWith("person_");
  }

  static String type(File f) {
    if (Vault.sealed(f) && f.length() <= 104) return "未完成加密文件";
    return (Vault.sealed(f) ? "加密 · " : "") + kind(f);
  }

  static String kind(File f) {
    if (LoopStore.pending(f)) return "未完成片段";
    if (LoopStore.segment(f)) return "循环录像";
    if (LoopStore.continuous(f)) return "持续录像";
    if (LoopStore.protectedClip(f)) return "已保护录像";
    return (f.getName().startsWith("person_") ? "人形" : event(f) ? "移动" : "")
        + (video(f) ? "录像" : "照片");
  }

  static String stamp(File f) {
    return new SimpleDateFormat("MM月dd日  HH:mm:ss", Locale.CHINA)
        .format(new Date(f.lastModified()));
  }

  private static EditText input(MainActivity a, String hint, String original) {
    EditText field = new EditText(a);
    field.setHint(hint);
    field.setSingleLine(true);
    field.setTextSize(15);
    field.setHintTextColor(DIM);
    field.setTextColor(TEXT);
    field.setText(original);
    a.pad(field, 13, 10);
    field.setBackground(a.box(INK, 13));
    return field;
  }

  static void devices(MainActivity a, FrameLayout root) {
    a.stopSearch();
    new DevicePanel(a, root).show();
  }

  static boolean duplicate(Set<String> items, String old, URI target) {
    for (String item : items) {
      try {
        if (!item.equals(old) && URI.create(new JSONObject(item).getString("url")).equals(target))
          return true;
      } catch (Exception ignored) {
      }
    }
    return false;
  }

  static void edit(
      MainActivity a, FrameLayout root, Set<String> items, String old, String name, String url) {
    LinearLayout l = a.stack(false);
    Dialog d = a.sheet(old == null ? "添加摄像头" : "编辑摄像头", l);
    EditText label = input(a, "设备名称", name),
        address = input(a, "rtsp://192.168.1.10:554/live", url);
    label.setFilters(new InputFilter[] {new InputFilter.LengthFilter(30)});
    address.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_VARIATION_URI
            | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    a.put(l, label, W, 52);
    a.gap(l, 12);
    a.put(l, address, W, 52);
    a.gap(l, 14);
    a.put(
        l, a.label("请勿在地址里填写凭据。查询参数只支持数字通道或码流编号。需要登录时，播放页点锁，或在多路预览中长按画面。RTSP 未加密，请只连接可信设备。"), W, H);
    a.gap(l, 20);
    Runnable commit =
        () -> {
          a.prefs.edit().putStringSet("devices", new HashSet<>(items)).apply();
          d.dismiss();
          devices(a, root);
        };
    a.put(
        l,
        a.button(
            "保存设备",
            null,
            MINT,
            DARK,
            () -> {
              String value = address.getText().toString().trim();
              try {
                URI dest = StreamAddress.validate(value);
                if (duplicate(items, old, dest)) {
                  address.setError("该地址已添加");
                  return;
                }
                String n = label.getText().toString().trim();
                JSONObject device =
                    new JSONObject()
                        .put("name", n.isEmpty() ? dest.getHost() : n)
                        .put("url", value);
                if (old != null) items.remove(old);
                items.add(device.toString());
                commit.run();
              } catch (Exception e) {
                address.setError("请填写有效的无凭据 RTSP 地址");
              }
            }),
        W,
        50);
    if (old != null) {
      a.gap(l, 12);
      a.put(
          l,
          a.button(
              "移除设备",
              null,
              SOFT,
              RED,
              () ->
                  new AlertDialog.Builder(a)
                      .setMessage("从本机列表移除此设备？")
                      .setNegativeButton("取消", null)
                      .setPositiveButton(
                          "移除",
                          (dialog, id) -> {
                            items.remove(old);
                            commit.run();
                          })
                      .show()),
          W,
          48);
    }
    d.show();
  }
}
