package org.umang.data.engine;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.umang.data.buffer.HashMapMemTable;
import org.umang.data.buffer.MemTable;
import org.umang.data.buffer.ValueEntry;
import org.umang.data.codec.RecordCodec;
import org.umang.data.engine.EngineState.BufferState;
import org.umang.data.engine.EngineState.Builder;
import org.umang.data.engine.EngineState.Config;
import org.umang.data.engine.EngineState.PageStoreState;
import org.umang.data.engine.EngineState.RuntimeState;
import org.umang.data.hash.BucketChain;
import org.umang.data.hash.BucketFunction;
import org.umang.data.page.Page;
import org.umang.data.page.PageHeader;
import org.umang.data.page.Slot;
import org.umang.data.page.SlottedPage;
import org.umang.data.storage.FilePageStore;
import org.umang.data.storage.PageStore;
import org.umang.data.storage.Superblock;

public class StorageEngine implements KeyValueStore, StateRegistry {

  private static final int MAX_ENCODED_SIZE = Page.SIZE - Slot.SIZE - PageHeader.SIZE;
  private final PageStore pageStore;
  private final Superblock superblock;
  private final BucketChain bucketChain;
  private final MemTable<ByteBuffer, ByteBuffer> memTable;
  private final long flushThresholdBytes;
  private final long maxFlushAgeMillis;
  private long lastFlushTimeMillis;
  private long flushCount = 0;
  private boolean isClosed = false;
  private long lastReadLatencyNanos = 0;
  private long lastWriteLatencyNanos = 0;
  private long lastFlushLatencyNanos = 0;

  private StorageEngine(PageStore pageStore, Superblock superblock, BucketChain bucketChain,
      MemTable<ByteBuffer, ByteBuffer> memTable, long flushThresholdBytes, long maxFlushAgeMillis) {
    this.pageStore = pageStore;
    this.superblock = superblock;
    this.bucketChain = bucketChain;
    this.memTable = memTable;
    this.flushThresholdBytes = flushThresholdBytes;
    this.maxFlushAgeMillis = maxFlushAgeMillis;
    this.lastFlushTimeMillis = System.currentTimeMillis();
  }

  public static StorageEngine open(Path path) throws IOException {
    return open(path, EngineConfig.defaults());
  }

  public static StorageEngine open(Path path, EngineConfig engineConfig) throws IOException {
    PageStore pageStore = new FilePageStore(path);
    Superblock superblock;
    long pageCount = pageStore.pageCount();
    if (pageCount == 0) {
      Page superblockPage = Page.empty(pageStore.allocatePage());
      superblock = Superblock.initialize(superblockPage, engineConfig.numBuckets());
      superblock.setCleanShutdown(false);
      pageStore.writePage(superblockPage);
      for (int i = 1; i <= engineConfig.numBuckets(); i++) {
        SlottedPage slottedPage = SlottedPage.empty(pageStore.allocatePage());
        pageStore.writePage(slottedPage.page());
      }
    } else {
      Page superblockPage = pageStore.readPage(0);
      superblock = new Superblock(superblockPage);
      superblock.validate();
      superblock.setCleanShutdown(false);
      pageStore.writePage(superblockPage);
    }
    pageStore.sync();
    BucketFunction bucketFunction = new BucketFunction(superblock.numBuckets());
    BucketChain bucketChain = new BucketChain(pageStore, bucketFunction);
    MemTable<ByteBuffer, ByteBuffer> memTable = new HashMapMemTable();
    return new StorageEngine(pageStore, superblock, bucketChain, memTable,
        engineConfig.flushThresholdBytes(), engineConfig.maxFlushAgeMillis());
  }

  @Override
  public Optional<ByteBuffer> get(ByteBuffer key) throws IOException {
    long startNanos = System.nanoTime();
    try {
      Optional<ValueEntry<ByteBuffer>> valueEntry = memTable.get(key);
      if (valueEntry.isPresent()) {
        ValueEntry<ByteBuffer> val = valueEntry.get();
        if (val.isTombstone()) {
          return Optional.empty();
        }
        return Optional.ofNullable(val.getValue());
      }
      return bucketChain.find(key);
    } finally {
      lastReadLatencyNanos = System.nanoTime() - startNanos;
    }
  }

  @Override
  public void put(ByteBuffer key, ByteBuffer value) throws IOException {
    long startNanos = System.nanoTime();
    try {
      if (RecordCodec.encodedSize(key, value) > MAX_ENCODED_SIZE) {
        throw new IllegalArgumentException("Payload bytes are greater than " + MAX_ENCODED_SIZE);
      }
      memTable.put(key, value);
      checkAndFlush();
    } finally {
      lastWriteLatencyNanos = System.nanoTime() - startNanos;
    }
  }

  @Override
  public void delete(ByteBuffer key) throws IOException {
    long startNanos = System.nanoTime();
    try {
      memTable.delete(key);
      checkAndFlush();
    } finally {
      lastWriteLatencyNanos = System.nanoTime() - startNanos;
    }
  }

  @Override
  public void flush() throws IOException {
    long startNanos = System.nanoTime();
    try {
      if (memTable.isEmpty()) {
        return;
      }
      for (Map.Entry<ByteBuffer, ValueEntry<ByteBuffer>> entry : memTable.entries()) {
        if (entry.getValue().isTombstone()) {
          bucketChain.remove(entry.getKey());
        } else {
          bucketChain.insert(entry.getKey(), entry.getValue().getValue());
        }
      }
      pageStore.sync();
      memTable.clear();
      lastFlushTimeMillis = System.currentTimeMillis();
      flushCount++;
    } finally {
      lastFlushLatencyNanos = System.nanoTime() - startNanos;
    }
  }

  @Override
  public void close() throws IOException {
    if (isClosed) {
      return;
    }
    flush();
    superblock.setCleanShutdown(true);
    pageStore.writePage(superblock.getPage());
    pageStore.sync();
    pageStore.close();
    isClosed = true;
  }

  @Override
  public EngineState state() throws IOException {
    long bucketCount = superblock.numBuckets();
    long pageCount = pageStore.pageCount();
    Builder engineStateBuilder = new EngineState.Builder().config(
        new Config(bucketCount, flushThresholdBytes, maxFlushAgeMillis));
    int memTableSize = memTable.sizeBytes();
    int tombstones = memTable.countTombstones();
    engineStateBuilder =
        engineStateBuilder.bufferState(new BufferState(memTableSize, tombstones, flushCount));
    long overflowPageAllocations = bucketChain.getOverflowPageAllocations();
    long maxChainDepth = bucketChain.getMaxChainDepth();
    long tombstoneSlots = bucketChain.getTombstoneSlots();
    engineStateBuilder = engineStateBuilder.pageStoreState(
        new PageStoreState(overflowPageAllocations, maxChainDepth, tombstoneSlots, pageCount,
            pageStore.fileSize()));
    engineStateBuilder = engineStateBuilder.runtimeState(
        new RuntimeState(lastReadLatencyNanos, lastWriteLatencyNanos, lastFlushLatencyNanos));
    return engineStateBuilder.build();
  }

  private void checkAndFlush() throws IOException {
    long currentTimeMillis = System.currentTimeMillis();
    long age = currentTimeMillis - lastFlushTimeMillis;
    if (memTable.sizeBytes() >= flushThresholdBytes || age >= maxFlushAgeMillis) {
      flush();
    }
  }
}
