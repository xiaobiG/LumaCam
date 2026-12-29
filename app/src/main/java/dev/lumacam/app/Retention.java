package dev.lumacam.app;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Pattern;

/** Deterministic planner. Building a preview never touches file contents or deletes anything. */
final class Retention {
  static final long MIB = 1024L * 1024, GIB = 1024 * MIB, DAY = 86_400_000L;
  static final int[] DAYS = {0, 1, 3, 7, 14, 30, 90};
  static final int[] LIMITS = {0, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536};
  static final int[] RESERVES = {0, 512, 1024, 2048, 4096, 8192};

  static final class Rule {
    final boolean continuous;
    final int days, limit, reserve;

    Rule(boolean continuous, int days, int limit, int reserve) {
      this.continuous = continuous;
      this.days = checked(days, DAYS);
      this.limit = checked(limit, LIMITS);
      this.reserve = checked(reserve, RESERVES);
    }

    private static int checked(int value, int[] allowed) {
      for (int n : allowed) if (value == n) return value;
      throw new IllegalArgumentException("Unsupported retention value");
    }

    boolean enabled() {
      return days + limit + reserve > 0;
    }

    boolean includes(Item item) {
      return item.kind == Kind.LOOP || continuous && item.kind == Kind.CONTINUOUS;
    }

    String value() {
      return (continuous ? "both" : "loop") + "," + days + "," + limit + "," + reserve;
    }

    static Rule read(String s) {
      try {
        String[] fields = s.split(",", -1);
        if (fields.length == 4 && (fields[0].equals("both") || fields[0].equals("loop")))
          return new Rule(
              fields[0].equals("both"),
              Integer.parseInt(fields[1]),
              Integer.parseInt(fields[2]),
              Integer.parseInt(fields[3]));
      } catch (IllegalArgumentException ignored) {
      }
      return new Rule(false, 0, 0, 0);
    }
  }

  enum Kind {
    LOOP,
    CONTINUOUS,
    PROTECTED,
    EVENT,
    MANUAL,
    PHOTO,
    INCOMPLETE
  }

  static final class Item {
    final File file;
    final long bytes, modified;
    final Kind kind;
    final Object identity;
    final boolean busy;

    Item(File file, BasicFileAttributes attr, Kind kind, boolean busy) {
      this.file = file;
      this.kind = kind;
      this.busy = busy;
      bytes = attr.size();
      modified = attr.lastModifiedTime().toMillis();
      identity = attr.fileKey();
    }

    boolean same(Item next) {
      return next != null
          && file.equals(next.file)
          && kind == next.kind
          && bytes == next.bytes
          && modified == next.modified
          && Objects.equals(identity, next.identity);
    }
  }

  private static final Pattern EVENT =
      Pattern.compile("(motion|person)_[0-9]+\\.(jpg|mp4|lci|lcv)");
  private static final Pattern PHOTO = Pattern.compile("photo_[0-9]+\\.(jpg|lci)");
  private static final Pattern MANUAL = Pattern.compile("video_[0-9]+\\.(mp4|lcv)");

  static Kind kind(File f) {
    String s = f.getName();
    if (LoopStore.pending(f)) return Kind.INCOMPLETE;
    if (LoopStore.protectedClip(f)) return Kind.PROTECTED;
    if (LoopStore.segment(f)) return Kind.LOOP;
    if (LoopStore.continuous(f)) return Kind.CONTINUOUS;
    if (EVENT.matcher(s).matches()) return Kind.EVENT;
    if (PHOTO.matcher(s).matches()) return Kind.PHOTO;
    if (MANUAL.matcher(s).matches()) return Kind.MANUAL;
    return null;
  }

  static List<Item> scan(File folder) throws IOException {
    File[] files = folder.listFiles();
    if (files == null) throw new IOException("Cannot read archive");
    List<Item> items = new ArrayList<>();
    for (File f : files) {
      Kind k = kind(f);
      if (k == null) continue;
      try {
        BasicFileAttributes a =
            Files.readAttributes(f.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!a.isRegularFile()) continue;
        if (a.size() == 0 || (f.getName().endsWith(".lcv") && a.size() <= 104)) k = Kind.INCOMPLETE;
        items.add(new Item(f, a, k, LoopStore.inUse(f)));
      } catch (NoSuchFileException moved) {
        /* A recording finished during enumeration. */
      }
    }
    items.sort(
        Comparator.comparingLong((Item f) -> f.modified).thenComparing(f -> f.file.getName()));
    return items;
  }

  static final class Plan {
    final List<Item> candidates = new ArrayList<>();
    final Rule rule;
    long bytes, eligible, shortfall;
    int expired, overLimit, lowSpace;

    Plan(List<Item> items, Rule rule, long now, long free) {
      this.rule = rule;
      if (!rule.enabled()) return;
      EnumMap<Kind, Item> newest = new EnumMap<>(Kind.class);
      for (Item item : items)
        if (rule.includes(item)) {
          eligible += item.bytes;
          newest.put(item.kind, item);
        }
      long budget = rule.limit * MIB;
      long needed = rule.reserve == 0 || free < 0 ? 0 : Math.max(0, rule.reserve * MIB - free);
      for (Item item : items) {
        if (!rule.includes(item)
            || item.busy
            || item == newest.get(item.kind)
            || item.modified <= 0
            || item.modified > now) continue;
        if (rule.days > 0 && item.modified <= now - rule.days * DAY) expired++;
        else if (budget > 0 && eligible - bytes > budget) overLimit++;
        else if (bytes < needed) lowSpace++;
        else continue;
        candidates.add(item);
        bytes += item.bytes;
      }
      shortfall =
          Math.max(0, Math.max(needed - bytes, budget == 0 ? 0 : eligible - bytes - budget));
    }

    boolean matches(Plan other) {
      if (!rule.value().equals(other.rule.value()) || candidates.size() != other.candidates.size())
        return false;
      for (int i = 0; i < candidates.size(); i++)
        if (!candidates.get(i).same(other.candidates.get(i))) return false;
      return true;
    }
  }

  static final class Outcome {
    int removed, skipped;
    long released;
    boolean changed;
  }

  /**
   * Re-plan immediately before applying a confirmed preview. A changed batch needs a new preview.
   */
  static Outcome apply(
      File folder, Plan approved, long now, long free, java.util.function.BooleanSupplier allowed)
      throws IOException {
    Outcome out = new Outcome();
    if (!approved.rule.enabled() || approved.candidates.isEmpty()) return out;
    Plan latest = new Plan(scan(folder), approved.rule, now, free);
    if (!latest.matches(approved)) {
      out.changed = true;
      return out;
    }
    for (Item item : latest.candidates) {
      synchronized (LoopStore.class) {
        if (!allowed.getAsBoolean()) {
          out.changed = true;
          break;
        }
        try {
          BasicFileAttributes a =
              Files.readAttributes(
                  item.file.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
          if (!a.isRegularFile()
              || LoopStore.inUse(item.file)
              || !item.same(new Item(item.file, a, kind(item.file), false))) {
            out.skipped++;
            continue;
          }
          Files.delete(item.file.toPath());
          out.removed++;
          out.released += item.bytes;
        } catch (IOException | SecurityException error) {
          out.skipped++;
        }
      }
    }
    return out;
  }
}
