package dev.lumacam.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Segment naming, protection and user-selected count rotation. Only finalized files can rotate. */
final class LoopStore {
  static final int[] LENGTHS = {15, 60, 180, 300}, COUNTS = {3, 12, 30, 60};
  private static final Pattern SEGMENT = Pattern.compile("loop_[0-9]+\\.(mp4|lcv)");

  private static final Pattern CONTINUOUS = Pattern.compile("continuous_[0-9]+\\.(mp4|lcv)");
  private static final Pattern PENDING = Pattern.compile("(pending|writing)_[0-9]+\\.(mp4|lcv)");
  private static final Pattern KEEP = Pattern.compile("keep_[0-9]+\\.(mp4|lcv)");

  private static final Map<File, Integer> readers = new HashMap<>();

  static synchronized void hold(File f) {
    readers.merge(f, 1, Integer::sum);
  }

  static synchronized void release(File f) {
    readers.computeIfPresent(f, (k, n) -> n == 1 ? null : n - 1);
  }

  static synchronized boolean inUse(File f) {
    return readers.containsKey(f);
  }

  static boolean continuous(File f) {
    return CONTINUOUS.matcher(f.getName()).matches();
  }

  static boolean segment(File f) {
    return SEGMENT.matcher(f.getName()).matches();
  }

  static boolean pending(File file) {
    return PENDING.matcher(file.getName()).matches();
  }

  static boolean protectedClip(File f) {
    return KEEP.matcher(f.getName()).matches();
  }

  static File allocate(File folder) throws IOException {
    return allocate(folder, false);
  }

  static File allocate(File folder, boolean encrypted) throws IOException {
    return allocate(folder, encrypted, false);
  }

  static File allocate(File folder, boolean encrypted, boolean continuous) throws IOException {
    String ext = encrypted ? ".lcv" : ".mp4";
    long id = System.currentTimeMillis();
    while (true) {
      File pending = new File(folder, (continuous ? "writing_" : "pending_") + id + ext);
      if (!new File(folder, (continuous ? "continuous_" : "loop_") + id + ext).exists()
          && !new File(folder, "keep_" + id + ext).exists()
          && !pending.exists()) return pending;
      id++;
    }
  }

  static synchronized File publish(File pending) throws IOException {
    if (!pending(pending) || !pending.isFile() || pending.length() == 0)
      throw new IOException("No recording");
    File complete =
        new File(
            pending.getParentFile(),
            pending.getName().replace("pending_", "loop_").replace("writing_", "continuous_"));
    Files.move(pending.toPath(), complete.toPath());
    return complete;
  }

  static synchronized File protect(File file) throws IOException {
    if ((!segment(file) && !continuous(file))
        || !Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Not a loop clip");
    File locked =
        new File(
            file.getParentFile(),
            file.getName().replace("loop_", "keep_").replace("continuous_", "keep_"));
    Files.move(file.toPath(), locked.toPath());
    return locked;
  }

  static boolean complete(File file) {
    return Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)
        && file.length() > (file.getName().endsWith(".lcv") ? 104 : 0);
  }

  static int retain(File newest, int count) throws IOException {
    if (count < 1 || !segment(newest) || !complete(newest))
      throw new IOException("No completed segment");
    File[] clips =
        newest.getParentFile().listFiles(f -> segment(f) && !f.equals(newest) && complete(f));
    if (clips == null) throw new IOException("Cannot enumerate recordings");
    Arrays.sort(clips, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
    int remove = Math.max(0, clips.length - count + 1);
    int deleted = 0;
    for (int i = 0; i < remove; i++)
      synchronized (LoopStore.class) {
        if (!inUse(clips[i]) && complete(clips[i]) && Files.deleteIfExists(clips[i].toPath()))
          deleted++;
      }
    return deleted;
  }
}
