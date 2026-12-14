package com.parental.server.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.server.db.ClientDao;
import com.parental.server.db.ClientRecord;
import com.parental.server.db.DatabaseManager;

/** Test DAO: lựa chọn thiết bị/loại cảnh báo, watchlist, retention 7 ngày, audit. */
class MonitorDaoTest {

    private DatabaseManager database;
    private MonitorDao dao;
    private ClientDao clientDao;

    @BeforeEach
    void setUp() {
        database = new DatabaseManager();
        dao = new MonitorDao(database);
        clientDao = new ClientDao(database);
        clientDao.upsertClient(new ClientRecord("online-1", "PC-Online", "DESKTOP",
                "Windows 11", "127.0.0.1", "AA-1", "ONLINE"));
        clientDao.upsertClient(new ClientRecord("offline-1", "PC-Offline", "DESKTOP",
                "Windows 11", "127.0.0.1", "AA-2", "OFFLINE"));
    }

    private void addClient(String id, String name) {
        clientDao.upsertClient(new ClientRecord(id, name, "DESKTOP",
                "Windows 11", "127.0.0.1", "AA-" + id, "OFFLINE"));
    }

    private MonitorAlert alert(String clientId, String type, Instant createdAt) {
        MonitorAlert base = MonitorAlert.create(clientId, MonitorAlertType.fromName(type),
                "a.exe", "b.exe", "activity_report", "R1", "OK", "test", createdAt, createdAt);
        MonitorAlert saved = dao.insertAlert(base);
        assertNotNull(saved);
        return saved;
    }

    @Test
    @DisplayName("Chọn tất cả gồm cả thiết bị offline; thiết bị mới không tự được chọn")
    void selectAllIncludesOfflineAndNewClientStaysUnselected() {
        assertTrue(dao.replaceEnabledClients(List.of("online-1", "offline-1")));
        Set<String> enabled = dao.loadEnabledClientIds();
        assertEquals(Set.of("online-1", "offline-1"), enabled);

        addClient("new-1", "PC-New");
        assertFalse(dao.loadEnabledClientIds().contains("new-1"),
                "Thiết bị mới ghép đôi không được tự động chọn");

        assertTrue(dao.setClientEnabled("new-1", true));
        assertTrue(dao.loadEnabledClientIds().contains("new-1"));
        assertTrue(dao.setClientEnabled("new-1", false));
        assertFalse(dao.loadEnabledClientIds().contains("new-1"));
    }

    @Test
    @DisplayName("Chọn tất cả loại cảnh báo: chỉ loại hỗ trợ; bỏ chọn hết vẫn giữ trạng thái rỗng")
    void alertTypeSelection() {
        assertEquals(MonitorDao.defaultEnabledTypes(), dao.loadEnabledAlertTypes(),
                "Chưa cấu hình → mặc định bật mọi loại hỗ trợ");

        assertTrue(dao.saveEnabledAlertTypes(EnumSet.noneOf(MonitorAlertType.class)));
        assertTrue(dao.loadEnabledAlertTypes().isEmpty(),
                "Bỏ chọn hết phải đọc lại rỗng, không quay về mặc định");

        assertTrue(dao.saveEnabledAlertTypes(EnumSet.allOf(MonitorAlertType.class)));
        Set<MonitorAlertType> enabled = dao.loadEnabledAlertTypes();
        assertTrue(enabled.contains(MonitorAlertType.CLIENT_GAP));
        assertFalse(enabled.contains(MonitorAlertType.PROCESS_EXITED));
    }

    @Test
    @DisplayName("Watchlist chỉ lưu hostname — query/path bị bỏ")
    void watchlistSanitized() {
        dao.saveWatchlist(List.of("https://example.test/private?token=FAKE",
                "docs.example.test", "not a host"));
        assertEquals(Set.of("example.test", "docs.example.test"), dao.loadWatchlist());
    }

    @Test
    @DisplayName("Retention 7 ngày: record còn hạn được giữ, record hết hạn bị xóa")
    void retentionSevenDaysBoundary() {
        Instant created = Instant.parse("2026-12-01T00:00:00Z");
        alert("online-1", "FOREGROUND_APP_CHANGED", created);
        assertEquals(1, dao.countAlerts("online-1"));

        // 1 ms trước hạn → còn giữ
        assertEquals(0, dao.purgeExpired(created.plusSeconds(7 * 24 * 3600 - 1)));
        assertEquals(1, dao.countAlerts("online-1"));

        // Đúng mốc hết hạn → xóa
        assertEquals(1, dao.purgeExpired(created.plusSeconds(7 * 24 * 3600)));
        assertEquals(0, dao.countAlerts("online-1"));
    }

    @Test
    @DisplayName("Record mới sống 7 ngày; job dọn không xóa audit")
    void alertExpiryAndAuditAreSeparate() {
        Instant now = Instant.parse("2026-12-10T00:00:00Z");
        MonitorAlert saved = alert("online-1", "DOMAIN_OBSERVED_CHANGED", now);
        assertEquals(now.plusSeconds(7 * 24 * 3600), saved.expiresAt());

        assertTrue(dao.logAudit("VIEW_MONITOR_EVIDENCE", "dashboard"));
        assertEquals(1, dao.getRecentAudit(10).size());

        dao.purgeExpired(now.plusSeconds(7 * 24 * 3600 + 1));
        assertEquals(0, dao.countAlerts("online-1"));
        assertEquals(1, dao.getRecentAudit(10).size(),
                "Audit phải được giữ tách khỏi retention bằng chứng");
    }

    @Test
    @DisplayName("Profile lưu/đọc đúng lịch, timezone, ngưỡng; startup luôn OFF")
    void profileRoundTripAndStartupOff() {
        MonitorProfile profile = new MonitorProfile(MonitorMode.SCHEDULED, true,
                EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), LocalTime.of(21, 15),
                LocalTime.of(1, 30), ZoneOffset.UTC, 120, 900, 7, false);
        assertTrue(dao.saveProfile(profile));

        MonitorProfile loaded = dao.loadProfile();
        assertEquals(MonitorMode.SCHEDULED, loaded.mode());
        assertTrue(loaded.manualEnabled());
        assertEquals(2, loaded.scheduleDays().size());
        assertEquals(LocalTime.of(21, 15), loaded.startTime());
        assertEquals(120, loaded.cooldownSeconds());
        assertEquals(7, loaded.patternSwitchThreshold());

        assertFalse(dao.loadProfileForStartup().manualEnabled());
    }

    @Test
    @DisplayName("Xóa client xóa cascade bằng chứng của client đó")
    void deletingClientCascadesAlerts() {
        Instant now = Instant.parse("2026-12-10T00:00:00Z");
        alert("online-1", "FOREGROUND_APP_CHANGED", now);
        assertEquals(1, dao.countAlerts("online-1"));

        clientDao.deleteClient("online-1");
        assertEquals(0, dao.countAlerts("online-1"));
    }

    @Test
    @DisplayName("Domain lọc: scheme/userinfo/port/path/query bị bỏ, title không lọt")
    void sanitization() {
        assertEquals("example.test", MonitorValues.sanitizeHost("https://example.test/a?b=1#c"));
        assertEquals("example.test", MonitorValues.sanitizeHost("user:pass@example.test:8443/x"));
        assertEquals("", MonitorValues.sanitizeHost("not a host"));
        assertEquals("chrome.exe", MonitorValues.sanitizeProcessName("C:\\Program Files\\x\\chrome.exe"));

        MonitorProfile profile = new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.allOf(DayOfWeek.class), LocalTime.MIN, LocalTime.MAX,
                ZoneOffset.UTC, 0, 600, 12, false);
        dao.saveProfile(profile);
        dao.replaceEnabledClients(List.of("online-1"));

        MonitorRuleEngine engine = new MonitorRuleEngine(dao,
                java.time.Clock.fixed(Instant.parse("2026-12-10T00:00:00Z"), ZoneOffset.UTC));
        engine.reloadConfig();
        engine.onActivityReport("online-1", new com.parental.common.protocol.payload.ActivityReportPayload(
                "Tên tài liệu riêng tư", "firefox.exe",
                "https://example.test/secret/path?token=FAKE#x", List.of("firefox.exe"), 1L));
        engine.onActivityReport("online-1", new com.parental.common.protocol.payload.ActivityReportPayload(
                "Tên tài liệu riêng tư", "firefox.exe",
                "https://docs.example.test/other", List.of("firefox.exe"), 2L));

        MonitorAlert stored = dao.getRecentAlerts(10).get(0);
        assertEquals("example.test", stored.previousValue());
        assertEquals("docs.example.test", stored.currentValue());
        assertFalse(stored.summary().contains("Tên tài liệu"));
        assertFalse(stored.summary().contains("secret"));
    }
}
