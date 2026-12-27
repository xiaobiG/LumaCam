package dev.lumacam.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/** ONVIF Device + Media v1. No arbitrary URI redirects and no saved credentials. */
final class Onvif {
  static final int LIMIT = 256 * 1024;
  static final String DEVICE = "http://www.onvif.org/ver10/device/wsdl";
  static final String MEDIA = "http://www.onvif.org/ver10/media/wsdl";
  static final String SOAP = "http://www.w3.org/2003/05/soap-envelope";
  static final String DISCOVERY = "http://schemas.xmlsoap.org/ws/2005/04/discovery";
  static final String PREFIX =
      "<s:Envelope xmlns:s=\""
          + SOAP
          + "\" xmlns:tds=\""
          + DEVICE
          + "\" xmlns:trt=\""
          + MEDIA
          + "\" xmlns:tt=\"http://www.onvif.org/ver10/schema\"";
  static final String ADDRESS = "/onvif/device_service";
  static final String REFUSED = "设备要求认证或拒绝登录，请使用临时登录，核对设备时间及认证方式。";
  static final String INVALID = "设备响应无效或不支持 ONVIF Media v1。";
  static final String UNSAFE = "地址必须使用私有 IPv4，不可携带凭据、跳转至其他主机或降级 HTTPS。";

  interface Rpc {
    String request(URI endpoint, String action, byte[] body) throws IOException;
  }

  final Rpc rpc;
  private final SessionLogin login;

  Onvif(Rpc rpc) {
    this(rpc, null);
  }

  Onvif(Rpc rpc, SessionLogin login) {
    this.rpc = rpc;
    this.login = login;
  }

  static InetAddress ipv4(String value) throws IOException {
    if (value == null || !value.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}"))
      throw new IOException(UNSAFE);
    byte[] raw = new byte[4];
    int i = 0;
    for (String part : value.split("\\.")) {
      if (part.length() > 1 && part.charAt(0) == '0' || Integer.parseInt(part) > 255)
        throw new IOException(UNSAFE);
      raw[i++] = (byte) Integer.parseInt(part);
    }
    InetAddress ip = InetAddress.getByAddress(raw);
    if (!ip.isSiteLocalAddress()) throw new IOException(UNSAFE);
    return ip;
  }

  static URI service(String raw, String host) throws IOException {
    try {
      URI endpoint = URI.create(raw.trim());
      String scheme = endpoint.getScheme(), ip = endpoint.getHost();
      ipv4(ip);
      if (raw.length() > 1024
          || (!"http".equals(scheme) && !"https".equals(scheme))
          || (host != null && !host.equals(ip))
          || endpoint.getRawUserInfo() != null
          || endpoint.getRawQuery() != null
          || endpoint.getFragment() != null
          || endpoint.getPort() == 0
          || endpoint.getPort() > 65535
          || !endpoint
              .getRawAuthority()
              .equals(ip + (endpoint.getPort() < 0 ? "" : ":" + endpoint.getPort())))
        throw new IOException(UNSAFE);
      return endpoint;
    } catch (IllegalArgumentException e) {
      throw new IOException(UNSAFE);
    }
  }

  static URI manual(String raw) throws IOException {
    String value = raw.trim();
    URI dest = service(value.contains("://") ? value : "http://" + value, null);
    return dest.getRawPath().isEmpty() || "/".equals(dest.getRawPath())
        ? dest.resolve(ADDRESS)
        : dest;
  }

  static final class Element {
    final String tag, token;
    final StringBuilder value = new StringBuilder();
    final List<Element> children = new ArrayList<>();

    Element(String tag, String token) {
      this.tag = tag;
      this.token = token;
    }

    String text() {
      return value.toString().trim();
    }

    Element child(String name) throws IOException {
      for (Element item : children) if (name.equals(item.tag)) return item;
      throw new IOException(INVALID);
    }

    String optional(String name) {
      try {
        return child(name).text();
      } catch (IOException ignored) {
        return "";
      }
    }
  }

  static Element xml(String data) throws IOException {
    if (data.length() > LIMIT
        || data.contains("<!DOCTYPE")
        || data.contains("<!ENTITY")
        || data.indexOf('\0') >= 0) throw new IOException(INVALID);
    Element root = new Element("document", null);
    Deque<Element> stack = new ArrayDeque<>();
    stack.push(root);
    try {
      SAXParserFactory factory = SAXParserFactory.newInstance();
      factory.setNamespaceAware(true);
      factory
          .newSAXParser()
          .parse(
              new InputSource(new StringReader(data)),
              new DefaultHandler() {
                int nodes;

                @Override
                public InputSource resolveEntity(String id, String system) throws SAXException {
                  throw new SAXException();
                }

                @Override
                public void startElement(String ns, String tag, String qualified, Attributes attrs)
                    throws SAXException {
                  if (++nodes > 5000 || stack.size() > 36) throw new SAXException();
                  Element element = new Element(tag, attrs.getValue("token"));
                  stack.peek().children.add(element);
                  stack.push(element);
                }

                @Override
                public void characters(char[] ch, int at, int n) {
                  stack.peek().value.append(ch, at, n);
                }

                @Override
                public void endElement(String ns, String tag, String q) {
                  stack.pop();
                }
              });
    } catch (Exception invalid) {
      throw new IOException(INVALID);
    }
    return root.child("Envelope");
  }

  static String probe(String id) {
    return PREFIX
        + " xmlns:a=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" xmlns:d=\""
        + DISCOVERY
        + "\" xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\">"
        + "<s:Header><a:Action>"
        + DISCOVERY
        + "/Probe</a:Action><a:MessageID>"
        + id
        + "</a:MessageID><a:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</a:To></s:Header>"
        + "<s:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></s:Body></s:Envelope>";
  }

  static Set<URI> matches(String xml, String id, String source) throws IOException {
    Element envelope = xml(xml);
    if (!envelope.child("Header").optional("RelatesTo").equals(id)) return Collections.emptySet();
    Set<URI> found = new LinkedHashSet<>();
    for (Element node : envelope.child("Body").child("ProbeMatches").children) {
      if (!node.tag.equals("ProbeMatch")) continue;
      URI best = null;
      for (String raw : node.optional("XAddrs").split("\\s+")) {
        try {
          URI uri = service(raw, source);
          if (best == null || "https".equals(uri.getScheme())) best = uri;
        } catch (IOException ignored) {
        }
      }
      if (best != null) found.add(best);
    }
    return found;
  }

  static List<URI> discover(InetAddress local) throws IOException {
    return probeFrom(
        local,
        new InetSocketAddress(
            InetAddress.getByAddress(new byte[] {(byte) 239, (byte) 255, (byte) 255, (byte) 250}),
            3702),
        3300);
  }

  static List<URI> probeFrom(InetAddress local, InetSocketAddress target, int waitMs)
      throws IOException {
    String id = "urn:uuid:" + UUID.randomUUID();
    byte[] data = probe(id).getBytes(StandardCharsets.UTF_8), buf = new byte[32768];
    Set<URI> found = new LinkedHashSet<>();
    try (MulticastSocket socket = new MulticastSocket(new InetSocketAddress(local, 0))) {
      if (target.getAddress().isMulticastAddress()) {
        socket.setNetworkInterface(NetworkInterface.getByInetAddress(local));
        socket.setTimeToLive(1);
      }
      socket.setSoTimeout(250);
      long end = System.nanoTime() + waitMs * 1_000_000L;
      socket.send(new DatagramPacket(data, data.length, target));
      for (int i = 0; i < 100 && found.size() < 32 && System.nanoTime() < end; i++) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        DatagramPacket reply = new DatagramPacket(buf, buf.length);
        try {
          socket.receive(reply);
        } catch (SocketTimeoutException retry) {
          continue;
        }
        if (!reply.getAddress().isSiteLocalAddress() || reply.getLength() == buf.length) continue;
        try {
          found.addAll(
              matches(
                  new String(buf, 0, reply.getLength(), StandardCharsets.UTF_8),
                  id,
                  reply.getAddress().getHostAddress()));
        } catch (IOException invalid) {
        }
      }
    }
    return new ArrayList<>(found);
  }

  static final class Profile {
    final String token, name, details;

    Profile(Element p) throws IOException {
      token = p.token;
      if (token == null || token.isEmpty() || token.length() > 128) throw new IOException(INVALID);
      String n = p.optional("Name");
      name = n.isEmpty() ? "视频配置" : n.substring(0, Math.min(64, n.length()));
      String info = "";
      try {
        Element v = p.child("VideoEncoderConfiguration");
        info = v.optional("Encoding");
        Element size = v.child("Resolution");
        info += "   ·   " + size.optional("Width") + " × " + size.optional("Height");
      } catch (IOException ignored) {
      }
      details = info.length() > 48 ? "" : info;
    }
  }

  private Element call(URI endpoint, boolean device, String method, String inside)
      throws IOException {
    String tag = (device ? "tds:" : "trt:") + method;
    String header = login == null ? "" : login.soapHeader(endpoint);
    String content =
        PREFIX
            + ">"
            + header
            + "<s:Body><"
            + tag
            + ">"
            + inside
            + "</"
            + tag
            + "></s:Body></s:Envelope>";
    String body =
        rpc.request(
            endpoint,
            (device ? DEVICE : MEDIA) + "/" + method,
            content.getBytes(StandardCharsets.UTF_8));
    Element response = xml(body).child("Body");
    for (Element node : response.children)
      if (node.tag.equals("Fault")) {
        if (body.contains("NotAuthorized") || body.contains("FailedAuthentication"))
          throw new IOException(REFUSED);
        throw new IOException("摄像头拒绝了请求，请检查 ONVIF 配置。");
      }
    return response.child(method + "Response");
  }

  URI media(URI device) throws IOException {
    String media =
        call(device, true, "GetCapabilities", "<tds:Category>Media</tds:Category>")
            .child("Capabilities")
            .child("Media")
            .child("XAddr")
            .text();
    URI dest = service(media, device.getHost());
    if (device.getScheme().equals("https") && !dest.getScheme().equals("https"))
      throw new IOException(UNSAFE);
    return dest;
  }

  List<Profile> profiles(URI media) throws IOException {
    List<Profile> profiles = new ArrayList<>();
    for (Element p : call(media, false, "GetProfiles", "").children) {
      if (p.tag.equals("Profiles") && profiles.size() < 32) profiles.add(new Profile(p));
    }
    if (profiles.isEmpty()) throw new IOException("没有可用的视频配置。");
    return profiles;
  }

  URI stream(URI media, Profile profile) throws IOException {
    String token = profile.token.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    String text =
        call(
                media,
                false,
                "GetStreamUri",
                "<trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream><tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup><trt:ProfileToken>"
                    + token
                    + "</trt:ProfileToken>")
            .child("MediaUri")
            .child("Uri")
            .text();
    try {
      URI stream = StreamAddress.validate(text);
      if (!media.getHost().equals(stream.getHost())) throw new IOException(UNSAFE);
      return stream;
    } catch (IllegalArgumentException invalid) {
      throw new IOException("设备返回的流地址包含凭据、不支持的参数或非 RTSP 协议，无法保存。");
    }
  }
}
