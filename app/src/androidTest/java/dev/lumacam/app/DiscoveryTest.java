package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.os.Build;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DiscoveryTest {
  /** One synthetic camera on the SDK emulator's virtual Wi-Fi, responding only to itself. */
  @Test
  public void matchVirtualCamera() throws Exception {
    Assume.assumeTrue(Build.MODEL.contains("sdk_gphone"));
    Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    InetAddress local = LocalTls.address(context);
    Assume.assumeTrue(local != null && local.getHostAddress().startsWith("10.0.2."));
    String host = local.getHostAddress();
    URI expected = URI.create("http://" + host + ":18888/onvif/device_service");
    InetSocketAddress group = new InetSocketAddress("239.255.255.250", 3702);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    try (MulticastSocket fixture = new MulticastSocket(3702)) {
      fixture.setSoTimeout(4500);
      fixture.joinGroup(group, NetworkInterface.getByInetAddress(local));
      Future<Boolean> served =
          executor.submit(
              () -> {
                DatagramPacket request = new DatagramPacket(new byte[4096], 4096);
                fixture.receive(request);
                if (!request.getAddress().equals(local)) return false;
                String xml =
                    new String(request.getData(), 0, request.getLength(), StandardCharsets.UTF_8);
                Onvif.Element data = Onvif.xml(xml);
                if (!data.child("Body")
                    .child("Probe")
                    .optional("Types")
                    .endsWith(":NetworkVideoTransmitter")) return false;
                String id = data.child("Header").child("MessageID").text();
                if (!id.matches("urn:uuid:[a-f0-9-]{36}")) return false;
                String message =
                    Onvif.PREFIX
                        + " xmlns:d=\""
                        + Onvif.DISCOVERY
                        + "\" xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\">"
                        + "<s:Header><a:RelatesTo>"
                        + id
                        + "</a:RelatesTo></s:Header><s:Body><d:ProbeMatches><d:ProbeMatch>"
                        + "<d:XAddrs>"
                        + expected
                        + "</d:XAddrs></d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>";
                try (DatagramSocket reply = new DatagramSocket(0, local)) {
                  for (int i = 0; i < 2; i++) {
                    byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
                    reply.send(new DatagramPacket(bytes, bytes.length, request.getSocketAddress()));
                  }
                }
                return true;
              });
      List<URI> matches = Onvif.discover(local);
      assertThat(served.get(6, TimeUnit.SECONDS)).isTrue();
      assertThat(matches).containsExactly(expected);
    } finally {
      executor.shutdownNow();
    }
  }
}
