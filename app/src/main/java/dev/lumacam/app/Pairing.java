package dev.lumacam.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;

/** One-time codes and browser sessions live in memory for one foreground share. */
final class Pairing {
  static final long CODE_MS = 5 * 60_000L, SESSION_MS = 4 * 3600_000L;
  private final SecureRandom random = new SecureRandom();
  private final LongSupplier now;
  private final Map<String, Long> sessions = new HashMap<>();
  private int failures;
  private long lockedUntil, expires;
  private String pin;
  private boolean closed;

  Pairing(LongSupplier clock) {
    now = clock;
    rotate();
  }

  synchronized void rotate() {
    if (closed) return;
    String last = pin;
    do {
      pin = String.format(Locale.ROOT, "%08d", random.nextInt(100_000_000));
    } while (pin.equals(last));
    expires = now.getAsLong() + CODE_MS;
  }

  synchronized String code() {
    if (closed) return "";
    if (now.getAsLong() >= expires) rotate();
    return pin;
  }

  synchronized long secondsLeft() {
    code();
    return Math.max(0, (expires - now.getAsLong() + 999) / 1000);
  }

  synchronized long blockedSeconds() {
    return Math.max(0, (lockedUntil - now.getAsLong() + 999) / 1000);
  }

  synchronized String accept(String attempt) {
    long time = now.getAsLong();
    if (closed || time < lockedUntil || attempt == null) return null;
    if (!MessageDigest.isEqual(
        code().getBytes(StandardCharsets.US_ASCII), attempt.getBytes(StandardCharsets.US_ASCII))) {
      if (++failures >= 5) {
        lockedUntil = time + 60_000L;
        failures = 0;
        rotate();
      }
      return null;
    }
    failures = 0;
    purge();
    if (sessions.size() >= 8) return null;
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    sessions.put(token, time + SESSION_MS);
    rotate();
    return token;
  }

  private void purge() {
    sessions.values().removeIf(expiry -> now.getAsLong() >= expiry);
  }

  synchronized int count() {
    purge();
    return sessions.size();
  }

  synchronized boolean valid(String token) {
    purge();
    return !closed && sessions.containsKey(token);
  }

  synchronized void revoke(String token) {
    sessions.remove(token);
  }

  synchronized void close() {
    closed = true;
    sessions.clear();
    pin = "";
  }
}
