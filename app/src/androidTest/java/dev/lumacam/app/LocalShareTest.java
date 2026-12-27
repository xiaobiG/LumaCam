package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.graphics.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLException;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class LocalShareTest {
  @Test
  public void immediateShutdownAndRebind() throws Exception {
    Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    InetAddress ip = LocalTls.address(c);
    assertThat(ip).isNotNull();
    for (int n = 0; n < 16; n++) {
      try (StreamServer web = LocalTls.start(c, ip);
          RtspServer rtsp = new RtspServer(ip, 8554)) {
        assertThat(web.active() && rtsp.active()).isTrue();
        // Wake each listener once and let it enter the next accept.
        for (int port : new int[] {8443, 8554}) {
          try (Socket peer = new Socket()) {
            peer.connect(new InetSocketAddress(ip, port), 1500);
          }
        }
      }
      for (int port : new int[] {8443, 8554}) {
        try (Socket peer = new Socket()) {
          peer.connect(new InetSocketAddress(ip, port), 1500);
          org.junit.Assert.fail(
              "Listener still accepts connections on port " + port + " after cycle " + n);
        } catch (ConnectException refused) {
          // Expected immediately, without sleeping or retrying.
        }
      }
    }
  }

  @Test
  public void qrTlsFrameAndClose() throws Exception {
    Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
    InetAddress ip = LocalTls.address(c);
    assertThat(ip).isNotNull();
    try (StreamServer server = LocalTls.start(c, ip)) {
      String url = PinnedViewer.qrPayload(server);
      String bad = url.substring(0, url.length() - 1) + (url.endsWith("A") ? "B" : "A");
      boolean rejected = false;
      try (PinnedViewer wrong = new PinnedViewer(bad)) {
        wrong.pair(server.pairing.code());
      } catch (SSLException expected) {
        rejected = true;
      }
      assertThat(rejected).isTrue();
      var qr = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 480, 480);
      ByteBuffer pixels = ByteBuffer.allocate(480 * 480);
      for (int y = 0; y < 480; y++)
        for (int x = 0; x < 480; x++) pixels.put((byte) (qr.get(x, y) ? 0 : 255));
      pixels.rewind();
      try (PinnedViewer viewer = new PinnedViewer(ScanCode.read(pixels, 480, 480, 480, 1))) {
        assertThat(viewer.pair(server.pairing.code())).isTrue();
        Bitmap b = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.GREEN);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 85, jpeg);
        server.publish(jpeg.toByteArray());
        AtomicInteger count = new AtomicInteger();
        viewer.watch(
            frame -> {
              assertThat(frame).isEqualTo(jpeg.toByteArray());
              count.incrementAndGet();
              return false;
            });
        assertThat(count.get()).isEqualTo(1);
        viewer.signOut();
      }
    }
    boolean unavailable = false;
    try (Socket check = new Socket()) {
      check.connect(new InetSocketAddress(ip, 8443), 1500);
    } catch (IOException expected) {
      unavailable = true;
    }
    assertThat(unavailable).isTrue();
  }
}
