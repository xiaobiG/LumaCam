package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.graphics.*;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;

public class NearbyTest {
  @Test
  public void advertiseDiscoverAndPinBeforePairing() throws Exception {
    var inst = InstrumentationRegistry.getInstrumentation();
    Context c = inst.getTargetContext();
    Nearby lan = new Nearby(c);
    assertThat(lan.online()).isTrue();
    Nearby.Beacon beacon = lan.new Beacon();
    Nearby.Search search = lan.new Search();
    CountDownLatch registered = new CountDownLatch(1), found = new CountDownLatch(1);
    AtomicReference<LanPeer> result = new AtomicReference<>();
    try (StreamServer server = LocalTls.start(c, LocalTls.address(c))) {
      try {
        inst.runOnMainSync(() -> beacon.start(server, registered::countDown));
        assertThat(registered.await(12, TimeUnit.SECONDS)).isTrue();
        assertThat(beacon.visible).isTrue();
        inst.runOnMainSync(
            () ->
                search.start(
                    (items, searching, error) -> {
                      for (LanPeer item : items)
                        if (item.name.equals(beacon.name)) {
                          result.set(item);
                          found.countDown();
                        }
                    }));
        assertThat(found.await(14, TimeUnit.SECONDS)).isTrue();
        LanPeer peer = result.get();
        assertThat(peer.payload().equals(PinnedViewer.qrPayload(server))).isTrue();
        assertThat(server.pairing.count()).isEqualTo(0);
        try (PinnedViewer client = new PinnedViewer(peer.payload())) {
          assertThat(client.pair(server.pairing.code())).isTrue();
          Bitmap bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
          bmp.eraseColor(Color.BLUE);
          ByteArrayOutputStream bytes = new ByteArrayOutputStream();
          bmp.compress(Bitmap.CompressFormat.JPEG, 85, bytes);
          bmp.recycle();
          server.publish(bytes.toByteArray());
          AtomicBoolean frame = new AtomicBoolean();
          client.watch(
              jpeg -> {
                frame.set(jpeg.length == bytes.size());
                return false;
              });
          assertThat(frame.get()).isTrue();
          client.signOut();
          assertThat(server.pairing.count()).isEqualTo(0);
        }
      } finally {
        inst.runOnMainSync(
            () -> {
              search.close();
              beacon.close();
            });
      }
      assertThat(beacon.active()).isFalse();
    }
  }
}
