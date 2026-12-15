package com.parental.common.protocol.payload;

/** Server → Client: bật hoặc tắt chính sách idle với các ngưỡng cố định. */
public record IdlePolicyPayload(boolean enabled) {
}
