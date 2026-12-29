package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;

public class LanPeerTest {
  private static final String HASH = "ABCD0123".repeat(8);
  private static final String NAME = "LumaCam-134BA6";

  private static Map<String, byte[]> attrs() {
    HashMap<String, byte[]> m = new HashMap<>();
    m.put("v", new byte[] {'1'});
    m.put("fp", HASH.getBytes(StandardCharsets.US_ASCII));
    return m;
  }

  @Test
  public void acceptOnlyOwnPrivateSubnet() throws Exception {
    InetAddress ip = InetAddress.getByName("192.168.5.1");
    assertThat(LanPeer.local(ip, 23, InetAddress.getByName("192.168.4.29"))).isTrue();
    for (String other :
        new String[] {"192.168.4.29", "10.0.0.1", "127.0.0.1", "::1", "192.0.2.1", "224.0.0.1"})
      assertThat(LanPeer.local(ip, 24, InetAddress.getByName(other))).isFalse();
    assertThat(LanPeer.local(ip, 0, ip)).isFalse();
  }

  @Test
  public void validateServiceAndPinShape() throws Exception {
    InetAddress ip = InetAddress.getByName("10.1.2.3");
    LanPeer p = LanPeer.parse(NAME, 8443, attrs(), ip, 24, ip);
    assertThat(p.payload()).isEqualTo("https://10.1.2.3:8443/#" + HASH);
    assertThat(LanPeer.check(HASH)).isEqualTo("ABCD 0123 ABCD 0123");
    assertThat(LanPeer.supported(LanPeer.alias())).isTrue();
    assertThat(LanPeer.parse(NAME, 80, attrs(), ip, 24, ip)).isNull();
    assertThat(LanPeer.parse("arbitrary name", 8443, attrs(), ip, 24, ip)).isNull();
    Map<String, byte[]> m = attrs();
    m.put("v", new byte[] {'2'});
    assertThat(LanPeer.parse(NAME, 8443, m, ip, 24, ip)).isNull();
    m = attrs();
    m.put("fp", new byte[64]);
    assertThat(LanPeer.parse(NAME, 8443, m, ip, 24, ip)).isNull();
    assertThat(LanPeer.parse(NAME, 8443, Collections.emptyMap(), ip, 24, ip)).isNull();
  }
}
