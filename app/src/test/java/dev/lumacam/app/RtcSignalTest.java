package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class RtcSignalTest {
  private static final String HEADER = "v=0\r\n";
  private static final String VIDEO =
      "m=video 9 UDP/TLS/RTP/SAVPF 96\r\nc=IN IP4 0.0.0.0\r\na=recvonly\r\n";
  private static final String AUDIO = "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=recvonly\r\n";

  private static String parse(String value, boolean audio) throws IOException {
    return RtcSignal.offer(value.getBytes(StandardCharsets.US_ASCII), audio);
  }

  @Test
  public void requireMatchingReceiveOnlySections() throws Exception {
    assertThat(parse(HEADER + VIDEO, false)).isEqualTo(HEADER + VIDEO);
    assertThat(parse(HEADER + VIDEO + AUDIO, true)).isEqualTo(HEADER + VIDEO + AUDIO);
    assertThrows(IOException.class, () -> parse(HEADER + VIDEO, true));
    assertThrows(IOException.class, () -> parse(HEADER + VIDEO + AUDIO, false));
    assertThrows(
        IOException.class,
        () -> parse(HEADER + VIDEO + AUDIO.replace("recvonly", "sendrecv"), true));
    assertThrows(
        IOException.class,
        () -> parse(HEADER + VIDEO + "a=recvonly\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n", true));
  }

  @Test
  public void rejectUnrequestedTransportsAndDestinations() {
    for (String extra :
        new String[] {
          "a=candidate:1 1 udp 1 192.0.2.2 4000 typ host",
          "a=ice-lite",
          "a=remote-candidates:1 192.0.2.1 9000",
          "m=application 9 UDP/DTLS/SCTP webrtc-datachannel",
          "a=sendonly",
          "c=IN IP4 192.0.2.2",
          "a=end-of-candidates",
          "a=bad\nvalue",
          "a=bad\u0000value"
        }) {
      assertThrows(IOException.class, () -> parse(HEADER + VIDEO + extra + "\r\n", false));
    }
    assertThrows(IOException.class, () -> RtcSignal.offer(new byte[RtcSignal.LIMIT + 1], false));
  }

  @Test
  public void keepOnlyCurrentLanUdpCandidates() throws Exception {
    String ok = "a=candidate:1 1 udp 1 192.168.1.7 12345 typ host\r\n";
    String other = "a=candidate:2 1 udp 1 192.0.2.2 12345 typ host\r\n";
    String out =
        RtcSignal.answer(
            HEADER
                + VIDEO
                + other
                + ok
                + ok.replace("udp", "tcp")
                + ok.replace("host", "relay")
                + "a=rtcp:55555 IN IP4 192.0.2.2\r\n",
            "192.168.1.7");
    assertThat(out)
        .isEqualTo(
            (HEADER + VIDEO).replace("0.0.0.0", "192.168.1.7")
                + ok
                + "a=rtcp:9 IN IP4 0.0.0.0\r\n");
    assertThrows(IOException.class, () -> RtcSignal.answer(HEADER + VIDEO + other, "192.168.1.7"));
  }
}
