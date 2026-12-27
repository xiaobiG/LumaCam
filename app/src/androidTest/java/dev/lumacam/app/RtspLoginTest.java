package dev.lumacam.app;

import static com.google.common.truth.Truth.assertThat;

import android.content.Context;
import android.graphics.ImageFormat;
import android.media.ImageReader;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.net.*;
import java.util.Base64;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.*;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class RtspLoginTest {
  /** Synthetic 160x120 teal IDR, generated with the FFmpeg color source and libx264. */
  private static byte[] unit(String... encoded) throws Exception {
    ByteArrayOutputStream data = new ByteArrayOutputStream();
    for (String part : encoded) {
      data.write(new byte[] {0, 0, 0, 1});
      data.write(Base64.getDecoder().decode(part));
    }
    return data.toByteArray();
  }

  @Test
  public void authenticatedVideoReachesMedia3Renderer() throws Exception {
    var inst = InstrumentationRegistry.getInstrumentation();
    Context ctx = inst.getTargetContext();
    byte[] config = unit("Z0LACtwoR+XARAAAAwAEAAADAGI8SJ4=", "aM4PyA==");
    byte[] frame =
        unit(
            "ZYiEOhGKAAIRccAAQDI4AAg0ycnJycnJycnJ1111111111111111111111111111114=",
            "ZQUiIQ6EYoAAhFxwABAMjgACDTJycnJycnJycnXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXgA==");
    CountDownLatch first = new CountDownLatch(1);
    AtomicBoolean rendered = new AtomicBoolean();
    AtomicInteger error = new AtomicInteger();
    AtomicReference<ExoPlayer> ref = new AtomicReference<>();
    ScheduledExecutorService sampler = Executors.newSingleThreadScheduledExecutor();
    try (RtspServer server = new RtspServer(LocalTls.address(ctx), 0);
        ImageReader output = ImageReader.newInstance(160, 120, ImageFormat.PRIVATE, 4)) {
      server.publish(config, 0);
      AtomicLong stamp = new AtomicLong();
      sampler.scheduleAtFixedRate(
          () -> server.publish(frame, stamp.getAndAdd(83333)), 100, 83, TimeUnit.MILLISECONDS);
      try {
        inst.runOnMainSync(
            () -> {
              ExoPlayer player = new ExoPlayer.Builder(ctx).build();
              ref.set(player);
              player.setVideoSurface(output.getSurface());
              player.addListener(
                  new Player.Listener() {
                    @Override
                    public void onPlayerError(PlaybackException e) {
                      error.set(e.errorCode);
                      first.countDown();
                    }

                    @Override
                    public void onRenderedFirstFrame() {
                      rendered.set(true);
                      first.countDown();
                    }
                  });
              player.setMediaSource(
                  RtspPlayback.source(
                      server.url,
                      new SessionLogin(URI.create(server.url), "viewer", server.passcode)));
              player.prepare();
              player.play();
            });
        assertThat(first.await(18, TimeUnit.SECONDS)).isTrue();
        assertThat(error.get()).isEqualTo(0);
        assertThat(rendered.get()).isTrue();
        assertThat(server.viewers()).isEqualTo(1);
      } finally {
        inst.runOnMainSync(
            () -> {
              if (ref.get() != null) ref.get().release();
            });
      }
    } finally {
      sampler.shutdownNow();
    }
  }
}
