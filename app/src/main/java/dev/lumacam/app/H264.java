package dev.lumacam.app;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;

/** H.264 Annex B and length-prefixed AVC access units, RFC 6184 packetization-mode 1. */
final class H264 {
  static List<byte[]> split(byte[] bytes) {
    List<byte[]> result = new ArrayList<>();
    int at = 0;
    while (at + 4 <= bytes.length) {
      int n = ByteBuffer.wrap(bytes, at, 4).getInt();
      if (n < 1 || n > bytes.length - at - 4) break;
      result.add(Arrays.copyOfRange(bytes, at + 4, at + 4 + n));
      at += 4 + n;
    }
    if (at == bytes.length && !result.isEmpty()) return result;
    result.clear();
    int begin = -1;
    for (int i = 0; i + 2 < bytes.length; i++) {
      if (bytes[i] != 0 || bytes[i + 1] != 0 || bytes[i + 2] != 1) continue;
      int end = i;
      while (end > 0 && bytes[end - 1] == 0) end--;
      if (begin >= 0 && end > begin) result.add(Arrays.copyOfRange(bytes, begin, end));
      begin = i + 3;
      i += 2;
    }
    if (begin < 0) begin = 0;
    if (begin < bytes.length) result.add(Arrays.copyOfRange(bytes, begin, bytes.length));
    return result;
  }

  interface Sink {
    void write(byte[] data, boolean marker) throws IOException;
  }

  static void packetize(List<byte[]> units, Sink sink) throws IOException {
    for (int i = 0; i < units.size(); i++) {
      byte[] nal = units.get(i);
      boolean last = i == units.size() - 1;
      if (nal.length < 1) continue;
      if (nal.length <= 1200) {
        sink.write(nal, last);
        continue;
      }
      for (int offset = 1; offset < nal.length; offset += 1198) {
        int n = Math.min(1198, nal.length - offset);
        boolean end = offset + n == nal.length;
        byte[] chunk = new byte[n + 2];
        chunk[0] = (byte) ((nal[0] & 0xe0) | 28);
        chunk[1] = (byte) ((nal[0] & 31) | (offset == 1 ? 128 : 0) | (end ? 64 : 0));
        System.arraycopy(nal, offset, chunk, 2, n);
        sink.write(chunk, last && end);
      }
    }
  }

  static final class Access {
    final long ptsUs;
    final List<byte[]> units;
    final boolean key;

    Access(long ptsUs, List<byte[]> units, boolean key) {
      this.ptsUs = ptsUs;
      this.units = units;
      this.key = key;
    }
  }
}
