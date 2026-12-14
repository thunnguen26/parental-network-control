package com.parental.server.monitor.ai;

import java.util.List;

/**
 * Cổng gọi Gemini Developer API (không dùng Gemini web UI).
 *
 * <p>Chỉ dùng để: (1) liệt kê model đang được API hỗ trợ cho
 * {@code generateContent} khi quản trị viên kiểm tra kết nối; (2) tạo một
 * đoạn tóm tắt từ dữ liệu tổng hợp. Không gửi domain/URL/title/nội dung/PII.
 * Không log API key, prompt hay phản hồi.</p>
 */
public interface GeminiApi {

    /**
     * Liệt kê tên model (không kèm tiền tố {@code models/}) hỗ trợ
     * {@code generateContent}. Ném {@link GeminiApiException} khi lỗi mạng,
     * key sai hoặc phản hồi không hợp lệ.
     */
    List<String> listModels(String apiKey) throws GeminiApiException;

    /**
     * Sinh văn bản từ một prompt tổng hợp. Trả chuỗi đã trim; không trả null.
     */
    String generateText(String apiKey, String model, String prompt)
            throws GeminiApiException;
}
