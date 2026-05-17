package org.umang.data.codec;

import java.nio.ByteBuffer;

/**
 * Encodes and decodes (key, value) records as a length-prefixed byte stream:
 * <pre>
 *   [keyLen   : 2B]
 *   [keyBytes : keyLen]
 *   [valueLen : 2B]
 *   [valueBytes : valueLen]
 * </pre>
 * Two-byte lengths are sufficient because no record can exceed PAGE_SIZE anyway.
 */
public final class RecordCodec {

  public static final int LEN_FIELD_BYTES = Short.BYTES;

  private RecordCodec() {
  }

  public static int encodedSize(ByteBuffer key, ByteBuffer value) {
    return LEN_FIELD_BYTES + key.remaining() + LEN_FIELD_BYTES + value.remaining();
  }

  public static ByteBuffer encode(ByteBuffer key, ByteBuffer value) {
    int total = encodedSize(key, value);
    ByteBuffer out = ByteBuffer.allocate(total);
    out.putShort((short) key.remaining());
    out.put(key.duplicate());
    out.putShort((short) value.remaining());
    out.put(value.duplicate());
    out.flip();
    return out;
  }

  public static Record decode(ByteBuffer recordBytes) {
    ByteBuffer buffer = recordBytes.duplicate();
    int keyLen = buffer.getShort() & 0xFFFF;
    ByteBuffer key = buffer.slice(buffer.position(), keyLen).asReadOnlyBuffer();
    buffer.position(buffer.position() + keyLen);
    int valueLen = buffer.getShort() & 0xFFFF;
    ByteBuffer value = buffer.slice(buffer.position(), valueLen).asReadOnlyBuffer();
    return new Record(key, value);
  }

  /**
   * Read just the key bytes from an encoded record, without copying the value.
   */
  public static ByteBuffer extractKey(ByteBuffer recordBytes) {
    ByteBuffer buffer = recordBytes.duplicate();
    int keyLen = buffer.getShort() & 0xFFFF;
    return buffer.slice(buffer.position(), keyLen).asReadOnlyBuffer();
  }
}
