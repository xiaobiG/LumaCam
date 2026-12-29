package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.content.Intent;
import android.view.*;
import android.widget.*;
import java.net.URI;
import java.util.*;
import org.json.JSONObject;

final class DevicePanel {
  private final MainActivity a;
  private final FrameLayout root;
  private final Set<String> saved;
  private final LinearLayout peers;
  private final TextView title, hint;
  private final Radar radar;
  private final Glyph refresh;

  DevicePanel(MainActivity a, FrameLayout root) {
    this.a = a;
    this.root = root;
    saved = new TreeSet<>(a.prefs.getStringSet("devices", Collections.emptySet()));
    peers = a.stack(false);
    title = a.text("", 18, TEXT, true);
    hint = a.label("");
    radar = new Radar(a);
    refresh = a.tool(REFRESH, "重新搜索", this::browse);
  }

  void show() {
    root.removeAllViews();
    LinearLayout column = a.stack(false);
    a.pad(column, a.edge(), 6);
    root.addView(column);
    LinearLayout top = a.headingBar("设备", null);
    a.put(
        top,
        a.tool(
            "M21 12A9 9 0 1 1 3 12A9 9 0 1 1 21 12M9 9A3 3 0 1 1 14 11L12 13V14M12 17V17.2",
            "连接帮助",
            this::help),
        48,
        48);
    a.put(column, top, W, a.fontHeight(56));
    a.gap(column, 10);
    LinearLayout connect = a.stack(false);
    LinearLayout nearby = a.panel(15);
    nearby.setBackground(a.wash(0xff143d38, 0xff142635, 23));
    LinearLayout bar = a.stack(true);
    int side = a.widthDp() < 365 || a.split() && a.widthDp() < 900 ? 58 : 80;
    a.put(bar, radar, side, side);
    a.gap(bar, 13);
    LinearLayout info = a.stack(false);
    a.put(info, a.caption("附近的镜泊", MINT), W, H);
    a.gap(info, 5);
    title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    a.put(info, title, W, H);
    a.flex(bar, info);
    a.put(bar, refresh, 48, 48);
    a.put(nearby, bar, W, H);
    a.gap(nearby, 11);
    hint.setTextColor(0xffbdcfd1);
    a.put(nearby, hint, W, H);
    a.put(nearby, peers, W, H);
    a.put(connect, nearby, W, H);
    a.gap(connect, 14);
    a.put(
        connect,
        a.button(
            "扫码连接镜泊",
            SCAN,
            MINT,
            DARK,
            () -> a.requestCamera(() -> a.startActivity(new Intent(a, LinkActivity.class)))),
        W,
        a.fontHeight(52));
    a.gap(connect, 10);
    int pane = a.split() ? (a.widthDp() - 2 * a.edge() - 100) / 2 : a.widthDp() - 2 * a.edge();
    boolean stacked = pane < Math.round(210 * a.getResources().getConfiguration().fontScale) + 72;
    LinearLayout actions = a.stack(!stacked);
    LinearLayout onvif =
        a.button(
            "ONVIF 接入",
            SIGNAL,
            SOFT,
            TEXT,
            () -> a.startActivity(new Intent(a, OnvifActivity.class)));
    LinearLayout rtsp =
        a.button("添加 RTSP", PLUS, SOFT, TEXT, () -> Library.edit(a, root, saved, null, "", ""));
    a.pad(onvif, 2, 0);
    a.pad(rtsp, 2, 0);
    if (stacked) {
      a.put(actions, onvif, W, a.fontHeight(50));
      a.gap(actions, 9);
      a.put(actions, rtsp, W, a.fontHeight(50));
    } else {
      a.equal(actions, onvif, a.fontHeight(52));
      a.gap(actions, 9);
      a.equal(actions, rtsp, a.fontHeight(52));
    }
    a.put(connect, actions, W, H);
    a.gap(connect, 18);

    LinearLayout list = a.stack(false), header = a.stack(true);
    a.flex(header, a.text("已保存  ·  " + saved.size(), 18, TEXT, true));
    LinearLayout wall =
        a.button(
            "多路预览",
            WallActivity.WALL,
            CARD,
            MINT,
            () -> {
              if (saved.size() < 2) {
                a.toast("请先添加至少两台 RTSP 设备");
                return;
              }
              WallActivity.select(a, saved);
            });
    a.put(header, wall, H, a.fontHeight(48));
    a.put(list, header, W, H);
    a.gap(list, 10);
    if (saved.isEmpty()) {
      LinearLayout empty = a.panel(18);
      a.put(empty, a.icon(MONITOR, SKY), 30, 30);
      a.gap(empty, 13);
      a.put(empty, a.text("还没有网络摄像头", 16, TEXT, true), W, H);
      a.gap(empty, 5);
      a.put(empty, a.label("通过 ONVIF 导入或添加 RTSP 地址。保存两台以上即可多路预览。附近发现的手机不会自动保存。"), W, H);
      a.put(list, empty, W, H);
    }
    for (String s : saved) {
      try {
        JSONObject item = new JSONObject(s);
        String name = item.getString("name"), url = item.getString("url");
        URI dest = StreamAddress.validate(url);
        LinearLayout row = a.stack(true);
        a.pad(row, 13, 11);
        a.put(row, a.icon(MONITOR, SKY), 25, 25);
        a.gap(row, 12);
        LinearLayout meta = a.stack(false);
        a.put(meta, a.text(name, 16, TEXT, true), W, H);
        a.gap(meta, 5);
        a.put(meta, a.label(dest.getRawAuthority() + "  ·  RTSP"), W, H);
        a.flex(row, meta);
        a.put(row, a.tool(TUNE, "编辑设备", () -> Library.edit(a, root, saved, s, name, url)), 48, 48);
        a.tap(
            row,
            CARD,
            17,
            () ->
                a.startActivity(
                    new Intent(a, PlayerActivity.class)
                        .putExtra("url", url)
                        .putExtra("name", name)));
        a.put(list, row, W, H);
        a.gap(list, 9);
      } catch (Exception invalid) {
        /* A malformed legacy entry must not trigger a connection. */
      }
    }
    a.gap(list, 16);
    if (a.split()) {
      LinearLayout panes = a.stack(true);
      a.equal(panes, a.scroll(connect), W);
      a.gap(panes, 20);
      a.equal(panes, a.scroll(list), W);
      a.flex(column, panes);
    } else {
      a.put(connect, list, W, H);
      a.flex(column, a.scroll(connect));
    }
    browse();
  }

  private void help() {
    LinearLayout notes = a.stack(false);
    String[] titles = {"找不到另一台手机", "核对标识有差异", "连接网络摄像头"};
    String[] details = {
      "两台手机连接同一 Wi-Fi。在取景手机开启局域网分享和附近发现，保持取景页在前台。在这里点刷新。访客网络或路由器隔离可能阻止发现，可改用扫码。",
      "停止配对，不要输入配对码。只信任取景手机屏幕上的标识。配对码使用一次即失效，点按取景手机上的数字可换码。",
      "已知 RTSP 地址时直接添加。也可用 ONVIF 读取设备的媒体地址。只在可信网络连接，登录信息在播放时临时输入。"
    };
    for (int i = 0; i < titles.length; i++) {
      if (i > 0) a.gap(notes, 18);
      a.put(notes, a.text(titles[i], 16, MINT, true), W, H);
      a.gap(notes, 6);
      a.put(notes, a.label(details[i]), W, H);
    }
    a.sheet("连接帮助", notes).show();
  }

  private void browse() {
    a.stopSearch();
    Nearby lan = new Nearby(a);
    a.search = lan.new Search();
    a.search.start(
        (items, searching, error) -> {
          radar.scanning(searching);
          refresh.setEnabled(!searching);
          refresh.setAlpha(searching ? .44f : 1f);
          title.setText(
              !error.isEmpty()
                  ? "暂不可用"
                  : items.isEmpty()
                      ? searching ? "正在搜索…" : "未找到设备"
                      : "发现 " + items.size() + " 台设备");
          hint.setText(
              !error.isEmpty()
                  ? error
                  : items.isEmpty()
                      ? "在另一台手机开启局域网分享，点「允许附近发现」。两台手机需连接同一网络。"
                      : "轻点一台设备，先对照取景手机的核对标识，再输入配对码。");
          peers.removeAllViews();
          for (LanPeer peer : items) {
            a.gap(peers, 10);
            LinearLayout item = a.stack(true);
            a.pad(item, 12, 14);
            a.put(item, a.icon(PHONE, MINT), 25, 25);
            a.gap(item, 11);
            LinearLayout notes = a.stack(false);
            a.put(notes, a.text(peer.name, 16, TEXT, true), W, H);
            a.gap(notes, 4);
            a.put(notes, a.label(peer.host), W, H);
            a.flex(item, notes);
            a.put(item, a.badge("配对", MINT, JADE), H, H);
            a.gap(item, 2);
            a.put(item, a.icon(RIGHT, MINT), 17, 17);
            a.tap(
                item,
                0x80101921,
                14,
                () -> {
                  if (!lan.online()) {
                    browse();
                    return;
                  }
                  a.startActivity(
                      new Intent(a, LinkActivity.class).putExtra("nearby", peer.payload()));
                });
            a.put(peers, item, W, H);
          }
        });
  }
}
