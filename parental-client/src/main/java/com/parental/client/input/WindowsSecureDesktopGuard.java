package com.parental.client.input;

import java.util.Locale;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Kiểm tra desktop đang nhận input trên Windows để không gửi input vào màn
 * hình khóa/UAC.
 *
 * <p>Chỉ đọc tên input desktop hiện hành qua Win32. Không quét tiến trình của
 * các session Windows khác và không tìm cách chuyển desktop hay vượt UAC.
 * Chỉ desktop {@code Default} được xem là tương tác; desktop khác hoặc lỗi
 * kiểm tra đều từ chối điều khiển.</p>
 *
 */
final class WindowsSecureDesktopGuard {

    private static final Logger log = LoggerFactory.getLogger(WindowsSecureDesktopGuard.class);
    private static final long CACHE_MS = 800L;
    private static final int DESKTOP_READOBJECTS = 0x0001;
    private static final int UOI_NAME = 2;
    private static final int DESKTOP_NAME_BUFFER_BYTES = 512;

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
        boolean detected = !isInteractiveInputDesktop();
        lastResult = detected;
        lastCheckMs = now;
        return detected;
    }

    private static boolean isInteractiveInputDesktop() {
        User32Desktop user32 = null;
        Pointer desktop = null;
        try {
            user32 = User32Desktop.INSTANCE;
            desktop = user32.OpenInputDesktop(0, 0, DESKTOP_READOBJECTS);
            if (desktop == null || Pointer.nativeValue(desktop) == 0) {
                log.warn("Cannot open current Windows input desktop; remote input remains unavailable");
                return false;
            }

            Memory nameBuffer = new Memory(DESKTOP_NAME_BUFFER_BYTES);
            IntByReference requiredBytes = new IntByReference();
            if (user32.GetUserObjectInformationW(desktop, UOI_NAME, nameBuffer,
                    (int) nameBuffer.size(), requiredBytes) == 0) {
                log.warn("Cannot read current Windows input desktop name; remote input remains unavailable");
                return false;
            }

            String desktopName = nameBuffer.getWideString(0);
            boolean interactive = isInteractiveDesktopName(desktopName);
            if (!interactive) {
                log.info("Remote input disabled on Windows desktop '{}'", desktopName);
            }
            return interactive;
        } catch (LinkageError | RuntimeException e) {
            log.warn("Cannot inspect current Windows input desktop; remote input remains unavailable: {}",
                    e.getMessage());
            return false;
        } finally {
            if (user32 != null && desktop != null && Pointer.nativeValue(desktop) != 0) {
                try {
                    user32.CloseDesktop(desktop);
                } catch (LinkageError | RuntimeException e) {
                    log.debug("Could not close Windows input desktop handle: {}", e.getMessage());
                }
            }
        }
    }

    static boolean isInteractiveDesktopName(String desktopName) {
        return desktopName != null && "Default".equalsIgnoreCase(desktopName.trim());
    }

    private interface User32Desktop extends StdCallLibrary {
        User32Desktop INSTANCE = Native.load("user32", User32Desktop.class);

        Pointer OpenInputDesktop(int flags, int inherit, int desiredAccess);

        int GetUserObjectInformationW(Pointer handle, int index, Pointer buffer,
                                      int length, IntByReference requiredBytes);

        int CloseDesktop(Pointer handle);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
    }
}
