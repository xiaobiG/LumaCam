package dev.lumacam.app;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class TimelineActivity extends Ui {
  private LocalDate day;
  private Timeline timeline;
  private int hour = -1, kind;
  private int generation;
  private final DateTimeFormatter clock = DateTimeFormatter.ofPattern("HH:mm:ss");

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (saved != null) {
      if (saved.containsKey("day")) day = LocalDate.ofEpochDay(saved.getLong("day"));
      hour = saved.getInt("hour", -1);
      kind = saved.getInt("kind");
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    if (day != null) state.putLong("day", day.toEpochDay());
    state.putInt("kind", kind);
    state.putInt("hour", hour);
    super.onSaveInstanceState(state);
  }

  @Override
  protected void onStart() {
    super.onStart();
    int id = ++generation;
    new Thread(
            () -> {
              File[] files =
                  Library.folder(this)
                      .listFiles(
                          f -> Library.event(f) && Library.valid(f) && !CaptureOutput.active(f));
              Timeline result =
                  new Timeline(
                      files == null ? Collections.emptyList() : Arrays.asList(files),
                      ZoneId.systemDefault());
              runOnUiThread(
                  () -> {
                    if (isDestroyed() || id != generation) return;
                    timeline = result;
                    if (day == null || !timeline.days.containsKey(day)) {
                      day = timeline.days.isEmpty() ? LocalDate.now() : timeline.days.firstKey();
                      hour = -1;
                    }
                    render();
                  });
            },
            "Luma timeline")
        .start();
  }

  private void open(File file) {
    startActivity(new Intent(this, PlayerActivity.class).putExtra("file", file.getName()));
  }

  private void dates() {
    LocalDate[] days = timeline.days.keySet().toArray(new LocalDate[0]);
    String[] labels = new String[days.length];
    for (int i = 0; i < days.length; i++)
      labels[i] = days[i] + "   ·   " + timeline.days.get(days[i]).size() + " 次";
    new AlertDialog.Builder(this)
        .setTitle("有事件的日期")
        .setItems(
            labels,
            (d, n) -> {
              day = days[n];
              hour = -1;
              render();
            })
        .show();
  }

  private void render() {
    root.removeAllViews();
    boolean compact = getResources().getConfiguration().screenHeightDp < 520;
    boolean wide = split(), large = getResources().getConfiguration().fontScale > 1.28f;
    LinearLayout main = stack(false), top = headingBar("事件时间轴", this::finish);
    pad(main, 16, compact ? 4 : 10);
    if (!timeline.days.isEmpty()) {
      LinearLayout date =
          button(
              day.equals(LocalDate.now()) ? "今天  ▾" : day + "  ▾", null, SOFT, MINT, this::dates);
      pad(date, 10, 0);
      if (large && widthDp() < 410) {
        put(top, tool(HISTORY, "更换日期", this::dates), 48, 48);
      } else put(top, date, H, fontHeight(48));
    }
    put(main, top, W, fontHeight(56));
    root.addView(main);
    if (timeline.days.isEmpty()) {
      LinearLayout message = stack(false);
      message.setGravity(Gravity.CENTER);
      put(message, icon(ARCHIVE, MINT), 45, 45);
      gap(message, 16);
      put(message, text("还没有侦测事件", 19, TEXT, true), H, H);
      gap(message, 8);
      TextView note = label("在取景页开启移动或人形侦测，\n事件照片与短片会按时间显示在这里。");
      note.setGravity(Gravity.CENTER);
      put(message, note, W, H);
      ScrollView scroller = scroll(message);
      scroller.setFillViewport(true);
      flex(main, scroller);
      return;
    }
    gap(main, compact ? 3 : 14);
    LinearLayout body = stack(wide), control = stack(false), right = stack(false);
    flex(main, body);
    if (wide) {
      put(body, scroll(control), Math.round((widthDp() - 46) * .49f), W);
      gap(body, 18);
      equal(body, right, W);
    } else {
      put(body, control, W, H);
      flex(body, right);
    }
    if (large && widthDp() < 410) {
      put(control, label(day.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))), W, H);
      gap(control, 8);
    }
    LinearLayout tabs = stack(true);
    String[] filters = {"全部", "移动", "人形"};
    for (int i = 0; i < filters.length; i++) {
      int index = i;
      if (i > 0) gap(tabs, 6);
      LinearLayout chip =
          button(
              filters[i],
              null,
              kind == i ? MINT : CARD,
              kind == i ? DARK : TEXT,
              () -> {
                kind = index;
                hour = -1;
                render();
              });
      pad(chip, 0, 0);
      chip.setSelected(kind == i);
      tabs.addView(chip, new LinearLayout.LayoutParams(0, -1, 1));
    }
    put(control, tabs, W, fontHeight(48));
    gap(control, compact ? 9 : 14);
    int[] counts = new int[24];
    int max = 1;
    for (Timeline.Entry e : timeline.at(day, -1, kind))
      max = Math.max(max, ++counts[e.time.getHour()]);
    List<Timeline.Entry> files = timeline.at(day, hour, kind);
    HorizontalScrollView scroll = new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    LinearLayout bins = stack(true);
    int focus = hour;
    for (int i = 0; i < 24; i++) {
      int h = i;
      boolean selected = hour == i;
      LinearLayout cell = stack(false);
      cell.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
      if (counts[i] > 0) {
        if (focus < 0) focus = i;
        tap(
            cell,
            selected ? 0xff215245 : CARD,
            10,
            () -> {
              hour = hour == h ? -1 : h;
              render();
            });
      } else cell.setBackground(box(CARD, 10));
      cell.setContentDescription(i + " 时，" + counts[i] + " 次事件");
      pad(cell, 1, 4);
      if (counts[i] > 0) put(cell, text(Integer.toString(counts[i]), 11, MINT, true), H, H);
      View bar = new View(this);
      bar.setBackground(box(counts[i] == 0 ? LINE : MINT, 3));
      put(cell, bar, 17, 3 + (compact ? 9 : 27) * counts[i] / max);
      gap(cell, 3);
      put(
          cell,
          text(String.format(Locale.ROOT, "%02d", i), 12, counts[i] == 0 ? DIM : TEXT, false),
          H,
          H);
      cell.setSelected(selected);
      put(bins, cell, 48, fontHeight(compact ? 66 : 86));
      gap(bins, 4);
    }
    scroll.addView(bins);
    put(control, scroll, W, H);
    int offset = focus;
    scroll.post(
        () -> scroll.scrollTo(Math.max(0, dp(offset * 52 + 24) - scroll.getWidth() / 2), 0));
    LinearLayout summary = stack(true);
    String period =
        hour == -1 ? "全天" : String.format(Locale.CHINA, "%02d:00 – %02d:59", hour, hour);
    flex(summary, label(period + "  ·  " + files.size() + " 次事件"));
    if (hour >= 0) {
      TextView clear = text("查看全天", 14, MINT, true);
      tap(
          clear,
          INK,
          8,
          () -> {
            hour = -1;
            render();
          });
      put(summary, clear, H, 48);
    } else put(summary, text("点按时段筛选", 12, DIM, false), H, H);
    summary.setMinimumHeight(dp(48));
    put(control, summary, W, H);
    if (files.isEmpty()) {
      TextView empty = label("该日期没有符合条件的事件");
      empty.setGravity(Gravity.CENTER);
      flex(right, empty);
      return;
    }
    ListView list = new ListView(this);
    list.setDivider(new android.graphics.drawable.ColorDrawable(INK));
    list.setDividerHeight(dp(8));
    list.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return files.size();
          }

          public Timeline.Entry getItem(int i) {
            return files.get(i);
          }

          public long getItemId(int i) {
            return files.get(i).stamp;
          }

          public View getView(int i, View old, ViewGroup parent) {
            Timeline.Entry e = getItem(i);
            LinearLayout row = stack(true);
            pad(row, 12, 11);
            tap(row, CARD, 16, () -> open(e.primary()));
            View dot = new View(TimelineActivity.this);
            dot.setBackground(box(e.person ? 0xfff4bd70 : MINT, 5));
            put(row, dot, 9, 9);
            gap(row, 12);
            LinearLayout details = stack(false);
            put(details, text(clock.format(e.time), 17, TEXT, true), W, H);
            gap(details, 4);
            put(
                details,
                label((e.person ? "人形" : "移动") + (Vault.sealed(e.primary()) ? "  ·  加密" : "")),
                W,
                H);
            flex(row, details);
            if (e.picture != null) put(row, tool(SNAP, "查看事件照片", () -> open(e.picture)), 48, 48);
            if (e.clip != null) put(row, tool(VIDEO, "播放事件短片", () -> open(e.clip)), 48, 48);
            return row;
          }
        });
    flex(right, list);
  }
}
