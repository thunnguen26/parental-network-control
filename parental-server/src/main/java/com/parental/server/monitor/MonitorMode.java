package com.parental.server.monitor;

/**
 * Kiểu bật/tắt của tính năng cảnh báo chỉ-giám-sát (MONITOR-ONLY).
 *
 * <p>Hai kiểu loại trừ nhau: {@link #MANUAL} do người quản lý bật/tắt tay,
 * {@link #SCHEDULED} tự bật trong khung giờ/ngày đã cấu hình. Tính năng chỉ
 * tạo cảnh báo/bằng chứng trên Server; không gửi lệnh, không chặn gì.</p>
 */
public enum MonitorMode {
    MANUAL,
    SCHEDULED;

    /** Parse lenient — giá trị lạ trả MANUAL (mặc định an toàn, không tự bật). */
    public static MonitorMode fromName(String value) {
        if (value == null) {
            return MANUAL;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return MANUAL;
        }
    }

    /** Nhãn hiển thị trên giao diện. */
    public String displayName() {
        return this == MANUAL ? "Thủ công (MANUAL)" : "Theo lịch (SCHEDULED)";
    }
}
