package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import java.nio.ByteBuffer;
import org.junit.Test;

public class CaptureTest {
  final Motion motion = new Motion();
  final ByteBuffer frame = ByteBuffer.allocate(40 * 30);

  boolean detect(int time, boolean central) {
    return motion.sample(frame, 40, 30, 40, 1, time, 1, central, true);
  }

  void rectangle(int x, int y, int width, int height, int level) {
    for (int j = y; j < y + height; j++)
      for (int i = x; i < x + width; i++) frame.put(j * 40 + i, (byte) level);
  }

  @Test
  public void scatteredChangesDoNotTrigger() {
    detect(0, false);
    for (int y = 0; y < 30; y += 2)
      for (int x = 0; x < 40; x += 2) frame.put(40 * y + x, (byte) 125);
    assertThat(detect(200, false)).isFalse();
    assertThat(detect(400, false)).isFalse();
    assertThat(motion.percent).isEqualTo(25);
    assertThat(motion.cluster).isEqualTo(0);
  }

  @Test
  public void slowMotionSurvivesExposureChange() {
    detect(0, false);
    rectangle(0, 0, 40, 30, 55);
    rectangle(10, 12, 7, 6, 145);
    assertThat(detect(200, false)).isFalse();
    rectangle(0, 0, 40, 30, 75);
    rectangle(12, 12, 7, 6, 150);
    assertThat(detect(400, false)).isTrue();
    assertThat(motion.cluster).isEqualTo(3);
  }

  @Test
  public void centerIgnoresEdgesAndGlobalExposure() {
    detect(0, true);
    rectangle(0, 0, 40, 30, 45);
    rectangle(0, 0, 10, 30, 150);
    assertThat(detect(200, true)).isFalse();
    assertThat(detect(400, true)).isFalse();
    assertThat(motion.percent).isEqualTo(0);
  }

  @Test
  public void unrelatedSpatialChangesDoNotCombine() {
    detect(0, false);
    rectangle(0, 0, 8, 8, 140);
    assertThat(detect(200, false)).isFalse();
    rectangle(0, 0, 8, 8, 0);
    rectangle(30, 20, 8, 8, 140);
    assertThat(detect(400, false)).isFalse();
    assertThat(detect(600, false)).isTrue();
  }

  @Test
  public void switchingAreaKeepsCooldown() {
    detect(0, false);
    rectangle(11, 12, 8, 8, 110);
    assertThat(detect(200, false)).isFalse();
    assertThat(detect(400, false)).isTrue();
    assertThat(detect(600, true)).isFalse();
    rectangle(11, 12, 8, 8, 10);
    assertThat(detect(800, true)).isFalse();
    assertThat(detect(1000, true)).isFalse();
    assertThat(detect(13000, true)).isFalse();
    rectangle(11, 12, 8, 8, 80);
    assertThat(detect(13200, true)).isFalse();
    assertThat(detect(13400, true)).isTrue();
  }

  @Test
  public void supportedPushUris() {
    for (String address :
        new String[] {
          "rtmp://stream.example/live/camera",
          "rtmp://stream.example:1935/a/b/c",
          "srt://stream.example:8890/publish:demo",
          "srt://stream.example:8890?streamid=publish:live/test"
        }) {
      assertThat(PushAddress.parse(" " + address + " ").toASCIIString()).isEqualTo(address);
    }
  }

  @Test
  public void unsupportedAndCredentialBearingUrlsAreRejected() {
    for (String address :
        new String[] {
          "",
          "rtmp://user@stream.example/live/demo",
          "rtmp://stream.example:/live/test",
          "rtmp://stream.example:0/live/demo",
          "rtmp://stream.example/live",
          "rtmp://stream.example/live/name?extra=yes",
          "rtmp://stream.example/live/../demo",
          "srt://stream.example/hello",
          "srt://stream.example:70000/live",
          "srt://stream.example:9000?streamid=foo&extra=bar",
          "srt://stream.example:9000/#frag",
          "http://stream.example/live/demo",
          "srt://stream.example:9000/%2e%2e",
          "rtmp://stream.example/live/" + "a".repeat(640)
        }) {
      assertThrows(IllegalArgumentException.class, () -> PushAddress.parse(address));
    }
  }
}
