package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.app.Instrumentation;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Predicate;
import org.junit.Assume;
import org.junit.Test;

/** Isolated AVD. Do not log the service record, UI hierarchy, pairing code or certificate. */
public class NearbyUiTest {
  private static View find(View v, Predicate<View> matches) {
    if (v == null || v.getVisibility() != View.VISIBLE) return null;
    if (matches.test(v)) return v;
    if (v instanceof ViewGroup g)
      for (int i = 0; i < g.getChildCount(); i++) {
        View r = find(g.getChildAt(i), matches);
        if (r != null) return r;
      }
    return null;
  }

  private static boolean button(View v, String s) {
    return s.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription());
  }

  private static boolean waitFor(Instrumentation inst, Ui page, Predicate<View> matches, int ms) {
    AtomicBoolean ok = new AtomicBoolean();
    long end = SystemClock.elapsedRealtime() + ms;
    while (SystemClock.elapsedRealtime() < end) {
      inst.runOnMainSync(() -> ok.set(find(page.root, matches) != null));
      if (ok.get()) return true;
      SystemClock.sleep(100);
    }
    return false;
  }

  @Test
  public void browseVerifyThenViewWithoutCamera() throws Exception {
    Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    Context c = inst.getTargetContext();
    Assume.assumeTrue(
        c.checkSelfPermission(android.Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED);
    Assume.assumeFalse(StorageJobs.rule(c).enabled());
    Nearby.Beacon beacon = new Nearby(c).new Beacon();
    CountDownLatch registered = new CountDownLatch(1);
    try (StreamServer server = LocalTls.start(c, LocalTls.address(c))) {
      MainActivity main =
          (MainActivity)
              inst.startActivitySync(
                  new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      Instrumentation.ActivityMonitor monitor =
          inst.addMonitor(LinkActivity.class.getName(), null, false);
      try {
        inst.runOnMainSync(() -> beacon.start(server, registered::countDown));
        assertThat(registered.await(12, TimeUnit.SECONDS)).isTrue();
        inst.runOnMainSync(() -> find(main.root, v -> button(v, "设备")).performClick());
        Predicate<View> row =
            v -> v instanceof TextView t && beacon.name.contentEquals(t.getText());
        assertThat(waitFor(inst, main, row, 13000)).isTrue();
        inst.runOnMainSync(
            () -> {
              View item = find(main.root, row);
              while (!item.isClickable()) item = (View) item.getParent();
              item.performClick();
            });
        LinkActivity link = (LinkActivity) monitor.waitForActivityWithTimeout(7000);
        assertThat(link != null).isTrue();
        try {
          assertThat(waitFor(inst, link, v -> button(v, "标识一致，继续"), 3000)).isTrue();
          assertThat(server.pairing.count()).isEqualTo(0);
          Bitmap b = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888);
          b.eraseColor(Color.BLUE);
          ByteArrayOutputStream out = new ByteArrayOutputStream();
          b.compress(Bitmap.CompressFormat.JPEG, 90, out);
          b.recycle();
          server.publish(out.toByteArray());
          inst.runOnMainSync(
              () -> {
                assertThat(find(link.root, v -> v instanceof EditText) == null).isTrue();
                find(link.root, v -> button(v, "标识一致，继续")).performClick();
                EditText code = (EditText) find(link.root, v -> v instanceof EditText);
                code.setText(server.pairing.code());
                find(link.root, v -> button(v, "开始观看")).performClick();
              });
          assertThat(
                  waitFor(
                      inst, link, v -> v instanceof ImageView iv && iv.getDrawable() != null, 7000))
              .isTrue();
          assertThat(server.pairing.count()).isEqualTo(1);
        } finally {
          inst.runOnMainSync(link::finish);
        }
      } finally {
        inst.removeMonitor(monitor);
        inst.runOnMainSync(
            () -> {
              main.finish();
              beacon.close();
            });
      }
    }
  }
}
