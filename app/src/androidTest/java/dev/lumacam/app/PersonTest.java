package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.graphics.*;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import org.junit.Test;

public class PersonTest {
  @Test
  public void cpuModelCanRunOffline() throws Exception {
    Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    Bitmap empty = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888);
    empty.eraseColor(Color.GRAY);
    try (PersonDetector detector = new PersonDetector(c)) {
      assertThat(detector.score(empty, false)).isLessThan(.35f);
      // Optional external validation fixture, never copied into the APK.
      File example = new File(c.getCacheDir(), "pose-fixture.jpg");
      if (example.isFile()) {
        Bitmap sample = BitmapFactory.decodeFile(example.toString());
        assertThat(sample).isNotNull();
        assertThat(detector.score(sample, false)).isAtLeast(.48f);
        sample.recycle();
      }
    } finally {
      empty.recycle();
    }
  }
}
