package dev.lumacam.app;

import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.nio.ByteBuffer;

final class ScanCode {
  static String read(ByteBuffer buffer, int width, int height, int stride, int pixelStride) {
    byte[] luminance = new byte[width * height];
    int base = buffer.position();
    for (int row = 0; row < height; row++) {
      int start = base + stride * row;
      for (int x = 0; x < width; x++)
        luminance[width * row + x] = buffer.get(start + x * pixelStride);
    }
    PlanarYUVLuminanceSource source =
        new PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false);
    try {
      return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    } catch (ReaderException ignored) {
      return null;
    }
  }
}
