package dev.lumacam.app;

import android.content.Context;
import android.os.*;
import android.os.storage.StorageManager;
import android.security.keystore.*;
import android.system.*;
import java.io.*;
import java.security.*;
import javax.crypto.*;

/** No cleartext fallback. Only new captures are encrypted. */
final class Vault {
  private static final String ALIAS = "lumacam-archive-v1";

  static boolean enabled(Context context) {
    return context.getSharedPreferences("local", 0).getBoolean("vault", false);
  }

  static boolean sealed(File file) {
    return file.getName().endsWith(".lcv") || file.getName().endsWith(".lci");
  }

  static synchronized SecretKey master(boolean create) throws IOException {
    try {
      KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
      ks.load(null);
      if (ks.containsAlias(ALIAS)) return (SecretKey) ks.getKey(ALIAS, null);
      if (!create) throw new IOException("Missing device key");
      KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
      generator.init(
          new KeyGenParameterSpec.Builder(
                  ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .setKeySize(256)
              .setRandomizedEncryptionRequired(true)
              .build());
      return generator.generateKey();
    } catch (GeneralSecurityException | ProviderException e) {
      throw new IOException("Device key unavailable", e);
    }
  }

  static VaultFile open(File f) throws IOException {
    return new VaultFile(f, master(false), false);
  }

  static void photo(File f, byte[] data) throws IOException {
    if (sealed(f)) {
      try (VaultFile sink = new VaultFile(f, master(false), true)) {
        sink.write(0, data, data.length);
      }
    } else {
      try (FileOutputStream out = new FileOutputStream(f)) {
        out.write(data);
      }
    }
  }

  static final class Sink extends ProxyFileDescriptorCallback implements Closeable {
    private final HandlerThread thread = new HandlerThread("Luma storage");
    private final VaultFile disk;
    final ParcelFileDescriptor descriptor;

    Sink(Context c, File f) throws IOException {
      disk = new VaultFile(f, master(false), true);
      thread.start();
      try {
        descriptor =
            c.getSystemService(StorageManager.class)
                .openProxyFileDescriptor(
                    ParcelFileDescriptor.MODE_READ_WRITE, this, new Handler(thread.getLooper()));
      } catch (IOException | RuntimeException e) {
        thread.quitSafely();
        disk.close();
        throw e;
      }
    }

    @Override
    public long onGetSize() {
      return disk.size();
    }

    @Override
    public int onRead(long offset, int size, byte[] data) throws ErrnoException {
      try {
        return disk.read(offset, data, 0, size);
      } catch (IOException e) {
        throw new ErrnoException("read", OsConstants.EIO, e);
      }
    }

    @Override
    public int onWrite(long offset, int size, byte[] data) throws ErrnoException {
      try {
        disk.write(offset, data, size);
        return size;
      } catch (IOException e) {
        throw new ErrnoException("write", OsConstants.EIO, e);
      }
    }

    @Override
    public void onFsync() throws ErrnoException {
      try {
        disk.sync();
      } catch (IOException e) {
        throw new ErrnoException("sync", OsConstants.EIO, e);
      }
    }

    @Override
    public void onRelease() {
      thread.quitSafely();
    }

    @Override
    public void close() throws IOException {
      try {
        descriptor.close();
      } finally {
        disk.close();
      }
    }
  }
}
