package com.parental.server.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.common.protocol.payload.ActivityReportPayload;
import com.parental.server.db.ClientDao;
import com.parental.server.db.ClientRecord;
import com.parental.server.db.DatabaseManager;

/**
 * Test tập trung cho bộ luật cảnh báo CHỈ-GIÁM-SÁT: mode/lịch/DST, ngưỡng,
 * cooldown, dedup, GAP, phân biệt app-left-foreground với process-exit,
 * domain-change với tab-created, và AI tắt (0 lời gọi).
 */
class MonitorRuleEngineTest {

    private DatabaseManager database;
    private MonitorDao dao;
    private MonitorRuleEngine engine;
    private Clock clock;

    @BeforeEach
    void setUp() {
        database = new DatabaseManager();
        dao = new MonitorDao(database);
        ClientDao clientDao = new ClientDao(database);
        clientDao.upsertClient(new ClientRecord("client-1", "PC-1", "DESKTOP",
                "Windows 11", "127.0.0.1", "AA-1", "ONLINE"));
        ClientDao second = new ClientDao(database);
        second.upsertClient(new ClientRecord("client-2", "PC-2", "DESKTOP",
                "Windows 11", "127.0.0.1", "AA-2", "OFFLINE"));

        clock = Clock.fixed(Instant.parse("2026-12-15T03:00:00Z"), ZoneOffset.UTC);
        engine = new MonitorRuleEngine(dao, clock);
    }

    private void enableManual(String... clientIds) {
        ZoneId zone = ZoneOffset.UTC;
        MonitorProfile profile = new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.allOf(DayOfWeek.class), LocalTime.of(0, 0), LocalTime.of(23, 59),
                zone, 0, 600, MonitorProfile.DEFAULT_PATTERN_THRESHOLD, false);
        assertTrue(dao.saveProfile(profile));
        assertTrue(dao.replaceEnabledClients(List.of(clientIds)));
        engine.reloadConfig();
    }

    private static ActivityReportPayload report(String process, String url) {
        return new ActivityReportPayload("Tiêu đề TUYỆT MẬT", process, url,
                List.of(process), 1L);
    }

    private List<MonitorAlert> alerts() {
        return dao.getRecentAlerts(100);
    }

    private long count(MonitorAlertType type) {
        return alerts().stream().filter(a -> a.type() == type).count();
    }

    @Test
    @DisplayName("MANUAL mặc định OFF sau khi engine khởi tạo → không tạo cảnh báo")
    void manualOffCreatesNoAlerts() {
        assertFalse(engine.isActive());
        engine.onActivityReport("client-1", report("chrome.exe", "example.test"));
        engine.onActivityReport("client-1", report("notepad.exe", "example.test"));
        engine.onClientOffline("client-1");
        assertEquals(0, alerts().size());
    }

    @Test
    @DisplayName("Bật tay: snapshot đầu lập mốc; đổi app tạo APP_CHANGED + APP_LEFT_FOREGROUND")
    void manualOnDetectsAppChange() {
        enableManual("client-1");
        assertTrue(engine.isActive());

        engine.onActivityReport("client-1", report("chrome.exe", "example.test"));
        assertEquals(0, alerts().size(), "snapshot đầu không kết luận");

        engine.onActivityReport("client-1", report("notepad.exe", "example.test"));
        assertEquals(1, count(MonitorAlertType.FOREGROUND_APP_CHANGED));
        assertEquals(1, count(MonitorAlertType.APP_LEFT_FOREGROUND));

        MonitorAlert left = alerts().stream()
                .filter(a -> a.type() == MonitorAlertType.APP_LEFT_FOREGROUND)
                .findFirst().orElseThrow();
        assertEquals("chrome.exe", left.previousValue());
        assertEquals("notepad.exe", left.currentValue());
        assertFalse(left.summary().toLowerCase().contains("đã đóng"),
                "Rời foreground KHÔNG được mô tả là app đã đóng");
        assertFalse(left.summary().toLowerCase().contains("tắt"),
                "Rời foreground KHÔNG được mô tả là app bị tắt");
    }

    @Test
    @DisplayName("Rời foreground ≠ process exit; domain change ≠ tab-created")
    void doesNotClaimProcessExitOrTabCreation() {
        enableManual("client-1");
        engine.onActivityReport("client-1", report("browser.exe", "example.test"));
        engine.onActivityReport("client-1", report("browser.exe", "docs.example.test"));

        assertEquals(1, count(MonitorAlertType.DOMAIN_OBSERVED_CHANGED));
        assertEquals(0, count(MonitorAlertType.PROCESS_EXITED),
                "Không có nguồn process-exit nên không được tạo cảnh báo này");
        assertEquals(0, count(MonitorAlertType.TAB_CREATED),
                "Hostname đổi không chứng minh tab mới được tạo");
        MonitorAlert domain = alerts().stream()
                .filter(a -> a.type() == MonitorAlertType.DOMAIN_OBSERVED_CHANGED)
                .findFirst().orElseThrow();
        assertFalse(domain.summary().toLowerCase().contains("tab"));
    }

    @Test
    @DisplayName("Loại chưa hỗ trợ không thể bật, kể cả khi cố lưu vào DB")
    void unsupportedTypesCannotBeEnabled() {
        dao.saveEnabledAlertTypes(EnumSet.allOf(MonitorAlertType.class));
        Set<MonitorAlertType> loaded = dao.loadEnabledAlertTypes();
        assertFalse(loaded.contains(MonitorAlertType.PROCESS_STARTED));
        assertFalse(loaded.contains(MonitorAlertType.TAB_ACTIVATED));
        assertTrue(loaded.contains(MonitorAlertType.FOREGROUND_APP_CHANGED));
    }

    @Test
    @DisplayName("Dedup snapshot lặp và cooldown chặn cùng chuyển đổi")
    void dedupAndCooldown() {
        MonitorProfile profile = new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.allOf(DayOfWeek.class), LocalTime.of(0, 0), LocalTime.of(23, 59),
                ZoneOffset.UTC, 300, 600, MonitorProfile.DEFAULT_PATTERN_THRESHOLD, false);
        dao.saveProfile(profile);
        dao.replaceEnabledClients(List.of("client-1"));
        engine.reloadConfig();

        engine.onActivityReport("client-1", report("a.exe", "example.test"));
        engine.onActivityReport("client-1", report("b.exe", "example.test"));
        assertEquals(1, count(MonitorAlertType.FOREGROUND_APP_CHANGED));

        // Lặp snapshot y hệt → không thêm
        engine.onActivityReport("client-1", report("b.exe", "example.test"));
        assertEquals(1, count(MonitorAlertType.FOREGROUND_APP_CHANGED));

        // Quay lại a (chuyển b→a: chi tiết mới) rồi b lại (a→b ĐÃ trong cooldown)
        engine.onActivityReport("client-1", report("a.exe", "example.test"));
        assertEquals(2, count(MonitorAlertType.FOREGROUND_APP_CHANGED));
        engine.onActivityReport("client-1", report("b.exe", "example.test"));
        assertEquals(2, count(MonitorAlertType.FOREGROUND_APP_CHANGED),
                "Cooldown phải chặn cảnh báo lặp cùng loại/đối tượng");
    }

    @Test
    @DisplayName("Bằng chứng chỉ giữ hostname: bỏ path/query/fragment/title")
    void evidenceIsMinimized() {
        enableManual("client-1");
        engine.onActivityReport("client-1", report("firefox.exe",
                "https://example.test/private/report?token=FAKE#part"));
        engine.onActivityReport("client-1", report("firefox.exe",
                "https://docs.example.test/secret/path?q=FAKE"));

        assertEquals(1, count(MonitorAlertType.DOMAIN_OBSERVED_CHANGED));
        MonitorAlert alert = alerts().get(0);
        assertFalse(alert.previousValue().contains("/"), "Không lưu path");
        assertFalse(alert.previousValue().contains("?"), "Không lưu query");
        assertFalse(alert.summary().contains("FAKE"), "Không lưu token/query");
        assertFalse(String.valueOf(alert.currentValue()).contains("secret"),
                "Không lưu path");
        assertFalse(alert.summary().contains("TUYỆT MẬT"), "Không lưu window title");
        assertEquals("docs.example.test", alert.currentValue());
        assertEquals("activity_report", alert.source());
        assertEquals(MonitorAlert.RULE_VERSION, alert.ruleVersion());
        assertNotNull(alert.expiresAt());
        assertEquals(alert.createdAt().plusSeconds(7 * 24 * 3600), alert.expiresAt());
    }

    @Test
    @DisplayName("Watchlist khớp chính xác và subdomain, không khớp suffix giả")
    void watchlistMatchesHostAndSubdomain() {
        enableManual("client-1");
        dao.saveWatchlist(List.of("example.test"));
        engine.reloadConfig();

        engine.onActivityReport("client-1", report("chrome.exe", "other.test"));
        engine.onActivityReport("client-1", report("chrome.exe", "docs.example.test"));
        assertEquals(1, count(MonitorAlertType.DOMAIN_WATCHLIST_MATCH));

        engine.onActivityReport("client-1", report("chrome.exe", "badexample.test"));
        assertEquals(1, count(MonitorAlertType.DOMAIN_WATCHLIST_MATCH),
                "badexample.test không phải subdomain của example.test");
    }

    @Test
    @DisplayName("Pattern: đủ ngưỡng chuyển trong cửa sổ → PATTERN_REVIEW, không kết luận ý định")
    void patternRepeat() {
        MonitorProfile profile = new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.allOf(DayOfWeek.class), LocalTime.of(0, 0), LocalTime.of(23, 59),
                ZoneOffset.UTC, 0, 600, 3, false);
        dao.saveProfile(profile);
        dao.replaceEnabledClients(List.of("client-1"));
        engine.reloadConfig();

        engine.onActivityReport("client-1", report("a.exe", ""));
        engine.onActivityReport("client-1", report("b.exe", ""));
        engine.onActivityReport("client-1", report("c.exe", ""));
        engine.onActivityReport("client-1", report("d.exe", ""));

        assertEquals(1, count(MonitorAlertType.PATTERN_FOREGROUND_SWITCH_REPEAT));
        MonitorAlert pattern = alerts().stream()
                .filter(a -> a.type() == MonitorAlertType.PATTERN_FOREGROUND_SWITCH_REPEAT)
                .findFirst().orElseThrow();
        assertEquals("DEGRADED", pattern.quality());
        assertFalse(pattern.summary().toLowerCase().contains("gian lận"));
        assertFalse(pattern.summary().toLowerCase().contains("cố ý"));
    }

    @Test
    @DisplayName("Client offline tạo GAP khi đang bật; tắt thì không")
    void offlineGapRespectsActiveState() {
        enableManual("client-1");
        engine.onClientOffline("client-1");
        assertEquals(1, count(MonitorAlertType.CLIENT_GAP));
        MonitorAlert gap = alerts().get(0);
        assertEquals("GAP", gap.quality());
        assertTrue(gap.summary().toLowerCase().contains("không đủ dữ liệu"));
        assertFalse(gap.summary().toLowerCase().contains("vi phạm"));

        dao.saveProfile(dao.loadProfile().withManualEnabled(false));
        engine.reloadConfig();
        engine.onClientOffline("client-1");
        assertEquals(1, count(MonitorAlertType.CLIENT_GAP));
    }

    @Test
    @DisplayName("AI tắt mặc định: 0 lời gọi; AI lỗi không làm mất cảnh báo luật")
    void aiDisabledAndFailureSafe() {
        enableManual("client-1");
        CountingAdvisor disabled = new CountingAdvisor(true, false);
        engine.setAiAdvisor(disabled);
        engine.onActivityReport("client-1", report("a.exe", "example.test"));
        engine.onActivityReport("client-1", report("b.exe", "example.test"));
        assertEquals(0, disabled.calls.get(), "AI tắt → 0 lời gọi");

        dao.saveProfile(dao.loadProfile().withManualEnabled(true));
        MonitorProfile direct = new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.allOf(DayOfWeek.class), LocalTime.of(0, 0), LocalTime.of(23, 59),
                ZoneOffset.UTC, 0, 600, 12, true);
        dao.saveProfile(direct);
        engine.reloadConfig();

        CountingAdvisor notConfigured = new CountingAdvisor(false, false);
        engine.setAiAdvisor(notConfigured);
        int before = alerts().size();
        engine.onActivityReport("client-1", report("c.exe", "example.test"));
        assertEquals(0, notConfigured.calls.get(), "Chưa cấu hình → không gọi");
        assertEquals(before + 2, alerts().size(),
                "Đổi app tạo APP_LEFT_FOREGROUND + FOREGROUND_APP_CHANGED");

        CountingAdvisor failing = new CountingAdvisor(true, true);
        engine.setAiAdvisor(failing);
        int beforeFailure = alerts().size();
        engine.onActivityReport("client-1", report("d.exe", "example.test"));
        assertTrue(failing.calls.get() >= 1, "AI đã cấu hình và bật phải được gọi sau rule match");
        assertTrue(alerts().size() > beforeFailure, "AI lỗi vẫn giữ cảnh báo luật");
    }

    @Test
    @DisplayName("SCHEDULED: trong/ngoài cửa sổ, qua ngày và DST bằng ZoneId")
    void scheduledWindowOvernightAndDst() {
        ZoneId newYork = ZoneId.of("America/New_York");
        MonitorProfile profile = new MonitorProfile(MonitorMode.SCHEDULED, false,
                EnumSet.of(DayOfWeek.FRIDAY), LocalTime.of(22, 0), LocalTime.of(2, 0),
                newYork, 0, 600, 12, false);
        dao.saveProfile(profile);
        dao.replaceEnabledClients(List.of("client-1"));

        // Thứ Sáu 22:30 giờ New York (EST, UTC-5) → trong lịch
        engine = new MonitorRuleEngine(dao, Clock.fixed(
                Instant.parse("2026-12-19T03:30:00Z"), ZoneOffset.UTC));
        engine.reloadConfig();
        assertTrue(engine.isActive());

        // Thứ Bảy 01:30 → vẫn trong khung qua ngày
        engine = new MonitorRuleEngine(dao, Clock.fixed(
                Instant.parse("2026-12-19T06:30:00Z"), ZoneOffset.UTC));
        engine.reloadConfig();
        assertTrue(engine.isActive());

        // Thứ Bảy 02:30 → ngoài lịch
        engine = new MonitorRuleEngine(dao, Clock.fixed(
                Instant.parse("2026-12-19T07:30:00Z"), ZoneOffset.UTC));
        engine.reloadConfig();
        assertFalse(engine.isActive());

        // DST mùa hè New York (EDT, UTC-4): thứ Sáu 22:30 = 02:30Z thứ Bảy
        MonitorProfile summer = new MonitorProfile(MonitorMode.SCHEDULED, false,
                EnumSet.of(DayOfWeek.FRIDAY), LocalTime.of(22, 0), LocalTime.of(23, 30),
                newYork, 0, 600, 12, false);
        dao.saveProfile(summer);
        engine = new MonitorRuleEngine(dao, Clock.fixed(
                Instant.parse("2026-07-11T02:30:00Z"), ZoneOffset.UTC));
        engine.reloadConfig();
        assertTrue(engine.isActive(), "Lịch phải đúng theo giờ địa phương khi DST");
    }

    @Test
    @DisplayName("Server restart: trạng thái bật tay không được khôi phục âm thầm")
    void restartResetsManualFlag() {
        enableManual("client-1");
        assertTrue(dao.loadProfile().manualEnabled());

        MonitorProfile startup = dao.loadProfileForStartup();
        assertFalse(startup.manualEnabled());
        dao.saveProfile(startup);

        MonitorRuleEngine restarted = new MonitorRuleEngine(dao, clock);
        assertFalse(restarted.isActive(), "Sau restart mặc định OFF cho tới khi bật lại");
    }

    @Test
    @DisplayName("Client không được chọn không tạo cảnh báo; thiết bị mới không tự chọn")
    void selectionIsRequired() {
        enableManual("client-1");
        engine.onActivityReport("client-2", report("a.exe", "example.test"));
        engine.onActivityReport("client-2", report("b.exe", "example.test"));
        assertEquals(0, alerts().size());

        dao.replaceEnabledClients(Set.of("client-1"));
        new ClientDao(database).upsertClient(new ClientRecord("client-3", "PC-3",
                "DESKTOP", "Windows 11", "127.0.0.1", "AA-3", "OFFLINE"));
        assertFalse(dao.loadEnabledClientIds().contains("client-3"));
    }

    /** Advisor đếm lời gọi — mô phỏng provider tắt/lỗi. */
    private static final class CountingAdvisor implements MonitorAiAdvisor {
        private final boolean configured;
        private final boolean fail;
        private final AtomicInteger calls = new AtomicInteger();

        CountingAdvisor(boolean configured, boolean fail) {
            this.configured = configured;
            this.fail = fail;
        }

        @Override
        public boolean isConfigured() {
            return configured;
        }

        @Override
        public Optional<String> summarize(SummaryRequest request) {
            calls.incrementAndGet();
            if (fail) {
                throw new IllegalStateException("simulated AI failure");
            }
            return Optional.of("tóm tắt thử");
        }
    }
}
