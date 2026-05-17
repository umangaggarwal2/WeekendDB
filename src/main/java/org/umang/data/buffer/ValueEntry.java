package org.umang.data.buffer;

public final class ValueEntry<V> {

  private final V value;
  private final boolean tombstone;

  public ValueEntry(V value, boolean tombstone) {
    this.value = value;
    this.tombstone = tombstone;
  }

  public V getValue() {
    return value;
  }

  public boolean isTombstone() {
    return tombstone;
  }

  public static <V> ValueEntry<V> of(V v) {
    return new ValueEntry<>(v, false);
  }

  public static <V> ValueEntry<V> tombstone() {
    return new ValueEntry<>(null, true);
  }
}
