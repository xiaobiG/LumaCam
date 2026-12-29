package dev.lumacam.app;

import java.io.*;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

/**
 * Seekable container for the MP4 muxer. One random AES key per file, wrapped by Android Keystore.
 * GCM binds each record to its block number. Every rewrite gets a new random IV. A separate
 * authenticated length record is committed last.
 */
final class VaultFile implements Closeable {
  static final int BLOCK = 65536;
  private static final int OVERHEAD = 12 + 16, HEADER = 8 + 32 + OVERHEAD + 8 + OVERHEAD;
  private static final long LIMIT = 2_100_000_000L;
  private static final byte[] MAGIC = {'L', 'U', 'M', 'A', 1, 0, 0, 0};
  private final RandomAccessFile file;
  private SecretKey key;
  private byte[] cache = new byte[BLOCK];
  private long size, loaded = -1;
  private final boolean writing;
  private boolean dirty, closed, broken;

  private static byte[] crypt(SecretKey secret, boolean encrypt, byte[] aad, byte[] data)
      throws IOException {
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      if (encrypt) {
        cipher.init(Cipher.ENCRYPT_MODE, secret);
        cipher.updateAAD(aad);
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IOException("Invalid IV length");
        return ByteBuffer.allocate(data.length + OVERHEAD)
            .put(iv)
            .put(cipher.doFinal(data))
            .array();
      }
      cipher.init(Cipher.DECRYPT_MODE, secret, new GCMParameterSpec(128, data, 0, 12));
      cipher.updateAAD(aad);
      return cipher.doFinal(data, 12, data.length - 12);
    } catch (GeneralSecurityException | ProviderException e) {
      throw new IOException("Cannot authenticate recording", e);
    }
  }

  private static byte[] index(long n) {
    return ByteBuffer.allocate(8).putLong(n).array();
  }

  VaultFile(File path, SecretKey master, boolean writing) throws IOException {
    this.writing = writing;
    if (writing && !path.createNewFile()) throw new IOException("File exists");
    file = new RandomAccessFile(path, writing ? "rw" : "r");
    boolean success = false;
    try {
      if (writing) {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        try {
          key = new SecretKeySpec(raw, "AES");
          file.write(MAGIC);
          file.write(crypt(master, true, MAGIC, raw));
          file.write(new byte[8 + OVERHEAD]);
        } finally {
          Arrays.fill(raw, (byte) 0);
        }
      } else {
        if (!Arrays.equals(MAGIC, readRecord(8))) throw new IOException("Unknown recording");
        byte[] raw = crypt(master, false, MAGIC, readRecord(32 + OVERHEAD));
        try {
          key = new SecretKeySpec(raw, "AES");
        } finally {
          Arrays.fill(raw, (byte) 0);
        }
        size = ByteBuffer.wrap(crypt(key, false, index(-1), readRecord(8 + OVERHEAD))).getLong();
        if (size <= 0 || size > LIMIT || file.length() != offset((size + BLOCK - 1) / BLOCK))
          throw new IOException("Incomplete recording");
      }
      success = true;
    } finally {
      if (!success) file.close();
    }
  }

  private byte[] readRecord(int count) throws IOException {
    byte[] data = new byte[count];
    file.readFully(data);
    return data;
  }

  private static long offset(long block) {
    return HEADER + block * (BLOCK + OVERHEAD);
  }

  private void flush() throws IOException {
    if (!dirty) return;
    file.seek(offset(loaded));
    file.write(crypt(key, true, index(loaded), cache));
    dirty = false;
  }

  private void select(long n) throws IOException {
    if (n == loaded) return;
    flush();
    Arrays.fill(cache, (byte) 0);
    loaded = -1;
    if (n * BLOCK < size) {
      file.seek(offset(n));
      cache = crypt(key, false, index(n), readRecord(BLOCK + OVERHEAD));
    }
    loaded = n;
  }

  synchronized long size() {
    return size;
  }

  synchronized int read(long pos, byte[] dst, int start, int count) throws IOException {
    if (closed || broken || pos < 0) throw new IOException("Unavailable recording");
    int done = 0;
    while (done < count && pos < size) {
      select(pos / BLOCK);
      int within = (int) (pos % BLOCK);
      int take = (int) Math.min(size - pos, Math.min(count - done, BLOCK - within));
      System.arraycopy(cache, within, dst, start + done, take);
      done += take;
      pos += take;
    }
    return done;
  }

  synchronized void write(long pos, byte[] src, int count) throws IOException {
    if (!writing || closed || broken || pos < 0 || count < 0 || pos > LIMIT - count)
      throw new IOException("Invalid write");
    try {
      // MP4 headers can leave small gaps before the next write.
      while (size < pos) {
        select(size / BLOCK);
        size = Math.min(pos, (loaded + 1) * BLOCK);
        dirty = true;
      }
      int done = 0;
      while (done < count) {
        select(pos / BLOCK);
        int within = (int) (pos % BLOCK), take = Math.min(count - done, BLOCK - within);
        System.arraycopy(src, done, cache, within, take);
        dirty = true;
        pos += take;
        done += take;
        size = Math.max(size, pos);
      }
    } catch (IOException e) {
      broken = true;
      throw e;
    }
  }

  synchronized void sync() throws IOException {
    if (closed || broken) throw new IOException("Storage unavailable");
    try {
      flush();
      file.getFD().sync();
    } catch (IOException e) {
      broken = true;
      throw e;
    }
  }

  @Override
  public synchronized void close() throws IOException {
    if (closed) return;
    closed = true;
    try {
      if (broken) throw new IOException("Recording interrupted");
      if (writing) {
        flush();
        file.seek(HEADER - 8 - OVERHEAD);
        file.write(crypt(key, true, index(-1), index(size)));
        file.getFD().sync();
      }
    } finally {
      Arrays.fill(cache, (byte) 0);
      key = null;
      file.close();
    }
  }
}
