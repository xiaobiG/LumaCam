package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.*;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.file.Files;
import java.util.concurrent.*;
import org.junit.Test;

/** Exercise the real serial worker, isolated from the app's files and settings. */
public class ArchiveAndroidTest {
  private static final class Isolated extends ContextWrapper {
    final File root;

    Isolated(Context base) throws IOException {
      super(base);
      root = Files.createTempDirectory(base.getCacheDir().toPath(), "retention-").toFile();
    }

    @Override
    public Context getApplicationContext() {
      return this;
    }

    @Override
    public File getFilesDir() {
      return root;
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
      if (!name.equals("retention")) throw new AssertionError();
      return super.getSharedPreferences(root.getName(), mode);
    }

    File clip(String name, int days) throws IOException {
      File f = new File(Library.folder(this), name);
      Files.write(f.toPath(), new byte[256]);
      assertThat(f.setLastModified(System.currentTimeMillis() - Retention.DAY * days)).isTrue();
      return f;
    }
  }

  private void waitForWorker() throws InterruptedException {
    CountDownLatch done = new CountDownLatch(1);
    StorageJobs.submit(done::countDown);
    assertThat(done.await(8, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  public void changesRequireExplicitOptInAndOnlyAffectEligibleRecordings() throws Exception {
    Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
    Isolated c = new Isolated(base);
    File oldest = c.clip("loop_1.mp4", 10);
    File second = c.clip("loop_2.lcv", 8);
    c.clip("loop_3.mp4", 1);
    c.clip("keep_4.mp4", 18);
    c.clip("continuous_5.mp4", 16);
    c.clip("continuous_6.lcv", 1);
    c.clip("video_7.mp4", 40);
    c.clip("writing_8.lcv", 24);
    try {
      StorageJobs.check(c);
      waitForWorker();
      assertThat(new StorageJobs.Snapshot(c).items).hasSize(8);
      StorageJobs.configure(c, new Retention.Rule(false, 7, 0, 0));
      waitForWorker();
      assertThat(oldest.exists()).isTrue();
      LoopStore.hold(second);
      try {
        StorageJobs.check(c);
        waitForWorker();
        assertThat(oldest.exists()).isFalse();
        assertThat(second.exists()).isTrue();
      } finally {
        LoopStore.release(second);
      }
      assertThat(StorageJobs.prefs(c).getInt("removed", -1)).isEqualTo(1);
      StorageJobs.configure(c, new Retention.Rule(true, 7, 0, 0));
      StorageJobs.check(c);
      waitForWorker();
      assertThat(StorageJobs.prefs(c).getInt("removed", -1)).isEqualTo(2);
      assertThat(new StorageJobs.Snapshot(c).items).hasSize(5);
      c.clip("loop_9.mp4", 30);
      StorageJobs.configure(c, new Retention.Rule(false, 0, 0, 0));
      StorageJobs.check(c);
      waitForWorker();
      assertThat(new StorageJobs.Snapshot(c).items).hasSize(6);
    } finally {
      waitForWorker();
      base.deleteSharedPreferences(c.root.getName());
      File folder = Library.folder(c);
      for (File f : folder.listFiles()) Files.deleteIfExists(f.toPath());
      Files.delete(folder.toPath());
      Files.delete(c.root.toPath());
    }
  }
}
