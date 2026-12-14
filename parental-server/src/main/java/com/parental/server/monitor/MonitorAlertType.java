package com.parental.server.monitor;

/**
 * Danh mục cảnh báo chỉ-giám-sát.
 *
 * <p><b>Chỉ loại {@link #isSupported()} = true mới được bật.</b> Các loại
 * process-start/exit và tab lifecycle chưa có nguồn dữ liệu trong
 * ACTIVITY_REPORT hiện tại, nên phải hiển thị "Chưa hỗ trợ" và disable —
 * không được bật rồi tuyên bố đã phát hiện.</p>
 */
public enum MonitorAlertType {

    FOREGROUND_APP_CHANGED("Đổi ứng dụng foreground", true, Kind.OBSERVATION),
    APP_LEFT_FOREGROUND("Ứng dụng rời foreground", true, Kind.OBSERVATION),
    DOMAIN_OBSERVED_CHANGED("Domain active thay đổi", true, Kind.OBSERVATION),
    DOMAIN_WATCHLIST_MATCH("Domain khớp danh sách cần xem", true, Kind.OBSERVATION),
    CLIENT_GAP("Thiếu dữ liệu (client offline)", true, Kind.GAP),
    PATTERN_FOREGROUND_SWITCH_REPEAT("Chuyển foreground lặp", true, Kind.PATTERN),

    PROCESS_STARTED("Ứng dụng vừa khởi chạy", false, Kind.OBSERVATION),
    PROCESS_EXITED("Ứng dụng vừa kết thúc", false, Kind.OBSERVATION),
    TAB_CREATED("Tab mới được tạo", false, Kind.OBSERVATION),
    TAB_ACTIVATED("Tab được kích hoạt", false, Kind.OBSERVATION),
    TAB_CLOSED("Tab bị đóng", false, Kind.OBSERVATION);

    /** Loại ý nghĩa của cảnh báo — tách observation, pattern review và GAP. */
    public enum Kind {
        OBSERVATION,
        PATTERN,
        GAP
    }

    private final String displayName;
    private final boolean supported;
    private final Kind kind;

    MonitorAlertType(String displayName, boolean supported, Kind kind) {
        this.displayName = displayName;
        this.supported = supported;
        this.kind = kind;
    }

    public String displayName() {
        return displayName;
    }

    /** true = đã có nguồn dữ liệu và đã triển khai rule. */
    public boolean isSupported() {
        return supported;
    }

    public Kind kind() {
        return kind;
    }

    /** Lý do loại cảnh báo chưa bật được (hiển thị trên giao diện). */
    public String unsupportedReason() {
        return "Chưa hỗ trợ — cần telemetry mới (process/tab lifecycle)";
    }

    /** Parse an toàn — giá trị lạ trả null để bỏ qua bản ghi cũ. */
    public static MonitorAlertType fromName(String value) {
        if (value == null) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
