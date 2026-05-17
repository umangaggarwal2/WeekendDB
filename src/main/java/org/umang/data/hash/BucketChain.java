package org.umang.data.hash;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Optional;
import org.umang.data.codec.RecordCodec;
import org.umang.data.page.Slot;
import org.umang.data.page.SlottedPage;
import org.umang.data.storage.PageStore;

public class BucketChain {

  private record PageSlot(SlottedPage page, int slotIndex) {

  }

  private static final int NO_SLOT_FOUND = -1;
  private final PageStore pageStore;
  private final BucketFunction bucketFunction;

  public BucketChain(PageStore pageStore, BucketFunction bucketFunction) {
    this.pageStore = pageStore;
    this.bucketFunction = bucketFunction;
  }

  public Optional<ByteBuffer> find(ByteBuffer key) throws IOException {
    return findPageSlot(key).map(
        pageSlot -> RecordCodec.decode(pageSlot.page().readRecord(pageSlot.slotIndex())).value());
  }

  public void insert(ByteBuffer key, ByteBuffer value) throws IOException {
    ByteBuffer recordBuffer = RecordCodec.encode(key, value);
    int requiredBytes = recordBuffer.remaining() + Slot.SIZE;
    // remove any existing key
    remove(key);
    SlottedPage page = findOrAllocateInsertPage(key, requiredBytes);
    page.appendRecord(recordBuffer);
    pageStore.writePage(page.page());
  }

  public void remove(ByteBuffer key) throws IOException {
    Optional<PageSlot> pageSlot = findPageSlot(key);
    if (pageSlot.isEmpty()) {
      return;
    }
    SlottedPage page = pageSlot.get().page();
    int slotIndex = pageSlot.get().slotIndex();
    page.markSlotFree(slotIndex);
    pageStore.writePage(page.page());
  }

  private Optional<PageSlot> findPageSlot(ByteBuffer key) throws IOException {
    long pageId = bucketFunction.primaryPageIdFor(key);
    while (pageId != 0) {
      SlottedPage page = SlottedPage.of(pageStore.readPage(pageId));
      int slotIndex = findSlot(page, key);
      if (slotIndex != NO_SLOT_FOUND) {
        return Optional.of(new PageSlot(page, slotIndex));
      }
      pageId = page.nextPageId();
    }
    return Optional.empty();
  }

  private SlottedPage findOrAllocateInsertPage(ByteBuffer key, int requiredBytes)
      throws IOException {
    long pageId = bucketFunction.primaryPageIdFor(key);
    SlottedPage page = SlottedPage.of(pageStore.readPage(pageId));
    while (page.freeSpace() < requiredBytes) {
      long nextPageId = page.nextPageId();
      if (nextPageId == 0) {
        nextPageId = pageStore.allocatePage();
        page.setNextPageId(nextPageId);
        pageStore.writePage(page.page());
        return SlottedPage.empty(nextPageId);
      }
      page = SlottedPage.of(pageStore.readPage(nextPageId));
    }
    return page;
  }

  private int findSlot(SlottedPage page, ByteBuffer key) {
    int slotCount = page.slotCount();
    for (int i = 0; i < slotCount; i++) {
      if (page.isSlotFree(i)) {
        continue;
      }
      ByteBuffer recordBytes = page.readRecord(i);
      if (RecordCodec.extractKey(recordBytes).equals(key)) {
        return i;
      }
    }
    return NO_SLOT_FOUND;
  }
}
