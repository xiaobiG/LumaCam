package dev.lumacam.app;

import static dev.lumacam.app.Ui.*;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** The legend and each segment always share the same category and color. */
final class UsageChart extends View {
  static final String[] LABELS = {"循环录像", "持续录像", "已保护", "侦测事件", "普通录像", "照片", "未完成"};
  static final int[] COLORS = {MINT, SKY, AMBER, LILAC, 0xff6294b8, 0xffffa391, 0xff8c99a0};
  private final StorageJobs.Snapshot data;
  private final boolean ring;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF box = new RectF();

  public UsageChart(Context c) {
    this(c, null, false);
  }

  UsageChart(Context c, StorageJobs.Snapshot data, boolean ring) {
    super(c);
    this.data = data;
    this.ring = ring;
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight(), stroke = ring ? Math.min(w, h) * .094f : h;
    float radius = (Math.min(w, h) - stroke) / 2;
    box.set(w / 2 - radius, h / 2 - radius, w / 2 + radius, h / 2 + radius);
    paint.setStrokeWidth(stroke);
    paint.setStyle(Paint.Style.STROKE);
    paint.setColor(LINE);
    if (ring) canvas.drawOval(box, paint);
    else canvas.drawLine(0, h / 2, w, h / 2, paint);
    if (data == null || data.total == 0) return;
    float start = 0;
    for (int i = 0; i < data.sizes.length; i++) {
      if (data.sizes[i] == 0) continue;
      float amount = (float) data.sizes[i] / data.total;
      paint.setColor(COLORS[i]);
      if (ring) {
        float gap = amount == 1 ? 0 : Math.min(3, amount * 56);
        canvas.drawArc(box, -90 + start * 360 + gap / 2, amount * 360 - gap, false, paint);
      } else canvas.drawLine(start * w, h / 2, (start + amount) * w, h / 2, paint);
      start += amount;
    }
  }
}
