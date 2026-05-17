package org.umang.data.storage;

import java.nio.ByteBuffer;
import org.umang.data.page.Page;

public final class Superblock {

  public static final int MAGIC = 0x4B564442;   // "KVDB"
  public static final int VERSION = 1;

  private static final int OFFSET_MAGIC = 0;
  private static final int OFFSET_VERSION = 4;
  private static final int OFFSET_NUM_BUCKETS = 8;
  private static final int OFFSET_CLEAN_SHUTDOWN = 16;

  private final Page page;
  private final ByteBuffer buffer;

  public Superblock(Page page) {
    if (page.pageId() != 0) {
      throw new IllegalArgumentException("Superblock must be page 0, got " + page.pageId());
    }
    this.page = page;
    this.buffer = page.buffer();
  }

  /**
   * Initialize a brand-new superblock on a freshly-allocated page 0.
   */
  public static Superblock initialize(Page page, long numBuckets) {
    Superblock superblock = new Superblock(page);
    superblock.buffer.putInt(OFFSET_MAGIC, MAGIC);
    superblock.buffer.putInt(OFFSET_VERSION, VERSION);
    superblock.buffer.putLong(OFFSET_NUM_BUCKETS, numBuckets);
    return superblock;
  }

  public Page getPage() {
    return page;
  }

  public int magic() {
    return buffer.getInt(OFFSET_MAGIC);
  }

  public int version() {
    return buffer.getInt(OFFSET_VERSION);
  }

  public long numBuckets() {
    return buffer.getLong(OFFSET_NUM_BUCKETS);
  }

  public boolean cleanShutdown() {
    return buffer.get(OFFSET_CLEAN_SHUTDOWN) != 0;
  }

  public void setCleanShutdown(boolean clean) {
    buffer.put(OFFSET_CLEAN_SHUTDOWN, (byte) (clean ? 1 : 0));
  }

  /**
   * Throws if the page does not look like a valid keyvalDb superblock.
   */
  public void validate() {
    if (magic() != MAGIC) {
      throw new IllegalStateException(
          "Bad magic: 0x" + Integer.toHexString(magic()) + " (expected 0x" + Integer.toHexString(
              MAGIC) + "). " + "This file is not a keyvalDb store.");
    }
    if (version() != VERSION) {
      throw new IllegalStateException(
          "Unsupported on-disk format version: " + version() + " (this build supports v" + VERSION
              + ").");
    }
  }
}