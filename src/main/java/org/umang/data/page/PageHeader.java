package org.umang.data.page;

import java.nio.ByteBuffer;

/**
 * page header size is 32 bytes with 28 bytes for offsets and 4 bytes for padding.
 * @param buffer
 */
public record PageHeader(ByteBuffer buffer) {

  public static final int SIZE = 32;
  private static final int OFFSET_PAGE_ID = 0;
  private static final int OFFSET_NEXT_PAGE_ID = 8;
  private static final int OFFSET_SLOT_COUNT = 16;
  private static final int OFFSET_FREE_SPACE_START = 18;
  private static final int OFFSET_FREE_SPACE_END = 20;
  private static final int OFFSET_FLAGS = 22;
  private static final int OFFSET_CHECKSUM = 24;

  public long pageId() {
    return buffer.getLong(OFFSET_PAGE_ID);
  }

  public void setPageId(long pageId) {
    buffer.putLong(OFFSET_PAGE_ID, pageId);
  }

  public long nextPageId() {
    return buffer.getLong(OFFSET_NEXT_PAGE_ID);
  }

  public void setNextPageId(long nextPageId) {
    buffer.putLong(OFFSET_NEXT_PAGE_ID, nextPageId);
  }

  public int slotCount() {
    return buffer.getShort(OFFSET_SLOT_COUNT);
  }

  public void setSlotCount(int slotCount) {
    buffer.putShort(OFFSET_SLOT_COUNT, (short) slotCount);
  }

  public int freeSpaceStart() {
    return buffer.getShort(OFFSET_FREE_SPACE_START);
  }

  public void setFreeSpaceStart(int freeSpaceStart) {
    buffer.putShort(OFFSET_FREE_SPACE_START, (short) freeSpaceStart);
  }

  public int freeSpaceEnd() {
    return buffer.getShort(OFFSET_FREE_SPACE_END);
  }

  public void setFreeSpaceEnd(int freeSpaceEnd) {
    buffer.putShort(OFFSET_FREE_SPACE_END, (short) freeSpaceEnd);
  }

  public int flags() {
    return buffer.getShort(OFFSET_FLAGS);
  }

  public void setFlags(int flags) {
    buffer.putShort(OFFSET_FLAGS, (short) flags);
  }

  public int checksum() {
    return buffer.getInt(OFFSET_CHECKSUM);
  }

  public void setChecksum(int checksum) {
    buffer.putInt(OFFSET_CHECKSUM, checksum);
  }
}
