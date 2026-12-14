package com.parental.server.monitor;

import java.time.Instant;

/**
 * Một bản ghi bằng chứng/cảnh báo chỉ-giám-sát.
 *
 * <p><b>Tối giản dữ liệu:</b> chỉ tên tiến trình, hostname, timestamp, nguồn,
 * chất lượng và điểm hết hạn. KHÔNG có query, fragment, path, tiêu đề cửa
 * sổ, nội dung trang, clipboard hay ảnh chụp.</p>
 *
 * @param id               khóa tự tăng
 * @param clientId         thiết bị tạo cảnh báo
 * @param type             loại cảnh báo
 * @param previousValue    giá trị quan sát trước (app/domain) — có thể null
 * @param currentValue     giá trị quan sát sau (app/domain) — có thể null
 * @param source           nguồn dữ liệu, ví dụ "activity_report"
 * @param ruleId           mã luật đã khớp
 * @param ruleVersion      phiên bản luật (để giải thích cảnh báo cũ)
 * @param quality          "OK", "DEGRADED" hoặc "GAP"
 * @param summary          mô tả trung tính, không kết luận ý định
 * @param observedAt       thời điểm quan sát (server nhận)
 * @param createdAt        thời điểm ghi bản ghi
 * @param expiresAt        thời điểm tự xóa (createdAt + 7 ngày)
 */
public record MonitorAlert(
        long id,
        String clientId,
        MonitorAlertType type,
        String previousValue,
        String currentValue,
        String source,
        String ruleId,
        String ruleVersion,
        String quality,
        String summary,
        Instant observedAt,
        Instant createdAt,
        Instant expiresAt) {

    /** Phiên bản bộ luật hiện hành — ghi vào bằng chứng để giải thích về sau. */
    public static final String RULE_VERSION = "monitor-rule-v1";

    /** Bản ghi mới (chưa có id), tự tính hạn 7 ngày từ thời điểm ghi. */
    public static MonitorAlert create(String clientId, MonitorAlertType type,
                                      String previousValue, String currentValue,
                                      String source, String ruleId, String quality,
                                      String summary, Instant observedAt,
                                      Instant createdAt) {
        Instant created = createdAt == null ? Instant.now() : createdAt;
        Instant observed = observedAt == null ? created : observedAt;
        return new MonitorAlert(0, clientId, type, previousValue, currentValue,
                source, ruleId, RULE_VERSION, quality, summary, observed, created,
                created.plusSeconds(MonitorProfile.RETENTION_DAYS * 24L * 3600L));
    }

    /** Bản ghi với id sau khi insert. */
    public MonitorAlert withId(long newId) {
        return new MonitorAlert(newId, clientId, type, previousValue, currentValue,
                source, ruleId, ruleVersion, quality, summary, observedAt,
                createdAt, expiresAt);
    }
}
