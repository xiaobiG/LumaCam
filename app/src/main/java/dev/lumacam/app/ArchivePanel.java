package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.content.Intent;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.os.*;
import android.text.format.Formatter;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Metadata is read once on the archive worker. Media is only decoded for visible, unsealed rows.
 */
final class ArchivePanel {
  private static final String[] FILTERS = {"全部", "事件", "照片", "录像", "循环", "持续", "已保护", "加密"};
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA);
  private static final DateTimeFormatter DAY =
      DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA);

  static final class State {
    private int filter, first, offset;
    private String anchor;
    private final LruCache<String, Preview> thumbnails =
        new LruCache<>(6 * 1024 * 1024) {
          @Override
          protected int sizeOf(String key, Preview p) {
            return Math.max(1024, p.image.getAllocationByteCount());
          }
        };

    void restore(Bundle b) {
      filter = b.getInt("archiveFilter");
      if (filter < 0 || filter >= FILTERS.length) filter = 0;
      first = b.getInt("archiveTop");
      offset = b.getInt("archiveOffset");
      anchor = b.getString("archiveAnchor");
    }

    void save(Bundle b) {
      b.putInt("archiveFilter", filter);
      b.putInt("archiveTop", first);
      b.putInt("archiveOffset", offset);
      b.putString("archiveAnchor", anchor);
    }
  }

  private final MainActivity a;
  private final State state;
  private final FrameLayout host, results;
  private final LinearLayout page, overview, filters;
  private final HorizontalScrollView strip;
  private final List<Retention.Item> records = new ArrayList<>();
  private final ZoneId zone = ZoneId.systemDefault();
  private final LocalDate today = LocalDate.now(zone);
  private final TextView count;
  private final boolean wide;
  private final boolean large;
  private ListView list;

  ArchivePanel(MainActivity a, FrameLayout host, State state) {
    this.a = a;
    this.host = host;
    this.state = state;
    wide = a.split();
    large = a.getResources().getConfiguration().fontScale > 1.24f;
    page = a.stack(false);
    overview = a.panel(15);
    filters = a.stack(true);
    strip = new HorizontalScrollView(a);
    results = new FrameLayout(a);
    count = a.label("");
  }

  void show() {
    host.removeAllViews();
    host.addView(page);
    a.pad(page, a.edge(), 6);
    LinearLayout top = a.headingBar("本机回看", null);
    Runnable events = () -> a.startActivity(new Intent(a, TimelineActivity.class));
    View timeline =
        large && a.widthDp() < 400
            ? a.tool(HISTORY, "事件时间轴", events)
            : a.button("事件时间轴", HISTORY, SOFT, MINT, events);
    a.put(top, timeline, timeline instanceof Glyph ? 48 : H, a.fontHeight(48));
    a.put(page, top, W, a.fontHeight(56));
    a.gap(page, 9);
    LinearLayout area = a.stack(wide), left = a.stack(false), right = a.stack(false);
    a.flex(page, area);
    a.put(left, overview, W, H);
    a.put(overview, a.label("正在读取本机记录…"), W, H);
    a.gap(left, 10);
    if (wide) {
      a.put(area, a.scroll(left), Math.min(320, (a.widthDp() - 132) * 2 / 5), W);
      a.gap(area, 20);
      a.equal(area, right, W);
    } else {
      a.put(area, left, W, H);
      a.flex(area, right);
    }
    strip.setHorizontalScrollBarEnabled(false);
    strip.addView(filters);
    a.put(right, strip, W, H);
    a.flex(right, results);
    File recording = a.cam.writingSegment();
    StorageJobs.submit(
        () -> {
          try {
            StorageJobs.Snapshot snapshot = new StorageJobs.Snapshot(a);
            for (int i = snapshot.items.size() - 1; i >= 0; i--) {
              Retention.Item f = snapshot.items.get(i);
              if (f.bytes > 0
                  && !CaptureOutput.active(f.file)
                  && !f.file.equals(recording)
                  && !f.file.equals(RecordingService.writing)) records.add(f);
            }
            deliver(
                () -> {
                  overview(snapshot);
                  select(state.filter);
                });
          } catch (IOException | RuntimeException failure) {
            deliver(
                () -> {
                  overview.removeAllViews();
                  a.put(
                      overview,
                      a.button(
                          "读取失败，重试",
                          REFRESH,
                          SOFT,
                          TEXT,
                          () -> new ArchivePanel(a, host, state).show()),
                      W,
                      52);
                });
          }
        });
  }

  private void deliver(Runnable result) {
    // Rotation and cold restoration can finish a fast scan before the first window traversal.
    // Queue it on the host from the UI thread, then reject stale page instances at delivery.
    a.ui.post(
        () -> {
          if (a.isDestroyed() || page.getParent() != host) return;
          if (host.isAttachedToWindow()) result.run();
          else
            host.post(
                () -> {
                  if (current()) result.run();
                });
        });
  }

  private boolean current() {
    return !a.isDestroyed() && page.getParent() == host && host.isAttachedToWindow();
  }

  private String size(long bytes) {
    return Formatter.formatShortFileSize(a, bytes);
  }

  private void overview(StorageJobs.Snapshot snapshot) {
    overview.removeAllViews();
    LinearLayout head = a.stack(true);
    boolean enabled = StorageJobs.rule(a).enabled();
    String storage = size(snapshot.total), free = size(snapshot.free);
    a.put(head, a.icon(DISK, MINT), 22, 22);
    a.gap(head, 9);
    a.flex(head, a.text("存储空间", 16, TEXT, true));
    if (!large && (!wide || a.widthDp() >= 820))
      a.put(
          head,
          a.badge(enabled ? "自动清理" : "手动管理", enabled ? MINT : DIM, enabled ? JADE : SOFT),
          H,
          H);
    a.gap(head, 5);
    a.put(head, a.icon(RIGHT, DIM), 18, 18);
    a.put(overview, head, W, H);
    a.gap(overview, 12);
    UsageChart chart = new UsageChart(a, snapshot, false);
    chart.setBackground(a.box(LINE, 4));
    chart.setClipToOutline(true);
    a.put(overview, chart, W, 6);
    a.gap(overview, 10);
    String summary = records.size() + " 条  ·  " + storage + "    可用 " + free;
    a.put(overview, a.label(summary), W, H);
    a.tap(overview, CARD, 19, () -> a.startActivity(new Intent(a, StorageActivity.class)));
    overview.setContentDescription("存储空间，" + summary + "，自动清理" + (enabled ? "已开启" : "已关闭"));
    if (wide) {
      a.gap(overview, 13);
      a.line(overview);
      a.gap(overview, 12);
      a.put(overview, a.label(enabled ? "已启用自动清理，轻点查看规则" : "自动清理已关闭，轻点管理空间"), W, H);
      a.gap(overview, 8);
      a.put(overview, count, W, H);
    }
  }

  static boolean matches(File file, int filter) {
    return switch (filter) {
      case 1 -> Library.event(file);
      case 2 -> !Library.video(file);
      case 3 -> Library.video(file);
      case 4 -> LoopStore.segment(file);
      case 5 -> LoopStore.continuous(file);
      case 6 -> LoopStore.protectedClip(file);
      case 7 -> Vault.sealed(file);
      default -> true;
    };
  }

  private void select(int filter) {
    if (filter != state.filter) {
      state.first = state.offset = 0;
      state.anchor = null;
    }
    state.filter = filter;
    list = null;
    filters.removeAllViews();
    results.removeAllViews();
    for (int i = 0; i < FILTERS.length; i++) {
      int index = i;
      boolean on = i == filter;
      LinearLayout target = a.stack(false);
      target.setGravity(Gravity.CENTER);
      TextView chip = a.text(FILTERS[i], 14, on ? DARK : DIM, true);
      a.pad(chip, 15, 8);
      chip.setBackground(a.box(on ? MINT : CARD, 20));
      a.put(target, chip, H, H);
      a.tap(
          target,
          0,
          24,
          () -> {
            if (index != state.filter) select(index);
          });
      target.setSelected(on);
      target.setContentDescription(FILTERS[i]);
      if (i > 0) a.gap(filters, 7);
      a.put(filters, target, H, a.fontHeight(48));
      if (on)
        target.post(
            () -> {
              if (target.getParent() == filters)
                strip.scrollTo(
                    Math.max(0, target.getLeft() - (strip.getWidth() - target.getWidth()) / 2), 0);
            });
    }
    List<Retention.Item> items = new ArrayList<>();
    int pos = state.first;
    for (Retention.Item f : records)
      if (matches(f.file, filter)) {
        if (f.file.getName().equals(state.anchor)) pos = items.size();
        items.add(f);
      }
    count.setText(a.getString(R.string.archive_count, FILTERS[filter], items.size()));
    if (items.isEmpty()) {
      LinearLayout empty = a.stack(false);
      empty.setGravity(Gravity.CENTER);
      a.pad(empty, 18, 16);
      a.put(empty, a.icon(filter == 7 ? LOCK : ARCHIVE, MINT), 36, 36);
      a.gap(empty, 14);
      a.put(
          empty,
          a.text(filter == 0 ? "还没有记录" : "暂无" + FILTERS[filter] + "记录", 18, TEXT, true),
          H,
          H);
      a.gap(empty, 9);
      TextView tip =
          a.label(
              switch (filter) {
                case 6 -> "打开循环或持续录像，点盾牌图标即可保护片段。";
                case 7 -> "在拍摄设置中启用本机加密，之后拍摄的文件会出现在这里。";
                case 1 -> "开启移动或人形侦测，触发的记录会出现在这里。";
                default -> "在取景页开始拍摄，保存后即可回看。";
              });
      tip.setGravity(Gravity.CENTER);
      a.put(empty, tip, W, H);
      if (!records.isEmpty()) {
        a.gap(empty, 17);
        a.put(empty, a.button("查看全部", null, SOFT, MINT, () -> select(0)), H, a.fontHeight(48));
      }
      ScrollView scroll = a.scroll(empty);
      scroll.setFillViewport(true);
      results.addView(scroll);
      return;
    }
    ListView rows = new ListView(a);
    list = rows;
    results.addView(rows);
    rows.setDivider(null);
    rows.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
    rows.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return items.size();
          }

          public Retention.Item getItem(int n) {
            return items.get(n);
          }

          public long getItemId(int n) {
            return n;
          }

          public View getView(int n, View recycled, ViewGroup parent) {
            Row row = recycled instanceof Row r ? r : new Row();
            Retention.Item item = items.get(n);
            LocalDateTime time = local(item);
            row.bind(
                item,
                time,
                n == 0 || !local(items.get(n - 1)).toLocalDate().equals(time.toLocalDate()));
            return row;
          }
        });
    rows.setOnItemClickListener(
        (parent, row, n, id) ->
            a.startActivity(
                new Intent(a, PlayerActivity.class).putExtra("file", items.get(n).file.getName())));
    rows.setSelectionFromTop(Math.max(0, Math.min(items.size() - 1, pos)), state.offset);
    rows.setOnScrollListener(
        new AbsListView.OnScrollListener() {
          public void onScrollStateChanged(AbsListView v, int mode) {}

          public void onScroll(AbsListView v, int first, int visible, int total) {
            if (v != list
                || !current()
                || visible == 0
                || first >= items.size()
                || v.getChildAt(0) == null) return;
            state.first = first;
            state.anchor = items.get(first).file.getName();
            state.offset = v.getChildAt(0).getTop();
          }
        });
  }

  private LocalDateTime local(Retention.Item f) {
    return Instant.ofEpochMilli(f.modified).atZone(zone).toLocalDateTime();
  }

  private final class Row extends LinearLayout {
    final TextView date = a.caption("", DIM),
        name = a.text("", 16, TEXT, true),
        meta = a.label(""),
        duration = a.badge("", TEXT, 0xce071216);
    final ImageView thumb = new ImageView(a);
    final FrameLayout frame = new FrameLayout(a);
    final Glyph placeholder = a.icon(VIDEO, DIM),
        lock = a.icon(LOCK, MINT),
        photo = a.icon(PHOTO, DIM);
    volatile Retention.Item bound;
    private volatile boolean attached;

    @Override
    protected void onAttachedToWindow() {
      super.onAttachedToWindow();
      attached = true;
    }

    @Override
    protected void onDetachedFromWindow() {
      attached = false;
      super.onDetachedFromWindow();
    }

    Row() {
      super(a);
      setOrientation(VERTICAL);
      a.pad(date, 2, 10);
      a.put(this, date, W, H);
      LinearLayout row = a.stack(true);
      a.pad(row, 12, 11);
      row.setBackground(a.box(CARD, 17));
      row.setDuplicateParentStateEnabled(true);
      android.util.TypedValue ripple = new android.util.TypedValue();
      a.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
      row.setForeground(a.getDrawable(ripple.resourceId));
      frame.setClipToOutline(true);
      thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
      a.layer(frame, placeholder, 25, 25, Gravity.CENTER, 0);
      a.layer(frame, photo, 25, 25, Gravity.CENTER, 0);
      a.layer(frame, lock, 25, 25, Gravity.CENTER, 0);
      a.layer(frame, thumb, W, W, Gravity.CENTER, 0);
      a.pad(duration, 5, 2);
      a.layer(frame, duration, H, H, Gravity.BOTTOM | Gravity.END, 4);
      a.put(row, frame, large ? 62 : 88, 64);
      a.gap(row, 13);
      LinearLayout desc = a.stack(false);
      a.put(desc, name, W, H);
      a.gap(desc, 6);
      a.put(desc, meta, W, H);
      a.flex(row, desc);
      a.put(row, a.icon(RIGHT, DIM), 18, 18);
      a.put(this, row, W, H);
      a.gap(this, 9);
    }

    void bind(Retention.Item item, LocalDateTime time, boolean group) {
      bound = item;
      LocalDate day = time.toLocalDate();
      date.setVisibility(group ? VISIBLE : GONE);
      if (group)
        date.setText(
            day.equals(today) ? "今天" : day.equals(today.minusDays(1)) ? "昨天" : day.format(DAY));
      File f = item.file;
      boolean sealed = Vault.sealed(f), video = Library.video(f);
      String label = item.kind == Retention.Kind.INCOMPLETE ? "未完成片段" : Library.kind(f);
      name.setText(label);
      name.setTextColor(Library.event(f) ? MINT : LoopStore.protectedClip(f) ? AMBER : TEXT);
      meta.setText(a.getString(R.string.archive_meta, time.format(TIME), size(item.bytes)));
      setContentDescription(
          (sealed ? "加密，" : "") + label + "，" + day.format(DAY) + "，" + meta.getText());
      thumb.setImageDrawable(null);
      frame.setBackground(a.box(sealed ? JADE : SOFT, 11));
      placeholder.setVisibility(!sealed && video ? VISIBLE : GONE);
      photo.setVisibility(!sealed && !video ? VISIBLE : GONE);
      lock.setVisibility(sealed ? VISIBLE : GONE);
      duration.setVisibility(GONE);
      if (sealed || item.kind == Retention.Kind.INCOMPLETE) return;
      String key = f.getName() + ":" + item.modified + ":" + item.bytes;
      Preview cached = state.thumbnails.get(key);
      if (cached != null) {
        display(cached);
        return;
      }
      post(
          () -> {
            if (bound != item || !current() || !isAttachedToWindow()) return;
            a.io.execute(
                () -> {
                  if (bound != item || !attached) return;
                  Preview hit = state.thumbnails.get(key);
                  if (hit != null) {
                    a.ui.post(
                        () -> {
                          if (bound == item && current()) display(hit);
                        });
                    return;
                  }
                  Preview result = Preview.read(f);
                  if (result == null) return;
                  state.thumbnails.put(key, result);
                  a.ui.post(
                      () -> {
                        if (bound == item && current()) display(result);
                      });
                });
          });
    }

    void display(Preview preview) {
      thumb.setImageBitmap(preview.image);
      if (!preview.length.isEmpty() && !large) {
        duration.setText(preview.length);
        duration.setVisibility(VISIBLE);
      }
    }
  }

  private static final class Preview {
    final Bitmap image;
    final String length;

    Preview(Bitmap image, String length) {
      this.image = image;
      this.length = length;
    }

    static Preview read(File file) {
      if (Vault.sealed(file)) return null;
      try {
        if (!Library.video(file)) {
          BitmapFactory.Options options = new BitmapFactory.Options();
          options.inJustDecodeBounds = true;
          BitmapFactory.decodeFile(file.getPath(), options);
          options.inSampleSize = 1;
          while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 600)
            options.inSampleSize *= 2;
          options.inJustDecodeBounds = false;
          Bitmap image = BitmapFactory.decodeFile(file.getPath(), options);
          return image == null ? null : new Preview(image, "");
        }
        // release() also works on Android 8 and 9, before the framework added close().
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
          m.setDataSource(file.getPath());
          String ms = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
          long seconds = ms == null ? 0 : Long.parseLong(ms) / 1000;
          String length = String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
          Bitmap image =
              Build.VERSION.SDK_INT >= 27
                  ? m.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 300)
                  : m.getFrameAtTime(0);
          if (image != null && Math.max(image.getWidth(), image.getHeight()) > 480) {
            float scale = 480f / Math.max(image.getWidth(), image.getHeight());
            image =
                Bitmap.createScaledBitmap(
                    image,
                    Math.max(1, Math.round(image.getWidth() * scale)),
                    Math.max(1, Math.round(image.getHeight() * scale)),
                    true);
          }
          return image == null ? null : new Preview(image, length);
        } finally {
          m.release();
        }
      } catch (IOException | RuntimeException unavailable) {
        return null;
      }
    }
  }
}
