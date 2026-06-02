package org.umang.data.buffer;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public class HashMapMemTable implements MemTable<ByteBuffer, ByteBuffer> {

  private final HashMap<ByteBuffer, ValueEntry<ByteBuffer>> map = new HashMap<>();
  private int sizeBytes = 0;
  private int tombstones;

  @Override
  public Optional<ValueEntry<ByteBuffer>> get(ByteBuffer key) {
    return Optional.ofNullable(map.get(key));
  }

  @Override
  public void put(ByteBuffer key, ByteBuffer val) {
    write(key, ValueEntry.of(val));
  }

  @Override
  public void delete(ByteBuffer key) {
    write(key, ValueEntry.tombstone());
  }

  @Override
  public int sizeBytes() {
    return sizeBytes;
  }

  @Override
  public boolean isEmpty() {
    return sizeBytes == 0;
  }

  @Override
  public Iterable<Map.Entry<ByteBuffer, ValueEntry<ByteBuffer>>> entries() {
    return map.entrySet();
  }

  @Override
  public void clear() {
    map.clear();
    sizeBytes = 0;
  }

  @Override
  public int countTombstones() {
    return tombstones;
  }

  private void write(ByteBuffer key, ValueEntry<ByteBuffer> newEntry) {
    ByteBuffer safeKey = key.asReadOnlyBuffer();
    ValueEntry<ByteBuffer> previous = map.put(safeKey, newEntry);
    sizeBytes += sizeOf(safeKey, newEntry);
    if (newEntry.isTombstone()) {
      tombstones++;
    }
    if (previous != null) {
      sizeBytes -= sizeOf(safeKey, previous);
      if (previous.isTombstone()) {
        tombstones--;
      }
    }
  }

  private int sizeOf(ByteBuffer key, ValueEntry<ByteBuffer> entry) {
    int valueBytes = entry.isTombstone() ? 0 : entry.getValue().remaining();
    return key.remaining() + valueBytes;
  }
}
