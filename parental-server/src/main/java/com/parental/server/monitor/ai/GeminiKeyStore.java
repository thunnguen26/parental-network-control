package com.parental.server.monitor.ai;

import java.util.Optional;

/**
 * Lưu API key Gemini trên máy Server bằng cơ chế bảo vệ của hệ điều hành.
 *
 * <p>Không lưu plaintext trong source/config JSON, không log key, không gửi
 * key xuống Client. Key chỉ được đọc khi cần gọi API (đã bật AI, đang trong
 * thời gian giám sát và có trigger).</p>
 */
public interface GeminiKeyStore {

    /** true nếu nền tảng hiện tại hỗ trợ lưu an toàn. */
    boolean isSupported();

    /** Lưu/đổi key. Trả false nếu không hỗ trợ hoặc lưu thất bại. */
    boolean save(String apiKey);

    /** Đọc key nếu đã lưu và giải mã được. */
    Optional<String> load();

    /** Xóa key đã lưu. */
    boolean delete();
}
