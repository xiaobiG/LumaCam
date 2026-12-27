package dev.lumacam.app;

import java.net.URI;

final class PushAddress {
  static URI parse(String value) {
    URI uri = URI.create(value.trim());
    String scheme = uri.getScheme(), path = uri.getRawPath(), query = uri.getRawQuery();
    if (value.length() > 640
        || uri.getHost() == null
        || uri.getRawUserInfo() != null
        || uri.getRawFragment() != null
        || uri.getRawAuthority().endsWith(":")
        || uri.getPort() > 65535
        || uri.getPort() == 0
        || path == null
        || path.contains("..")) throw new IllegalArgumentException();
    boolean rtmp =
        "rtmp".equals(scheme)
            && query == null
            && path.matches("/[a-zA-Z0-9_.-]+(/[a-zA-Z0-9_.-]+)+");
    boolean srt =
        "srt".equals(scheme)
            && uri.getPort() > 0
            && ((query == null && path.matches("/[a-zA-Z0-9:_.-]+(/[a-zA-Z0-9_.-]+)*"))
                || ((path.isEmpty() || path.equals("/"))
                    && query != null
                    && query.matches("streamid=[a-zA-Z0-9:_.-]+(/[a-zA-Z0-9_.-]+)*")));
    if (!rtmp && !srt) throw new IllegalArgumentException();
    return uri;
  }
}
