package dev.lumacam.app;

import android.media.MediaCodec;
import android.os.SystemClock;
import com.pedro.common.ConnectChecker;
import com.pedro.rtmp.rtmp.RtmpClient;
import com.pedro.srt.srt.SrtClient;
import java.net.URI;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Outbound video only. Keep the endpoint in memory and discard library diagnostic text. */
final class Publisher implements AvcTarget, ConnectChecker {
  private final URI endpoint;
  private final RtmpClient rtmp;
  private final SrtClient srt;
  private final AtomicBoolean keyRequest = new AtomicBoolean();
  private volatile boolean closed, connected;
  private volatile long lastVideo = SystemClock.elapsedRealtime();
  private volatile long bitrate;
  private long first = -1;
  private byte[] sps, pps;
  private boolean opening;

  Publisher(URI dest) {
    endpoint = dest;
    if ("rtmp".equals(dest.getScheme())) {
      rtmp = new RtmpClient(this);
      srt = null;
      rtmp.setOnlyVideo(true);
      rtmp.setLogs(false);
      rtmp.setFps(15);
      rtmp.setSocketTimeout(6000);
    } else {
      srt = new SrtClient(this);
      rtmp = null;
      srt.setOnlyVideo(true);
      srt.setLogs(false);
      srt.setSocketTimeout(6000);
    }
  }

  @Override
  public void configure(int width, int height) {
    if (rtmp != null) rtmp.setVideoResolution(width, height);
  }

  String protocol() {
    return rtmp != null ? "RTMP" : "SRT";
  }

  String label() {
    return protocol()
        + (connected ? " · " + (bitrate > 0 ? bitrate / 1000 + " kb/s" : "推流中") : " · 连接中");
  }

  boolean stalled() {
    return SystemClock.elapsedRealtime() - lastVideo > 18000;
  }

  public int viewers() {
    return 1;
  }

  public boolean active() {
    return !closed;
  }

  public boolean ready() {
    return connected;
  }

  public boolean requestSync() {
    return keyRequest.getAndSet(false);
  }

  private static ByteBuffer annex(byte[] unit) {
    ByteBuffer b = ByteBuffer.allocate(unit.length + 4);
    b.putInt(1).put(unit).flip();
    return b;
  }

  @Override
  public synchronized void publish(byte[] bytes, long ptsUs) {
    if (closed) return;
    List<byte[]> units = H264.split(bytes);
    for (byte[] nal : units) {
      if (nal.length < 1) continue;
      if ((nal[0] & 31) == 7) sps = nal;
      if ((nal[0] & 31) == 8) pps = nal;
    }
    if (!opening && sps != null && pps != null) {
      opening = true;
      if (rtmp != null) {
        rtmp.setVideoInfo(annex(sps), annex(pps), null);
        rtmp.connect(endpoint.toASCIIString());
      } else {
        srt.setVideoInfo(annex(sps), annex(pps), null);
        srt.connect(endpoint.toASCIIString());
      }
    }
    if (!connected) return;
    for (byte[] unit : units) {
      if (unit.length == 0) continue;
      int type = unit[0] & 31;
      if (type != 1 && type != 5) continue;
      if (first < 0) {
        if (type != 5) continue;
        first = ptsUs;
      }
      ByteBuffer data = annex(unit);
      MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
      info.set(
          0,
          data.remaining(),
          Math.max(0, ptsUs - first),
          type == 5 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
      if (rtmp != null) rtmp.sendVideo(data, info);
      else srt.sendVideo(data, info);
      lastVideo = SystemClock.elapsedRealtime();
    }
  }

  @Override
  public void onConnectionStarted(String ignored) {}

  @Override
  public void onNewBitrate(long value) {
    bitrate = value;
  }

  @Override
  public void onAuthSuccess() {}

  @Override
  public void onAuthError() {
    close();
  }

  @Override
  public void onConnectionFailed(String ignored) {
    close();
  }

  @Override
  public void onDisconnect() {
    close();
  }

  @Override
  public void onConnectionSuccess() {
    if (!closed) {
      connected = true;
      keyRequest.set(true);
    }
  }

  public synchronized void close() {
    if (closed) return;
    closed = true;
    connected = false;
    if (opening) {
      if (rtmp != null) rtmp.disconnect();
      else srt.disconnect();
    }
  }
}
