package dev.lumacam.app;

import android.media.*;
import android.os.Bundle;
import androidx.camera.core.ImageProxy;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Used and released on the CameraX analysis executor, never on the main thread. */
final class AvcEncoder implements AutoCloseable {
  final AvcTarget server;
  private MediaCodec codec;
  private final PlaneCopy copier = new PlaneCopy();
  private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
  private long submitted = -1;
  private int width, height;

  AvcEncoder(AvcTarget s) {
    server = s;
  }

  private void init(int w, int h) throws IOException {
    server.configure(w, h);
    width = w;
    height = h;
    MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
    f.setInteger(
        MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
    f.setInteger(MediaFormat.KEY_BIT_RATE, w * h > 500000 ? 2600000 : 1150000);
    f.setInteger(MediaFormat.KEY_FRAME_RATE, 15);
    f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
    codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
    codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
    codec.start();
  }

  private void publish(ByteBuffer buffer, long pts) {
    if (buffer == null) return;
    byte[] data = new byte[buffer.remaining()];
    buffer.get(data);
    server.publish(data, pts);
  }

  private void drain() {
    for (; ; ) {
      int index = codec.dequeueOutputBuffer(info, 0);
      if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
        MediaFormat format = codec.getOutputFormat();
        publish(format.getByteBuffer("csd-0"), 0);
        publish(format.getByteBuffer("csd-1"), 0);
      } else if (index < 0) return;
      else {
        try {
          ByteBuffer data = codec.getOutputBuffer(index);
          if (data != null && info.size > 0) {
            data.position(info.offset);
            data.limit(info.offset + info.size);
            publish(data, info.presentationTimeUs);
          }
        } finally {
          codec.releaseOutputBuffer(index, false);
        }
      }
    }
  }

  void offer(ImageProxy image, boolean front) throws IOException {
    int rotation = image.getImageInfo().getRotationDegrees();
    int w = image.getWidth(), h = image.getHeight();
    int outW = rotation % 180 == 0 ? w : h, outH = rotation % 180 == 0 ? h : w;
    if (codec == null) init(outW, outH);
    if (outW != width || outH != height) throw new IOException("Dimensions changed");
    drain();
    long pts = image.getImageInfo().getTimestamp() / 1000;
    if (submitted >= 0
        && pts - submitted < (server.ready() && server.viewers() == 0 ? 600000 : 60000)) return;
    int index = codec.dequeueInputBuffer(0);
    if (index < 0) return;
    if (server.requestSync()) {
      Bundle options = new Bundle();
      options.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
      codec.setParameters(options);
    }
    Image target = codec.getInputImage(index);
    if (target == null) throw new IOException("YUV input unavailable");
    Image.Plane[] dest = target.getPlanes();
    for (int i = 0; i < 3; i++) {
      ImageProxy.PlaneProxy p = image.getPlanes()[i];
      int scale = i == 0 ? 1 : 2;
      copier.transfer(
          p.getBuffer(),
          p.getRowStride(),
          p.getPixelStride(),
          w / scale,
          h / scale,
          rotation,
          front,
          dest[i].getBuffer(),
          dest[i].getRowStride(),
          dest[i].getPixelStride());
    }
    codec.queueInputBuffer(index, 0, width * height * 3 / 2, pts, 0);
    submitted = pts;
    drain();
  }

  public void close() {
    if (codec != null) {
      try {
        codec.stop();
      } catch (RuntimeException ignored) {
      }
      codec.release();
      codec = null;
    }
  }
}
