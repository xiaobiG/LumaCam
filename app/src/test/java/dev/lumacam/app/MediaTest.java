package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class MediaTest {
  @Rule public final TemporaryFolder folder = new TemporaryFolder();

  @Test
  public void annexBAndFourByteSizes() {
    byte[] first = {103, 44, 53, 65}, second = {104, 31};
    for (byte[] source :
        new byte[][] {
          {0, 0, 0, 1, 103, 44, 53, 65, 0, 0, 1, 104, 31},
          {0, 0, 0, 4, 103, 44, 53, 65, 0, 0, 0, 2, 104, 31}
        }) {
      List<byte[]> units = H264.split(source);
      assertThat(units).hasSize(2);
      assertThat(units.get(0)).isEqualTo(first);
      assertThat(units.get(1)).isEqualTo(second);
    }
    assertThat(H264.split(new byte[0])).isEmpty();
    assertThat(H264.split(first).get(0)).isEqualTo(first);
  }

  @Test
  public void fragmentedIdrRecoversByteForByte() throws IOException {
    for (int size : new int[] {1201, 2397, 2398, 32000}) {
      byte[] frame = new byte[size];
      new Random(907).nextBytes(frame);
      frame[0] = 0x65;
      List<byte[]> payloads = new ArrayList<>();
      List<Boolean> end = new ArrayList<>();
      H264.packetize(
          Arrays.asList(new byte[] {103, 44}, frame),
          (payload, last) -> {
            payloads.add(payload);
            end.add(last);
          });
      assertThat(payloads.get(0)).isEqualTo(new byte[] {103, 44});
      assertThat(end.indexOf(true)).isEqualTo(payloads.size() - 1);
      ByteArrayOutputStream restored = new ByteArrayOutputStream();
      for (int index = 1; index < payloads.size(); index++) {
        byte[] part = payloads.get(index);
        assertThat(part.length).isAtMost(1200);
        assertThat(part[0] & 31).isEqualTo(28);
        assertThat((part[1] & 128) != 0).isEqualTo(index == 1);
        assertThat((part[1] & 64) != 0).isEqualTo(index == payloads.size() - 1);
        if (index == 1) restored.write((part[0] & 224) | (part[1] & 31));
        restored.write(part, 2, part.length - 2);
      }
      assertThat(restored.toByteArray()).isEqualTo(frame);
    }
  }

  @Test
  public void yuvRotationWithChromaPaddingAndMirroring() {
    byte[] input = {1, 0, 2, 0, 3, 0, 0, 0, 4, 0, 5, 0, 6};
    byte[][] copies = {
      {1, 2, 3, 4, 5, 6}, {4, 1, 5, 2, 6, 3}, {6, 5, 4, 3, 2, 1}, {3, 6, 2, 5, 1, 4}
    };
    PlaneCopy copier = new PlaneCopy();
    for (int i = 0; i < 4; i++)
      for (boolean mirror : new boolean[] {false, true}) {
        int w = i % 2 == 0 ? 3 : 2, h = 6 / w;
        byte[] output = new byte[h * 8];
        Arrays.fill(output, (byte) 73);
        copier.transfer(
            ByteBuffer.wrap(input), 8, 2, 3, 2, 90 * i, mirror, ByteBuffer.wrap(output), 8, 2);
        for (int y = 0; y < h; y++)
          for (int x = 0; x < w; x++) {
            assertThat(output[y * 8 + x * 2])
                .isEqualTo(copies[i][y * w + (mirror ? w - x - 1 : x)]);
            assertThat(output[y * 8 + x * 2 + 1]).isEqualTo((byte) 73);
          }
      }
  }

  private File sample(String name, long modified) throws Exception {
    File file = folder.newFile(name);
    Files.write(file.toPath(), new byte[] {1, 2, 3, 4});
    assertThat(file.setLastModified(modified)).isTrue();
    return file;
  }

  @Test
  public void retentionExcludesOrdinaryProtectedPendingAndFreshAfterClockRollback()
      throws Exception {
    List<File> excluded = new ArrayList<>();
    for (String name :
        new String[] {
          "motion_3.mp4",
          "photo_1.jpg",
          "video_2.mp4",
          "loop_3.jpg",
          "other.mp4",
          "loop_bad.mp4",
          "pending_3.mp4"
        }) excluded.add(sample(name, 1000));
    File protectedFile = LoopStore.protect(sample("loop_11.mp4", 2000));
    excluded.add(protectedFile);
    File oldest = sample("loop_20.mp4", 5000), second = sample("loop_21.mp4", 6000);
    File third = sample("loop_22.mp4", 7000), fourth = sample("loop_23.mp4", 8000);
    File fresh = LoopStore.publish(sample("pending_26.mp4", 1000));
    assertThat(LoopStore.retain(fresh, 3)).isEqualTo(2);
    assertThat(oldest.exists() || second.exists()).isFalse();
    assertThat(third.exists() && fourth.exists() && fresh.exists()).isTrue();
    for (File file : excluded) assertThat(file.exists()).isTrue();
    assertThat(LoopStore.retain(fresh, 3)).isEqualTo(0);
  }

  @Test
  public void failedOrEmptyRecordingCannotRotateArchive() throws Exception {
    File file = sample("loop_1.mp4", 4000), pending = folder.newFile("pending_12.mp4");
    assertThrows(IOException.class, () -> LoopStore.publish(pending));
    assertThrows(IOException.class, () -> LoopStore.retain(pending, 1));
    assertThrows(IOException.class, () -> LoopStore.retain(file, 0));
    assertThrows(IOException.class, () -> LoopStore.protect(pending));
    File collision = sample("keep_1.mp4", 6000);
    assertThrows(IOException.class, () -> LoopStore.protect(file));
    assertThat(file.exists() && collision.exists()).isTrue();
  }

  @Test
  public void rtspRefreshesCodeAndClosesTheListener() throws Exception {
    InetAddress here = InetAddress.getByName("127.0.0.1");
    RtspServer server = new RtspServer(here, 0);
    int port = URI.create(server.url).getPort();
    try (RtspServer other = new RtspServer(here, 0)) {
      assertThat(other.passcode.equals(server.passcode)).isFalse();
      assertThat(server.passcode.length()).isEqualTo(16);
      assertThat(server.ready()).isFalse();
      server.publish(new byte[] {0, 0, 0, 1, 103, 42, 32, 10, 0, 0, 1, 104, 1}, 0);
      assertThat(server.ready()).isTrue();
    } finally {
      server.close();
    }
    assertThrows(IOException.class, () -> new Socket(here, port));
  }
}
