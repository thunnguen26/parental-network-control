package com.parental.common.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.common.protocol.payload.MonitorStatusPayload;

/** Round-trip MONITOR_STATUS (Mục 3.12) — chỉ trạng thái, không evidence. */
class MonitorStatusProtocolTest {

    private final JsonProtocolParser parser = new JsonProtocolParser();

    @Test
    @DisplayName("MONITOR_STATUS round-trip giữ active/mode/description")
    void roundTrip() throws Exception {
        BaseMessage<MonitorStatusPayload> message = BaseMessage.of(
                MessageType.MONITOR_STATUS, "server",
                new MonitorStatusPayload(true, "SCHEDULED",
                        "Lịch [MONDAY] 08:00–11:00 (Asia/Ho_Chi_Minh)"));
        String line = parser.toLine(message);
        assertTrue(line.contains("\"MONITOR_STATUS\""));

        BaseMessage<?> parsed = parser.fromLine(line);
        assertEquals(MessageType.MONITOR_STATUS, parsed.getType());
        MonitorStatusPayload payload = (MonitorStatusPayload) parsed.getPayload();
        assertTrue(payload.active());
        assertEquals("SCHEDULED", payload.mode());
        assertTrue(payload.description().contains("Asia/Ho_Chi_Minh"));
        assertFalse(line.toLowerCase().contains("evidence"));
    }

    @Test
    @DisplayName("Payload thiếu field → giá trị mặc định an toàn, không lỗi")
    void lenientDefaults() throws Exception {
        BaseMessage<?> parsed = parser.fromLine(
                "{\"type\":\"MONITOR_STATUS\",\"clientId\":\"server\",\"timestamp\":1,"
                        + "\"payload\":{\"active\":false}}");
        MonitorStatusPayload payload = (MonitorStatusPayload) parsed.getPayload();
        assertFalse(payload.active());
        assertEquals("MANUAL", payload.mode());
        assertEquals("", payload.description());
    }
}
