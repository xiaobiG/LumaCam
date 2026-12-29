package dev.lumacam.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import javax.net.ssl.*;

/** Bounded HTTPS viewer with optional voice. One request per connection, no file paths. */
final class StreamServer implements Closeable {
  private static final byte[] EMPTY = new byte[0];
  private static final String COMMON =
      "Cache-Control: no-store\r\n"
          + "X-Content-Type-Options: nosniff\r\n"
          + "X-Frame-Options: DENY\r\n"
          + "Referrer-Policy: no-referrer\r\n"
          + "Content-Security-Policy: default-src 'self'; base-uri 'none'; object-src 'none';"
          + " form-action 'self'; frame-ancestors 'none'; img-src 'self' blob:\r\n"
          + "Connection: close\r\n";
  final Pairing pairing;
  final RtcLink rtc;

  int viewerCount() {
    return viewers.get() + (rtc.viewing() ? 1 : 0);
  }

  private volatile Intercom voice;

  Intercom voice() {
    return voice;
  }

  synchronized void enableVoice(Intercom call) {
    if (running && voice == null) voice = call;
    else call.close();
  }

  synchronized void disableVoice() {
    rtc.cutSound();
    Intercom call = voice;
    voice = null;
    if (call != null) call.close();
  }

  final String url, fingerprint;
  final InetAddress address;
  final AtomicInteger viewers = new AtomicInteger();
  private final Map<String, byte[]> web;
  private final SSLServerSocket listener;
  private final Set<Socket> connections = ConcurrentHashMap.newKeySet();
  private final ThreadPoolExecutor workers =
      new ThreadPoolExecutor(
          0, 10, 15, TimeUnit.SECONDS, new SynchronousQueue<>(), r -> new Thread(r, "Luma viewer"));
  private final Semaphore slots = new Semaphore(4);
  private final LongSupplier clock;
  private final Object changed = new Object();
  private final Thread acceptor;
  private volatile boolean running = true;
  private volatile byte[] last;
  private volatile long received;
  private String host;

  StreamServer(
      android.content.Context context,
      SSLContext tls,
      InetAddress ip,
      int port,
      String hash,
      Map<String, byte[]> assets,
      LongSupplier elapsed)
      throws IOException {
    if (!ip.isSiteLocalAddress() && !ip.isLoopbackAddress())
      throw new IOException("Local address required");
    address = ip;
    web = assets;
    fingerprint = hash;
    clock = elapsed;
    pairing = new Pairing(elapsed);
    rtc = new RtcLink(context, this);
    listener = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket();
    try {
      listener.setReuseAddress(true);
      List<String> versions = new ArrayList<>(Arrays.asList(listener.getSupportedProtocols()));
      versions.retainAll(Arrays.asList("TLSv1.3", "TLSv1.2"));
      if (versions.isEmpty()) throw new SSLException("TLS unavailable");
      listener.setEnabledProtocols(versions.toArray(new String[0]));
      listener.bind(new InetSocketAddress(ip, port), 10);
    } catch (IOException | RuntimeException e) {
      listener.close();
      throw e;
    }
    host = ip.getHostAddress() + ":" + listener.getLocalPort();
    url = "https://" + host;
    acceptor = new Thread(this::listen, "Luma HTTPS");
    acceptor.start();
  }

  boolean active() {
    return running;
  }

  void publish(byte[] jpeg) {
    synchronized (changed) {
      if (!running) return;
      received = clock.getAsLong();
      last = jpeg;
      changed.notifyAll();
    }
  }

  void resetFrame() {
    synchronized (changed) {
      last = null;
    }
  }

  private void listen() {
    try {
      while (running) {
        Socket s = listener.accept();
        connections.add(s);
        try {
          if (!running
              || !(s.getInetAddress().isSiteLocalAddress()
                  || s.getInetAddress().isLoopbackAddress()))
            throw new RejectedExecutionException();
          workers.execute(
              () -> {
                try (Socket socket = s) {
                  socket.setSoTimeout(6000);
                  socket.setTcpNoDelay(true);
                  serve(socket);
                } catch (IOException | RuntimeException ignored) {
                  // Invalid input, interrupted stream or aborted TLS. No request data is logged.
                } finally {
                  connections.remove(s);
                }
              });
        } catch (RejectedExecutionException busy) {
          connections.remove(s);
          try {
            s.close();
          } catch (IOException ignored) {
          }
        }
      }
    } catch (IOException stopped) {
      close();
    }
  }

  private static String line(InputStream in) throws IOException {
    StringBuilder line = new StringBuilder();
    for (int i = 0; i < 4096; i++) {
      int c = in.read();
      if (c == '\r' && in.read() == '\n') return line.toString();
      if (c < 32 || c > 126) throw new IOException();
      line.append((char) c);
    }
    throw new IOException("Header too long");
  }

  private static void ascii(OutputStream out, String s) throws IOException {
    out.write(s.getBytes(StandardCharsets.US_ASCII));
  }

  private static void reply(OutputStream out, String status, String type, byte[] data, String extra)
      throws IOException {
    ascii(
        out,
        "HTTP/1.1 "
            + status
            + "\r\n"
            + COMMON
            + extra
            + "Content-Type: "
            + type
            + "\r\nContent-Length: "
            + data.length
            + "\r\n\r\n");
    out.write(data);
    out.flush();
  }

  private static void status(OutputStream out, String code) throws IOException {
    reply(out, code, "text/plain", EMPTY, "");
  }

  private void serve(Socket s) throws IOException {
    DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
    OutputStream out = new BufferedOutputStream(s.getOutputStream());
    String[] request = line(in).split(" ");
    if (request.length != 3 || !"HTTP/1.1".equals(request[2])) {
      status(out, "400 Bad Request");
      return;
    }
    Map<String, String> headers = new HashMap<>();
    int total = 0;
    while (true) {
      String field = line(in);
      if (field.isEmpty()) break;
      total += field.length();
      int i = field.indexOf(':');
      if (total > 16384 || i < 1 || headers.size() > 60) throw new IOException();
      String key = field.substring(0, i).trim().toLowerCase(Locale.ROOT);
      if (headers.put(key, field.substring(i + 1).trim()) != null) throw new IOException();
    }
    if (!host.equals(headers.get("host"))
        || headers.containsKey("transfer-encoding")
        || (headers.containsKey("origin") && !url.equals(headers.get("origin")))
        || "cross-site".equals(headers.get("sec-fetch-site"))) {
      status(out, "403 Forbidden");
      return;
    }
    String path = request[1].split("\\?", 2)[0];
    if (path.equals("/")) path = "/index.html";
    String token = null;
    for (String field : headers.getOrDefault("cookie", "").split(";")) {
      String value = field.trim();
      if (value.startsWith("__Host-luma=")) token = value.substring("__Host-luma=".length());
    }
    if (request[0].equals("POST")) {
      if (!url.equals(headers.get("origin")) || !"1".equals(headers.get("x-lumacam"))) {
        status(out, "403 Forbidden");
        return;
      }
      Intercom call = voice;
      if (path.startsWith("/rtc/")) {
        if (!pairing.valid(token)) {
          status(out, "401 Unauthorized");
          return;
        }
        String id = headers.getOrDefault("x-luma-rtc", "");
        String length = headers.getOrDefault("content-length", "0");
        if (!id.matches("[0-9a-f]{32}") || !length.matches("[0-9]{1,5}")) {
          status(out, "400 Bad Request");
          return;
        }
        int n = Integer.parseInt(length);
        if (n == 0 && path.equals("/rtc/end")) {
          rtc.leave(token, id);
          status(out, "204 No Content");
        } else if (n == 0 && path.equals("/rtc/keep")) {
          status(out, rtc.keep(token, id) ? "204 No Content" : "409 Conflict");
        } else if (n > 0
            && n <= RtcSignal.LIMIT
            && (path.equals("/rtc/video") || path.equals("/rtc/audio"))) {
          boolean listen = path.equals("/rtc/audio");
          if (listen && call == null) {
            status(out, "403 Forbidden");
            return;
          }
          byte[] bytes = new byte[n];
          in.readFully(bytes);
          String offer;
          try {
            offer = RtcSignal.offer(bytes, listen);
          } catch (IOException malformed) {
            status(out, "400 Bad Request");
            return;
          }
          String answer = rtc.start(token, id, listen, offer);
          if (answer == null) status(out, "409 Conflict");
          else
            reply(out, "200 OK", "application/sdp", answer.getBytes(StandardCharsets.US_ASCII), "");
        } else status(out, "400 Bad Request");
        return;
      }
      if (path.startsWith("/talk/")) {
        if (!pairing.valid(token)) {
          status(out, "401 Unauthorized");
          return;
        }
        if (call == null) {
          status(out, "403 Forbidden");
          return;
        }
        String size = headers.getOrDefault("content-length", "0");
        if (path.equals("/talk/start") && size.equals("0")) {
          status(out, call.join(token) ? "204 No Content" : "409 Conflict");
        } else if (path.equals("/talk/end") && size.equals("0")) {
          call.leave(token);
          status(out, "204 No Content");
        } else if (path.equals("/talk/pcm")
            && (size.equals("0") || size.equals(Integer.toString(Intercom.BLOCK)))) {
          byte[] data = new byte[Integer.parseInt(size)];
          in.readFully(data);
          byte[] result = call.exchange(token, data);
          if (result == null) status(out, "409 Conflict");
          else reply(out, "200 OK", "application/octet-stream", result, "");
        } else status(out, "400 Bad Request");
        return;
      }
      if (path.equals("/bye")) {
        rtc.leave(token, null);
        if (call != null) call.leave(token);
        pairing.revoke(token);
        reply(
            out,
            "204 No Content",
            "text/plain",
            EMPTY,
            "Set-Cookie: __Host-luma=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Strict\r\n");
        return;
      }
      if (!path.equals("/pair") || !"8".equals(headers.get("content-length"))) {
        status(out, "400 Bad Request");
        return;
      }
      byte[] code = new byte[8];
      in.readFully(code);
      String ticket = pairing.accept(new String(code, StandardCharsets.US_ASCII));
      if (ticket == null) {
        status(out, pairing.blockedSeconds() > 0 ? "429 Too Many Requests" : "401 Unauthorized");
        return;
      }
      reply(
          out,
          "204 No Content",
          "text/plain",
          EMPTY,
          "Set-Cookie: __Host-luma=" + ticket + "; Path=/; Secure; HttpOnly; SameSite=Strict\r\n");
      return;
    }
    if (!request[0].equals("GET")) {
      status(out, "405 Method Not Allowed");
      return;
    }
    if (web.containsKey(path)) {
      reply(
          out,
          "200 OK",
          path.endsWith(".js")
              ? "text/javascript; charset=utf-8"
              : path.endsWith(".css") ? "text/css; charset=utf-8" : "text/html; charset=utf-8",
          web.get(path),
          "");
      return;
    }
    if (!pairing.valid(token)) {
      status(out, "401 Unauthorized");
      return;
    }
    switch (path) {
      case "/talk":
        status(out, voice != null ? "204 No Content" : "403 Forbidden");
        break;
      case "/state":
        status(out, "204 No Content");
        break;
      case "/still":
        byte[] frame = last;
        if (frame == null || clock.getAsLong() - received > 4000) {
          status(out, "503 Service Unavailable");
          return;
        }
        reply(
            out,
            "200 OK",
            "image/jpeg",
            frame,
            "Content-Disposition: attachment; filename=\"LumaCam.jpg\"\r\n");
        break;
      case "/live":
        if (!slots.tryAcquire()) {
          status(out, "503 Service Unavailable");
          return;
        }
        viewers.incrementAndGet();
        try {
          stream(out, token);
        } finally {
          viewers.decrementAndGet();
          slots.release();
        }
        break;
      default:
        status(out, "404 Not Found");
    }
  }

  private void stream(OutputStream out, String token) throws IOException {
    ascii(
        out,
        "HTTP/1.1 200 OK\r\n"
            + COMMON
            + "Content-Type: multipart/x-mixed-replace; boundary=lumaframe\r\n\r\n");
    out.flush();
    byte[] previous = null;
    long sent = clock.getAsLong();
    while (running && pairing.valid(token)) {
      byte[] frame;
      synchronized (changed) {
        frame = last;
        if (frame == previous || frame == null) {
          if (clock.getAsLong() - sent > 8000) return;
          try {
            changed.wait(1000);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return;
          }
          continue;
        }
      }
      if (clock.getAsLong() - received > 4000) return;
      ascii(
          out,
          "--lumaframe\r\nContent-Type: image/jpeg\r\nContent-Length: "
              + frame.length
              + "\r\n\r\n");
      out.write(frame);
      ascii(out, "\r\n");
      out.flush();
      previous = frame;
      sent = clock.getAsLong();
    }
  }

  @Override
  public void close() {
    synchronized (this) {
      if (running) {
        running = false;
        pairing.close();
        rtc.close();
        disableVoice();
        synchronized (changed) {
          last = null;
          changed.notifyAll();
        }
        try {
          listener.close();
        } catch (IOException ignored) {
        }
        workers.shutdownNow();
        // TLS close_notify may block on a slow peer. All sessions are already
        // invalidated, frames discarded and the listening socket closed.
        if (!connections.isEmpty()) new Thread(this::closePeers, "Luma shutdown").start();
      }
    }
    // Android can retain the listening descriptor until the blocked accept() returns.
    // Do not hold the server monitor or wait on the listener from its own error path.
    if (Thread.currentThread() != acceptor) {
      try {
        acceptor.join(150);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private void closePeers() {
    for (Socket socket : connections) {
      try {
        socket.close();
      } catch (IOException ignored) {
      }
    }
  }
}
