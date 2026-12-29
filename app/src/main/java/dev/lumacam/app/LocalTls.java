package dev.lumacam.app;

import android.content.Context;
import android.net.*;
import android.security.keystore.*;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;
import javax.security.auth.x500.X500Principal;

final class LocalTls {
  private static final String ALIAS = "lumacam-local-ec-v1";

  static InetAddress address(Context context) {
    ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
    Network n = cm.getActiveNetwork();
    NetworkCapabilities caps = cm.getNetworkCapabilities(n);
    LinkProperties links = cm.getLinkProperties(n);
    if (caps == null
        || links == null
        || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        || !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) return null;
    for (LinkAddress link : links.getLinkAddresses()) {
      InetAddress ip = link.getAddress();
      if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) return ip;
    }
    return null;
  }

  static StreamServer start(Context context, InetAddress address) throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (!ks.containsAlias(ALIAS)) {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
      long now = System.currentTimeMillis();
      generator.initialize(
          new KeyGenParameterSpec.Builder(
                  ALIAS, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
              .setCertificateSubject(new X500Principal("CN=LumaCam Local"))
              .setCertificateSerialNumber(
                  new BigInteger(120, new SecureRandom()).add(BigInteger.ONE))
              .setCertificateNotBefore(new Date(now - 86400000L))
              .setCertificateNotAfter(new Date(now + 10 * 365L * 86400000L))
              .setAlgorithmParameterSpec(new java.security.spec.ECGenParameterSpec("secp256r1"))
              .setDigests(
                  KeyProperties.DIGEST_NONE,
                  KeyProperties.DIGEST_SHA256,
                  KeyProperties.DIGEST_SHA384,
                  KeyProperties.DIGEST_SHA512)
              .build());
      generator.generateKeyPair();
    }
    X509Certificate cert = (X509Certificate) ks.getCertificate(ALIAS);
    cert.checkValidity();
    cert.verify(cert.getPublicKey());
    PrivateKey key = (PrivateKey) ks.getKey(ALIAS, null);
    if (key == null) throw new KeyStoreException();
    SSLContext tls = SSLContext.getInstance("TLS");
    tls.init(
        new KeyManager[] {
          new X509ExtendedKeyManager() {
            public String[] getClientAliases(String t, Principal[] p) {
              return null;
            }

            public String chooseClientAlias(String[] t, Principal[] p, Socket s) {
              return null;
            }

            public String[] getServerAliases(String t, Principal[] p) {
              return "EC".equals(t) ? new String[] {ALIAS} : null;
            }

            public String chooseServerAlias(String t, Principal[] p, Socket s) {
              return "EC".equals(t) ? ALIAS : null;
            }

            public String chooseEngineServerAlias(String t, Principal[] p, SSLEngine e) {
              return chooseServerAlias(t, p, null);
            }

            public PrivateKey getPrivateKey(String alias) {
              return ALIAS.equals(alias) ? key : null;
            }

            public X509Certificate[] getCertificateChain(String alias) {
              return new X509Certificate[] {cert};
            }
          }
        },
        null,
        null);
    StringBuilder fingerprint = new StringBuilder();
    for (byte b : MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()))
      fingerprint.append(String.format(Locale.ROOT, "%02X", b & 255));
    Map<String, byte[]> web = new HashMap<>();
    for (String file :
        new String[] {"index.html", "viewer.css", "viewer.js", "voice.js", "pcm.js", "rtc.js"}) {
      try (InputStream in = context.getAssets().open(file);
          ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        web.put("/" + file, out.toByteArray());
      }
    }
    return new StreamServer(
        context,
        tls,
        address,
        8443,
        fingerprint.toString(),
        web,
        android.os.SystemClock::elapsedRealtime);
  }
}
