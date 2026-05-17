package org.umang.data.page;

/**
 * The slot contains 2 bytes of record offset and 2 bytes of record length
 * @param offset
 * @param length
 */
public record Slot(int offset, int length) {

  public static final int SIZE = 4;
  public static final int SLOT_LENGTH_OFFSET = 2;

  public boolean isFree() {
    return length == 0;
  }
}
