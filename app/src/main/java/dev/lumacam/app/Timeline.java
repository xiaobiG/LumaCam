package dev.lumacam.app;

import java.io.File;
import java.time.*;
import java.util.*;

final class Timeline {
  static final class Entry {
    final LocalDateTime time;
    final boolean person;
    final long stamp;
    File picture, clip;

    Entry(long stamp, boolean person, ZoneId zone) {
      this.stamp = stamp;
      this.person = person;
      time = Instant.ofEpochMilli(stamp).atZone(zone).toLocalDateTime();
    }

    File primary() {
      return clip == null ? picture : clip;
    }
  }

  final NavigableMap<LocalDate, List<Entry>> days = new TreeMap<>(Comparator.reverseOrder());

  static long start(File file) {
    String name = file.getName();
    try {
      return Long.parseLong(name.substring(name.indexOf('_') + 1, name.indexOf('.')));
    } catch (RuntimeException invalid) {
      return file.lastModified();
    }
  }

  Timeline(Collection<File> items, ZoneId zone) {
    List<File> ordered = new ArrayList<>(items);
    ordered.sort(Comparator.comparingLong(Timeline::start).thenComparing(File::getName));
    ArrayList<Entry> entries = new ArrayList<>();
    for (File file : ordered) {
      String name = file.getName();
      boolean person = name.startsWith("person_"), motion = name.startsWith("motion_");
      if (!person && !motion) continue;
      long stamp = start(file);
      boolean video = name.endsWith(".lcv") || name.endsWith(".mp4");
      Entry last = entries.isEmpty() ? null : entries.get(entries.size() - 1);
      // The event photo and the immediately started clip represent one event.
      if (last == null
          || person != last.person
          || stamp - last.stamp > 3000
          || (video ? last.clip != null : last.picture != null)) {
        last = new Entry(stamp, person, zone);
        entries.add(last);
      }
      if (video) last.clip = file;
      else last.picture = file;
    }
    Collections.reverse(entries);
    for (Entry e : entries)
      days.computeIfAbsent(e.time.toLocalDate(), k -> new ArrayList<>()).add(e);
  }

  List<Entry> at(LocalDate date, int hour, int kind) {
    List<Entry> result = new ArrayList<>();
    for (Entry e : days.getOrDefault(date, Collections.emptyList())) {
      if ((hour < 0 || e.time.getHour() == hour) && (kind == 0 || e.person == (kind == 2)))
        result.add(e);
    }
    return result;
  }
}
