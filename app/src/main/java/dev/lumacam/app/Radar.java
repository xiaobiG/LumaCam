package dev.lumacam.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/** A quiet, time-bounded sweep during discovery, respecting disabled system animations. */
final class Radar extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF ring = new RectF(-43, -43, 43, 43);
  private final Shader sweep =
      new SweepGradient(
          0, 0, new int[] {0x007df0c7, 0x007df0c7, 0x527df0c7}, new float[] {0, .65f, 1});
  private boolean scanning;

  public Radar(Context context) {
    super(context);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  void scanning(boolean on) {
    scanning = on;
    invalidate();
  }

  protected void onDraw(Canvas canvas) {
    canvas.translate(getWidth() / 2f, getHeight() / 2f);
    float scale = Math.min(getWidth(), getHeight()) / 96f;
    canvas.scale(scale, scale);
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(1.2f);
    for (int r = 15; r <= 43; r += 14) {
      paint.setColor(r == 43 ? 0x487df0c7 : 0x657df0c7);
      canvas.drawCircle(0, 0, r, paint);
    }
    boolean motion = scanning && ValueAnimator.areAnimatorsEnabled();
    canvas.save();
    if (motion) canvas.rotate((SystemClock.uptimeMillis() % 3300) * 360f / 3300f);
    else canvas.rotate(-42);
    paint.setStyle(Paint.Style.FILL);
    paint.setShader(sweep);
    canvas.drawOval(ring, paint);
    paint.setShader(null);
    paint.setColor(Ui.MINT);
    canvas.drawLine(0, 0, 43, 0, paint);
    canvas.restore();
    paint.setColor(0x447df0c7);
    canvas.drawCircle(0, 0, 10, paint);
    paint.setColor(Ui.MINT);
    canvas.drawCircle(0, 0, 5, paint);
    canvas.drawCircle(-23, 18, 3.2f, paint);
    paint.setColor(Ui.SKY);
    canvas.drawCircle(10, -27, 3.8f, paint);
    if (motion && isShown()) postInvalidateOnAnimation();
  }
}
