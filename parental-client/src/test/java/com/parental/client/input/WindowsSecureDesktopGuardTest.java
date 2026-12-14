package com.parental.client.input;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit test phát hiện desktop bảo mật (màn hình khóa/UAC) — hàm thuần, không
 * đọc tiến trình thật, không chạm OS.
 */
class WindowsSecureDesktopGuardTest {

    @Test
    @DisplayName("Chỉ desktop Default được xem là desktop tương tác")
    void acceptsDefaultDesktop() {
        assertTrue(WindowsSecureDesktopGuard.isInteractiveDesktopName("Default"));
        assertTrue(WindowsSecureDesktopGuard.isInteractiveDesktopName(" default "));
    }

    @Test
    @DisplayName("Desktop bảo mật hoặc tên không xác định đều không được phép input")
    void rejectsSecureOrUnknownDesktop() {
        assertFalse(WindowsSecureDesktopGuard.isInteractiveDesktopName("Winlogon"));
        assertFalse(WindowsSecureDesktopGuard.isInteractiveDesktopName("Screen-saver"));
        assertFalse(WindowsSecureDesktopGuard.isInteractiveDesktopName(""));
        assertFalse(WindowsSecureDesktopGuard.isInteractiveDesktopName(null));
    }
}
