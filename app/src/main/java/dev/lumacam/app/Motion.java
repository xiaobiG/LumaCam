package dev.lumacam.app;

import java.nio.ByteBuffer;

/** Sample only luma. Compare to a short baseline so slow motion survives two samples. */
final class Motion {
  static final int COLS = 40, ROWS = 30, N = COLS * ROWS;
  private final int[] samples = new int[N], reference = new int[N];
  private final int[] histogram = new int[511];
  private long last = -1, baselineAt, nextEvent;
  private int hits;
  private final boolean[] foreground = new boolean[N];
  private final int[] queue = new int[N];
  private int prevX = -1, prevY = -1;
  private int noise;
  private int mode = -1;
  int cluster;
  int percent;

  void reset() {
    last = -1;
    hits = percent = cluster = noise = 0;
    prevX = prevY = -1;
    mode = -1;
    nextEvent = 0;
  }

  boolean sample(
      ByteBuffer plane,
      int width,
      int height,
      int stride,
      int pixelStride,
      long now,
      int sensitivity,
      boolean central) {
    return sample(plane, width, height, stride, pixelStride, now, sensitivity, central, false);
  }

  boolean sample(
      ByteBuffer plane,
      int width,
      int height,
      int stride,
      int pixelStride,
      long now,
      int sensitivity,
      boolean central,
      boolean smart) {
    int config = sensitivity + (central ? 4 : 0) + (smart ? 8 : 0);
    if (mode != config) {
      long cooldown = nextEvent;
      reset();
      nextEvent = cooldown;
      mode = config;
    }
    int base = plane.position();
    for (int y = 0; y < ROWS; y++) {
      int row = base + (2 * y + 1) * height / (2 * ROWS) * stride;
      for (int x = 0; x < COLS; x++) {
        int col = (2 * x + 1) * width / (2 * COLS) * pixelStride;
        samples[y * COLS + x] = plane.get(row + col) & 255;
      }
    }
    boolean fresh = last < 0 || now - last > 1500;
    last = now;
    // Estimate common exposure change only within the selected region. A moving
    // object outside the frame guide must not shift the center's baseline.
    java.util.Arrays.fill(histogram, 0);
    int total = 0;
    for (int y = 0; y < ROWS; y++)
      for (int x = 0; x < COLS; x++) {
        if (central && (x < 10 || x >= 30 || y < 7 || y >= 23)) continue;
        int i = y * COLS + x;
        histogram[255 + samples[i] - reference[i]]++;
        total++;
      }
    int median = 0, below = 0;
    while (median < 510 && below + histogram[median] < total / 2) below += histogram[median++];
    int threshold = sensitivity == 2 ? 17 : sensitivity == 1 ? 24 : 32;
    if (smart && !fresh) {
      int quiet = histogram[median], spread = 0;
      while (quiet < total / 2 && spread < 48) {
        spread++;
        if (median >= spread) quiet += histogram[median - spread];
        if (median + spread < 511) quiet += histogram[median + spread];
      }
      noise = (3 * noise + spread) / 4;
      threshold = Math.max(threshold, Math.min(64, noise * 4 + 8));
    }
    int changed = 0;
    for (int d = 0; d < histogram.length; d++) {
      if (Math.abs(d - median) >= threshold) changed += histogram[d];
    }
    percent = fresh ? 0 : changed * 100 / total;
    boolean active = percent >= (sensitivity == 2 ? 3 : sensitivity == 1 ? 7 : 13);
    if (smart) {
      active = false;
      cluster = 0;
      if (!fresh) {
        for (int i = 0; i < N; i++) {
          int x = i % COLS, y = i / COLS;
          foreground[i] =
              (!central || x >= 10 && x < 30 && y >= 7 && y < 23)
                  && Math.abs(255 + samples[i] - reference[i] - median) >= threshold;
        }
        int biggest = 0, bx = 0, by = 0;
        // Four-connected components reject isolated hot pixels without allocating per frame.
        for (int i = 0; i < N; i++) {
          if (!foreground[i]) continue;
          int size = 1, xSum = 0, ySum = 0;
          queue[0] = i;
          foreground[i] = false;
          for (int j = 0; j < size; j++) {
            int k = queue[j], x = k % COLS, y = k / COLS;
            xSum += x;
            ySum += y;
            if (x > 0) size = enqueue(k - 1, size);
            if (x + 1 < COLS) size = enqueue(k + 1, size);
            if (y > 0) size = enqueue(k - COLS, size);
            if (y + 1 < ROWS) size = enqueue(k + COLS, size);
          }
          if (size > biggest) {
            biggest = size;
            bx = xSum / size;
            by = ySum / size;
          }
        }
        cluster = biggest * 100 / total;
        int min = Math.max(6, total * (sensitivity == 2 ? 1 : sensitivity == 1 ? 3 : 7) / 100);
        active = biggest >= min && percent < 78;
        if (prevX < 0 || Math.abs(prevX - bx) > 8 || Math.abs(prevY - by) > 6) hits = 0;
        prevX = active ? bx : -1;
        prevY = active ? by : -1;
      }
    }
    hits = active ? hits + 1 : 0;
    boolean event = hits >= 2 && now >= nextEvent;
    if (event) nextEvent = now + 12_000L;
    if (fresh || hits >= 2 || !active && now - baselineAt >= 500 || now - baselineAt > 1000) {
      System.arraycopy(samples, 0, reference, 0, N);
      baselineAt = now;
      hits = 0;
    }
    return event;
  }

  private int enqueue(int index, int size) {
    if (foreground[index]) {
      foreground[index] = false;
      queue[size++] = index;
    }
    return size;
  }
}
