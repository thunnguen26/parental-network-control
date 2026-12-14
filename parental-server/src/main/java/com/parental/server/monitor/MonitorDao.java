package com.parental.server.monitor;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.parental.server.db.DatabaseManager;

/**
 * DAO cho tính năng cảnh báo chỉ-giám-sát: cấu hình, lựa chọn thiết bị/loại
 * cảnh báo, danh sách domain cần xem, bằng chứng và audit truy cập.
 *
 * <p>Bảng riêng, KHÔNG dùng chung blocked_domains/blocked_processes hay
 * command_logs. Giống DAO khác: mỗi thao tác mở connection riêng, lỗi SQL
 * được nuốt và trả giá trị an toàn.</p>
 */
public class MonitorDao {

    private static final Logger log = LoggerFactory.getLogger(MonitorDao.class);

    private final DatabaseManager database;

    public MonitorDao(DatabaseManager database) {
        this.database = database;
    }

    // ------------------------------------------------------------------
    // Profile
    // ------------------------------------------------------------------

    /**
     * Đọc cấu hình. Server khởi động → luôn trả manualEnabled = false
     * (không tiếp tục chạy âm thầm sau restart).
     */
    public MonitorProfile loadProfileForStartup() {
        MonitorProfile stored = loadProfile();
        return stored.withManualEnabled(false);
    }

    /** Đọc cấu hình đã lưu (mặc định nếu chưa có/chưa đọc được). */
    public MonitorProfile loadProfile() {
        String sql = "SELECT mode, manual_enabled, schedule_days, start_time, end_time, "
                + "zone_id, cooldown_seconds, pattern_window_seconds, "
                + "pattern_switch_threshold, ai_enabled FROM monitor_profile WHERE id = 1";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            if (!rs.next()) {
                return MonitorProfile.defaults();
            }
            return new MonitorProfile(
                    MonitorMode.fromName(rs.getString("mode")),
                    rs.getInt("manual_enabled") != 0,
                    parseDays(rs.getString("schedule_days")),
                    parseTime(rs.getString("start_time"), LocalTime.of(8, 0)),
                    parseTime(rs.getString("end_time"), LocalTime.of(11, 0)),
                    parseZone(rs.getString("zone_id")),
                    rs.getInt("cooldown_seconds"),
                    rs.getInt("pattern_window_seconds"),
                    rs.getInt("pattern_switch_threshold"),
                    rs.getInt("ai_enabled") != 0);
        } catch (SQLException e) {
            log.error("Failed to load monitor profile: {}", e.getMessage());
            return MonitorProfile.defaults();
        }
    }

    /** Lưu cấu hình (một dòng id=1). */
    public boolean saveProfile(MonitorProfile profile) {
        MonitorProfile safe = profile == null ? MonitorProfile.defaults() : profile;
        String sql = "INSERT INTO monitor_profile (id, mode, manual_enabled, schedule_days, "
                + "start_time, end_time, zone_id, cooldown_seconds, "
                + "pattern_window_seconds, pattern_switch_threshold, ai_enabled, updated_at) "
                + "VALUES (1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "ON CONFLICT(id) DO UPDATE SET mode=excluded.mode, "
                + "manual_enabled=excluded.manual_enabled, "
                + "schedule_days=excluded.schedule_days, start_time=excluded.start_time, "
                + "end_time=excluded.end_time, zone_id=excluded.zone_id, "
                + "cooldown_seconds=excluded.cooldown_seconds, "
                + "pattern_window_seconds=excluded.pattern_window_seconds, "
                + "pattern_switch_threshold=excluded.pattern_switch_threshold, "
                + "ai_enabled=excluded.ai_enabled, updated_at=excluded.updated_at";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, safe.mode().name());
            statement.setInt(2, safe.manualEnabled() ? 1 : 0);
            statement.setString(3, safe.scheduleDaysCsv());
            statement.setString(4, safe.startTime().toString());
            statement.setString(5, safe.endTime().toString());
            statement.setString(6, safe.zoneId().getId());
            statement.setInt(7, safe.cooldownSeconds());
            statement.setInt(8, safe.patternWindowSeconds());
            statement.setInt(9, safe.patternSwitchThreshold());
            statement.setInt(10, safe.aiEnabled() ? 1 : 0);
            statement.setTimestamp(11, Timestamp.from(Instant.now()));
            statement.executeUpdate();
            return true;
        } catch (SQLException e) {
            log.error("Failed to save monitor profile: {}", e.getMessage());
            return false;
        }
    }

    /** Cấu hình AI của Server — chỉ quản trị viên đọc/ghi. */
    public record AiSettings(String provider, String model) {
        public AiSettings {
            provider = provider == null || provider.isBlank()
                    ? "NONE" : provider.trim().toUpperCase(Locale.ROOT);
            model = model == null ? "" : model.trim();
        }

        public static AiSettings none() {
            return new AiSettings("NONE", "");
        }
    }

    /** Đọc provider/model AI (mặc định NONE, model rỗng). */
    public AiSettings loadAiSettings() {
        String sql = "SELECT ai_provider, ai_model FROM monitor_profile WHERE id = 1";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            if (!rs.next()) {
                return AiSettings.none();
            }
            return new AiSettings(rs.getString("ai_provider"), rs.getString("ai_model"));
        } catch (SQLException e) {
            log.error("Failed to load AI settings: {}", e.getMessage());
            return AiSettings.none();
        }
    }

    /** Lưu provider/model AI. KHÔNG lưu API key ở đây (key do DPAPI giữ). */
    public boolean saveAiSettings(String provider, String model) {
        AiSettings safe = new AiSettings(provider, model);
        String sql = "UPDATE monitor_profile SET ai_provider = ?, ai_model = ?, "
                + "updated_at = ? WHERE id = 1";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, safe.provider());
            statement.setString(2, safe.model());
            statement.setTimestamp(3, Timestamp.from(Instant.now()));
            if (statement.executeUpdate() > 0) {
                return true;
            }
        } catch (SQLException e) {
            log.error("Failed to save AI settings: {}", e.getMessage());
            return false;
        }
        // Chưa có dòng profile → tạo bằng cấu hình mặc định rồi lưu lại.
        return saveProfile(MonitorProfile.defaults()) && saveAiSettings(provider, model);
    }

    // ------------------------------------------------------------------
    // Loại cảnh báo
    // ------------------------------------------------------------------

    /**
     * Đọc tập loại cảnh báo đang bật. Bảng CHƯA có bản ghi nào (chưa cấu
     * hình lần đầu) → mọi loại HỖ TRỢ. Người quản lý bỏ chọn hết thì bảng vẫn
     * có bản ghi enabled=0 nên trả tập rỗng đúng ý.
     */
    public Set<MonitorAlertType> loadEnabledAlertTypes() {
        Set<MonitorAlertType> enabled = EnumSet.noneOf(MonitorAlertType.class);
        String sql = "SELECT type_id, enabled FROM monitor_alert_types";
        boolean hasRows = false;
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                hasRows = true;
                MonitorAlertType type = MonitorAlertType.fromName(rs.getString("type_id"));
                if (type != null && type.isSupported() && rs.getInt("enabled") != 0) {
                    enabled.add(type);
                }
            }
            if (hasRows) {
                return enabled;
            }
        } catch (SQLException e) {
            log.error("Failed to load monitor alert types: {}", e.getMessage());
        }
        return defaultEnabledTypes();
    }

    /** Mặc định giao diện: bật mọi loại ĐÃ HỖ TRỢ (loại chưa hỗ trợ luôn tắt). */
    public static Set<MonitorAlertType> defaultEnabledTypes() {
        Set<MonitorAlertType> defaults = EnumSet.noneOf(MonitorAlertType.class);
        for (MonitorAlertType type : MonitorAlertType.values()) {
            if (type.isSupported()) {
                defaults.add(type);
            }
        }
        return defaults;
    }

    /** Ghi đè toàn bộ tập loại cảnh báo (REPLACE-ALL, bỏ loại chưa hỗ trợ). */
    public boolean saveEnabledAlertTypes(Collection<MonitorAlertType> types) {
        Set<MonitorAlertType> safe = EnumSet.noneOf(MonitorAlertType.class);
        if (types != null) {
            for (MonitorAlertType type : types) {
                if (type != null && type.isSupported()) {
                    safe.add(type);
                }
            }
        }
        String delete = "DELETE FROM monitor_alert_types";
        String insert = "INSERT INTO monitor_alert_types (type_id, enabled) VALUES (?, ?)";
        try (Connection connection = database.newConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate(delete);
            }
            try (PreparedStatement statement = connection.prepareStatement(insert)) {
                // Ghi cả bản ghi enabled=0 để phân biệt "chưa cấu hình" (mặc
                // định bật) với "quản trị viên bỏ chọn hết".
                for (MonitorAlertType type : MonitorAlertType.values()) {
                    if (!type.isSupported()) {
                        continue;
                    }
                    statement.setString(1, type.name());
                    statement.setInt(2, safe.contains(type) ? 1 : 0);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            connection.commit();
            connection.setAutoCommit(autoCommit);
            return true;
        } catch (SQLException e) {
            log.error("Failed to save monitor alert types: {}", e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Thiết bị áp dụng
    // ------------------------------------------------------------------

    /** Danh sách client đang được chọn (chỉ client đã ghép đôi còn trong bảng clients). */
    public Set<String> loadEnabledClientIds() {
        Set<String> ids = new LinkedHashSet<>();
        String sql = "SELECT c.client_id FROM monitor_clients c "
                + "JOIN clients cl ON cl.client_id = c.client_id ORDER BY c.client_id";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getString(1));
            }
        } catch (SQLException e) {
            log.error("Failed to load monitor clients: {}", e.getMessage());
        }
        return ids;
    }

    /** Chọn/bỏ chọn một client. Client không tồn tại (FK) → false, không crash. */
    public boolean setClientEnabled(String clientId, boolean enabled) {
        if (clientId == null || clientId.isBlank()) {
            return false;
        }
        String sql = enabled
                ? "INSERT OR IGNORE INTO monitor_clients (client_id) VALUES (?)"
                : "DELETE FROM monitor_clients WHERE client_id = ?";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, clientId);
            statement.executeUpdate();
            return true;
        } catch (SQLException e) {
            log.error("Failed to update monitor client [{}]: {}", clientId, e.getMessage());
            return false;
        }
    }

    /**
     * Ghi đè toàn bộ danh sách thiết bị áp dụng. Giữ nguyên các thay đổi không
     * liên quan; client mới ghép đôi KHÔNG tự được chọn vì không nằm trong
     * {@code clientIds} trừ khi người quản lý chủ động chọn.
     */
    public boolean replaceEnabledClients(Collection<String> clientIds) {
        Set<String> safe = new LinkedHashSet<>();
        if (clientIds != null) {
            for (String id : clientIds) {
                if (id != null && !id.isBlank()) {
                    safe.add(id);
                }
            }
        }
        try (Connection connection = database.newConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM monitor_clients");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT OR IGNORE INTO monitor_clients (client_id) VALUES (?)")) {
                for (String id : safe) {
                    statement.setString(1, id);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            connection.commit();
            connection.setAutoCommit(autoCommit);
            return true;
        } catch (SQLException e) {
            log.error("Failed to replace monitor clients: {}", e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Domain watchlist
    // ------------------------------------------------------------------

    public Set<String> loadWatchlist() {
        Set<String> domains = new LinkedHashSet<>();
        String sql = "SELECT domain FROM monitor_domain_watchlist ORDER BY domain";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                domains.add(rs.getString(1));
            }
        } catch (SQLException e) {
            log.error("Failed to load monitor watchlist: {}", e.getMessage());
        }
        return domains;
    }

    /** Ghi đè watchlist (REPLACE-ALL) — chỉ hostname đã chuẩn hóa. */
    public boolean saveWatchlist(Collection<String> domains) {
        Set<String> safe = new LinkedHashSet<>();
        if (domains != null) {
            for (String domain : domains) {
                String normalized = MonitorValues.sanitizeHost(domain);
                if (!normalized.isEmpty()) {
                    safe.add(normalized);
                }
            }
        }
        try (Connection connection = database.newConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM monitor_domain_watchlist");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT OR IGNORE INTO monitor_domain_watchlist (domain) VALUES (?)")) {
                for (String domain : safe) {
                    statement.setString(1, domain);
                    statement.addBatch();
                }
                statement.executeBatch();
            }
            connection.commit();
            connection.setAutoCommit(autoCommit);
            return true;
        } catch (SQLException e) {
            log.error("Failed to save monitor watchlist: {}", e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------
    // Bằng chứng
    // ------------------------------------------------------------------

    /** Ghi một cảnh báo; trả bản ghi có id hoặc null khi lỗi. */
    public MonitorAlert insertAlert(MonitorAlert alert) {
        if (alert == null || alert.clientId() == null || alert.type() == null) {
            return null;
        }
        String sql = "INSERT INTO monitor_alerts (client_id, type_id, previous_value, "
                + "current_value, source, rule_id, rule_version, quality, summary, "
                + "observed_at, created_at, expires_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql,
                     Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, alert.clientId());
            statement.setString(2, alert.type().name());
            statement.setString(3, truncate(alert.previousValue(), 255));
            statement.setString(4, truncate(alert.currentValue(), 255));
            statement.setString(5, alert.source());
            statement.setString(6, alert.ruleId());
            statement.setString(7, alert.ruleVersion());
            statement.setString(8, alert.quality());
            statement.setString(9, truncate(alert.summary(), 500));
            statement.setLong(10, alert.observedAt().toEpochMilli());
            statement.setLong(11, alert.createdAt().toEpochMilli());
            statement.setLong(12, alert.expiresAt().toEpochMilli());
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                long id = keys.next() ? keys.getLong(1) : 0;
                return id > 0 ? alert.withId(id) : null;
            }
        } catch (SQLException e) {
            log.error("Failed to insert monitor alert: {}", e.getMessage());
            return null;
        }
    }

    /** Cảnh báo gần nhất (mới nhất trước), toàn bộ thiết bị. */
    public List<MonitorAlert> getRecentAlerts(int limit) {
        List<MonitorAlert> alerts = new ArrayList<>();
        if (limit <= 0) {
            return alerts;
        }
        String sql = "SELECT id, client_id, type_id, previous_value, current_value, "
                + "source, rule_id, rule_version, quality, summary, observed_at, "
                + "created_at, expires_at FROM monitor_alerts ORDER BY created_at DESC, id DESC LIMIT ?";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, limit);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    MonitorAlertType type = MonitorAlertType.fromName(rs.getString("type_id"));
                    if (type == null) {
                        continue;
                    }
                    alerts.add(new MonitorAlert(rs.getLong("id"), rs.getString("client_id"),
                            type, rs.getString("previous_value"), rs.getString("current_value"),
                            rs.getString("source"), rs.getString("rule_id"),
                            rs.getString("rule_version"), rs.getString("quality"),
                            rs.getString("summary"),
                            Instant.ofEpochMilli(rs.getLong("observed_at")),
                            Instant.ofEpochMilli(rs.getLong("created_at")),
                            Instant.ofEpochMilli(rs.getLong("expires_at"))));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to read monitor alerts: {}", e.getMessage());
        }
        return alerts;
    }

    /** Tổng số bằng chứng của một client (test/chẩn đoán). */
    public long countAlerts(String clientId) {
        String sql = "SELECT COUNT(*) FROM monitor_alerts WHERE client_id = ?";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, clientId);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        } catch (SQLException e) {
            log.error("Failed to count monitor alerts: {}", e.getMessage());
            return 0;
        }
    }

    /**
     * Xóa bằng chứng đã hết hạn. Hạn đúng 7 ngày tính từ lúc ghi; bản ghi còn
     * hạn được giữ, bản ghi tới hạn bị xóa.
     */
    public int purgeExpired(Instant now) {
        Instant cutoff = now == null ? Instant.now() : now;
        String sql = "DELETE FROM monitor_alerts WHERE expires_at <= ?";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, cutoff.toEpochMilli());
            return statement.executeUpdate();
        } catch (SQLException e) {
            log.error("Failed to purge expired monitor alerts: {}", e.getMessage());
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // Audit (tách khỏi retention bằng chứng)
    // ------------------------------------------------------------------

    /** Ghi audit cho thao tác xem/xuất bằng chứng. Không chứa nội dung nhạy cảm. */
    public boolean logAudit(String action, String target) {
        String sql = "INSERT INTO monitor_audit (action, target, recorded_at) VALUES (?, ?, ?)";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, truncate(action, 64));
            statement.setString(2, truncate(target, 128));
            statement.setLong(3, Instant.now().toEpochMilli());
            statement.executeUpdate();
            return true;
        } catch (SQLException e) {
            log.error("Failed to write monitor audit: {}", e.getMessage());
            return false;
        }
    }

    /** Đọc audit gần nhất (giữ tách khỏi job dọn bằng chứng). */
    public List<String> getRecentAudit(int limit) {
        List<String> entries = new ArrayList<>();
        if (limit <= 0) {
            return entries;
        }
        String sql = "SELECT action, target, recorded_at FROM monitor_audit "
                + "ORDER BY recorded_at DESC, id DESC LIMIT ?";
        try (Connection connection = database.newConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, limit);
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    Instant at = Instant.ofEpochMilli(rs.getLong("recorded_at"));
                    entries.add(at + " " + rs.getString("action") + " " + rs.getString("target"));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to read monitor audit: {}", e.getMessage());
        }
        return entries;
    }

    // ------------------------------------------------------------------
    // Parse helpers
    // ------------------------------------------------------------------

    private static Set<DayOfWeek> parseDays(String csv) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        if (csv == null || csv.isBlank()) {
            return days;
        }
        for (String token : csv.split(",")) {
            try {
                days.add(DayOfWeek.valueOf(token.trim().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                // bỏ token lạ — không làm hỏng toàn bộ lịch
            }
        }
        return days;
    }

    private static LocalTime parseTime(String value, LocalTime fallback) {
        try {
            return value == null ? fallback : LocalTime.parse(value.trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static ZoneId parseZone(String value) {
        try {
            return value == null || value.isBlank() ? ZoneId.systemDefault()
                    : ZoneId.of(value.trim());
        } catch (RuntimeException e) {
            return ZoneId.systemDefault();
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() > max ? value.substring(0, max) : value;
    }
}
