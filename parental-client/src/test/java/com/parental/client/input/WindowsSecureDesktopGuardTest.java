package com.parental.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
    @DisplayName("Nhận diện đúng LogonUI/LockApp/consent theo tên file thực thi")
    void detectsSecureExecutables() {
        assertTrue(WindowsSecureDesktopGuard.matchesSecureExecutable(
                "C:\\Windows\\System32\\LogonUI.exe"));
        assertTrue(WindowsSecureDesktopGuard.matchesSecureExecutable(
                "C:\\Windows\\System32\\LockApp.exe"));
        assertTrue(WindowsSecureDesktopGuard.matchesSecureExecutable(
                "C:\\Windows\\System32\\consent.exe"));
        assertTrue(WindowsSecureDesktopGuard.matchesSecureExecutable("consent.exe"));
    }

    @Test
    @DisplayName("Chuỗi 'consent.exe' nằm trong URL/đối số KHÔNG bị coi là UAC")
    void benignCommandLineContainingNameIsNotSecureDesktop() {
        // Trước đây guard dùng contains() trên cả command line → tiến trình có
        // URL/đối số chứa "consent.exe" làm mọi yêu cầu điều khiển bị UNAVAILABLE.
        assertFalse(WindowsSecureDesktopGuard.isSecureDesktopProcess(
                "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
                "\"C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe\" "
                        + "--url=https://example.com/consent.exe?x=1"));
        assertFalse(WindowsSecureDesktopGuard.isSecureDesktopProcess(
                "C:\\Windows\\explorer.exe",
                "C:\\Windows\\explorer.exe C:\\Users\\ADMIN\\Downloads\\consent.exe.txt"));
    }

    @Test
    @DisplayName("Token đầu command line là consent.exe (có/không nháy) → desktop bảo mật")
    void quotedCommandLineStillDetected() {
        assertTrue(WindowsSecureDesktopGuard.isSecureDesktopProcess(
                "", "\"C:\\Windows\\System32\\consent.exe\" 1234"));
        assertTrue(WindowsSecureDesktopGuard.isSecureDesktopProcess(
                "", "C:\\Windows\\System32\\LogonUI.exe /flags:0x0"));
        assertFalse(WindowsSecureDesktopGuard.isSecureDesktopProcess("", ""));
    }

    @Test
    @DisplayName("firstToken cắt đúng token đầu, xử lý dấu nháy và chuỗi rỗng")
    void firstTokenHandlesQuotesAndBlank() {
        assertEquals("C:\\a b\\c.exe",
                WindowsSecureDesktopGuard.firstToken("\"C:\\a b\\c.exe\" --flag"));
        assertEquals("C:\\a.exe", WindowsSecureDesktopGuard.firstToken("  C:\\a.exe --x  "));
        assertEquals("", WindowsSecureDesktopGuard.firstToken(null));
        assertEquals("", WindowsSecureDesktopGuard.firstToken("   "));
    }
}
