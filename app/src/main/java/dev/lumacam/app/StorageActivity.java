package dev.lumacam.app;

import static dev.lumacam.app.Retention.*;

import android.app.*;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public final class StorageActivity extends Ui {
  private Rule draft, active;
  private StorageJobs.Snapshot data;
  private LinearLayout options;
  private TextView state;
  private int generation;
  private boolean pending;
  private Dialog modal;
  private ScrollView inspector;
  private int scrollPosition;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    active = StorageJobs.rule(this);
    draft =
        saved == null
            ? (active.enabled() ? active : new Rule(false, 7, 0, 0))
            : Rule.read(saved.getString("draft", ""));
    if (saved != null) scrollPosition = saved.getInt("scroll");
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    out.putString("draft", draft.value());
    out.putInt("scroll", inspector == null ? 0 : inspector.getScrollY());
    super.onSaveInstanceState(out);
  }

  @Override
  protected void onStart() {
    super.onStart();
    load(false, false);
  }

  @Override
  protected void onStop() {
    generation++;
    pending = false;
    dismiss();
    super.onStop();
  }

  private void dismiss() {
    if (modal != null) {
      modal.dismiss();
      modal = null;
    }
  }

  private String size(long n) {
    return Formatter.formatShortFileSize(this, n).replace(' ', '\u00a0');
  }

  private static String units(int n) {
    return n == 0 ? "不限" : n < 1024 ? n + " MiB" : (n / 1024) + " GiB";
  }

  private static String days(int n) {
    return n == 0 ? "不限" : n + " 天";
  }

  private String scope() {
    return draft.continuous ? "循环与持续录像" : "仅循环录像";
  }

  private void load(boolean preview, boolean schedule) {
    if (pending) return;
    pending = true;
    int request = ++generation;
    if (data == null) {
      TextView loading = label("正在统计本机记录…");
      loading.setGravity(Gravity.CENTER);
      layer(root, loading, W, W, Gravity.CENTER, 0);
    }
    if (inspector != null) scrollPosition = inspector.getScrollY();
    if (preview && state != null) state.setText("正在检查可清理片段…");
    StorageJobs.submit(
        () -> {
          try {
            StorageJobs.Snapshot result = new StorageJobs.Snapshot(this);
            runOnUiThread(
                () -> {
                  if (isDestroyed() || request != generation) return;
                  data = result;
                  pending = false;
                  active = StorageJobs.rule(this);
                  render();
                  if (preview) review(result.plan(draft), schedule);
                });
          } catch (IOException | RuntimeException error) {
            runOnUiThread(
                () -> {
                  if (isDestroyed() || request != generation) return;
                  pending = false;
                  root.removeAllViews();
                  layer(
                      root,
                      button("读取失败，点此重试", REFRESH, SOFT, TEXT, () -> load(false, false)),
                      W,
                      56,
                      Gravity.CENTER,
                      22);
                });
          }
        });
  }

  private void render() {
    root.removeAllViews();
    LinearLayout page = stack(false);
    pad(page, edge(), 6);
    root.addView(page);
    LinearLayout title = headingBar("存储空间", this::finish);
    put(title, tool(REFRESH, "重新统计", () -> load(false, false)), 48, 48);
    put(page, title, W, fontHeight(56));
    gap(page, 10);
    LinearLayout body = stack(split());
    LinearLayout left = stack(false);
    put(left, summary(), W, H);
    gap(left, 12);
    put(left, usage(), W, H);
    gap(left, 20);
    options = stack(false);
    rules();
    if (split()) {
      put(body, scroll(left), Math.min(450, Math.round((widthDp() - 2 * edge()) * .44f)), W);
      gap(body, 18);
      inspector = scroll(options);
      equal(body, inspector, W);
      flex(page, body);
    } else {
      put(body, left, W, H);
      put(body, options, W, H);
      inspector = scroll(body);
      flex(page, inspector);
    }
    int top = scrollPosition;
    inspector.post(() -> inspector.scrollTo(0, top));
  }

  private View summary() {
    LinearLayout card = stack(true);
    pad(card, 16, 18);
    card.setBackground(wash(0xff193534, 0xff14212d, 23));
    int side = widthDp() < 370 || split() && widthDp() < 840 ? 92 : 116;
    FrameLayout ring = new FrameLayout(this);
    layer(ring, new UsageChart(this, data, true), W, W, Gravity.CENTER, 0);
    LinearLayout inside = stack(false);
    inside.setGravity(Gravity.CENTER);
    TextView count = text(String.valueOf(data.items.size()), side == 92 ? 18 : 22, TEXT, true);
    count.setMaxLines(1);
    count.setAutoSizeTextTypeUniformWithConfiguration(
        11, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    put(inside, count, H, H);
    put(inside, label("个文件"), H, H);
    layer(ring, inside, W, W, Gravity.CENTER, 10);
    put(card, ring, side, side);
    gap(card, 16);
    LinearLayout notes = stack(false);
    put(notes, caption("本机记录占用", MINT), W, H);
    gap(notes, 4);
    put(notes, text(size(data.total), side == 92 ? 23 : 27, TEXT, true), W, H);
    gap(notes, 8);
    TextView free = label("手机可用  " + size(data.free));
    if (data.free < 512 * MIB) free.setTextColor(AMBER);
    put(notes, free, W, H);
    put(notes, label("加密文件  " + size(data.sealed)), W, H);
    flex(card, notes);
    return card;
  }

  private View usage() {
    LinearLayout l = panel(16);
    put(l, text("空间分布", 17, TEXT, true), W, H);
    gap(l, 9);
    for (int i = 0; i < data.sizes.length; i++) {
      if (data.counts[i] == 0 && i > 2) continue;
      LinearLayout row = stack(true);
      View dot = new View(this);
      dot.setBackground(box(UsageChart.COLORS[i], 3));
      put(row, dot, 9, 9);
      gap(row, 10);
      flex(
          row,
          text(
              UsageChart.LABELS[i] + "  ·  " + data.counts[i],
              14,
              data.counts[i] > 0 ? TEXT : DIM,
              false));
      put(row, text(size(data.sizes[i]), 14, data.counts[i] > 0 ? TEXT : DIM, true), H, H);
      row.setMinimumHeight(dp(fontHeight(34)));
      put(l, row, W, H);
    }
    gap(l, 9);
    line(l);
    gap(l, 12);
    put(l, label("分类按文件统计。普通录像包含旧版本的持续录像。加密文件已计入各分类。"), W, H);
    return l;
  }

  private void field(LinearLayout box, String name, String value, Runnable edit) {
    LinearLayout row = stack(true);
    row.setMinimumHeight(dp(fontHeight(54)));
    flex(row, text(name, 15, TEXT, false));
    gap(row, 8);
    TextView v = text(value, 14, MINT, true);
    v.setMaxWidth(dp(Math.min(188, widthDp() / 2 - 12)));
    put(row, v, H, H);
    gap(row, 4);
    put(row, icon(RIGHT, DIM), 16, 16);
    tap(
        row,
        0,
        10,
        () -> {
          if (!pending) edit.run();
        });
    row.setContentDescription(name + "，" + value);
    put(box, row, W, H);
  }

  private void choose(int field) {
    String[] titles = {"清理范围", "保留天数", "录像总量上限", "手机预留空间"};
    int[] values =
        field == 0 ? new int[] {0, 1} : field == 1 ? DAYS : field == 2 ? LIMITS : RESERVES;
    int current =
        field == 0
            ? (draft.continuous ? 1 : 0)
            : field == 1 ? draft.days : field == 2 ? draft.limit : draft.reserve;
    String[] labels = new String[values.length];
    int selected = 0;
    for (int i = 0; i < values.length; i++) {
      if (current == values[i]) selected = i;
      labels[i] =
          field == 0
              ? (i == 0 ? "仅循环录像" : "循环与持续录像")
              : field == 1 ? days(values[i]) : units(values[i]);
    }
    modal =
        new AlertDialog.Builder(this)
            .setTitle(titles[field])
            .setSingleChoiceItems(
                labels,
                selected,
                (d, n) -> {
                  int v = values[n];
                  draft =
                      new Rule(
                          field == 0 ? n == 1 : draft.continuous,
                          field == 1 ? v : draft.days,
                          field == 2 ? v : draft.limit,
                          field == 3 ? v : draft.reserve);
                  d.dismiss();
                  rules();
                })
            .setNegativeButton("取消", null)
            .show();
  }

  private void rules() {
    options.removeAllViews();
    LinearLayout head = stack(true);
    flex(head, text("清理规则", 20, TEXT, true));
    put(
        head,
        badge(
            active.enabled() ? "自动清理已开" : "自动清理已关",
            active.enabled() ? MINT : DIM,
            active.enabled() ? JADE : SOFT),
        H,
        H);
    put(options, head, W, H);
    gap(options, 10);
    if (active.enabled() && !draft.value().equals(active.value())) {
      put(options, label("修改尚未生效，现有自动规则仍在运行。"), W, H);
      gap(options, 8);
    }
    LinearLayout fields = panel(15);
    pad(fields, 15, 4);
    field(fields, "清理范围", scope(), () -> choose(0));
    line(fields);
    field(fields, "保留天数", days(draft.days), () -> choose(1));
    line(fields);
    field(fields, "录像总量上限", units(draft.limit), () -> choose(2));
    line(fields);
    field(fields, "手机预留空间", units(draft.reserve), () -> choose(3));
    put(options, fields, W, H);
    gap(options, 14);
    Plan proposal = data.plan(draft);
    state =
        text(
            !draft.enabled()
                ? "请至少设置一条限制"
                : proposal.candidates.isEmpty()
                    ? "当前没有符合条件的片段"
                    : "预计释放 " + size(proposal.bytes) + "  ·  " + proposal.candidates.size() + " 段",
            16,
            draft.enabled() ? MINT : AMBER,
            true);
    state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    put(options, state, W, H);
    gap(options, 6);
    put(
        options,
        label("任一限制触发时优先清理较早的片段。空间限制可能缩短实际保留时间。每类最新一段、已保护、回放中和未完成的文件始终跳过。手动录像、照片与事件不参与。"),
        W,
        H);
    if (proposal.shortfall > 0) {
      gap(options, 8);
      put(options, text("即使清理仍差 " + size(proposal.shortfall) + " 才能达到目标。", 13, AMBER, false), W, H);
    }
    gap(options, 14);
    LinearLayout preview = button("预览清理", HISTORY, MINT, DARK, () -> load(true, false));
    preview.setEnabled(draft.enabled());
    preview.setAlpha(draft.enabled() ? 1 : .42f);
    put(options, preview, W, fontHeight(52));
    gap(options, 9);
    if (!active.enabled() || !active.value().equals(draft.value())) {
      LinearLayout save =
          button(active.enabled() ? "更新自动规则" : "启用自动清理", null, SOFT, TEXT, () -> load(true, true));
      save.setEnabled(draft.enabled());
      save.setAlpha(draft.enabled() ? 1 : .42f);
      put(options, save, W, fontHeight(50));
      gap(options, 6);
    }
    if (active.enabled()) {
      put(
          options,
          button(
              "关闭自动清理",
              null,
              SOFT,
              AMBER,
              () -> {
                if (pending) return;
                active = new Rule(false, 0, 0, 0);
                StorageJobs.configure(this, active);
                rules();
                toast("自动清理已关闭");
              }),
          W,
          fontHeight(50));
      gap(options, 8);
    }
    put(options, label("自动清理在创建主页面及保存录像后检查。循环录像自身的段数上限仍单独生效。"), W, H);
    SharedPreferences p = StorageJobs.prefs(this);
    long when = p.getLong("when", 0);
    if (when != 0) {
      gap(options, 12);
      line(options);
      gap(options, 10);
      String stamp = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(when));
      String result =
          p.getBoolean("failed", false)
              ? "上次检查未完成"
              : (p.getBoolean("auto", false) ? "自动" : "手动")
                  + " · 清理 "
                  + p.getInt("removed", 0)
                  + " 段，释放 "
                  + size(p.getLong("released", 0))
                  + (p.getInt("skipped", 0) == 0 ? "" : "，跳过 " + p.getInt("skipped", 0) + " 段");
      put(options, label(stamp + "  " + result), W, H);
    }
    gap(options, 26);
  }

  private void review(Plan p, boolean schedule) {
    if (!schedule && p.candidates.isEmpty()) {
      toast("没有需要清理的片段");
      return;
    }
    LinearLayout l = stack(false);
    Dialog dialog = sheet(schedule ? "确认自动清理规则" : "清理预览", l);
    modal = dialog;
    put(
        l,
        text(
            (schedule ? "当前符合条件 " : "即将清理 ") + p.candidates.size() + " 段  ·  " + size(p.bytes),
            17,
            MINT,
            true),
        W,
        H);
    gap(l, 8);
    put(
        l,
        label(
            scope()
                + "\n保留 "
                + days(draft.days)
                + "  ·  总量 "
                + units(draft.limit)
                + "  ·  预留 "
                + units(draft.reserve)),
        W,
        H);
    gap(l, 12);
    if (!p.candidates.isEmpty()) {
      ListView list = new ListView(this);
      list.setAdapter(
          new BaseAdapter() {
            public int getCount() {
              return p.candidates.size();
            }

            public Item getItem(int n) {
              return p.candidates.get(n);
            }

            public long getItemId(int n) {
              return n;
            }

            public View getView(int n, View old, ViewGroup parent) {
              Item item = getItem(n);
              LinearLayout row = stack(false);
              pad(row, 4, 9);
              put(
                  row,
                  text(Library.type(item.file) + "  ·  " + size(item.bytes), 14, TEXT, true),
                  W,
                  H);
              put(
                  row,
                  label(
                      new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                          .format(new Date(item.modified))),
                  W,
                  H);
              return row;
            }
          });
      list.setNestedScrollingEnabled(true);
      put(l, list, W, Math.min(210, fontHeight(72) * p.candidates.size()));
      gap(l, 12);
    }
    put(
        l,
        text(
            schedule
                ? "启用后，主页面创建或录像保存时，将按这套规则自动永久删除符合条件的文件。现在不会删除。"
                : "确认后永久删除上方列出的片段，无法撤销。本次操作不会修改自动清理规则。",
            14,
            AMBER,
            false),
        W,
        H);
    gap(l, 16);
    put(
        l,
        button(
            schedule ? "确认启用" : "永久删除 " + p.candidates.size() + " 段",
            null,
            schedule ? MINT : 0xff4d2728,
            schedule ? DARK : RED,
            () -> {
              if (pending || !dialog.isShowing()) return;
              dialog.dismiss();
              if (schedule) {
                active = p.rule;
                StorageJobs.configure(this, active);
                rules();
                toast("自动清理规则已生效");
              } else applyOnce(p);
            }),
        W,
        fontHeight(52));
    gap(l, 6);
    put(l, button("取消", null, SOFT, TEXT, dialog::dismiss), W, fontHeight(48));
    dialog.show();
  }

  private void applyOnce(Plan p) {
    pending = true;
    int request = ++generation;
    state.setText("正在核对并清理…");
    StorageJobs.submit(
        () -> {
          String result;
          try {
            Outcome out = StorageJobs.execute(this, p, false);
            result =
                out.changed
                    ? "片段已变化，请重新预览"
                    : "已清理 "
                        + out.removed
                        + " 段，释放 "
                        + size(out.released)
                        + (out.skipped > 0 ? "，跳过 " + out.skipped + " 段" : "");
          } catch (Exception error) {
            result = "清理未完成，请重新检查存储空间";
          }
          String message = result;
          runOnUiThread(
              () -> {
                if (request != generation || isDestroyed()) return;
                pending = false;
                toast(message);
                load(false, false);
              });
        });
  }
}
