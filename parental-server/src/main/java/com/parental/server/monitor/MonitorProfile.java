package com.parental.server.monitor;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Cấu hình của tính năng cảnh báo chỉ-giám-sát.
 *
 * <p><b>MONITOR-ONLY:</b> cấu hình này không chứa blockedDomains,
 * blockedProcesses hay bất kỳ trường enforcement nào. Không có API gửi
 * COMMAND/CONFIG_SYNC từ đây.</p>
 *
 * @param mode                 MANUAL hoặc SCHEDULED
 * @param manualEnabled        trạng thái bật tay (luôn FALSE khi Server khởi động)
 * @param scheduleDays         các ngày áp dụng lịch
 * @param startTime            giờ bắt đầu (local theo {@code zoneId})
 * @param endTime              giờ kết thúc; nhỏ hơn startTime = qua ngày
 * @param zoneId               múi giờ dùng để tính lịch (Java ZoneId, xử lý DST)
 * @param cooldownSeconds      khoảng chống lặp cho cùng loại + cùng đối tượng
 * @param patternWindowSeconds cửa sổ đếm chuyển foreground/domain
 * @param patternSwitchThreshold số lần chuyển tối thiểu trong cửa sổ để tạo PATTERN
 * @param aiEnabled            tùy chọn AI; mặc định false và không gọi nếu chưa cấu hình
 */
public record MonitorProfile(
        MonitorMode mode,
        boolean manualEnabled,
        Set<DayOfWeek> scheduleDays,
        LocalTime startTime,
        LocalTime endTime,
        ZoneId zoneId,
        int cooldownSeconds,
        int patternWindowSeconds,
        int patternSwitchThreshold,
        boolean aiEnabled) {

    /** Bằng chứng cảnh báo được giữ đúng 7 ngày rồi tự xóa. */
    public static final int RETENTION_DAYS = 7;

    /** Ngưỡng pattern khởi đầu (PROVISIONAL, quản trị viên chỉnh được). */
    public static final int DEFAULT_PATTERN_THRESHOLD = 12;

    public MonitorProfile {
        mode = mode == null ? MonitorMode.MANUAL : mode;
        scheduleDays = scheduleDays == null || scheduleDays.isEmpty()
                ? Collections.unmodifiableSet(EnumSet.noneOf(DayOfWeek.class))
                : Collections.unmodifiableSet(EnumSet.copyOf(scheduleDays));
        startTime = startTime == null ? LocalTime.of(8, 0) : startTime;
        endTime = endTime == null ? LocalTime.of(11, 0) : endTime;
        zoneId = zoneId == null ? ZoneId.systemDefault() : zoneId;
        cooldownSeconds = Math.max(0, cooldownSeconds);
        patternWindowSeconds = Math.max(30, patternWindowSeconds);
        patternSwitchThreshold = Math.max(2, patternSwitchThreshold);
    }

    /** Cấu hình mặc định — OFF, không AI, lịch thứ Hai–thứ Sáu 08:00–11:00. */
    public static MonitorProfile defaults() {
        return new MonitorProfile(MonitorMode.MANUAL, false,
                EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                LocalTime.of(8, 0), LocalTime.of(11, 0), ZoneId.systemDefault(),
                300, 600, DEFAULT_PATTERN_THRESHOLD, false);
    }

    /** Bản sao có cờ bật tay mới (dùng cho nút Bật/Tạm dừng). */
    public MonitorProfile withManualEnabled(boolean enabled) {
        return new MonitorProfile(mode, enabled, scheduleDays, startTime, endTime,
                zoneId, cooldownSeconds, patternWindowSeconds,
                patternSwitchThreshold, aiEnabled);
    }

    /** Bản sao có mode mới. */
    public MonitorProfile withMode(MonitorMode newMode) {
        return new MonitorProfile(newMode, manualEnabled, scheduleDays, startTime,
                endTime, zoneId, cooldownSeconds, patternWindowSeconds,
                patternSwitchThreshold, aiEnabled);
    }

    /** Bản sao có cờ AI mới (chỉ có hiệu lực khi đã có key/model hợp lệ). */
    public MonitorProfile withAiEnabled(boolean enabled) {
        return new MonitorProfile(mode, manualEnabled, scheduleDays, startTime,
                endTime, zoneId, cooldownSeconds, patternWindowSeconds,
                patternSwitchThreshold, enabled);
    }

    /**
     * Tính trạng thái hoạt động tại thời điểm {@code now}.
     *
     * <p>Dùng {@link LocalDateTime} trong {@code zoneId} để lịch chạy đúng
     * theo giờ địa phương và tự xử lý DST. Khung qua ngày được hỗ trợ: ngày
     * bắt đầu tính cho phần trước nửa đêm, ngày trước đó tính cho phần sau
     * nửa đêm.</p>
     */
    public boolean isActive(Instant now) {
        if (now == null) {
            return false;
        }
        if (mode == MonitorMode.MANUAL) {
            return manualEnabled;
        }
        if (scheduleDays.isEmpty() || startTime.equals(endTime)) {
            return false;
        }
        LocalDateTime local = LocalDateTime.ofInstant(now, zoneId);
        DayOfWeek day = local.getDayOfWeek();
        LocalTime time = local.toLocalTime();

        if (startTime.isBefore(endTime)) {
            return scheduleDays.contains(day)
                    && !time.isBefore(startTime) && time.isBefore(endTime);
        }
        // Qua ngày: [start, 24:00) của ngày bắt đầu HOẶC [00:00, end) của ngày kế tiếp.
        if (scheduleDays.contains(day) && !time.isBefore(startTime)) {
            return true;
        }
        DayOfWeek previous = day.minus(1);
        return scheduleDays.contains(previous) && time.isBefore(endTime);
    }

    /** Nhãn ngắn "bật/không bật" cho giao diện. */
    public String describeSchedule() {
        if (mode == MonitorMode.MANUAL) {
            return manualEnabled ? "Đang bật (thủ công)" : "Đang tắt (thủ công)";
        }
        return String.format("Lịch %s %s–%s (%s)",
                scheduleDays, startTime, endTime, zoneId);
    }

    /** Tập ngày dạng chuỗi ổn định cho DB (MONDAY,TUESDAY,...). */
    public String scheduleDaysCsv() {
        StringBuilder sb = new StringBuilder();
        for (DayOfWeek day : DayOfWeek.values()) {
            if (scheduleDays.contains(day)) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(day.name());
            }
        }
        return sb.toString();
    }
}
