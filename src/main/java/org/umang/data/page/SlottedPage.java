package org.umang.data.page;

import java.nio.ByteBuffer;

public class SlottedPage {

  private final Page page;
  private final ByteBuffer buffer;
  private final PageHeader header;

  public SlottedPage(Page page) {
    this.page = page;
    this.buffer = page.buffer();
    this.header = new PageHeader(buffer);
  }

  public static SlottedPage of(Page page) {
    return new SlottedPage(page);
  }

  public static SlottedPage empty(long pageId) {
    SlottedPage slottedPage = new SlottedPage(Page.empty(pageId));
    slottedPage.header.setPageId(pageId);
    slottedPage.header.setNextPageId(0);
    slottedPage.header.setSlotCount(0);
    slottedPage.header.setFreeSpaceStart(PageHeader.SIZE);
    slottedPage.header.setFreeSpaceEnd(Page.SIZE);
    slottedPage.header.setFlags(0);
    slottedPage.header.setChecksum(0);
    return slottedPage;
  }

  public Page page() {
    return page;
  }

  public long pageId() {
    return header.pageId();
  }

  public long nextPageId() {
    return header.nextPageId();
  }

  public void setNextPageId(long id) {
    header.setNextPageId(id);
  }

  public int slotCount() {
    return header.slotCount();
  }

  public int freeSpace() {
    return Math.max(0, header.freeSpaceEnd() - header.freeSpaceStart());
  }

  public boolean isSlotFree(int slotIndex) {
    return slotAt(slotIndex).isFree();
  }

  public void markSlotFree(int slotIndex) {
    int slotOffset = slotOffset(slotIndex);
    buffer.putShort(slotOffset + Slot.SLOT_LENGTH_OFFSET, (short) 0);
  }

  public ByteBuffer readRecord(int slotIndex) {
    Slot slot = slotAt(slotIndex);
    if (slot.isFree()) {
      throw new IllegalStateException("Slot " + slotIndex + " is free");
    }
    return buffer.slice(slot.offset(), slot.length()).asReadOnlyBuffer();
  }

  public int appendRecord(ByteBuffer recordBuffer) {
    int recordLength = recordBuffer.remaining();
    if (freeSpace() < recordLength) {
      throw new IllegalStateException(
          "Not enough free space: need " + (recordLength + Slot.SIZE) + ", have " + freeSpace());
    }
    int newRecordOffset = header.freeSpaceEnd() - recordLength;
    buffer.put(newRecordOffset, recordBuffer, recordBuffer.position(), recordLength);
    int slotIndex = header.slotCount();
    int slotOffset = slotOffset(slotIndex);
    buffer.putShort(slotOffset, (short) newRecordOffset);
    buffer.putShort(slotOffset + Slot.SLOT_LENGTH_OFFSET, (short) recordLength);
    header.setSlotCount(slotIndex + 1);
    header.setFreeSpaceStart(slotOffset + Slot.SIZE);
    header.setFreeSpaceEnd(newRecordOffset);
    return slotIndex;
  }

  private int slotOffset(int slotIndex) {
    return PageHeader.SIZE + slotIndex * Slot.SIZE;
  }

  private Slot slotAt(int slotIndex) {
    int count = header.slotCount();
    if (slotIndex < 0 || slotIndex >= count) {
      throw new IndexOutOfBoundsException("slotIndex=" + slotIndex + " not in [0," + count + ")");
    }
    int slotOffset = slotOffset(slotIndex);
    int offset = buffer.getShort(slotOffset);
    int length = buffer.getShort(slotOffset + Slot.SLOT_LENGTH_OFFSET);
    return new Slot(offset, length);
  }
}
