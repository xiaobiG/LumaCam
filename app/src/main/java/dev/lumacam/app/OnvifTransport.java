package dev.lumacam.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.net.ssl.*;

/** Device-local SOAP only. No proxies, automatic redirects, cookies or ambient credentials. */
final class OnvifTransport implements Onvif.Rpc {
  interface Link {
    InetAddress address();
  }

  private final Link link;
  private final InetAddress local;

  OnvifTransport(Link link, InetAddress local) {
    this.link = link;
    this.local = local;
  }

  @Override
  public String request(URI dest, String action, byte[] body) throws IOException {
    if (!local.equals(link.address()) || Thread.currentThread().isInterrupted())
      throw new IOException("网络已改变，请重试。");
    Onvif.service(dest.toASCIIString(), null);
    boolean secure = "https".equals(dest.getScheme());
    int port = dest.getPort() > 0 ? dest.getPort() : secure ? 443 : 80;
    String path =
        dest.toASCIIString()
            .substring(dest.getScheme().length() + 3 + dest.getRawAuthority().length());
    String header =
        "POST "
            + (path.isEmpty() ? "/" : path)
            + " HTTP/1.1\r\nHost: "
            + dest.getRawAuthority()
            + "\r\nContent-Type: application/soap+xml; charset=utf-8; action=\""
            + action
            + "\"\r\nSOAPAction: \""
            + action
            + "\"\r\nContent-Length: "
            + body.length
            + "\r\nConnection: close\r\n\r\n";
    try (Socket raw = new Socket(Proxy.NO_PROXY)) {
      raw.bind(new InetSocketAddress(local, 0));
      raw.connect(new InetSocketAddress(Onvif.ipv4(dest.getHost()), port), 3500);
      raw.setSoTimeout(4200);
      Socket connection = raw;
      if (secure) {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(raw, dest.getHost(), port, true);
        SSLParameters config = tls.getSSLParameters();
        config.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(config);
        tls.startHandshake();
        connection = tls;
      }
      OutputStream out = connection.getOutputStream();
      out.write(header.getBytes(StandardCharsets.US_ASCII));
      out.write(body);
      out.flush();
      return read(connection.getInputStream());
    } catch (SSLException e) {
      throw new IOException("未能建立可信 HTTPS 连接，请检查设备证书。");
    } catch (SocketTimeoutException e) {
      throw new IOException("设备响应超时，请检查地址和端口。");
    } catch (SocketException e) {
      throw new IOException("无法连接到设备，请检查网络、端口和 ONVIF 开关。");
    }
  }

  private static String line(InputStream in) throws IOException {
    StringBuilder row = new StringBuilder();
    while (row.length() < 4096) {
      int b = in.read();
      if (b == '\r' && in.read() == '\n') return row.toString();
      if (b < 32 && b != '\t' || b > 126) throw new IOException(Onvif.INVALID);
      row.append((char) b);
    }
    throw new IOException(Onvif.INVALID);
  }

  private static int count(String raw, int radix) throws IOException {
    try {
      int n = Integer.parseInt(raw, radix);
      if (n >= 0 && n <= Onvif.LIMIT) return n;
    } catch (NumberFormatException ignored) {
    }
    throw new IOException(Onvif.INVALID);
  }

  static String read(InputStream source) throws IOException {
    final long deadline = System.nanoTime() + 6_000_000_000L;
    DataInputStream in =
        new DataInputStream(
            new BufferedInputStream(
                new FilterInputStream(source) {
                  @Override
                  public int read(byte[] b, int off, int len) throws IOException {
                    if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadline)
                      throw new SocketTimeoutException();
                    return super.read(b, off, len);
                  }
                }));
    String[] status = line(in).split(" ");
    if (status.length < 2 || !status[0].matches("HTTP/1\\.[01]"))
      throw new IOException(Onvif.INVALID);
    if (status[1].equals("401") || status[1].equals("403")) throw new IOException(Onvif.REFUSED);
    if (!status[1].equals("200") && !status[1].equals("500"))
      throw new IOException("服务未返回成功响应，请确认 ONVIF 地址。不接受重定向。");
    int size = -1;
    boolean chunked = false;
    for (int n = 0, length = 0; ; n++) {
      String row = line(in);
      if (row.isEmpty()) break;
      int split = row.indexOf(':');
      length += row.length();
      if (split < 1 || n >= 64 || length > 16384) throw new IOException(Onvif.INVALID);
      String name = row.substring(0, split).trim(), value = row.substring(split + 1).trim();
      if (name.equalsIgnoreCase("Content-Length")) {
        if (size != -1) throw new IOException(Onvif.INVALID);
        size = count(value, 10);
      } else if (name.equalsIgnoreCase("Transfer-Encoding")) {
        if (!value.equalsIgnoreCase("chunked")) throw new IOException(Onvif.INVALID);
        chunked = true;
      }
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    if (chunked) {
      if (size != -1) throw new IOException(Onvif.INVALID);
      for (int i = 0; ; i++) {
        int n = count(line(in).split(";", 2)[0].trim(), 16);
        if (n == 0) break;
        if (n > Onvif.LIMIT - out.size() || i >= 1024) throw new IOException(Onvif.INVALID);
        byte[] chunk = new byte[n];
        in.readFully(chunk);
        out.write(chunk);
        if (!line(in).isEmpty()) throw new IOException(Onvif.INVALID);
      }
    } else if (size >= 0) {
      byte[] block = new byte[size];
      in.readFully(block);
      out.write(block);
    } else {
      byte[] buffer = new byte[4096];
      int n;
      while ((n = in.read(buffer)) != -1) {
        if (out.size() + n > Onvif.LIMIT) throw new IOException(Onvif.INVALID);
        out.write(buffer, 0, n);
      }
    }
    return out.toString("UTF-8");
  }
}
