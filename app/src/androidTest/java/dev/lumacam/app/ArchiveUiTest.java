package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static dev.lumacam.app.TestViews.*;

import android.app.Instrumentation;
import android.content.*;
import android.content.pm.PackageManager;
import android.view.View;
import android.widget.FrameLayout;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.junit.*;

public class ArchiveUiTest {
  @Test
  public void fastScanBeforeWindowAttachmentStillShowsArchive() throws Exception {
    Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    Context c = inst.getTargetContext();
    Assume.assumeFalse(StorageJobs.rule(c).enabled());
    Assume.assumeTrue(
        c.checkSelfPermission(android.Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED);
    MainActivity main =
        (MainActivity)
            inst.startActivitySync(
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    try {
      AtomicReference<FrameLayout> detached = new AtomicReference<>();
      CountDownLatch scanned = new CountDownLatch(1);
      inst.runOnMainSync(
          () -> {
            FrameLayout host = new FrameLayout(main);
            detached.set(host);
            new ArchivePanel(main, host, new ArchivePanel.State()).show();
            // Enqueue behind the scan, but keep the content unattached until its result has
            // arrived.
            StorageJobs.submit(scanned::countDown);
          });
      assertThat(scanned.await(5, TimeUnit.SECONDS)).isTrue();
      inst.waitForIdleSync();
      inst.runOnMainSync(() -> main.root.addView(detached.get()));
      assertThat(
              waitFor(
                  inst,
                  main,
                  v -> v == detached.get() && find(v, chip -> button(chip, "全部")) != null,
                  3000))
          .isTrue();
    } finally {
      inst.runOnMainSync(main::finish);
    }
  }

  @Test
  public void filterSurvivesStorageVisitWithoutCameraPermissionOrRuleChanges() {
    Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    Context c = inst.getTargetContext();
    Assume.assumeFalse(StorageJobs.rule(c).enabled());
    Assume.assumeTrue(
        c.checkSelfPermission(android.Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED);
    MainActivity main =
        (MainActivity)
            inst.startActivitySync(
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    Instrumentation.ActivityMonitor monitor =
        inst.addMonitor(StorageActivity.class.getName(), null, false);
    try {
      inst.runOnMainSync(() -> find(main.root, v -> button(v, "回看")).performClick());
      Predicate<View> encrypted = v -> button(v, "加密");
      assertThat(waitFor(inst, main, encrypted, 5000)).isTrue();
      inst.runOnMainSync(() -> find(main.root, encrypted).performClick());
      assertThat(
              waitFor(
                  inst,
                  main,
                  v -> encrypted.test(v) && v.isSelected() && v.getHeight() >= main.dp(48),
                  3000))
          .isTrue();
      Predicate<View> storage = v -> String.valueOf(v.getContentDescription()).startsWith("存储空间，");
      inst.runOnMainSync(() -> find(main.root, storage).performClick());
      StorageActivity page = (StorageActivity) monitor.waitForActivityWithTimeout(6000);
      assertThat(page != null).isTrue();
      try {
        assertThat(waitFor(inst, page, v -> button(v, "启用自动清理"), 5000)).isTrue();
      } finally {
        inst.runOnMainSync(page::finish);
      }
      assertThat(
              waitFor(
                  inst,
                  main,
                  v -> encrypted.test(v) && v.isSelected() && main.hasWindowFocus(),
                  6000))
          .isTrue();
      assertThat(StorageJobs.rule(c).enabled()).isFalse();
      assertThat(c.checkSelfPermission(android.Manifest.permission.CAMERA))
          .isEqualTo(PackageManager.PERMISSION_DENIED);
    } finally {
      inst.removeMonitor(monitor);
      inst.runOnMainSync(main::finish);
    }
  }
}
