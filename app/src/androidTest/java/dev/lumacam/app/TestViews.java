package dev.lumacam.app;

import android.app.Instrumentation;
import android.os.SystemClock;
import android.view.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/** Inspect a specific test control in memory. Do not dump views or pairing data. */
final class TestViews {
  static View find(View v, Predicate<View> matches) {
    if (v == null || v.getVisibility() != View.VISIBLE) return null;
    if (matches.test(v)) return v;
    if (v instanceof ViewGroup g)
      for (int i = 0; i < g.getChildCount(); i++) {
        View r = find(g.getChildAt(i), matches);
        if (r != null) return r;
      }
    return null;
  }

  static boolean button(View v, String s) {
    return s.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription());
  }

  static boolean waitFor(Instrumentation inst, Ui page, Predicate<View> matches, int ms) {
    AtomicBoolean ok = new AtomicBoolean();
    long end = SystemClock.elapsedRealtime() + ms;
    while (SystemClock.elapsedRealtime() < end) {
      inst.runOnMainSync(() -> ok.set(find(page.root, matches) != null));
      if (ok.get()) return true;
      SystemClock.sleep(100);
    }
    return false;
  }
}
