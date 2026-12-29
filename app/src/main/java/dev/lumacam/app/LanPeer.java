package dev.lumacam.app;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** A DNS-SD record is an untrusted hint. Its address is never contacted during browsing. */
final class LanPeer {
  static final String SERVICE = "_lumacam._tcp.";
  static final int PORT = 8443;
  final String name, host, fingerprint;

  private LanPeer(String name, InetAddress address, String fp) {
    this.name = name;
    host = address.getHostAddress();
    fingerprint = fp;
  }

  static String alias() {
    return "LumaCam-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
  }

  static boolean supported(String name) {
    return name != null && name.matches("LumaCam-[0-9A-F]{6}(?:[- ][(]?[0-9]{1,3}[)]?)?");
  }

  static boolean local(InetAddress local, int prefix, InetAddress peer) {
    if (!(local instanceof Inet4Address)
        || !(peer instanceof Inet4Address)
        || prefix < 1
        || prefix > 32
        || !local.isSiteLocalAddress()
        || !peer.isSiteLocalAddress()) return false;
    byte[] a = local.getAddress(), b = peer.getAddress();
    for (int bit = 0; bit < prefix; bit++)
      if (((a[bit / 8] ^ b[bit / 8]) & (128 >> (bit % 8))) != 0) return false;
    return true;
  }

  static LanPeer parse(
      String name,
      int port,
      Map<String, byte[]> attrs,
      InetAddress local,
      int prefix,
      InetAddress ip) {
    if (!supported(name) || port != PORT || attrs == null || !local(local, prefix, ip)) return null;
    byte[] v = attrs.get("v"), fp = attrs.get("fp");
    if (v == null || v.length != 1 || v[0] != '1' || fp == null || fp.length != 64) return null;
    String s = new String(fp, StandardCharsets.US_ASCII);
    if (!s.matches("[0-9A-F]{64}")) return null;
    return new LanPeer(name, ip, s);
  }

  static String check(String fp) {
    return fp.substring(0, 4)
        + " "
        + fp.substring(4, 8)
        + " "
        + fp.substring(8, 12)
        + " "
        + fp.substring(12, 16);
  }

  String payload() {
    return "https://" + host + ":" + PORT + "/#" + fingerprint;
  }
}
