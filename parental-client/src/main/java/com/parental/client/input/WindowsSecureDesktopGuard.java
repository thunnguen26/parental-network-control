package com.parental.client.input;

import java.util.Locale;
import java.util.stream.Stream;

/**
 * Phát hiện thô nhưng an toàn rằng Windows đang ở màn hình khóa/UAC (desktop
 * bảo mật) để KHÔNG gửi input.
 *
 * <p>Chỉ đọc danh sách tiến trình hiện có, không can thiệp, không yêu cầu
 * quyền Administrator và tuyệt đối không tìm cách vượt qua cơ chế bảo vệ của
 * hệ điều hành. Khi Windows chuyển sang desktop bảo mật, {@code LogonUI.exe}
 * (màn hình khóa/đăng nhập), {@code LockApp.exe} (lock screen) hoặc
 * {@code consent.exe} (hộp thoại UAC) xuất hiện. Nếu không đọc được thông tin
 * tiến trình, guard trả {@code false} — Robot vẫn bị Windows chặn tự nhiên
 * trên desktop bảo mật; guard chỉ là lớp phòng thủ bổ sung.</p>
 *
 * <p><b>Sửa 12/2026:</b> trước đây guard tìm chuỗi {@code "consent.exe"} ở
 * BẤT KỲ đâu trong command line, nên một tiến trình có đường dẫn/đối số chứa
 * chuỗi đó (ví dụ URL hoặc tên file) bị coi là desktop bảo mật → mọi yêu cầu
 * điều khiển trả {@code UNAVAILABLE} vĩnh viễn. Nay chỉ so khớp TÊN FILE thực
 * thi (basename) của trường {@code command} hoặc token đầu tiên của
 * {@code commandLine}.</p>
 */
final class WindowsSecureDesktopGuard {

    private static final long CACHE_MS = 800L;

    private static final String LOGONUI = "logonui.exe";
    private static final String LOCKAPP = "lockapp.exe";
    private static final String CONSENT = "consent.exe";

    private static volatile long lastCheckMs;
    private static volatile boolean lastResult;

    private WindowsSecureDesktopGuard() {
    }

    static boolean isSecureDesktopLikely() {
        if (!isWindows()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastCheckMs < CACHE_MS) {
            return lastResult;
        }
        boolean detected = scan();
        lastResult = detected;
        lastCheckMs = now;
        return detected;
    }

    private static boolean scan() {
        try (Stream<ProcessHandle> processes = ProcessHandle.allProcesses()) {
            return processes.anyMatch(WindowsSecureDesktopGuard::isSecureProcess);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isSecureProcess(ProcessHandle handle) {
        ProcessHandle.Info info = handle.info();
        return isSecureDesktopProcess(
                info.command().orElse(""),
                info.commandLine().orElse(""));
    }

    /**
     * Quyết định một tiến trình có phải desktop bảo mật không — tách thành hàm
     * thuần để test không cần Windows/ProcessHandle.
     */
    static boolean isSecureDesktopProcess(String command, String commandLine) {
        if (matchesSecureExecutable(command)) {
            return true;
        }
        String executable = firstToken(commandLine);
        return matchesSecureExecutable(executable);
    }

    /** Token đầu tiên của command line (bỏ dấu nháy bao quanh đường dẫn). */
    static String firstToken(String commandLine) {
        if (commandLine == null) {
            return "";
        }
        String trimmed = commandLine.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.startsWith("\"")) {
            int end = trimmed.indexOf('"', 1);
            return end > 0 ? trimmed.substring(1, end) : trimmed.substring(1);
        }
        int space = trimmed.indexOf(' ');
        return space > 0 ? trimmed.substring(0, space) : trimmed;
    }

    /**
     * Đường dẫn/tên file thực thi có phải 1 trong 3 chương trình bảo mật không.
     * Chỉ so sánh basename — {@code ".../?q=consent.exe"} không còn khớp.
     */
    static boolean matchesSecureExecutable(String commandOrPath) {
        if (commandOrPath == null || commandOrPath.isBlank()) {
            return false;
        }
        String lower = commandOrPath.trim().toLowerCase(Locale.ROOT).replace('\\', '/');
        int slash = lower.lastIndexOf('/');
        String name = slash >= 0 ? lower.substring(slash + 1) : lower;
        return name.equals(LOGONUI) || name.equals(LOCKAPP) || name.equals(CONSENT);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
    }
}
