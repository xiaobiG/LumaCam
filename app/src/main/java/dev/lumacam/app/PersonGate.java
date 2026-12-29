package dev.lumacam.app;

/** One event per presence, with confirmation and a gap before re-arming. */
final class PersonGate {
  private int hits;
  private long previous = -1, lastSeen = -1, cooldown;
  private boolean present;

  boolean sample(float confidence, int sensitivity, long now) {
    float threshold = sensitivity == 0 ? .62f : sensitivity == 2 ? .35f : .48f;
    if (lastSeen >= 0 && now - lastSeen >= 3500) present = false;
    if (previous < 0 || now - previous > 2500) hits = 0;
    previous = now;
    if (!(confidence >= threshold && confidence <= 1)) {
      hits = 0;
      return false;
    }
    lastSeen = now;
    if (++hits < 2 || present || now < cooldown) return false;
    present = true;
    cooldown = now + 12000;
    return true;
  }
}
