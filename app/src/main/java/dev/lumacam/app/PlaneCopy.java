package dev.lumacam.app;

import java.nio.ByteBuffer;

/** Camera and codec planes may be shared, padded, planar, or interleaved. */
final class PlaneCopy {
  private byte[] src = new byte[0], dst = new byte[0];

  void transfer(
      ByteBuffer from,
      int row,
      int pixel,
      int w,
      int h,
      int rotation,
      boolean mirror,
      ByteBuffer to,
      int pitch,
      int step) {
    int dw = rotation % 180 == 0 ? w : h, dh = rotation % 180 == 0 ? h : w;
    int in = (h - 1) * row + (w - 1) * pixel + 1, out = (dh - 1) * pitch + (dw - 1) * step + 1;
    if (src.length < in) src = new byte[in];
    if (dst.length < out) dst = new byte[out];
    ByteBuffer value = from.duplicate();
    value.rewind();
    value.get(src, 0, in);
    ByteBuffer target = to.duplicate();
    target.rewind();
    // Preserve the other chroma plane for shared NV12/NV21 buffers.
    if (step != 1) {
      target.get(dst, 0, out);
      target.rewind();
    }
    int start = 0, dx = 1, dy = pitch;
    switch (rotation) {
      case 0 -> {
        dx = step;
        dy = pitch;
      }
      case 90 -> {
        start = (h - 1) * step;
        dx = pitch;
        dy = -step;
      }
      case 180 -> {
        start = (h - 1) * pitch + (w - 1) * step;
        dx = -step;
        dy = -pitch;
      }
      case 270 -> {
        start = (w - 1) * pitch;
        dx = -pitch;
        dy = step;
      }
      default -> throw new IllegalArgumentException("Not a right angle");
    }
    if (mirror) {
      if (rotation % 180 == 0) {
        start += (w - 1) * dx;
        dx = -dx;
      } else {
        start += (h - 1) * dy;
        dy = -dy;
      }
    }
    for (int y = 0; y < h; y++) {
      int dest = start + y * dy, origin = y * row;
      for (int x = 0; x < w; x++, dest += dx, origin += pixel) dst[dest] = src[origin];
    }
    target.put(dst, 0, out);
  }
}
