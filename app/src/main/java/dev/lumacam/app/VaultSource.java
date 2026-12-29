package dev.lumacam.app;

import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.datasource.*;
import java.io.*;

/** Seekable authenticated reads. Plaintext never goes through a local file or cache. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class VaultSource extends BaseDataSource {
  private final File file;
  private VaultFile source;
  private long position, remaining;

  VaultSource(File file) {
    super(false);
    this.file = file;
  }

  @Override
  public long open(DataSpec spec) throws IOException {
    transferInitializing(spec);
    source = Vault.open(file);
    position = spec.position;
    remaining = source.size() - position;
    if (remaining < 0) {
      source.close();
      source = null;
      throw new EOFException();
    }
    if (spec.length != C.LENGTH_UNSET) remaining = Math.min(remaining, spec.length);
    transferStarted(spec);
    return remaining;
  }

  @Override
  public Uri getUri() {
    return Uri.fromFile(file);
  }

  @Override
  public int read(byte[] bytes, int offset, int length) throws IOException {
    if (length == 0) return 0;
    if (remaining == 0) return C.RESULT_END_OF_INPUT;
    int n = source.read(position, bytes, offset, (int) Math.min(length, remaining));
    if (n == 0) throw new EOFException();
    position += n;
    remaining -= n;
    bytesTransferred(n);
    return n;
  }

  @Override
  public void close() throws IOException {
    if (source != null) {
      try {
        source.close();
      } finally {
        source = null;
        transferEnded();
      }
    }
  }
}
