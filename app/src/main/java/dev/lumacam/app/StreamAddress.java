package dev.lumacam.app;

import java.net.URI;

final class StreamAddress {
  static URI validate(String raw) {
    URI uri = URI.create(raw);
    String query = uri.getRawQuery();
    if (raw.length() > 1024
        || !"rtsp".equalsIgnoreCase(uri.getScheme())
        || uri.getHost() == null
        || uri.getRawUserInfo() != null
        || uri.getRawFragment() != null
        || uri.getPort() == 0
        || uri.getPort() > 65535
        || (query != null
            && !query.matches(
                "(?i)(?:channel|subtype|stream|profile)=[0-9]{1,5}(?:&(?:channel|subtype|stream|profile)=[0-9]{1,5}){0,3}")))
      throw new IllegalArgumentException("Invalid RTSP endpoint");
    return uri;
  }
}
