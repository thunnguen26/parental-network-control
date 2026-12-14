package com.parental.server.gui;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.parental.server.monitor.MonitorMode;
import com.parental.server.monitor.MonitorProfile;

/**
 * Logic THUẦN cho trạng thái điều khiển và kiểm tra dữ liệu nhập của
 * {@link MonitorConfigDialog} (tách khỏi Swing để test headless).
 *
 * <p><b>MONITOR-ONLY:</b> chỉ tính trạng thái enable/disable, nhãn giải thích
 * và cấu hình {@link MonitorProfile}. Không ghi DB, không gửi lệnh tới Client,
 * không gọi AI.</p>
 */
final class MonitorConfigControls {

    private MonitorConfigControls() {
        // utility class — không khởi tạo
    }

    /** Kết quả dựng cấu hình: hoặc có profile, hoặc có thông báo lỗi. */
    record ProfileDraft(MonitorProfile profile, String error) {

        boolean ok() {
            return profile != null;
        }

        static ProfileDraft failure(String error) {
            return new ProfileDraft(null, error);
        }

        static ProfileDraft success(MonitorProfile profile) {
            return new ProfileDraft(profile, null);
        }
    }

    // ------------------------------------------------------------------
    // Trạng thái điều khiển
    // ------------------------------------------------------------------

    /** Ngày/giờ/múi giờ chỉ có tác dụng ở chế độ theo lịch. */
    static boolean scheduleInputsEnabled(MonitorMode mode) {
        return mode == MonitorMode.SCHEDULED;
    }

    /** Giải thích vì sao các trường lịch đang khóa (luôn có nội dung). */
    static String scheduleHint(MonitorMode mode) {
        if (mode == MonitorMode.SCHEDULED) {
            return "Lịch đang dùng: giám sát tự bật trong các ngày/khung giờ dưới đây.";
        }
        return "Đang ở chế độ Thủ công: ngày/giờ/múi giờ bị khóa và không được dùng."
                + " Chọn \"Theo lịch (SCHEDULED)\" để nhập lịch.";
    }

    /** Tooltip cho các trường lịch: nêu lý do khi đang khóa. */
    static String scheduleFieldTooltip(MonitorMode mode) {
        return mode == MonitorMode.SCHEDULED
                ? "Dùng khi chế độ là Theo lịch (SCHEDULED)."
                : "Không dùng ở chế độ Thủ công (MANUAL) — chuyển sang Theo lịch để bật.";
    }

    /** Bật/Tạm dừng chỉ áp dụng cho chế độ thủ công. */
    static boolean manualButtonsEnabled(MonitorMode mode) {
        return mode == MonitorMode.MANUAL;
    }

    /** Lý do hai nút Bật/Tạm dừng bị khóa; null khi chúng đang bật. */
    static String manualButtonsTooltip(MonitorMode mode) {
        if (mode == MonitorMode.MANUAL) {
            return null;
        }
        return "Chế độ Theo lịch tự bật/tắt theo lịch. Đổi sang Thủ công (MANUAL)"
                + " để bật hoặc tạm dừng bằng tay.";
    }

    // ------------------------------------------------------------------
    // Trạng thái khối AI
    // ------------------------------------------------------------------

    /** Checkbox AI chỉ bật khi máy lưu được khóa, đã có khóa và đã có model. */
    static boolean aiToggleEnabled(boolean keyStoreReady, boolean hasKey, boolean hasModel) {
        return keyStoreReady && hasKey && hasModel;
    }

    /** Lý do checkbox AI bị khóa; null khi nó đang bật. */
    static String aiToggleTooltip(boolean keyStoreReady, boolean hasKey, boolean hasModel) {
        if (!keyStoreReady) {
            return "Máy Server không hỗ trợ lưu khóa an toàn (cần Windows/DPAPI): AI luôn tắt.";
        }
        if (!hasKey) {
            return "Chưa có API key Gemini đã lưu: nhập khóa rồi bấm \"Lưu khóa & kiểm tra\".";
        }
        if (!hasModel) {
            return "Chưa có model Gemini: bấm \"Lưu khóa & kiểm tra\" để lấy danh sách model.";
        }
        return null;
    }

    static boolean modelComboEnabled(boolean hasModels) {
        return hasModels;
    }

    static String modelComboTooltip(boolean hasModels) {
        return hasModels
                ? "Model lấy từ danh sách Gemini API hỗ trợ."
                : "Chưa có model: bấm \"Lưu khóa & kiểm tra\" để lấy danh sách từ API.";
    }

    /** Ba nút khóa dùng chung một nguồn: cần kho khóa dùng được và không bận. */
    static boolean keyButtonsEnabled(boolean keyStoreReady, boolean busy) {
        return keyStoreReady && !busy;
    }

    static String keyButtonsTooltip(boolean keyStoreReady, boolean busy) {
        if (!keyStoreReady) {
            return "Máy Server không hỗ trợ lưu khóa an toàn (cần Windows/DPAPI).";
        }
        if (busy) {
            return "Đang kiểm tra kết nối Gemini — chờ xong rồi bấm lại.";
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Dựng cấu hình từ dữ liệu nhập
    // ------------------------------------------------------------------

    /**
     * Dựng {@link MonitorProfile} từ các trường trên giao diện.
     *
     * <p>Ở chế độ MANUAL, các trường lịch đang khóa nên KHÔNG được kiểm tra:
     * giá trị ngày/giờ/múi giờ đã lưu được giữ nguyên. Nhờ vậy chữ rác còn sót
     * trong ô bị khóa không làm hỏng lần lưu cấu hình.</p>
     *
     * @param stored cấu hình đã lưu (nguồn cho ngày/giờ/múi giờ ở chế độ MANUAL
     *               và cho cờ manualEnabled/aiEnabled); null → mặc định
     */
    static ProfileDraft buildProfile(MonitorMode mode, Set<DayOfWeek> days,
                                     String startText, String endText, String zoneText,
                                     int cooldownSeconds, int patternWindowSeconds,
                                     int patternThreshold, MonitorProfile stored) {
        MonitorProfile base = stored == null ? MonitorProfile.defaults() : stored;
        MonitorMode safeMode = mode == null ? MonitorMode.MANUAL : mode;
        Set<DayOfWeek> safeDays = days == null || days.isEmpty()
                ? EnumSet.noneOf(DayOfWeek.class)
                : EnumSet.copyOf(days);

        LocalTime start = base.startTime();
        LocalTime end = base.endTime();
        ZoneId zone = base.zoneId();

        if (scheduleInputsEnabled(safeMode)) {
            try {
                start = LocalTime.parse(trim(startText));
                end = LocalTime.parse(trim(endText));
            } catch (RuntimeException e) {
                return ProfileDraft.failure(
                        "Giờ phải theo định dạng HH:mm, ví dụ 08:00 (và 23:30 cho 11 giờ đêm).");
            }
            try {
                zone = ZoneId.of(trim(zoneText));
            } catch (RuntimeException e) {
                return ProfileDraft.failure(
                        "Múi giờ không hợp lệ, ví dụ Asia/Ho_Chi_Minh.");
            }
            if (safeDays.isEmpty()) {
                return ProfileDraft.failure("Chế độ Theo lịch cần ít nhất một ngày trong tuần.");
            }
            if (start.equals(end)) {
                return ProfileDraft.failure(
                        "Giờ bắt đầu và giờ kết thúc không được trùng nhau.");
            }
        }

        return ProfileDraft.success(new MonitorProfile(safeMode, base.manualEnabled(),
                safeDays, start, end, zone, cooldownSeconds, patternWindowSeconds,
                patternThreshold, base.aiEnabled()));
    }

    /**
     * Tách danh sách domain cần xem. Nhận dấu phẩy, dấu chấm phẩy hoặc khoảng
     * trắng; giữ thứ tự, bỏ rỗng và bỏ trùng. Việc chuẩn hóa hostname do DAO
     * làm.
     */
    static List<String> parseWatchlist(String text) {
        if (text == null || text.isBlank()) {
            return Collections.emptyList();
        }
        Set<String> domains = new LinkedHashSet<>();
        for (String token : text.split("[,;\\s]+")) {
            String value = token.trim();
            if (!value.isEmpty()) {
                domains.add(value);
            }
        }
        return new ArrayList<>(domains);
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }
}
