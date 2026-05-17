package org.umang.data.engine;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Optional;

public interface KeyValueStore extends AutoCloseable {

  Optional<ByteBuffer> get(ByteBuffer key) throws IOException;
  void put(ByteBuffer key, ByteBuffer value) throws IOException;
  void delete(ByteBuffer key) throws IOException;
  void flush() throws IOException;
  @Override
  void close() throws IOException;
}
