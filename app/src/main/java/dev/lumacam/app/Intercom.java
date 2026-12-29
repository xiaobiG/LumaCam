package dev.lumacam.app;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.SystemClock;
import java.util.concurrent.*;

/** One explicitly paired browser. 16 kHz mono PCM, 100 ms per block, no files. */
final class Intercom implements AutoCloseable {
  static final int RATE = 16000, BLOCK = 3200;
  private final Context context;
  private final Pairing pairing;
  private String owner;
  private AudioRecord mic;
  private AudioTrack speaker;
  private long seen, mutedUntil;
  private ScheduledExecutorService timeout;
  private boolean closed;

  Intercom(Context c, Pairing pairing) {
    context = c.getApplicationContext();
    this.pairing = pairing;
  }

  private boolean reserved;

  synchronized boolean reserve() {
    if (closed
        || busy()
        || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return false;
    reserved = true;
    return true;
  }

  synchronized void unreserve() {
    reserved = false;
  }

  synchronized boolean busy() {
    return owner != null || reserved;
  }

  synchronized boolean join(String token) {
    if (closed
        || !pairing.valid(token)
        || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) return false;
    if (busy()) return false;
    try {
      int in =
          AudioRecord.getMinBufferSize(
              RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
      int out =
          AudioTrack.getMinBufferSize(
              RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
      if (in <= 0 || out <= 0) return false;
      mic =
          new AudioRecord(
              MediaRecorder.AudioSource.VOICE_COMMUNICATION,
              RATE,
              AudioFormat.CHANNEL_IN_MONO,
              AudioFormat.ENCODING_PCM_16BIT,
              Math.max(in, BLOCK * 3));
      speaker =
          new AudioTrack.Builder()
              .setAudioAttributes(
                  new AudioAttributes.Builder()
                      .setUsage(AudioAttributes.USAGE_MEDIA)
                      .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                      .build())
              .setAudioFormat(
                  new AudioFormat.Builder()
                      .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                      .setSampleRate(RATE)
                      .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                      .build())
              .setBufferSizeInBytes(Math.max(out, BLOCK * 4))
              .setTransferMode(AudioTrack.MODE_STREAM)
              .build();
      mic.startRecording();
      speaker.play();
      if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
        release();
        return false;
      }
      owner = token;
      seen = SystemClock.elapsedRealtime();
      timeout = Executors.newSingleThreadScheduledExecutor();
      timeout.scheduleWithFixedDelay(this::check, 1, 1, TimeUnit.SECONDS);
      return true;
    } catch (RuntimeException failure) {
      release();
      return false;
    }
  }

  private synchronized void check() {
    if (owner != null && (!pairing.valid(owner) || SystemClock.elapsedRealtime() - seen > 4000))
      release();
  }

  synchronized byte[] exchange(String token, byte[] data) {
    if (owner == null || !owner.equals(token) || !pairing.valid(token)) return null;
    if (data.length != 0 && data.length != BLOCK) return null;
    seen = SystemClock.elapsedRealtime();
    try {
      if (data.length > 0) {
        speaker.write(data, 0, data.length, AudioTrack.WRITE_NON_BLOCKING);
        mutedUntil = seen + 350;
      }
      byte[] block = new byte[BLOCK];
      int n = mic.read(block, 0, BLOCK, AudioRecord.READ_NON_BLOCKING);
      if (n < 0) {
        release();
        return null;
      }
      if (seen < mutedUntil || n == 0) return new byte[0];
      return n == BLOCK ? block : java.util.Arrays.copyOf(block, n & ~1);
    } catch (RuntimeException broken) {
      release();
      return null;
    }
  }

  synchronized void leave(String token) {
    if (owner != null && owner.equals(token)) release();
  }

  private void release() {
    owner = null;
    if (timeout != null) {
      timeout.shutdownNow();
      timeout = null;
    }
    if (mic != null) {
      try {
        mic.stop();
      } catch (IllegalStateException ignored) {
      }
      mic.release();
      mic = null;
    }
    if (speaker != null) {
      try {
        speaker.pause();
        speaker.flush();
      } catch (IllegalStateException ignored) {
      }
      speaker.release();
      speaker = null;
    }
  }

  public synchronized void close() {
    closed = true;
    release();
  }
}
