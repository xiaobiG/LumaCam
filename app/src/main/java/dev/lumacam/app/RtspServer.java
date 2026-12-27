package dev.lumacam.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;

/**
 * Explicitly enabled, LAN-only RTSP 1.0. TCP interleaving keeps all traffic on the authenticated
 * socket.
 */
final class RtspServer implements AvcTarget {
  private static final String METHODS =
      "OPTIONS, DESCRIBE, SETUP, PLAY, PAUSE, TEARDOWN, GET_PARAMETER";
  private static final Pattern CHANNELS =
      Pattern.compile("(?i)(?:^|;)\\s*interleaved=(\\d{1,3})-(\\d{1,3})(?:;|$)");
  private final ServerSocket listener;
  private final Set<Peer> peers = ConcurrentHashMap.newKeySet();
  private final Semaphore slots = new Semaphore(6);
  private final SecureRandom random = new SecureRandom();
  final InetAddress address;
  final String url;
  private final byte[] auth;
  final String passcode;
  private final Thread acceptor;
  private volatile boolean open = true;
  private volatile byte[] sps, pps;
  private final AtomicBoolean sync = new AtomicBoolean(true);
  private final long started = System.nanoTime();
  private volatile long outputAt = started;

  RtspServer(InetAddress ip, int port) throws IOException {
    if (!(ip instanceof Inet4Address) || !(ip.isSiteLocalAddress() || ip.isLoopbackAddress()))
      throw new IOException("Private network required");
    address = ip;
    byte[] secret = new byte[12];
    random.nextBytes(secret);
    passcode = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
    auth = Base64.getEncoder().encode(("viewer:" + passcode).getBytes(StandardCharsets.US_ASCII));
    listener = new ServerSocket();
    try {
      listener.setReuseAddress(true);
      listener.bind(new InetSocketAddress(ip, port), 6);
    } catch (IOException fail) {
      listener.close();
      throw fail;
    }
    url = "rtsp://" + ip.getHostAddress() + ":" + listener.getLocalPort() + "/live";
    acceptor = new Thread(this::listen, "RTSP listener");
    acceptor.start();
  }

  public boolean active() {
    return open;
  }

  boolean stalled() {
    return System.nanoTime() - outputAt > 12_000_000_000L;
  }

  public boolean ready() {
    return sps != null && pps != null;
  }

  public boolean requestSync() {
    return sync.getAndSet(false);
  }

  public int viewers() {
    int n = 0;
    for (Peer p : peers) if (p.playing) n++;
    return n;
  }

  public void publish(byte[] data, long ptsUs) {
    if (!open) return;
    List<byte[]> frame = new ArrayList<>();
    boolean key = false, video = false;
    for (byte[] nal : H264.split(data)) {
      if (nal.length == 0) continue;
      int type = nal[0] & 31;
      if (type == 7 && nal.length >= 4) sps = nal;
      else if (type == 8) pps = nal;
      else if (type > 0 && type < 24) {
        if (type == 5) key = true;
        if (type <= 5) video = true;
        frame.add(nal);
      }
    }
    if (!ready() || !video) return;
    outputAt = System.nanoTime();
    if (key) {
      frame.add(0, pps);
      frame.add(0, sps);
    }
    H264.Access unit = new H264.Access(ptsUs, frame, key);
    for (Peer p : peers) p.submit(unit);
  }

  private String sdp() {
    byte[] seq = sps;
    String profile =
        String.format(Locale.US, "%02X%02X%02X", seq[1] & 255, seq[2] & 255, seq[3] & 255);
    return "v=0\r\no=- 1 1 IN IP4 "
        + address.getHostAddress()
        + "\r\ns=LumaCam\r\nc=IN IP4 0.0.0.0\r\nt=0 0\r\na=control:*\r\na=range:npt=0-\r\n"
        + "m=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\n"
        + "a=fmtp:96 packetization-mode=1;profile-level-id="
        + profile
        + ";sprop-parameter-sets="
        + Base64.getEncoder().encodeToString(seq)
        + ","
        + Base64.getEncoder().encodeToString(pps)
        + "\r\na=control:trackID=0\r\n";
  }

  private void listen() {
    while (open) {
      try {
        Socket s = listener.accept();
        if (!open
            || !(s.getInetAddress().isSiteLocalAddress() || s.getInetAddress().isLoopbackAddress())
            || !slots.tryAcquire()) {
          s.close();
          continue;
        }
        Peer peer = new Peer(s);
        peers.add(peer);
        if (!open) {
          peer.close();
          return;
        }
        new Thread(peer::run, "RTSP control").start();
      } catch (IOException e) {
        close();
      }
    }
  }

  @Override
  public void close() {
    synchronized (this) {
      if (open) {
        open = false;
        try {
          listener.close();
        } catch (IOException ignored) {
        }
        for (Peer p : peers) p.close();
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

  private static String line(DataInputStream in, int first) throws IOException {
    StringBuilder b = new StringBuilder();
    for (int c = first; b.length() < 4096; c = in.readUnsignedByte()) {
      if (c == '\r' && in.readUnsignedByte() == '\n') return b.toString();
      if (c < 32 || c > 126) throw new IOException();
      b.append((char) c);
    }
    throw new IOException("Invalid RTSP line");
  }

  private final class Peer {
    final Socket socket;
    final String id = Long.toHexString(random.nextLong());
    final int ssrc = random.nextInt();
    final ArrayBlockingQueue<H264.Access> queue = new ArrayBlockingQueue<>(5);
    final AtomicBoolean closed = new AtomicBoolean();
    final Object writeLock = new Object();
    DataOutputStream out;
    volatile boolean playing, waitForKey = true;
    volatile Thread sender;
    boolean setup;
    int channel, seq = random.nextInt(65536), stamp = random.nextInt(), failed;
    long firstUs = -1;
    int lastTimestamp;
    int packets, octets;
    long reportAt;

    Peer(Socket socket) {
      this.socket = socket;
    }

    void close() {
      if (!closed.compareAndSet(false, true)) return;
      playing = false;
      peers.remove(this);
      queue.clear();
      slots.release();
      try {
        socket.close();
      } catch (IOException ignored) {
      }
      if (sender != null) sender.interrupt();
    }

    void submit(H264.Access frame) {
      if (!playing || waitForKey && !frame.key) return;
      if (!queue.offer(frame)) {
        queue.clear();
        waitForKey = true;
        sync.set(true);
      } else if (frame.key) waitForKey = false;
    }

    private void answer(String code, String cseq, String fields, String body) throws IOException {
      synchronized (writeLock) {
        String header =
            "RTSP/1.0 "
                + code
                + "\r\nCSeq: "
                + cseq
                + "\r\nServer: LumaCam\r\n"
                + fields
                + "Content-Length: "
                + body.length()
                + "\r\n\r\n";
        out.writeBytes(header);
        out.writeBytes(body);
        out.flush();
      }
    }

    void run() {
      try {
        socket.setSoTimeout(10000);
        socket.setTcpNoDelay(true);
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        while (open && !closed.get()) {
          int start;
          try {
            start = in.readUnsignedByte();
          } catch (SocketTimeoutException e) {
            if (playing) continue;
            break;
          }
          if (start == '$') {
            int ch = in.readUnsignedByte(), size = in.readUnsignedShort();
            if (!setup || ch != channel + 1 || size > 8192) break;
            in.readFully(new byte[size]);
            continue;
          }
          String[] request = line(in, start).split(" ");
          if (request.length != 3 || !request[2].equals("RTSP/1.0")) break;
          Map<String, String> h = new HashMap<>();
          for (int total = 0; ; ) {
            String field = line(in, in.readUnsignedByte());
            if (field.isEmpty()) break;
            int colon = field.indexOf(':');
            total += field.length();
            if (total > 16384 || colon < 1 || h.size() >= 48) throw new IOException();
            h.put(
                field.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                field.substring(colon + 1).trim());
          }
          String n = h.getOrDefault("cseq", "");
          if (!n.matches("[0-9]{1,10}")) break;
          int body = Integer.parseInt(h.getOrDefault("content-length", "0"));
          if (body < 0 || body > 4096) break;
          if (body > 0) in.readFully(new byte[body]);
          String cmd = request[0];
          if (cmd.equals("OPTIONS")) {
            answer("200 OK", n, "Public: " + METHODS + "\r\n", "");
            continue;
          }
          String supplied = h.getOrDefault("authorization", "");
          if (!supplied.regionMatches(true, 0, "Basic ", 0, 6)
              || !MessageDigest.isEqual(
                  auth, supplied.substring(6).getBytes(StandardCharsets.US_ASCII))) {
            answer("401 Unauthorized", n, "WWW-Authenticate: Basic realm=\"LumaCam\"\r\n", "");
            if (++failed >= 4) break;
            continue;
          }
          String path = request[1].equals("*") ? "*" : URI.create(request[1]).getPath();
          if (!"/live".equals(path)
              && !"/live/".equals(path)
              && !"/live/trackID=0".equals(path)
              && !("*".equals(path) && cmd.equals("GET_PARAMETER"))) {
            answer("404 Not Found", n, "", "");
            continue;
          }
          if (cmd.equals("DESCRIBE")) {
            if (!ready()) {
              answer("503 Service Unavailable", n, "Retry-After: 1\r\n", "");
              continue;
            }
            answer(
                "200 OK",
                n,
                "Content-Base: " + url + "/\r\nContent-Type: application/sdp\r\n",
                sdp());
            continue;
          }
          String session = "Session: " + id + ";timeout=60\r\n";
          if (cmd.equals("SETUP")) {
            String transport = h.getOrDefault("transport", "");
            Matcher channels = CHANNELS.matcher(transport);
            if (!transport.toUpperCase(Locale.ROOT).startsWith("RTP/AVP/TCP")
                || !channels.find()
                || playing) {
              answer("461 Unsupported Transport", n, "", "");
              continue;
            }
            channel = Integer.parseInt(channels.group(1));
            if (channel > 254 || channel + 1 != Integer.parseInt(channels.group(2))) {
              answer("461 Unsupported Transport", n, "", "");
              continue;
            }
            setup = true;
            answer(
                "200 OK",
                n,
                session
                    + "Transport: RTP/AVP/TCP;unicast;interleaved="
                    + channel
                    + "-"
                    + (channel + 1)
                    + "\r\n",
                "");
            continue;
          }
          if (!setup || !id.equals(h.getOrDefault("session", "").split(";", 2)[0])) {
            answer("454 Session Not Found", n, "", "");
            continue;
          }
          switch (cmd) {
            case "PLAY" -> {
              if (playing) {
                answer("455 Method Not Valid in This State", n, "", "");
                continue;
              }
              synchronized (writeLock) {
                if (firstUs >= 0) stamp = lastTimestamp + 6000;
                firstUs = -1;
                waitForKey = true;
                queue.clear();
                answer(
                    "200 OK",
                    n,
                    session
                        + "Range: npt=0.000-\r\nRTP-Info: url="
                        + url
                        + "/trackID=0;seq="
                        + (seq & 65535)
                        + ";rtptime="
                        + Integer.toUnsignedString(stamp)
                        + "\r\n",
                    "");
                playing = true;
                sync.set(true);
              }
              if (sender == null) {
                sender = new Thread(this::send, "RTSP video");
                sender.start();
              }
            }
            case "PAUSE" -> {
              playing = false;
              queue.clear();
              answer("200 OK", n, session, "");
            }
            case "GET_PARAMETER" -> answer("200 OK", n, session, "");
            case "TEARDOWN" -> {
              playing = false;
              answer("200 OK", n, session, "");
              return;
            }
            default -> answer("405 Method Not Allowed", n, "Allow: " + METHODS + "\r\n", "");
          }
        }
      } catch (IOException | IllegalArgumentException ignored) {
      } finally {
        close();
      }
    }

    private void send() {
      try {
        while (open && !closed.get()) {
          H264.Access frame = queue.poll(4, TimeUnit.SECONDS);
          if (frame == null) continue;
          synchronized (writeLock) {
            if (!playing) continue;
            if (firstUs < 0) {
              if (!frame.key) continue;
              firstUs = frame.ptsUs;
            }
            int ts = stamp + (int) ((frame.ptsUs - firstUs) * 90 / 1000);
            lastTimestamp = ts;
            H264.packetize(
                frame.units,
                (payload, last) -> {
                  out.writeByte('$');
                  out.writeByte(channel);
                  out.writeShort(12 + payload.length);
                  out.writeByte(128);
                  out.writeByte(96 | (last ? 128 : 0));
                  out.writeShort(seq++);
                  out.writeInt(ts);
                  out.writeInt(ssrc);
                  out.write(payload);
                  packets++;
                  octets += payload.length;
                });
            if (System.nanoTime() - started >= reportAt) {
              long now = System.currentTimeMillis();
              reportAt = System.nanoTime() - started + 5_000_000_000L;
              out.writeByte('$');
              out.writeByte(channel + 1);
              out.writeShort(28);
              out.writeInt(0x80c80006);
              out.writeInt(ssrc);
              out.writeInt((int) (now / 1000 + 2208988800L));
              out.writeInt((int) ((now % 1000 << 32) / 1000));
              out.writeInt(ts);
              out.writeInt(packets);
              out.writeInt(octets);
            }
            out.flush();
          }
        }
      } catch (IOException | InterruptedException ignored) {
      } finally {
        close();
      }
    }
  }
}
