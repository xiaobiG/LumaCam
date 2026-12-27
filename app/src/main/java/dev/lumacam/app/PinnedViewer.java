package dev.lumacam.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.util.regex.*;
import javax.net.ssl.*;

/** One in-memory viewer. Trust anchor is the public certificate digest on the phone's QR. */
final class PinnedViewer implements Closeable {
  private static final Pattern FORMAT =
      Pattern.compile("https://([0-9]{1,3}(?:\\.[0-9]{1,3}){3}):8443/#([0-9A-F]{64})");
  private final SSLSocketFactory factory;
  final String host;
  private final byte[] digest;
  private volatile HttpsURLConnection pending;
  private volatile boolean stopped;
  private volatile String cookie;

  static String qrPayload(StreamServer s) {
    return s.url + "/#" + s.fingerprint;
  }

  PinnedViewer(String payload) throws GeneralSecurityException, IOException {
    Matcher matcher = FORMAT.matcher(payload);
    if (!matcher.matches()) throw new IOException("Unrecognized camera");
    host = matcher.group(1);
    for (String part : host.split("\\.")) {
      int number = Integer.parseInt(part);
      if (number > 255 || !Integer.toString(number).equals(part))
        throw new IOException("Invalid IP");
    }
    if (!InetAddress.getByName(host).isSiteLocalAddress()) throw new IOException("LAN only");
    digest = new byte[32];
    String hex = matcher.group(2);
    for (int i = 0; i < 32; i++)
      digest[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
    SSLContext context = SSLContext.getInstance("TLS");
    context.init(
        null,
        new TrustManager[] {
          new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() {
              return new X509Certificate[0];
            }

            public void checkClientTrusted(X509Certificate[] c, String t)
                throws CertificateException {
              throw new CertificateException("Not a server");
            }

            public void checkServerTrusted(X509Certificate[] chain, String t)
                throws CertificateException {
              if (chain == null || chain.length != 1 || !matches(chain[0]))
                throw new CertificateException("Camera does not match");
              chain[0].checkValidity();
              try {
                chain[0].verify(chain[0].getPublicKey());
              } catch (GeneralSecurityException e) {
                throw new CertificateException(e);
              }
            }
          }
        },
        null);
    factory = context.getSocketFactory();
  }

  private boolean matches(java.security.cert.Certificate certificate) {
    try {
      return MessageDigest.isEqual(
          digest, MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
    } catch (GeneralSecurityException e) {
      return false;
    }
  }

  private HttpsURLConnection open(String path, String session) throws IOException {
    String base = "https://" + host + ":8443";
    HttpsURLConnection c = (HttpsURLConnection) new URL(base + path).openConnection(Proxy.NO_PROXY);
    c.setSSLSocketFactory(factory);
    // The self-signed device identity is its exact pinned certificate at the scanned LAN address.
    c.setHostnameVerifier(
        (name, ssl) -> {
          if (!host.equals(name)) return false;
          try {
            return matches(ssl.getPeerCertificates()[0]);
          } catch (SSLPeerUnverifiedException e) {
            return false;
          }
        });
    c.setUseCaches(false);
    c.setInstanceFollowRedirects(false);
    c.setConnectTimeout(5500);
    c.setReadTimeout(9500);
    if (session != null) c.setRequestProperty("Cookie", session);
    if (!path.equals("/live")) {
      c.setRequestMethod("POST");
      c.setRequestProperty("Origin", base);
      c.setRequestProperty("X-LumaCam", "1");
    }
    return c;
  }

  boolean pair(String code) throws IOException {
    if (stopped || !code.matches("[0-9]{8}")) return false;
    HttpsURLConnection c = open("/pair", null);
    pending = c;
    try {
      c.setDoOutput(true);
      c.setFixedLengthStreamingMode(8);
      try (OutputStream out = c.getOutputStream()) {
        out.write(code.getBytes(StandardCharsets.US_ASCII));
      }
      if (c.getResponseCode() != 204) return false;
      String header = c.getHeaderField("Set-Cookie");
      if (header == null) return false;
      String value = header.split(";", 2)[0];
      if (!value.matches("__Host-luma=[A-Za-z0-9_-]{43}")) return false;
      cookie = value;
      return !stopped;
    } finally {
      c.disconnect();
      pending = null;
    }
  }

  interface FrameSink {
    boolean accept(byte[] jpeg);
  }

  void watch(FrameSink sink) throws IOException {
    if (cookie == null || stopped) throw new IOException();
    HttpsURLConnection c = open("/live", cookie);
    pending = c;
    try {
      if (c.getResponseCode() != 200) throw new IOException("Viewer unavailable");
      try (DataInputStream in = new DataInputStream(new BufferedInputStream(c.getInputStream()))) {
        while (!stopped) {
          if (!line(in).equals("--lumaframe") || !line(in).equals("Content-Type: image/jpeg"))
            throw new IOException();
          String header = line(in);
          if (!header.matches("Content-Length: [0-9]{1,7}")) throw new IOException();
          int size = Integer.parseInt(header.substring(16));
          if (size < 4 || size > 4_000_000 || !line(in).isEmpty()) throw new IOException();
          byte[] bytes = new byte[size];
          in.readFully(bytes);
          if (!line(in).isEmpty() || stopped || !sink.accept(bytes)) break;
        }
      }
    } finally {
      c.disconnect();
      pending = null;
    }
  }

  private static String line(DataInputStream in) throws IOException {
    StringBuilder s = new StringBuilder();
    for (int i = 0; i < 256; i++) {
      int b = in.readUnsignedByte();
      if (b == '\r' && in.readUnsignedByte() == '\n') return s.toString();
      if (b < 32 || b > 126) throw new IOException();
      s.append((char) b);
    }
    throw new IOException();
  }

  @Override
  public void close() {
    stopped = true;
    HttpsURLConnection current = pending;
    if (current != null) current.disconnect();
  }

  void signOut() {
    close();
    String session = cookie;
    cookie = null;
    if (session == null) return;
    try {
      HttpsURLConnection bye = open("/bye", session);
      try {
        bye.getResponseCode();
      } finally {
        bye.disconnect();
      }
    } catch (IOException ignored) {
      /* The sharing device may already have stopped. */
    }
  }
}
