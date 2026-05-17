package org.umang.data.engine;

public record EngineConfig(long numBuckets, long flushThresholdBytes, long maxFlushAgeMillis) {

  private static final EngineConfig DEFAULT = new EngineConfig(1024, 1024 * 1024, 5000);

  public static EngineConfig defaults() {
    return DEFAULT;
  }
}