package com.parental.server.monitor;

import java.util.Optional;

/**
 * Tùy chọn AI chỉ để tóm tắt/xếp ưu tiên SAU KHI luật xác định đã khớp.
 *
 * <p>Hợp đồng bắt buộc:</p>
 * <ul>
 *   <li>LUÔN tắt mặc định. Trạng thái mặc định là {@link Disabled}.</li>
 *   <li>Chỉ nhận đặc trưng tổng hợp: loại cảnh báo, số lần, cửa sổ thời gian,
 *       chất lượng dữ liệu. KHÔNG nhận domain thô, URL, path, tiêu đề, token.</li>
 *   <li>Không có API key/provider được cấu hình thì {@link #isConfigured()}
 *       trả false và engine không gọi.</li>
 *   <li>Không bao giờ chặn, phạt, khóa máy hay gửi lệnh. Lỗi/timeout phải bị
 *       nuốt và không làm mất cảnh báo do luật tạo.</li>
 * </ul>
 *
 * <p><b>Trạng thái triển khai:</b> phần gọi API thật là BLOCKED / NOT TESTED —
 * repository chưa có provider và API key. Lớp mặc định bên dưới là no-op.</p>
 */
public interface MonitorAiAdvisor {

    /** true chỉ khi có provider và key an toàn (env/kho bí mật) đã cấu hình. */
    boolean isConfigured();

    /**
     * Tóm tắt/xếp ưu tiên. Trả empty khi tắt/lỗi/không có cấu hình — caller
     * giữ nguyên cảnh báo do luật tạo.
     */
    Optional<String> summarize(SummaryRequest request);

    /** Dữ liệu tổng hợp gửi AI — KHÔNG chứa domain/URL/title thô. */
    record SummaryRequest(String clientRef, MonitorAlertType type, int occurrences,
                          int windowSeconds, String quality) {
    }

    /** Mặc định: AI tắt hoàn toàn, không gọi dịch vụ ngoài. */
    final class Disabled implements MonitorAiAdvisor {
        @Override
        public boolean isConfigured() {
            return false;
        }

        @Override
        public Optional<String> summarize(SummaryRequest request) {
            return Optional.empty();
        }
    }
}
