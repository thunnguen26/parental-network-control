package com.parental.server.monitor;

import java.net.URI;
import java.util.Locale;

/**
 * Chuẩn hóa dữ liệu trước khi đưa vào bằng chứng hoặc AI.
 *
 * <p><b>Không log giá trị đầu vào</b> — chỉ trả chuỗi đã giảm định danh.
 * Với domain lấy từ thanh địa chỉ (có thể là URL đầy đủ của trình duyệt không
 * có extension), hàm chỉ giữ hostname và bỏ scheme/userinfo/port/path/query/
 * fragment.</p>
 */
public final class MonitorValues {

    private MonitorValues() {
    }

    /**
     * Chỉ giữ hostname. Trả chuỗi rỗng nếu không xác định an toàn.
     * Không có path, query, fragment, userinfo hay port trong kết quả.
     */
    public static String sanitizeHost(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.isEmpty() || value.length() > 2048) {
            return "";
        }
        String host;
        try {
            if (value.contains("://")) {
                URI uri = new URI(value);
                host = uri.getHost();
            } else {
                // Không có scheme: cắt mọi thứ từ '/' '?' '#' và bỏ port.
                host = value;
                for (char separator : new char[] {'/', '?', '#'}) {
                    int index = host.indexOf(separator);
                    if (index >= 0) {
                        host = host.substring(0, index);
                    }
                }
                int at = host.lastIndexOf('@');
                if (at >= 0) {
                    host = host.substring(at + 1);
                }
                int colon = host.lastIndexOf(':');
                if (colon > 0 && host.indexOf(']') < 0) {
                    host = host.substring(0, colon);
                }
            }
        } catch (java.net.URISyntaxException | RuntimeException e) {
            return "";
        }
        if (host == null) {
            return "";
        }
        host = host.trim().toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (!isValidHost(host)) {
            return "";
        }
        return host;
    }

    /** Tên tiến trình chỉ giữ basename, bỏ đường dẫn và ký tự điều khiển. */
    public static String sanitizeProcessName(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return "";
        }
        int slash = Math.max(value.lastIndexOf('\\'), value.lastIndexOf('/'));
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        StringBuilder cleaned = new StringBuilder(value.length());
        for (int i = 0; i < value.length() && cleaned.length() < 100; i++) {
            char c = value.charAt(i);
            if (c >= 0x20 && c != 0x7f) {
                cleaned.append(c);
            }
        }
        return cleaned.toString().trim();
    }

    /** true nếu hostname chỉ gồm nhãn hợp lệ và có ít nhất một dấu chấm. */
    static boolean isValidHost(String host) {
        if (host == null || host.isBlank() || host.length() > 253) {
            return false;
        }
        if (!host.contains(".")) {
            return false;
        }
        for (String label : host.split("\\.", -1)) {
            if (label.isEmpty() || label.length() > 63) {
                return false;
            }
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                        || c == '-' || c == '_';
                if (!ok) {
                    return false;
                }
            }
        }
        return true;
    }

    /** true nếu domain khớp chính xác hoặc là subdomain của mục trong watchlist. */
    public static boolean matchesWatchlist(String host, java.util.Collection<String> watchlist) {
        if (host == null || host.isEmpty() || watchlist == null) {
            return false;
        }
        for (String entry : watchlist) {
            String normalized = sanitizeHost(entry);
            if (normalized.isEmpty()) {
                continue;
            }
            if (host.equals(normalized) || host.endsWith("." + normalized)) {
                return true;
            }
        }
        return false;
    }
}
