package com.parental.server.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.parental.common.protocol.BaseMessage;
import com.parental.common.protocol.JsonProtocolParser;
import com.parental.common.protocol.MessageType;
import com.parental.common.protocol.payload.ActivityReportPayload;
import com.parental.common.protocol.payload.HandshakePayload;
import com.parental.common.protocol.payload.MonitorStatusPayload;
import com.parental.server.db.DatabaseManager;
import com.parental.server.network.TcpServerEngine;

/**
 * Integration test với SQLite file thật và socket TCP loopback thật:
 * ACTIVITY_REPORT → listener của TcpServerEngine → MonitorRuleEngine → bảng
 * monitor_alerts. Kiểm tra bằng chứng không chứa path/query/title và
 * MONITOR-ONLY không phát COMMAND/CONFIG_SYNC do tính năng mới.
 */
@Timeout(60)
class MonitorMonitoringIntegrationTest {

    private DatabaseManager database;
    private TcpServerEngine engine;
    private JsonProtocolParser parser;
    private Socket socket;
    private BufferedReader reader;
    private BufferedWriter writer;
    private MonitorDao dao;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() throws Exception {
        database = new DatabaseManager(tempDir.resolve("monitor_integration.db"));
        dao = new MonitorDao(database);
        parser = new JsonProtocolParser();
        engine = new TcpServerEngine(0, 8, 30, database);

        MonitorProfile profile = new MonitorProfile(MonitorMode.MANUAL, true,
                EnumSet.allOf(DayOfWeek.class), LocalTime.MIN, LocalTime.of(23, 59),
                ZoneOffset.UTC, 0, 600, MonitorProfile.DEFAULT_PATTERN_THRESHOLD, false);
        dao.saveProfile(profile);
        // Thiết bị phải tồn tại trước khi chọn (FK monitor_clients → clients).
        engine.getClientDao().upsertClient(new com.parental.server.db.ClientRecord(
                "monitor-client-1", "PC-Monitor", "DESKTOP", "Windows 11",
                "127.0.0.1", "monitor-client-1", "OFFLINE"));
        dao.replaceEnabledClients(List.of("monitor-client-1"));
        engine.getMonitorRuleEngine().reloadConfig();
        engine.start();
    }

    @AfterEach
    void tearDown() {
        closeQuietly();
        engine.stop();
    }

    private void connect() throws IOException {
        engine.getClientDao().saveDeviceToken("monitor-client-1", "token-monitor-1");
        socket = new Socket("127.0.0.1", engine.getPort());
        socket.setTcpNoDelay(true);
        socket.setSoTimeout(15_000);
        reader = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        writer = new BufferedWriter(
                new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        send(BaseMessage.of(MessageType.HANDSHAKE, "monitor-client-1", new HandshakePayload(
                "PC-Monitor", "DESKTOP", "Windows 11", "127.0.0.1",
                "monitor-client-1", "token-monitor-1")));
        await("client ONLINE", Duration.ofSeconds(10),
                () -> "ONLINE".equals(engine.getClientDao().getStatus("monitor-client-1")));
    }

    private void send(BaseMessage<?> message) throws IOException {
        try {
            writer.write(parser.toLine(message));
        } catch (com.parental.common.protocol.ProtocolParseException e) {
            throw new IOException(e);
        }
        writer.flush();
    }

    private void sendActivity(String process, String url) throws IOException {
        send(BaseMessage.of(MessageType.ACTIVITY_REPORT, "monitor-client-1",
                new ActivityReportPayload("Tiêu đề riêng tư", process, url,
                        List.of(process), System.currentTimeMillis())));
    }

    private void closeQuietly() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // ignore
        }
        socket = null;
    }

    private static void await(String description, Duration timeout,
                              java.util.function.BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        assertTrue(condition.getAsBoolean(), "Timeout: " + description);
    }

    private long countCommands() {
        try (Connection connection = database.newConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM command_logs")) {
            return rs.next() ? rs.getLong(1) : 0;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Đọc mọi gói server đã gửi trong ~1s; trả danh sách type. */
    private List<String> drainMessageTypes() throws IOException {
        List<String> types = new ArrayList<>();
        socket.setSoTimeout(1000);
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) {
                    int index = line.indexOf("\"type\"");
                    types.add(index >= 0 ? line.substring(index, Math.min(line.length(), index + 40)) : line);
                }
            }
        } catch (SocketTimeoutException expected) {
            // hết dữ liệu trong 1s
        } finally {
            socket.setSoTimeout(15_000);
        }
        return types;
    }

    @Test
    @DisplayName("ACTIVITY_REPORT thật → bằng chứng tối giản; offline → GAP; không phát COMMAND")
    void endToEndMonitorOnly() throws Exception {
        connect();
        // Server đẩy CONFIG_SYNC + MONITOR_STATUS khi handshake — không phải
        // COMMAND của tính năng mới.
        drainMessageTypes();

        engine.publishMonitorStatus();
        socket.setSoTimeout(5_000);
        BaseMessage<?> statusMessage = parser.fromLine(reader.readLine());
        assertEquals(MessageType.MONITOR_STATUS, statusMessage.getType());
        MonitorStatusPayload statusPayload = (MonitorStatusPayload) statusMessage.getPayload();
        assertTrue(statusPayload.active());
        assertFalse(statusMessage.toString().toLowerCase().contains("example.test"),
                "MONITOR_STATUS không được chứa evidence/domain");

        sendActivity("chrome.exe", "example.test");
        sendActivity("notepad.exe", "example.test");
        sendActivity("firefox.exe", "https://docs.example.test/private/path?token=FAKE#x");

        await("bằng chứng được ghi", Duration.ofSeconds(10),
                () -> dao.countAlerts("monitor-client-1") >= 5);

        List<MonitorAlert> alerts = dao.getRecentAlerts(20);
        assertTrue(alerts.stream().anyMatch(a -> a.type() == MonitorAlertType.FOREGROUND_APP_CHANGED));
        assertTrue(alerts.stream().anyMatch(a -> a.type() == MonitorAlertType.APP_LEFT_FOREGROUND));
        assertTrue(alerts.stream().anyMatch(a -> a.type() == MonitorAlertType.DOMAIN_OBSERVED_CHANGED));

        for (MonitorAlert alert : alerts) {
            assertFalse(String.valueOf(alert.previousValue()).contains("/"));
            assertFalse(String.valueOf(alert.currentValue()).contains("/"));
            assertFalse(String.valueOf(alert.currentValue()).contains("?"));
            assertFalse(alert.summary().contains("Tiêu đề riêng tư"));
            assertFalse(alert.summary().contains("FAKE"));
        }
        assertTrue(alerts.stream().anyMatch(a -> "docs.example.test".equals(a.currentValue())),
                "Chỉ hostname được lưu cho domain từ thanh địa chỉ");

        // Không có lệnh nào được ghi/phát bởi tính năng mới.
        assertEquals(0, countCommands());
        List<String> after = drainMessageTypes();
        assertTrue(after.stream().noneMatch(type -> type.contains("COMMAND")),
                "MONITOR-ONLY không được phát COMMAND");

        closeQuietly();
        await("GAP khi client offline", Duration.ofSeconds(10),
                () -> dao.getRecentAlerts(20).stream()
                        .anyMatch(a -> a.type() == MonitorAlertType.CLIENT_GAP));
        MonitorAlert gap = dao.getRecentAlerts(20).stream()
                .filter(a -> a.type() == MonitorAlertType.CLIENT_GAP)
                .findFirst().orElseThrow();
        assertEquals("GAP", gap.quality());
        assertEquals(0, countCommands());
    }

    @Test
    @DisplayName("OFF: dữ liệu vẫn được ACTIVITY_REPORT ghi như cũ nhưng KHÔNG tạo cảnh báo")
    void offStopsRulesNotLegacyTelemetry() throws Exception {
        dao.saveProfile(dao.loadProfile().withManualEnabled(false));
        engine.getMonitorRuleEngine().reloadConfig();
        connect();

        sendActivity("chrome.exe", "example.test");
        sendActivity("notepad.exe", "example.test");

        await("activity_logs cũ vẫn ghi", Duration.ofSeconds(10),
                () -> engine.getActivityDao().countAll("monitor-client-1") >= 2);
        Thread.sleep(400);
        assertEquals(0, dao.countAlerts("monitor-client-1"),
                "OFF chỉ dừng luật/API của tính năng mới, không dừng telemetry nền");
    }
}
