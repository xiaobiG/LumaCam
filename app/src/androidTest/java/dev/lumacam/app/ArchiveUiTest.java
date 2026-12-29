package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static dev.lumacam.app.TestViews.*;

import android.app.Instrumentation;
import android.content.*;
import android.content.pm.PackageManager;
import android.view.View;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.function.Predicate;
import org.junit.*;

public class ArchiveUiTest {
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
