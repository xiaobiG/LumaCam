package dev.lumacam.app;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Random;

/** Illustration only used when no camera is open. */
final class Scenery extends View {
  Scenery(Context context) {
    super(context);
  }

  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Random rng = new Random(89);

  private void sky(Canvas c, float w, float h, int a, int b, int d, float at) {
    p.setShader(
        new LinearGradient(
            0, 0, 0, h, new int[] {a, b, d}, new float[] {0, at, 1}, Shader.TileMode.CLAMP));
    c.drawRect(0, 0, w, h, p);
    p.setShader(null);
  }

  private void pine(Canvas c, float x, float base, float h) {
    Path tree = new Path();
    tree.moveTo(x, base - h);
    for (int j = 0; j < 4; j++) {
      float y = base - h + (.34f + j * .21f) * h;
      tree.lineTo(x - h * (.09f + j * .036f), y);
      tree.lineTo(x - h * (.025f + j * .029f), y - .055f * h);
    }
    tree.lineTo(x, base);
    tree.lineTo(x + h * .05f, base - .09f * h);
    for (int j = 3; j >= 0; j--) {
      float y = base - h + (.34f + j * .21f) * h;
      tree.lineTo(x + h * (.09f + j * .036f), y);
      tree.lineTo(x + h * (.025f + j * .029f), y - .055f * h);
    }
    tree.close();
    c.drawPath(tree, p);
  }

  private Bitmap scene;

  @Override
  protected void onSizeChanged(int width, int height, int oldW, int oldH) {
    super.onSizeChanged(width, height, oldW, oldH);
    if (width <= 0 || height <= 0) return;
    float scale = Math.min(1f, 1400f / Math.max(width, height));
    scene =
        Bitmap.createBitmap(
            Math.max(1, Math.round(width * scale)),
            Math.max(1, Math.round(height * scale)),
            Bitmap.Config.ARGB_8888);
    Canvas canvas = new Canvas(scene);
    canvas.scale(scale, scale);
    render(canvas);
  }

  private final Rect dst = new Rect();

  @Override
  protected void onDraw(Canvas c) {
    if (scene != null) {
      dst.set(0, 0, getWidth(), getHeight());
      c.drawBitmap(scene, null, dst, null);
    }
  }

  private void render(Canvas c) {
    float w = getWidth(), h = getHeight(), unit = Math.min(w, h);
    rng.setSeed(89);
    sky(c, w, h, 0xff122837, 0xff498d90, 0xffedecb1, .59f);
    p.setColor(0xddffffff);
    for (int i = 0; i < 80; i++)
      c.drawCircle(
          rng.nextFloat() * w,
          rng.nextFloat() * .38f * h,
          .3f + rng.nextFloat() * unit * .0017f,
          p);
    float x = w * .61f, y = h * .188f;
    p.setShader(
        new RadialGradient(x, y, unit * .36f, 0x99fffbb6, 0x00fffab1, Shader.TileMode.CLAMP));
    c.drawCircle(x, y, unit * .36f, p);
    p.setShader(null);
    p.setColor(0xfffff8cf);
    c.drawCircle(x, y, unit * .083f, p);
    // Swifts silhouetted against the dawn sky.
    for (int i = 0; i < 3; i++) {
      float bx = (.23f + i * .056f) * w, by = (i == 1 ? .16f : i == 2 ? .184f : .205f) * h;
      float r = (i == 1 ? .023f : .017f) * unit;
      Path bird = new Path();
      bird.moveTo(bx - r, by - r * .24f);
      bird.quadTo(bx - r * .3f, by - r * .27f, bx, by + r * .15f);
      bird.quadTo(bx + r * .38f, by - r * .53f, bx + r, by - r * .44f);
      bird.quadTo(bx + r * .40f, by - r * .33f, bx, by + r * .42f);
      bird.quadTo(bx - r * .4f, by - r * .13f, bx - r, by - r * .24f);
      p.setColor(0xff193c48);
      c.drawPath(bird, p);
    }
    float horizon = .515f * h;
    int[] colors = {0xff56918c, 0xff3b756f, 0xff225b5b, 0xff133d41};
    for (int layer = 0; layer < 4; layer++) {
      p.setColor(colors[layer]);
      Path path = new Path();
      path.moveTo(0, horizon);
      for (int j = 0; j <= 72; j++) {
        float r = j / 72f;
        float top =
            h
                * (.32f
                    + layer * .056f
                    - .068f * Math.abs(r - .5f) * 2
                    + .031f * (float) Math.sin(r * 11 + layer * 1.7f)
                    + .012f * (float) Math.sin(r * 31 + layer)
                    + rng.nextFloat() * .009f);
        path.lineTo(r * w, top);
        if (layer == 3 && Math.abs(r - .46f) > .22f)
          pine(c, r * w, top + h * .016f, h * (rng.nextFloat() * .043f + .035f));
      }
      path.lineTo(w, horizon);
      path.close();
      c.drawPath(path, p);
    }
    c.save();
    c.translate(0, horizon);
    sky(c, w, h - horizon, 0xff77b8a8, 0xff23545a, 0xff0b1d25, .42f);
    c.restore();
    for (int i = 0; i < 155; i++) {
      float f = rng.nextFloat(), b = horizon + f * h * .24f;
      float a = x + (rng.nextFloat() - .5f) * unit * (.2f + f * .3f);
      p.setColor(0x50fff6c4);
      p.setStrokeWidth(1 + f * 3);
      c.drawLine(a, b, a + rng.nextFloat() * unit * .07f, b, p);
    }
    // A small hand-drawn skiff, with an amber reflection in the ripples.
    c.save();
    c.translate(w * .393f, h * .60f);
    c.scale(unit / 320, unit / 320);
    p.setColor(0xff102d34);
    Path hull = new Path();
    hull.moveTo(-17, -4);
    hull.quadTo(0, -1, 16, -5);
    hull.lineTo(12, 0);
    hull.lineTo(-11, 0);
    hull.close();
    c.drawPath(hull, p);
    p.setStrokeWidth(1.15f);
    c.drawLine(-10, -3, -10, -14, p);
    c.drawLine(-10, -14, -6, -14, p);
    c.drawLine(-6, -14, -6, -10, p);
    p.setShader(new RadialGradient(-6, -9, 14, 0xbbffb65f, 0x00ffe18e, Shader.TileMode.CLAMP));
    c.drawCircle(-6, -9, 14, p);
    p.setShader(null);
    p.setColor(0xffffec98);
    c.drawCircle(-6, -9, 1.9f, p);
    for (int i = 0; i < 8; i++) {
      p.setColor(Color.argb(185 - i * 20, 255, 209, 134));
      c.drawLine(-8 - (i % 3), 3 + 2 * i, -4 + (i % 4), 3 + 2 * i, p);
    }
    c.restore();
    for (int layer = 0; layer < 2; layer++) {
      p.setColor(layer == 0 ? 0xff123335 : 0xff0e2429);
      Path bank = new Path();
      bank.moveTo(0, h);
      for (int j = 0; j <= 90; j++) {
        float f = j / 90f, e = Math.abs(f - .5f) * 2;
        float b = h * (.775f - .22f * e + .106f * layer + .014f * (float) Math.sin(f * 12 + layer));
        bank.lineTo(f * w, b);
        if (e > .38f) pine(c, f * w, b + h * .03f, h * e * (.08f + rng.nextFloat() * .18f));
      }
      bank.lineTo(w, h);
      bank.close();
      c.drawPath(bank, p);
    }
    p.setShader(
        new LinearGradient(0, h * .66f, 0, h, 0x000e181d, 0xee0d171c, Shader.TileMode.CLAMP));
    c.drawRect(0, h * .66f, w, h, p);
    p.setShader(null);
    p.setColor(0xff0b1c23);
    for (int i = 0; i < 32; i++) {
      float f = rng.nextFloat();
      pine(c, w * f, h * 1.01f, h * (.035f + Math.abs(.5f - f) * rng.nextFloat() * .54f));
    }
    p.setColor(0x7ec9fbee);
    p.setStrokeWidth(unit * .0035f);
    for (int corner = 0; corner < 4; corner++) {
      float dx = (corner & 1) == 0 ? 1 : -1, dy = corner < 2 ? 1 : -1;
      float left = (dx > 0 ? 0 : w) + dx * unit * .075f, top = (dy > 0 ? 0 : h) + dy * unit * .075f;
      c.drawLine(left, top, left + dx * unit * .054f, top, p);
      c.drawLine(left, top, left, top + dy * unit * .054f, p);
    }
  }
}
