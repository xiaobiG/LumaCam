package dev.lumacam.app;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** OASIS UsernameToken 1.0 PasswordDigest, as required by ONVIF Media v1 devices. */
final class SessionLogin {
  private final URI origin;
  private final String name, password;

  SessionLogin(URI origin, String username, String password) {
    this.origin = origin;
    this.name = username;
    this.password = password;
  }

  String soapHeader(URI destination) throws IOException {
    if (!origin.getHost().equals(destination.getHost())
        || !origin.getScheme().equals(destination.getScheme())
        || !(origin.getScheme().equals("http") || origin.getScheme().equals("https")))
      throw new IOException(Onvif.UNSAFE);
    byte[] nonce = new byte[20];
    new SecureRandom().nextBytes(nonce);
    String created = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
    String result;
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-1");
      digest.update(nonce);
      digest.update(created.getBytes(StandardCharsets.UTF_8));
      byte[] key = password.getBytes(StandardCharsets.UTF_8);
      try {
        result = Base64.getEncoder().encodeToString(digest.digest(key));
      } finally {
        Arrays.fill(key, (byte) 0);
      }
    } catch (NoSuchAlgorithmException unavailable) {
      throw new IOException("设备不支持用户名令牌。");
    }
    String ns = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-";
    String escaped = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    return "<s:Header><wsse:Security s:mustUnderstand=\"1\" xmlns:wsse=\""
        + ns
        + "wssecurity-secext-1.0.xsd\" xmlns:wsu=\""
        + ns
        + "wssecurity-utility-1.0.xsd\">"
        + "<wsse:UsernameToken><wsse:Username>"
        + escaped
        + "</wsse:Username>"
        + "<wsse:Password Type=\""
        + ns
        + "username-token-profile-1.0#PasswordDigest\">"
        + result
        + "</wsse:Password>"
        + "<wsse:Nonce EncodingType=\""
        + ns
        + "soap-message-security-1.0#Base64Binary\">"
        + Base64.getEncoder().encodeToString(nonce)
        + "</wsse:Nonce>"
        + "<wsu:Created>"
        + created
        + "</wsu:Created></wsse:UsernameToken></wsse:Security></s:Header>";
  }

  String rtspUserInfo(URI endpoint) {
    if (!origin.equals(endpoint) || !"rtsp".equalsIgnoreCase(endpoint.getScheme()))
      throw new IllegalArgumentException();
    return name + ":" + password;
  }
}
