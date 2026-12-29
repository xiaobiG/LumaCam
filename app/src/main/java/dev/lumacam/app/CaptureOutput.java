package dev.lumacam.app;

import android.content.Context;
import androidx.camera.video.*;
import java.io.*;

/** Keep proxy descriptors alive until CameraX finishes its final MP4 header update. */
final class CaptureOutput {
  private static final java.util.Set<File> ACTIVE =
      java.util.concurrent.ConcurrentHashMap.newKeySet();

  static boolean active(File f) {
    return ACTIVE.contains(f);
  }

  private final Vault.Sink sink;
  private final File file;
  private final long bytes, ms;

  CaptureOutput(Context c, File file, long bytes, long ms) throws IOException {
    this.file = file;
    this.bytes = bytes;
    this.ms = ms;
    sink = Vault.sealed(file) ? new Vault.Sink(c, file) : null;
    ACTIVE.add(file);
  }

  PendingRecording prepare(Context c, Recorder recorder) {
    if (sink == null) {
      var b = new FileOutputOptions.Builder(file).setFileSizeLimit(bytes);
      if (ms > 0) b.setDurationLimitMillis(ms);
      return recorder.prepareRecording(c, b.build());
    }
    var b = new FileDescriptorOutputOptions.Builder(sink.descriptor).setFileSizeLimit(bytes);
    if (ms > 0) b.setDurationLimitMillis(ms);
    return recorder.prepareRecording(c, b.build());
  }

  boolean finish() {
    try {
      if (sink != null) {
        try {
          sink.close();
        } catch (IOException | RuntimeException failure) {
          return false;
        }
      }
      return true;
    } finally {
      ACTIVE.remove(file);
    }
  }
}
