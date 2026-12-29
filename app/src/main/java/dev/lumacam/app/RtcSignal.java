package dev.lumacam.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** The browser initiates ICE. Never import peer-supplied network destinations. */
final class RtcSignal {
  static final int LIMIT = 32768;

  static String offer(byte[] data, boolean audio) throws IOException {
    if (data.length == 0 || data.length > LIMIT) throw new IOException();
    String s = new String(data, StandardCharsets.US_ASCII);
    if (!s.startsWith("v=0\r\n") || !s.endsWith("\r\n")) throw new IOException();
    int video = 0, voice = 0, recv = 0;
    boolean waitingForDirection = false;
    for (String line : s.split("\r\n")) {
      if (line.length() > 2048 || line.length() < 2 || line.charAt(1) != '=')
        throw new IOException();
      for (int n = 0; n < line.length(); n++)
        if (line.charAt(n) < 32 || line.charAt(n) > 126) throw new IOException();
      if (line.startsWith("m=")) {
        if (waitingForDirection) throw new IOException();
        if (line.startsWith("m=video ")) video++;
        else if (line.startsWith("m=audio ")) voice++;
        else throw new IOException();
        waitingForDirection = true;
      }
      String key = line.toLowerCase(java.util.Locale.ROOT);
      if (key.equals("a=recvonly")) {
        if (!waitingForDirection) throw new IOException();
        recv++;
        waitingForDirection = false;
      }
      if (key.startsWith("a=") && key.length() > 2 && key.charAt(2) == ' ') throw new IOException();
      if (key.startsWith("a=candidate")
          || key.startsWith("a=remote-candidates")
          || key.startsWith("a=send")
          || key.startsWith("a=inactive")
          || key.startsWith("a=ice-lite")
          || key.startsWith("a=end-of-candidates")) throw new IOException();
      if (key.startsWith("c=") && !key.equals("c=in ip4 0.0.0.0") && !key.equals("c=in ip6 ::"))
        throw new IOException();
    }
    if (waitingForDirection || video != 1 || voice != (audio ? 1 : 0) || recv != voice + video)
      throw new IOException();
    return s;
  }

  static String answer(String s, String ip) throws IOException {
    StringBuilder out = new StringBuilder();
    int count = 0;
    for (String line : s.split("\r\n")) {
      if (line.startsWith("a=candidate:")) {
        String[] parts = line.split(" ");
        if (parts.length < 8
            || !parts[2].equalsIgnoreCase("udp")
            || !ip.equals(parts[4])
            || !"host".equals(parts[7])) continue;
        count++;
      }
      if (line.startsWith("c=IN ")) line = "c=IN IP4 " + ip;
      if (line.startsWith("a=rtcp:")) line = "a=rtcp:9 IN IP4 0.0.0.0";
      out.append(line).append("\r\n");
    }
    if (count == 0) throw new IOException("No matching LAN interface");
    return out.toString();
  }
}
