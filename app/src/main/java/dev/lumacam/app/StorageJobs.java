package dev.lumacam.app;

import android.content.*;
import android.os.StatFs;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Serializes previews, count rotation, and opted-in retention without a permanent service. */
final class StorageJobs {
  private static final ExecutorService worker =
      Executors.newSingleThreadExecutor(r -> new Thread(r, "Luma archive"));

  static void submit(Runnable task) {
    worker.execute(task);
  }

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("retention", Context.MODE_PRIVATE);
  }

  static Retention.Rule rule(Context c) {
    return Retention.Rule.read(prefs(c).getString("rule", ""));
  }

  static void configure(Context c, Retention.Rule rule) {
    synchronized (LoopStore.class) {
      prefs(c).edit().putString("rule", rule.value()).apply();
    }
  }

  static long available(File dir) {
    return new StatFs(dir.getAbsolutePath()).getAvailableBytes();
  }

  static final class Snapshot {
    final List<Retention.Item> items;
    final long free, now;
    final long[] sizes = new long[Retention.Kind.values().length];
    final int[] counts = new int[sizes.length];
    long total, sealed;

    Snapshot(Context c) throws IOException {
      File folder = Library.folder(c);
      items = Retention.scan(folder);
      free = available(folder);
      now = System.currentTimeMillis();
      for (Retention.Item f : items) {
        total += f.bytes;
        sizes[f.kind.ordinal()] += f.bytes;
        counts[f.kind.ordinal()]++;
        if (Vault.sealed(f.file)) sealed += f.bytes;
      }
    }

    Retention.Plan plan(Retention.Rule r) {
      return new Retention.Plan(items, r, now, free);
    }
  }

  static Retention.Outcome execute(Context c, Retention.Plan plan, boolean automatic)
      throws IOException {
    File dir = Library.folder(c);
    Retention.Outcome result =
        Retention.apply(
            dir,
            plan,
            System.currentTimeMillis(),
            available(dir),
            () -> !automatic || rule(c).value().equals(plan.rule.value()));
    if (!result.changed || result.removed > 0) {
      prefs(c)
          .edit()
          .putLong("when", System.currentTimeMillis())
          .putInt("removed", result.removed)
          .putLong("released", result.released)
          .putInt("skipped", result.skipped)
          .putBoolean("auto", automatic)
          .putBoolean("failed", false)
          .apply();
    }
    return result;
  }

  static void check(Context context) {
    check(context, null);
  }

  static void check(Context context, File newest) {
    if (!rule(context).enabled()) return;
    maintain(context, newest, 0, null);
  }

  static void maintain(Context context, File newest, int count, Runnable onRotationFailure) {
    Context c = context.getApplicationContext();
    String policy = rule(c).value();
    if (newest != null) LoopStore.hold(newest);
    submit(
        () -> {
          try {
            if (count > 0) {
              try {
                LoopStore.retain(newest, count);
              } catch (IOException | RuntimeException failed) {
                // A user may have already protected or removed this clip.
                if (newest.exists()) onRotationFailure.run();
                return;
              }
            }
            Retention.Rule r = rule(c);
            if (!r.enabled() || !r.value().equals(policy)) return;
            try {
              execute(c, new Snapshot(c).plan(r), true);
            } catch (IOException | RuntimeException failed) {
              prefs(c)
                  .edit()
                  .putLong("when", System.currentTimeMillis())
                  .putBoolean("failed", true)
                  .apply();
            }
          } finally {
            if (newest != null) LoopStore.release(newest);
          }
        });
  }
}
