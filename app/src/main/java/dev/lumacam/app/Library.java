package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.text.*;
import android.text.format.Formatter;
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

  private static String kind(File f) {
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

  private static LinearLayout section(MainActivity a, FrameLayout root, String title) {
    root.removeAllViews();
    LinearLayout l = a.stack(false);
    a.pad(l, 19, 10);
    root.addView(l);
    a.put(l, a.text(title, 27, TEXT, true), W, H);
    a.gap(l, 7);
    return l;
  }

  private static void empty(
      MainActivity a, LinearLayout box, String icon, String name, String note) {
    LinearLayout l = a.stack(false);
    l.setGravity(Gravity.CENTER);
    FrameLayout circle = new FrameLayout(a);
    circle.setBackground(a.box(0xff19342f, 44));
    a.layer(circle, a.icon(icon, MINT), 38, 38, Gravity.CENTER, 0);
    a.put(l, circle, 82, 82);
    a.gap(l, 17);
    a.put(l, a.text(name, 19, TEXT, true), H, H);
    a.gap(l, 9);
    TextView sub = a.label(note);
    sub.setGravity(Gravity.CENTER);
    a.put(l, sub, W, H);
    a.flex(box, l);
  }

  static void archive(MainActivity a, FrameLayout root) {
    root.removeAllViews();
    LinearLayout l = a.stack(false), heading = a.stack(true);
    a.pad(l, 19, 10);
    root.addView(l);
    a.flex(heading, a.text("本机回看", 26, TEXT, true));
    a.put(
        heading,
        a.tool(DISK, "存储空间", () -> a.startActivity(new Intent(a, StorageActivity.class))),
        48,
        48);
    LinearLayout timeline =
        a.button(
            "事件时间轴",
            null,
            SOFT,
            MINT,
            () -> a.startActivity(new Intent(a, TimelineActivity.class)));
    a.pad(timeline, 12, 0);
    a.put(heading, timeline, H, 42);
    a.put(l, heading, W, H);
    a.gap(l, 7);
    TextView info = a.label("正在读取本机记录…");
    a.put(l, info, W, H);
    a.gap(l, 20);
    LinearLayout controls = a.stack(true);
    a.put(l, controls, W, 43);
    a.gap(l, 14);
    LinearLayout body = a.stack(false);
    a.flex(l, body);
    File pending = a.cam.writingSegment();
    a.io.execute(
        () -> {
          File[] found =
              folder(a)
                  .listFiles(
                      file ->
                          valid(file)
                              && !CaptureOutput.active(file)
                              && !file.equals(pending)
                              && !file.equals(RecordingService.writing));
          File[] all = found == null ? new File[0] : found;
          Arrays.sort(
              all, (left, right) -> Long.compare(right.lastModified(), left.lastModified()));
          long total = 0;
          for (File f : all) total += f.length();
          String summary =
              all.length + " 条记录   ·   " + Formatter.formatShortFileSize(a, total) + "   ·   仅本机";
          a.runOnUiThread(
              () -> {
                if (a.isDestroyed() || !l.isAttachedToWindow() && l.getParent() != root) return;
                info.setText(summary);
                new Object() {
                  void select(int filter) {
                    controls.removeAllViews();
                    body.removeAllViews();
                    String[] names = {"全部", "事件", "照片", "录像", "循环"};
                    for (int i = 0; i < names.length; i++) {
                      int n = i;
                      boolean selected = i == filter;
                      if (i != 0) a.gap(controls, 4);
                      LinearLayout chip =
                          a.button(
                              names[i],
                              null,
                              selected ? MINT : CARD,
                              selected ? DARK : TEXT,
                              () -> select(n));
                      a.pad(chip, 0, 0);
                      controls.addView(chip, new LinearLayout.LayoutParams(0, -1, 1));
                    }
                    List<File> files = new ArrayList<>();
                    for (File f : all)
                      if (filter == 0
                          || filter == 1 && event(f)
                          || filter == 2 && !video(f)
                          || filter == 3 && video(f)
                          || filter == 4
                              && (LoopStore.segment(f)
                                  || LoopStore.protectedClip(f)
                                  || LoopStore.pending(f))) files.add(f);
                    if (files.isEmpty()) {
                      empty(
                          a,
                          body,
                          ARCHIVE,
                          "没有" + (filter == 0 ? "" : names[filter]) + "记录",
                          "用取景页抓拍、录像或开启侦测后\n就能在这里按时间回看。");
                      return;
                    }
                    ListView list = new ListView(a);
                    list.setDivider(new android.graphics.drawable.ColorDrawable(INK));
                    list.setDividerHeight(a.dp(9));
                    list.setAdapter(
                        new BaseAdapter() {
                          public int getCount() {
                            return files.size();
                          }

                          public File getItem(int n) {
                            return files.get(n);
                          }

                          public long getItemId(int n) {
                            return n;
                          }

                          public View getView(int n, View convert, ViewGroup parent) {
                            File f = files.get(n);
                            LinearLayout row = a.stack(true);
                            row.setBackground(a.box(CARD, 17));
                            a.pad(row, 12, 12);
                            ImageView thumb = new ImageView(a);
                            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            thumb.setBackground(a.box(SOFT, 11));
                            thumb.setClipToOutline(true);
                            if (Vault.sealed(f)) {
                              FrameLayout pad = new FrameLayout(a);
                              pad.setBackground(a.box(0xff18312d, 14));
                              a.layer(pad, a.icon(LOCK, MINT), 29, 29, Gravity.CENTER, 0);
                              a.put(row, pad, 82, 72);
                            } else a.put(row, thumb, 82, 72);
                            a.gap(row, 14);
                            LinearLayout meta = a.stack(false);
                            a.put(meta, a.text(type(f), 16, event(f) ? MINT : TEXT, true), W, H);
                            a.gap(meta, 5);
                            a.put(meta, a.label(stamp(f)), W, H);
                            a.gap(meta, 2);
                            a.put(
                                meta,
                                a.text(
                                    Formatter.formatShortFileSize(a, f.length()), 11, DIM, false),
                                W,
                                H);
                            a.flex(row, meta);
                            a.put(row, a.icon(RIGHT, DIM), 20, 20);
                            thumb.post(
                                () -> {
                                  if (a.isDestroyed() || !thumb.isAttachedToWindow()) return;
                                  a.io.execute(
                                      () -> {
                                        Bitmap b = thumbnail(f);
                                        if (b != null) thumb.post(() -> thumb.setImageBitmap(b));
                                      });
                                });
                            return row;
                          }
                        });
                    list.setOnItemClickListener(
                        (parent, v, n, id) ->
                            a.startActivity(
                                new Intent(a, PlayerActivity.class)
                                    .putExtra("file", files.get(n).getName())));
                    a.flex(body, list);
                  }
                }.select(0);
              });
        });
  }

  private static Bitmap thumbnail(File f) {
    if (Vault.sealed(f)) return null;
    if (!video(f)) {
      BitmapFactory.Options opt = new BitmapFactory.Options();
      opt.inSampleSize = 3;
      return BitmapFactory.decodeFile(f.getPath(), opt);
    }
    MediaMetadataRetriever m = new MediaMetadataRetriever();
    try {
      m.setDataSource(f.getPath());
      if (Build.VERSION.SDK_INT >= 27)
        return m.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320);
      return m.getFrameAtTime(0);
    } catch (RuntimeException e) {
      return null;
    } finally {
      try {
        m.release();
      } catch (Exception ignored) {
      }
    }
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
    LinearLayout l = section(a, root, "我的设备");
    boolean small = a.getResources().getConfiguration().screenHeightDp < 550;
    if (!small) {
      a.put(l, a.label("连接镜泊或局域网摄像头，最多同时观看 4 路。"), W, H);
      a.gap(l, 16);
    }
    Set<String> entries = new TreeSet<>(a.prefs.getStringSet("devices", Collections.emptySet()));
    LinearLayout actions = a.stack(true);
    LinearLayout wall =
        a.button(
            "多路预览",
            WallActivity.WALL,
            SOFT,
            TEXT,
            () -> {
              if (entries.size() < 2) {
                a.toast("请先添加至少两台 RTSP 设备");
                return;
              }
              WallActivity.select(a, entries);
            });
    LinearLayout discover =
        a.button(
            "ONVIF 接入",
            SIGNAL,
            SOFT,
            TEXT,
            () -> a.startActivity(new Intent(a, OnvifActivity.class)));
    a.pad(wall, 3, 0);
    a.pad(discover, 3, 0);
    actions.addView(wall, new LinearLayout.LayoutParams(0, -1, 1));
    a.gap(actions, 9);
    actions.addView(discover, new LinearLayout.LayoutParams(0, -1, 1));
    a.put(l, actions, W, 48);
    a.gap(l, small ? 6 : 14);
    if (entries.isEmpty()) {
      if (small) a.flex(l, a.label("还没有设备"));
      else empty(a, l, MONITOR, "添加第一台设备", "先在另一台手机的取景页开启局域网分享，\n然后在这里扫码。");
    } else {
      ScrollView scroll = new ScrollView(a);
      LinearLayout rows = a.stack(false);
      scroll.addView(rows);
      a.flex(l, scroll);
      for (String s : entries) {
        try {
          JSONObject data = new JSONObject(s);
          String name = data.getString("name"), url = data.getString("url");
          LinearLayout row = a.stack(true);
          a.pad(row, 15, 16);
          a.put(row, a.icon(MONITOR, MINT), 27, 27);
          a.gap(row, 14);
          LinearLayout t = a.stack(false);
          a.put(t, a.text(name, 16, TEXT, true), W, H);
          a.gap(t, 4);
          a.put(t, a.label(URI.create(url).getRawAuthority() + "   ·   RTSP"), W, H);
          a.flex(row, t);
          a.put(row, a.tool(TUNE, "编辑设备", () -> edit(a, root, entries, s, name, url)), 44, 44);
          a.tap(
              row,
              CARD,
              17,
              () ->
                  a.startActivity(
                      new Intent(a, PlayerActivity.class)
                          .putExtra("url", url)
                          .putExtra("name", name)));
          a.put(rows, row, W, H);
          a.gap(rows, 9);
        } catch (Exception ignored) {
        }
      }
    }
    a.gap(l, small ? 4 : 10);
    LinearLayout bottom = a.stack(small);
    LinearLayout scan =
        a.button(
            "扫码连接镜泊",
            SCAN,
            MINT,
            DARK,
            () -> a.requestCamera(() -> a.startActivity(new Intent(a, LinkActivity.class))));
    LinearLayout manual =
        a.button("添加 RTSP 设备", PLUS, CARD, TEXT, () -> edit(a, root, entries, null, "", ""));
    if (small) {
      bottom.addView(scan, new LinearLayout.LayoutParams(0, -1, 1));
      a.gap(bottom, 10);
      bottom.addView(manual, new LinearLayout.LayoutParams(0, -1, 1));
    } else {
      a.put(bottom, scan, W, 52);
      a.gap(bottom, 10);
      a.put(bottom, manual, W, 52);
    }
    a.put(l, bottom, W, small ? 46 : H);
    if (!small) a.gap(l, 8);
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

  private static void edit(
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
