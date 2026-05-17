package org.umang.data.codec;

import java.nio.ByteBuffer;

public record Record(ByteBuffer key, ByteBuffer value) {

}
