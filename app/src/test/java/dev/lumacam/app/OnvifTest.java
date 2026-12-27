package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;

public class OnvifTest {
  private final String ip = "192.168.5.10";

  private String envelope(String payload) {
    return "<s:Envelope xmlns:s=\""
        + Onvif.SOAP
        + "\" xmlns:t=\"urn:test\">"
        + "<s:Header><t:RelatesTo>urn:uuid:test</t:RelatesTo></s:Header><s:Body>"
        + payload
        + "</s:Body></s:Envelope>";
  }

  @Test
  public void endpointRequiresCanonicalPrivateAddress() throws Exception {
    assertThat(Onvif.manual(ip + ":8080").toString())
        .isEqualTo("http://" + ip + ":8080/onvif/device_service");
    assertThat(Onvif.manual("https://10.1.0.50/").getScheme()).isEqualTo("https");
    for (String bad :
        new String[] {
          "127.0.0.1",
          "169.254.1.1",
          "224.0.0.1",
          "192.168.001.4",
          "::1",
          "8.8.8.8",
          "172.32.0.1",
          "10.0.1.265",
          ip + ":65536",
          ip + ":0",
          "server.local",
          "http://name@" + ip,
          "https://" + ip + "?session=abc",
          "file:///local",
          "http://" + ip + "#test",
          "http://" + ip + ":080"
        }) assertThrows(IOException.class, () -> Onvif.manual(bad));
  }

  @Test
  public void discoveryChecksCorrelationAndPacketOrigin() throws Exception {
    String message =
        envelope(
            "<t:ProbeMatches><t:ProbeMatch><t:XAddrs>http://10.0.2.4/dev http://"
                + ip
                + "/dev https://"
                + ip
                + "/camera</t:XAddrs></t:ProbeMatch></t:ProbeMatches>");
    assertThat(Onvif.matches(message, "urn:uuid:test", ip))
        .containsExactly(URI.create("https://" + ip + "/camera"));
    assertThat(Onvif.matches(message, "other", ip)).isEmpty();
    assertThat(Onvif.matches(message, "urn:uuid:test", "192.168.5.11")).isEmpty();
    Onvif.xml(Onvif.probe("urn:uuid:test"));
  }

  @Test
  public void rejectDoctypesAndExcessiveXml() {
    for (String bad :
        new String[] {
          "<!DOCTYPE Envelope><Envelope/>",
          "<!DOCTYPE Envelope [<!ENTITY a 'data'>]><Envelope>&a;</Envelope>",
          envelope("<a>".repeat(40) + "</a>".repeat(40)),
          envelope("<a/>".repeat(5001)),
          envelope("x".repeat(Onvif.LIMIT))
        }) assertThrows(IOException.class, () -> Onvif.xml(bad));
  }

  private String cap(String addr) {
    return envelope(
        "<GetCapabilitiesResponse><Capabilities><Media><XAddr>"
            + addr
            + "</XAddr></Media></Capabilities></GetCapabilitiesResponse>");
  }

  private String profile() {
    return envelope(
        "<t:GetProfilesResponse><t:Profiles"
            + " token=\"demo&amp;02\"><Name>Side</Name><VideoEncoderConfiguration><Encoding>H264</Encoding><Resolution><Width>640</Width><Height>360</Height></Resolution></VideoEncoderConfiguration></t:Profiles></t:GetProfilesResponse>");
  }

  private String stream(String url) {
    return envelope(
        "<GetStreamUriResponse><MediaUri><Uri>" + url + "</Uri></MediaUri></GetStreamUriResponse>");
  }

  @Test
  public void mediaV1ChainAndEscapedToken() throws Exception {
    List<String> calls = new ArrayList<>();
    Onvif api =
        new Onvif(
            (endpoint, action, bytes) -> {
              String xml = new String(bytes, StandardCharsets.UTF_8);
              Onvif.xml(xml);
              String method = action.substring(action.lastIndexOf('/') + 1);
              calls.add(method);
              if (method.equals("GetCapabilities")) return cap("http://" + ip + ":80/media");
              assertThat(endpoint.getPath()).isEqualTo("/media");
              if (method.equals("GetProfiles")) return profile();
              assertThat(xml).contains("<trt:ProfileToken>demo&amp;02</trt:ProfileToken>");
              return stream("rtsp://" + ip + "/snap?channel=1&amp;subtype=0");
            });
    URI media = api.media(Onvif.manual(ip));
    Onvif.Profile p = api.profiles(media).get(0);
    assertThat(p.name).isEqualTo("Side");
    assertThat(p.details).contains("640 × 360");
    assertThat(api.stream(media, p).getQuery()).isEqualTo("channel=1&subtype=0");
    assertThat(calls).containsExactly("GetCapabilities", "GetProfiles", "GetStreamUri").inOrder();
  }

  @Test
  public void rejectDowngradesOffHostAndCredentials() throws Exception {
    URI device = Onvif.manual("https://" + ip);
    for (String value :
        new String[] {"https://10.1.5.6/soap", "http://" + ip + "/lower", "https://example.org/"})
      assertThrows(IOException.class, () -> new Onvif((a, b, c) -> cap(value)).media(device));
    Onvif.Profile p = new Onvif((a, b, c) -> profile()).profiles(device).get(0);
    for (String value :
        new String[] {
          "rtsp://name@" + ip + "/x",
          "rtsp://10.1.5.6/x",
          "rtsp://" + ip + "/video?token=abc",
          "rtsp://" + ip + "/video?channel=1&amp;name=abc",
          "rtsp://" + ip + "/video#key",
          "rtsp://" + ip + ":0/x",
          "https://" + ip + "/x"
        })
      assertThrows(
          IOException.class, () -> new Onvif((a, b, c) -> stream(value)).stream(device, p));
  }

  @Test
  public void usernameTokenIsRequestScopedAndDoesNotExposePassword() throws Exception {
    URI dest = Onvif.manual(ip);
    String pass = UUID.randomUUID().toString();
    SessionLogin login = new SessionLogin(dest, "A&B", pass);
    Set<String> nonces = new HashSet<>();
    for (int i = 0; i < 2; i++) {
      String xml = Onvif.PREFIX + ">" + login.soapHeader(dest) + "<s:Body/></s:Envelope>";
      assertThat(xml.contains(pass)).isFalse();
      Onvif.Element token = Onvif.xml(xml).child("Header").child("Security").child("UsernameToken");
      assertThat(token.optional("Username")).isEqualTo("A&B");
      byte[] nonce = Base64.getDecoder().decode(token.optional("Nonce"));
      nonces.add(token.optional("Nonce"));
      assertThat(nonce.length).isAtLeast(16);
      String created = token.child("Created").text();
      java.time.Instant.parse(created);
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      bytes.write(nonce);
      bytes.write((created + pass).getBytes(StandardCharsets.UTF_8));
      byte[] expected =
          java.security.MessageDigest.getInstance("SHA-1").digest(bytes.toByteArray());
      assertThat(Arrays.equals(expected, Base64.getDecoder().decode(token.optional("Password"))))
          .isTrue();
    }
    assertThat(nonces).hasSize(2);
    assertThrows(IOException.class, () -> login.soapHeader(Onvif.manual("10.0.2.15")));
    assertThrows(
        IllegalArgumentException.class,
        () -> login.rtspUserInfo(URI.create("rtsp://" + ip + "/video")));
  }

  @Test
  public void detectAuthFailure() throws Exception {
    Onvif device =
        new Onvif((a, b, c) -> envelope("<s:Fault><s:Code>NotAuthorized</s:Code></s:Fault>"));
    IOException ex = assertThrows(IOException.class, () -> device.media(Onvif.manual(ip)));
    assertThat(ex.getMessage()).isEqualTo(Onvif.REFUSED);
  }

  private String read(String http) throws IOException {
    return OnvifTransport.read(new ByteArrayInputStream(http.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  public void readFixedAndChunkedSoap() throws Exception {
    String ok = "HTTP/1.1 200 OK\r\n";
    assertThat(read(ok + "Content-Length: 4\r\n\r\ntest")).isEqualTo("test");
    assertThat(
            read(ok + "Transfer-Encoding: chunked\r\n\r\n2\r\nab\r\n3;ext=y\r\ncde\r\n0\r\n\r\n"))
        .isEqualTo("abcde");
    assertThat(read(ok + "\r\nuntil eof")).isEqualTo("until eof");
  }

  @Test
  public void strictHttpBoundaries() {
    String ok = "HTTP/1.1 200 OK\r\n";
    for (String invalid :
        new String[] {
          "HTTP/1.1 302 Found\r\nLocation: http://example.org/\r\n\r\n",
          "HTTP/1.1 401 Unauthorized\r\n\r\n",
          ok + "Content-Length: 300000\r\n\r\n",
          ok + "Content-Length: 3\r\n\r\nx",
          ok + "Transfer-Encoding: chunked\r\n\r\n3FFFFF\r\n",
          ok + "Transfer-Encoding: chunked\r\nContent-Length: 1\r\n\r\n0\r\n",
          ok + "Content-Length: 0\r\nContent-Length: 3\r\n\r\nabc"
        }) assertThrows(IOException.class, () -> read(invalid));
  }
}
