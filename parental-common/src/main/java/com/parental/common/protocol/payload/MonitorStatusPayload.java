package com.parental.common.protocol.payload;

/**
 * Payload của gói {@code MONITOR_STATUS} (PROTOCOL.md Mục 3.12).
 *
 * <p>Chỉ là trạng thái minh bạch để Client hiển thị. KHÔNG chứa bằng chứng,
 * tên domain, tiêu đề cửa sổ hay nội dung cảnh báo — Server không gửi
 * evidence xuống Client.</p>
 *
 * @param active      true = đang giám sát (trong lịch hoặc bật tay)
 * @param mode        "MANUAL" hoặc "SCHEDULED"
 * @param description mô tả ngắn không nhạy cảm (ví dụ khung giờ)
 */
public record MonitorStatusPayload(
        boolean active,
        String mode,
        String description) {

    public MonitorStatusPayload {
        mode = mode == null || mode.isBlank() ? "MANUAL" : mode;
        description = description == null ? "" : description;
    }
}
