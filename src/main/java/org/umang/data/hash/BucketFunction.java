package org.umang.data.hash;

import java.nio.ByteBuffer;

/**
 * Maps a key to its primary bucket page id on disk.
 * Page 0 is reserved for the superblock, so primary buckets occupy pages 1..numBuckets.
 */
public final class BucketFunction {

  private final long numBuckets;

  public BucketFunction(long numBuckets) {
    if (numBuckets <= 0) {
      throw new IllegalArgumentException("numBuckets must be > 0, got " + numBuckets);
    }
    this.numBuckets = numBuckets;
  }

  public long numBuckets() {
    return numBuckets;
  }

  public long primaryPageIdFor(ByteBuffer key) {
    long h = key.hashCode() & 0x7FFFFFFFL;
    return (h % numBuckets) + 1;
  }
}
