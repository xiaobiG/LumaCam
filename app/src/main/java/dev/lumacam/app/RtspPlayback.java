package dev.lumacam.app;

import android.net.Uri;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import java.io.*;
import java.net.*;
import javax.net.SocketFactory;

/**
 * Media3 extracts login information in memory. Never put the authenticated URI into saved state.
 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class RtspPlayback {
  static RtspMediaSource source(String raw, SessionLogin login) {
    URI address = StreamAddress.validate(raw);
    Uri uri = Uri.parse(address.toASCIIString());
    RtspMediaSource.Factory factory =
        new RtspMediaSource.Factory()
            .setDebugLoggingEnabled(false)
            .setForceUseRtpTcp(true)
            .setTimeoutMs(7000);
    if (login != null) {
      try {
        InetAddress host = Onvif.ipv4(address.getHost());
        factory.setSocketFactory(
            new OriginSockets(host, address.getPort() < 0 ? 554 : address.getPort()));
      } catch (IOException invalid) {
        throw new IllegalArgumentException();
      }
      String userInfo = Uri.encode(login.rtspUserInfo(address), ":");
      uri = uri.buildUpon().encodedAuthority(userInfo + "@" + address.getRawAuthority()).build();
    }
    return factory.createMediaSource(MediaItem.fromUri(uri));
  }

  /** With credentials present, only the explicitly selected IPv4 and port are reachable. */
  private static final class OriginSockets extends SocketFactory {
    private final InetAddress host;
    private final int port;

    OriginSockets(InetAddress host, int port) {
      this.host = host;
      this.port = port;
    }

    @Override
    public Socket createSocket(String target, int requested) throws IOException {
      if (!host.getHostAddress().equals(target) || port != requested)
        throw new IOException("Unexpected RTSP endpoint");
      Socket socket = new Socket(Proxy.NO_PROXY);
      try {
        socket.connect(new InetSocketAddress(host, port), 5000);
        return socket;
      } catch (IOException problem) {
        socket.close();
        throw problem;
      }
    }

    @Override
    public Socket createSocket(InetAddress target, int requested) throws IOException {
      return createSocket(target.getHostAddress(), requested);
    }

    @Override
    public Socket createSocket(InetAddress h, int p, InetAddress l, int lp) throws IOException {
      throw new IOException();
    }

    @Override
    public Socket createSocket(String h, int p, InetAddress l, int lp) throws IOException {
      throw new IOException();
    }
  }
}
