package com.parental.server.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.server.db.ClientRecord;
import com.parental.server.monitor.MonitorAlert;
import com.parental.server.monitor.MonitorAlertType;

/**
 * Test logic thuần hiển thị cảnh báo: nhãn thiết bị dễ đọc + ID rút gọn ổn
 * định, kể cả máy offline, máy không còn trong danh sách và tên trùng.
 */
class MonitorAlertViewTest {

    private static final String CLIENT_A = "aaaaaaaa-1111-2222-3333-444444444444";
    private static final String CLIENT_B = "bbbbbbbb-1111-2222-3333-444444444444";

    private static ClientRecord client(String id, String name, String alias, String status) {
        return new ClientRecord(id, name, "DESKTOP", "Windows 11", "192.168.1.10",
                "AA:BB:CC:DD:EE:FF", status, alias);
    }

    private static MonitorAlert alert(String clientId, String summary) {
        return MonitorAlert.create(clientId, MonitorAlertType.FOREGROUND_APP_CHANGED,
                        "a.exe", "b.exe", "activity_report", "FOREGROUND_APP_CHANGED",
                        "OK", summary, Instant.parse("2026-12-15T02:00:00Z"),
                        Instant.parse("2026-12-15T02:00:00Z"))
                .withId(7);
    }

    @Test
    @DisplayName("nhãn thiết bị: alias + tên máy + ID rút gọn 8 ký tự")
    void deviceLabelUsesAliasNameAndShortId() {
        Map<String, ClientRecord> clients = new LinkedHashMap<>();
        clients.put(CLIENT_A, client(CLIENT_A, "PC-Phong-1", "Máy của An", "ONLINE"));

        String label = MonitorAlertView.deviceLabel(CLIENT_A, clients);
        assertTrue(label.contains("Máy của An"), label);
        assertTrue(label.contains("PC-Phong-1"), label);
        assertTrue(label.contains("aaaaaaaa"), label);
    }

    @Test
    @DisplayName("nhãn thiết bị ổn định qua nhiều lần refresh (cùng input → cùng chuỗi)")
    void deviceLabelIsStableAcrossRefreshes() {
        Map<String, ClientRecord> clients = new LinkedHashMap<>();
        clients.put(CLIENT_A, client(CLIENT_A, "PC-Phong-1", null, "ONLINE"));

        String first = MonitorAlertView.deviceLabel(CLIENT_A, clients);
        String second = MonitorAlertView.deviceLabel(CLIENT_A, clients);
        assertEquals(first, second);
        assertTrue(first.endsWith("aaaaaaaa"), first);
    }

    @Test
    @DisplayName("máy offline vẫn hiện tên đã lưu")
    void offlineClientKeepsStoredName() {
        Map<String, ClientRecord> clients = new LinkedHashMap<>();
        clients.put(CLIENT_A, client(CLIENT_A, "PC-Phong-1", null, "OFFLINE"));

        String label = MonitorAlertView.deviceLabel(CLIENT_A, clients);
        assertTrue(label.contains("PC-Phong-1"), label);
    }

    @Test
    @DisplayName("máy không còn trong danh sách: dùng 'Không rõ tên' + ID rút gọn")
    void unknownClientFallsBackToShortId() {
        String label = MonitorAlertView.deviceLabel(CLIENT_A, Map.of());
        assertTrue(label.contains("Không rõ tên"), label);
        assertTrue(label.contains("aaaaaaaa"), label);
        assertEquals("Không rõ tên · aaaaaaaa", label);
    }

    @Test
    @DisplayName("tên thiết bị trùng nhau vẫn phân biệt được bằng ID rút gọn")
    void duplicateNamesAreDistinguishableByShortId() {
        Map<String, ClientRecord> clients = new LinkedHashMap<>();
        clients.put(CLIENT_A, client(CLIENT_A, "PC-Phong-1", null, "ONLINE"));
        clients.put(CLIENT_B, client(CLIENT_B, "PC-Phong-1", null, "ONLINE"));

        String first = MonitorAlertView.deviceLabel(CLIENT_A, clients);
        String second = MonitorAlertView.deviceLabel(CLIENT_B, clients);
        assertNotEquals(first, second);
        assertTrue(first.endsWith("aaaaaaaa"), first);
        assertTrue(second.endsWith("bbbbbbbb"), second);
    }

    @Test
    @DisplayName("ID rút gọn: 8 ký tự, null/rỗng an toàn")
    void shortIdIsStableAndSafe() {
        assertEquals("aaaaaaaa", MonitorAlertView.shortId(CLIENT_A));
        assertEquals("—", MonitorAlertView.shortId(null));
        assertEquals("—", MonitorAlertView.shortId("  "));
        assertEquals("short", MonitorAlertView.shortId("short"));
    }

    @Test
    @DisplayName("dòng bảng gọn: nội dung giữ nguyên văn, không cắt")
    void mainRowKeepsFullSummary() {
        String summary = "Chuyển từ ứng dụng này sang ứng dụng khác — nội dung dài để kiểm tra "
                + "rằng bảng không cắt chữ quan trọng";
        Map<String, ClientRecord> clients = new LinkedHashMap<>();
        clients.put(CLIENT_A, client(CLIENT_A, "PC-Phong-1", null, "ONLINE"));

        Object[] row = MonitorAlertView.mainRow(alert(CLIENT_A, summary), clients,
                ZoneId.systemDefault());
        assertEquals(5, row.length);
        assertEquals(summary, row[4]);
        assertTrue(String.valueOf(row[1]).contains("PC-Phong-1"));
        assertEquals("OK", row[3]);
    }

    @Test
    @DisplayName("dòng bảng mở rộng có thêm ID riêng và hạn lưu")
    void expandedRowHasIdAndExpiry() {
        Map<String, ClientRecord> clients = new LinkedHashMap<>();
        clients.put(CLIENT_A, client(CLIENT_A, "PC-Phong-1", null, "ONLINE"));

        Object[] row = MonitorAlertView.expandedRow(alert(CLIENT_A, "x"), clients,
                ZoneId.systemDefault());
        assertEquals(7, row.length);
        assertEquals("aaaaaaaa", row[2]);
        assertNotEquals("—", row[6]);
    }

    @Test
    @DisplayName("sameIds: phát hiện đúng khi danh sách cảnh báo đổi")
    void sameIdsDetectsChanges() {
        List<MonitorAlert> current = List.of(alert(CLIENT_A, "a"));
        assertTrue(MonitorAlertView.sameIds(List.of(7L), current));
        assertFalse(MonitorAlertView.sameIds(List.of(6L), current));
        assertFalse(MonitorAlertView.sameIds(List.of(7L, 6L), current));
        assertFalse(MonitorAlertView.sameIds(null, current));
    }

    @Test
    @DisplayName("giới hạn truy vấn: bảng gọn 100, cửa sổ mở rộng 200")
    void limitsAreBounded() {
        assertEquals(100, MonitorAlertView.MAIN_ROW_LIMIT);
        assertEquals(200, MonitorAlertView.EXPANDED_ROW_LIMIT);
    }
}
