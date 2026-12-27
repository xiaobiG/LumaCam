package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public class CoreTest {
  private final AtomicLong clock = new AtomicLong();
  private final Pairing pairing = new Pairing(clock::get);

  @Test
  public void singleUseAndRevoke() {
    String code = pairing.code();
    String ticket = pairing.accept(code);
    assertThat(pairing.valid(ticket)).isTrue();
    assertThat(pairing.accept(code) == null).isTrue();
    pairing.revoke(ticket);
    assertThat(pairing.valid(ticket)).isFalse();
  }

  @Test
  public void clockAndAppStopExpire() {
    String expired = pairing.code();
    clock.set(Pairing.CODE_MS);
    assertThat(pairing.accept(expired) == null).isTrue();
    String ticket = pairing.accept(pairing.code());
    clock.addAndGet(Pairing.SESSION_MS);
    assertThat(pairing.valid(ticket)).isFalse();
    ticket = pairing.accept(pairing.code());
    pairing.close();
    assertThat(pairing.valid(ticket)).isFalse();
    assertThat(pairing.accept("") == null).isTrue();
  }

  @Test
  public void rateLimitSurvivesRefresh() {
    for (int n = 0; n < 5; n++) pairing.accept("invalid!");
    pairing.rotate();
    assertThat(pairing.blockedSeconds()).isEqualTo(60);
    assertThat(pairing.accept(pairing.code()) == null).isTrue();
    clock.set(60_001);
    assertThat(pairing.accept(pairing.code()) != null).isTrue();
  }

  private final Motion detector = new Motion();
  private final ByteBuffer frame = ByteBuffer.allocate(48 * 30);

  private boolean detect(int time, boolean center) {
    return detector.sample(frame, 40, 30, 48, 1, time, 1, center);
  }

  private void fill(int x0, int x1, int value) {
    for (int y = 0; y < 30; y++) for (int x = x0; x < x1; x++) frame.put(48 * y + x, (byte) value);
  }

  @Test
  public void uniformLightingIsNotMotion() {
    fill(0, 40, 33);
    assertThat(detect(0, false)).isFalse();
    fill(0, 40, 145);
    assertThat(detect(200, false)).isFalse();
    assertThat(detect(400, false)).isFalse();
    assertThat(detector.percent).isEqualTo(0);
  }

  @Test
  public void motionNeedsTwoFramesAndCooldown() {
    assertThat(detect(0, false)).isFalse();
    fill(16, 24, 90);
    assertThat(detect(200, false)).isFalse();
    assertThat(detect(400, false)).isTrue();
    fill(16, 24, 0);
    assertThat(detect(600, false)).isFalse();
    assertThat(detect(800, false)).isFalse();
    assertThat(detect(13500, false)).isFalse();
    fill(16, 24, 90);
    assertThat(detect(13700, false)).isFalse();
    assertThat(detect(13900, false)).isTrue();
  }

  @Test
  public void centerExcludesEdges() {
    detect(0, true);
    fill(0, 7, 200);
    assertThat(detect(180, true)).isFalse();
    assertThat(detect(360, true)).isFalse();
  }

  @Test
  public void ignoreOneChangedFrame() {
    detect(0, false);
    fill(4, 12, 150);
    assertThat(detect(190, false)).isFalse();
    fill(4, 12, 0);
    assertThat(detect(400, false)).isFalse();
  }

  @Test
  public void decodePaddedCameraPlane() throws Exception {
    String fake = "https://192.168.5.4:8443/#" + "A".repeat(64);
    int w = 500, pitch = 516;
    var matrix = new QRCodeWriter().encode(fake, BarcodeFormat.QR_CODE, w, w);
    byte[] data = new byte[pitch * w];
    Arrays.fill(data, (byte) 255);
    for (int y = 0; y < w; y++)
      for (int x = 0; x < w; x++) if (matrix.get(x, y)) data[y * pitch + x] = 0;
    assertThat(ScanCode.read(ByteBuffer.wrap(data), w, w, pitch, 1)).isEqualTo(fake);
  }

  @Test
  public void onlyAcceptLocalQrDestinations() {
    for (String destination :
        new String[] {
          "https://example.org:8443/",
          "https://127.0.0.1:8443/",
          "http://192.168.1.10:8443/",
          "https://192.168.1.10:443/",
          "https://192.168.1.10:8443/other"
        }) {
      boolean failed = false;
      try {
        new PinnedViewer(destination + "#" + "A".repeat(64));
      } catch (Exception expected) {
        failed = true;
      }
      assertThat(failed).isTrue();
    }
  }
}
