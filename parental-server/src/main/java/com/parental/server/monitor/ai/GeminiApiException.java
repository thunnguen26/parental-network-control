package com.parental.server.monitor.ai;

/**
 * Lỗi gọi Gemini API.
 *
 * <p><b>Không chứa API key, prompt hay URL đầy đủ</b> — chỉ mã lỗi/HTTP
 * status ngắn để hiển thị hoặc ghi log an toàn.</p>
 */
public class GeminiApiException extends Exception {

    private final int httpStatus;

    public GeminiApiException(String safeMessage, int httpStatus) {
        super(safeMessage);
        this.httpStatus = httpStatus;
    }

    public GeminiApiException(String safeMessage, int httpStatus, Throwable cause) {
        super(safeMessage, cause);
        this.httpStatus = httpStatus;
    }

    /** HTTP status (0 = lỗi mạng/không có phản hồi). */
    public int httpStatus() {
        return httpStatus;
    }
}
