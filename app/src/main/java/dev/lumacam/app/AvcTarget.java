package dev.lumacam.app;

interface AvcTarget extends AutoCloseable {
  boolean active();

  boolean ready();

  boolean requestSync();

  int viewers();

  void publish(byte[] bytes, long ptsUs);

  default void configure(int width, int height) {}

  @Override
  void close();
}
