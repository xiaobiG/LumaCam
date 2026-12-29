package dev.lumacam.app;

import android.content.Context;
import android.os.SystemClock;
import androidx.camera.core.ImageProxy;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import org.webrtc.*;

/** One optional, send-only WebRTC viewer per foreground share. No external ICE servers. */
final class RtcLink implements AutoCloseable {
  private final Context context;
  private final StreamServer server;
  private static boolean ready;
  private volatile Session active;
  private boolean closed;
  private final ScheduledExecutorService worker =
      Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "Luma RTC"));

  RtcLink(Context context, StreamServer server) {
    this.context = context.getApplicationContext();
    this.server = server;
  }

  private static synchronized void initialize(Context context) {
    if (ready) return;
    PeerConnectionFactory.initialize(
        PeerConnectionFactory.InitializationOptions.builder(context)
            .setInjectableLogger((message, severity, tag) -> {}, Logging.Severity.LS_NONE)
            .setEnableInternalTracer(false)
            .createInitializationOptions());

    ready = true;
  }

  boolean viewing() {
    return active != null;
  }

  boolean listening() {
    Session s = active;
    return s != null && s.voice != null;
  }

  String start(String ticket, String id, boolean listen, String offer) {
    Session current;
    Future<String> task;
    synchronized (this) {
      if (closed || active != null || !server.pairing.valid(ticket)) {
        return null;
      }
      Intercom voice = listen ? server.voice() : null;
      if (listen && (voice == null || !voice.reserve())) return null;
      current = new Session(ticket, id, voice);
      active = current;
      task = worker.submit(() -> current.connect(offer));
    }
    try {
      String sdp = task.get(9, TimeUnit.SECONDS);
      if (!keep(ticket, id)) {
        end(current);
        return null;
      }
      return sdp;
    } catch (Exception fail) {
      end(current);
      return null;
    }
  }

  synchronized boolean keep(String ticket, String id) {
    Session s = active;
    if (s == null || !s.ticket.equals(ticket) || !s.id.equals(id) || !server.pairing.valid(ticket))
      return false;
    s.seen = SystemClock.elapsedRealtime();
    return true;
  }

  synchronized void leave(String ticket, String id) {
    Session s = active;
    if (s != null && s.ticket.equals(ticket) && (id == null || s.id.equals(id))) end(s);
  }

  synchronized void cutSound() {
    if (listening()) end(active);
  }

  private synchronized void end(Session session) {
    if (session == null || active != session) return;
    active = null;
    session.ended = true;
    session.gathered.countDown();
    worker.execute(session::release);
  }

  void frame(ImageProxy image, boolean front) {
    Session s = active;
    if (s != null && s.established && !s.ended) {
      try {
        s.push(image, front);
      } catch (RuntimeException e) {
        end(s);
      }
    }
  }

  @Override
  public synchronized void close() {
    if (closed) return;
    closed = true;
    end(active);
    worker.shutdown();
  }

  private static final class Description implements SdpObserver {
    private final CompletableFuture<SessionDescription> result = new CompletableFuture<>();

    @Override
    public void onCreateSuccess(SessionDescription s) {
      result.complete(s);
    }

    @Override
    public void onSetSuccess() {
      result.complete(null);
    }

    @Override
    public void onCreateFailure(String ignored) {
      result.completeExceptionally(new IOException());
    }

    @Override
    public void onSetFailure(String ignored) {
      result.completeExceptionally(new IOException());
    }

    SessionDescription get() throws Exception {
      return result.get(2, TimeUnit.SECONDS);
    }
  }

  private final class Session implements PeerConnection.Observer {
    final String ticket, id;
    final Intercom voice;
    private PeerConnectionFactory factory;
    private PeerConnection peer;
    private VideoSource video;
    private VideoTrack track;
    private AudioSource mic;
    private AudioTrack sound;
    private ScheduledFuture<?> check;
    private final PlaneCopy copy = new PlaneCopy();
    private final CountDownLatch gathered = new CountDownLatch(1);
    private volatile boolean ended, established;
    private volatile long seen;
    private long lastFrame;

    Session(String ticket, String id, Intercom voice) {
      this.ticket = ticket;
      this.id = id;
      this.voice = voice;
    }

    String connect(String offer) throws Exception {
      initialize(context);
      if (ended) throw new IOException();
      PeerConnectionFactory.Options options = new PeerConnectionFactory.Options();
      // Enumerate bound interfaces even if the Android network monitor
      // reports none. StreamServer already watches the chosen LAN, and
      // RtcSignal returns only its private IPv4 UDP host candidates.
      options.disableNetworkMonitor = true;
      factory =
          PeerConnectionFactory.builder()
              .setOptions(options)
              .setVideoEncoderFactory(new SoftwareVideoEncoderFactory())
              .setVideoDecoderFactory(new SoftwareVideoDecoderFactory())
              .createPeerConnectionFactory();
      PeerConnection.RTCConfiguration config =
          new PeerConnection.RTCConfiguration(Collections.emptyList());
      config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
      config.tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED;
      config.bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE;
      peer = factory.createPeerConnection(config, this);
      if (peer == null || ended) throw new IOException();
      peer.setAudioPlayout(false);
      if (voice == null) peer.setAudioRecording(false);
      Description remote = new Description();
      peer.setRemoteDescription(
          remote, new SessionDescription(SessionDescription.Type.OFFER, offer));
      remote.get();
      if (ended) throw new IOException();
      video = factory.createVideoSource(false);
      video.getCapturerObserver().onCapturerStarted(true);
      track = factory.createVideoTrack("live-video", video);
      peer.addTrack(track, Collections.singletonList("camera"));
      if (voice != null) {
        if (server.voice() != voice || ended) throw new IOException();
        mic = factory.createAudioSource(new MediaConstraints());
        sound = factory.createAudioTrack("live-sound", mic);
        peer.addTrack(sound, Collections.singletonList("camera"));
      }
      Description created = new Description();
      peer.createAnswer(created, new MediaConstraints());
      SessionDescription answer = created.get();
      if (ended) throw new IOException();
      Description local = new Description();
      peer.setLocalDescription(local, answer);
      local.get();
      gathered.await(1800, TimeUnit.MILLISECONDS);
      if (ended) throw new IOException();
      String result =
          RtcSignal.answer(peer.getLocalDescription().description, server.address.getHostAddress());
      seen = SystemClock.elapsedRealtime();
      check =
          worker.scheduleWithFixedDelay(
              () -> {
                if (SystemClock.elapsedRealtime() - seen > 7000 || !server.pairing.valid(ticket))
                  end(this);
              },
              1,
              1,
              TimeUnit.SECONDS);
      return result;
    }

    synchronized void push(ImageProxy frame, boolean mirror) {
      long t = System.nanoTime();
      if (ended || video == null || t - lastFrame < 66_000_000L) return;
      lastFrame = t;
      int w = frame.getWidth(),
          h = frame.getHeight(),
          rotation = frame.getImageInfo().getRotationDegrees();
      JavaI420Buffer image =
          JavaI420Buffer.allocate(rotation % 180 == 0 ? w : h, rotation % 180 == 0 ? h : w);
      VideoFrame wrapped = new VideoFrame(image, 0, t);
      try {
        for (int i = 0; i < 3; i++) {
          ImageProxy.PlaneProxy plane = frame.getPlanes()[i];
          ByteBuffer dest =
              i == 0 ? image.getDataY() : i == 1 ? image.getDataU() : image.getDataV();
          int stride =
              i == 0 ? image.getStrideY() : i == 1 ? image.getStrideU() : image.getStrideV();
          int div = i == 0 ? 1 : 2;
          copy.transfer(
              plane.getBuffer(),
              plane.getRowStride(),
              plane.getPixelStride(),
              w / div,
              h / div,
              rotation,
              mirror,
              dest,
              stride,
              1);
        }
        video.getCapturerObserver().onFrameCaptured(wrapped);
      } finally {
        wrapped.release();
      }
    }

    synchronized void release() {
      if (check != null) check.cancel(false);
      try {
        if (sound != null) sound.setEnabled(false);
        if (peer != null) peer.dispose();
        if (track != null) track.dispose();
        if (video != null) {
          video.getCapturerObserver().onCapturerStopped();
          video.dispose();
        }
        if (sound != null) sound.dispose();
        if (mic != null) mic.dispose();
        if (factory != null) factory.dispose();
      } finally {
        if (voice != null) voice.unreserve();
      }
    }

    public void onConnectionChange(PeerConnection.PeerConnectionState state) {
      switch (state) {
        case CONNECTED -> established = true;
        case FAILED, CLOSED, DISCONNECTED -> end(this);
        default -> {}
      }
    }

    public void onIceConnectionChange(PeerConnection.IceConnectionState state) {
      switch (state) {
        case CONNECTED, COMPLETED -> established = true;
        case FAILED, CLOSED, DISCONNECTED -> end(this);
        default -> {}
      }
    }

    public void onIceGatheringChange(PeerConnection.IceGatheringState s) {
      if (s == PeerConnection.IceGatheringState.COMPLETE) gathered.countDown();
    }

    public void onIceConnectionReceivingChange(boolean value) {}

    public void onSignalingChange(PeerConnection.SignalingState state) {}

    public void onIceCandidate(IceCandidate candidate) {}

    public void onIceCandidatesRemoved(IceCandidate[] values) {}

    public void onAddStream(MediaStream stream) {}

    public void onRemoveStream(MediaStream stream) {}

    public void onDataChannel(DataChannel channel) {}

    public void onRenegotiationNeeded() {}
  }
}
