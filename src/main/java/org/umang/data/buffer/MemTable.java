package org.umang.data.buffer;

import java.util.Map;
import java.util.Optional;

public interface MemTable<K, V> {

  Optional<ValueEntry<V>> get(K key);
  void put(K key, V val);
  void delete(K key);
  int sizeBytes();
  boolean isEmpty();
  int countTombstones();

  /** Snapshot of all entries (live values + tombstones), used by the engine to flush. */
  Iterable<Map.Entry<K, ValueEntry<V>>> entries();

  /** Drop all entries; resets sizeBytes to 0. Called after a successful flush. */
  void clear();
}
