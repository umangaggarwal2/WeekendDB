package org.umang.data.engine;

public record EngineState(Config config, BufferState bufferState, PageStoreState pageStoreState,
                          RuntimeState runtimeState) {

  public record Config(long numBuckets, long flushThresholdBytes, long maxFlushAgeMillis) {

  }

  public record BufferState(int sizeBytes, int tombstones, long flushCount) {

  }

  public record PageStoreState(long performedOverflowAllocations, long maxObservedChainDepth,
                               long createdTombstoneSlots,
                               long pageCount, long fileSize) {

  }

  public record RuntimeState(long lastReadLatencyNanos, long lastWriteLatencyNanos,
                             long lastFlushLatencyNanos) {

  }

  public static class Builder {

    private Config config;
    private BufferState bufferState;
    private PageStoreState pageStoreState;
    private RuntimeState runtimeState;

    public Builder config(Config config) {
      this.config = config;
      return this;
    }

    public Builder bufferState(BufferState bufferState) {
      this.bufferState = bufferState;
      return this;
    }

    public Builder pageStoreState(PageStoreState pageStoreState) {
      this.pageStoreState = pageStoreState;
      return this;
    }

    public Builder runtimeState(RuntimeState runtimeState) {
      this.runtimeState = runtimeState;
      return this;
    }

    public EngineState build() {
      return new EngineState(config, bufferState, pageStoreState, runtimeState);
    }
  }
}
