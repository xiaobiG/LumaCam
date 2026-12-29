package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.net.Uri;
import android.system.Os;
import androidx.media3.datasource.DataSpec;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.junit.Test;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class VaultAndroidTest {
  @Test
  public void proxyBackpatchKeystoreAndMediaSeek() throws Exception {
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    File dir = Files.createTempDirectory(context.getCacheDir().toPath(), "vault").toFile();
    File pending = LoopStore.allocate(dir, true);
    Vault.master(true);
    byte[] bytes = new byte[VaultFile.BLOCK * 2 + 45];
    new Random(73).nextBytes(bytes);
    byte[] patch = {2, 3, 5, 7, 11, 13, 17};
    try {
      try (Vault.Sink sink = new Vault.Sink(context, pending)) {
        FileDescriptor fd = sink.descriptor.getFileDescriptor();
        int written = 0;
        while (written < bytes.length) {
          int n = Os.write(fd, bytes, written, bytes.length - written);
          assertThat(n).isGreaterThan(0);
          written += n;
        }
        int at = VaultFile.BLOCK - 3;
        assertThat(Os.pwrite(fd, patch, 0, patch.length, at)).isEqualTo(patch.length);
        System.arraycopy(patch, 0, bytes, at, patch.length);
        Os.fsync(fd);
      }
      File complete = LoopStore.publish(pending);
      assertThat(Library.video(complete)).isTrue();
      File kept = LoopStore.protect(complete);
      assertThat(LoopStore.protectedClip(kept)).isTrue();
      assertThat(Vault.sealed(kept)).isTrue();
      VaultSource media = new VaultSource(kept);
      try {
        int start = VaultFile.BLOCK - 5;
        DataSpec request =
            new DataSpec.Builder()
                .setUri(Uri.fromFile(kept))
                .setPosition(start)
                .setLength(21)
                .build();
        assertThat(media.open(request)).isEqualTo(21);
        byte[] out = new byte[28];
        assertThat(media.read(out, 2, 26)).isEqualTo(21);
        assertThat(Arrays.copyOfRange(out, 2, 23))
            .isEqualTo(Arrays.copyOfRange(bytes, start, start + 21));
        assertThat(media.read(out, 0, 1)).isEqualTo(-1);
      } finally {
        media.close();
      }
      try (VaultFile reader = Vault.open(kept)) {
        byte[] decoded = new byte[bytes.length];
        assertThat(reader.read(0, decoded, 0, decoded.length)).isEqualTo(bytes.length);
        assertThat(decoded).isEqualTo(bytes);
      }
    } finally {
      for (File f : Objects.requireNonNull(dir.listFiles())) Files.delete(f.toPath());
      Files.delete(dir.toPath());
    }
  }
}
