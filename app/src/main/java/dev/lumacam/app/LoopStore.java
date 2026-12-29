package dev.lumacam.app;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/**
 * The only automatic retention operation in the application. Newest file is kept even after clock
 * changes.
 */
final class LoopStore {
  static final int[] LENGTHS = {15, 60, 180, 300}, COUNTS = {3, 12, 30, 60};
  private static final Pattern SEGMENT = Pattern.compile("loop_[0-9]+\\.(mp4|lcv)");

  static boolean segment(File f) {
    return SEGMENT.matcher(f.getName()).matches();
  }

  static boolean pending(File file) {
    return file.getName().matches("pending_[0-9]+\\.(mp4|lcv)");
  }

  static boolean protectedClip(File f) {
    return f.getName().matches("keep_[0-9]+\\.(mp4|lcv)");
  }

  static File allocate(File folder) throws IOException {
    return allocate(folder, false);
  }

  static File allocate(File folder, boolean encrypted) throws IOException {
    String ext = encrypted ? ".lcv" : ".mp4";
    long id = System.currentTimeMillis();
    while (true) {
      File pending = new File(folder, "pending_" + id + ext);
      if (!new File(folder, "loop_" + id + ext).exists()
          && !new File(folder, "keep_" + id + ext).exists()
          && !pending.exists()) return pending;
      id++;
    }
  }

  static File publish(File pending) throws IOException {
    if (!pending(pending) || !pending.isFile() || pending.length() == 0)
      throw new IOException("No recording");
    File complete =
        new File(pending.getParentFile(), pending.getName().replace("pending_", "loop_"));
    Files.move(pending.toPath(), complete.toPath());
    return complete;
  }

  static File protect(File file) throws IOException {
    if (!segment(file) || !file.isFile()) throw new IOException("Not a loop clip");
    File locked = new File(file.getParentFile(), file.getName().replace("loop_", "keep_"));
    Files.move(file.toPath(), locked.toPath());
    return locked;
  }

  static int retain(File newest, int count) throws IOException {
    if (count < 1 || !segment(newest) || !newest.isFile() || newest.length() == 0)
      throw new IOException("No completed segment");
    File[] clips =
        newest
            .getParentFile()
            .listFiles(
                f ->
                    segment(f)
                        && !f.equals(newest)
                        && Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS));
    if (clips == null) throw new IOException("Cannot enumerate recordings");
    Arrays.sort(clips, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
    int remove = Math.max(0, clips.length - count + 1);
    for (int i = 0; i < remove; i++) Files.deleteIfExists(clips[i].toPath());
    return remove;
  }
}
