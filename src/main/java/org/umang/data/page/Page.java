package org.umang.data.page;

import java.nio.ByteBuffer;

public record Page(long pageId, ByteBuffer buffer) {

  public static final int SIZE = 4096;

  public static Page empty(long pageId) {
    return new Page(pageId, ByteBuffer.allocate(SIZE));
  }
}
