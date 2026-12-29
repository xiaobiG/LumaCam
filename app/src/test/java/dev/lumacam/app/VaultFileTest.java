package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import java.io.*;
import java.util.Arrays;
import java.util.Random;
import javax.crypto.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class VaultFileTest {
  @Rule public final TemporaryFolder tmp = new TemporaryFolder();
  private File file;
  private SecretKey master;

  @Before
  public void prepare() throws Exception {
    file = new File(tmp.getRoot(), "recording.lcv");
    KeyGenerator g = KeyGenerator.getInstance("AES");
    g.init(256);
    master = g.generateKey();
  }

  @Test
  public void seeksAcrossChunksAndRewritesHeader() throws Exception {
    byte[] data = new byte[VaultFile.BLOCK * 3 + 105];
    new Random(12).nextBytes(data);
    try (VaultFile out = new VaultFile(file, master, true)) {
      out.write(0, data, data.length);
      out.sync();
      byte[] update = {1, 2, 3, 4, 5};
      out.write(8, update, 5);
      System.arraycopy(update, 0, data, 8, 5);
      out.write(65535, update, 5);
      System.arraycopy(update, 0, data, 65535, 5);
    }
    try (VaultFile in = new VaultFile(file, master, false)) {
      byte[] result = new byte[100];
      assertThat(in.read(65530, result, 0, 100)).isEqualTo(100);
      assertThat(result).isEqualTo(Arrays.copyOfRange(data, 65530, 65630));
      assertThat(in.read(data.length - 2, result, 0, 100)).isEqualTo(2);
      byte[] full = new byte[data.length];
      assertThat(in.read(0, full, 0, full.length)).isEqualTo(data.length);
      assertThat(full).isEqualTo(data);
    }
    assertThrows(IOException.class, () -> new VaultFile(file, master, true));
  }

  @Test
  public void wrongKeyModificationAndTruncationFail() throws Exception {
    try (VaultFile out = new VaultFile(file, master, true)) {
      out.write(0, new byte[600], 600);
    }
    SecretKey other = KeyGenerator.getInstance("AES").generateKey();
    assertThrows(IOException.class, () -> new VaultFile(file, other, false));
    try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
      f.seek(505);
      int b = f.read();
      f.seek(505);
      f.write(b ^ 1);
    }
    try (VaultFile in = new VaultFile(file, master, false)) {
      assertThrows(IOException.class, () -> in.read(0, new byte[10], 0, 10));
    }
    try (RandomAccessFile f = new RandomAccessFile(file, "rw")) {
      f.setLength(f.length() - 1);
    }
    assertThrows(IOException.class, () -> new VaultFile(file, master, false));
  }

  @Test
  public void sparseWritesAndUncommittedFile() throws Exception {
    try (VaultFile out = new VaultFile(file, master, true)) {
      out.write(70000, new byte[] {42}, 1);
      out.sync();
      assertThrows(IOException.class, () -> new VaultFile(file, master, false));
    }
    try (VaultFile in = new VaultFile(file, master, false)) {
      byte[] data = new byte[3];
      assertThat(in.read(69998, data, 0, 3)).isEqualTo(3);
      assertThat(data).isEqualTo(new byte[] {0, 0, 42});
    }
  }

  @Test
  public void presenceRequiresConfirmationAndRearmsAfterAbsence() {
    PersonGate gate = new PersonGate();
    assertThat(gate.sample(.8f, 1, 0)).isFalse();
    assertThat(gate.sample(.9f, 1, 600)).isTrue();
    for (int time = 1200; time < 15000; time += 600)
      assertThat(gate.sample(.9f, 1, time)).isFalse();
    assertThat(gate.sample(.1f, 1, 18500)).isFalse();
    assertThat(gate.sample(.8f, 1, 19100)).isFalse();
    assertThat(gate.sample(.9f, 1, 19700)).isTrue();
  }
}
