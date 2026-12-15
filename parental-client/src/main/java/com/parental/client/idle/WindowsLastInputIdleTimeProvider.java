package com.parental.client.idle;

import java.util.Locale;

import com.sun.jna.Native;
import com.sun.jna.Structure;
import com.sun.jna.win32.StdCallLibrary;

/** Reads Windows' last-input timestamp without installing a keyboard/mouse hook. */
public final class WindowsLastInputIdleTimeProvider implements IdleTimeProvider {

    @Override
    public long getIdleMillis() throws IdleTimeUnavailableException {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows")) {
            throw new IdleTimeUnavailableException("Idle policy is supported only on Windows");
        }
        try {
            LastInputInfo info = new LastInputInfo();
            info.cbSize = info.size();
            if (!User32Idle.INSTANCE.GetLastInputInfo(info)) {
                throw new IdleTimeUnavailableException("GetLastInputInfo returned false");
            }
            long now = Integer.toUnsignedLong(Kernel32Idle.INSTANCE.GetTickCount());
            long lastInput = Integer.toUnsignedLong(info.dwTime);
            return (now - lastInput) & 0xFFFF_FFFFL;
        } catch (LinkageError | RuntimeException e) {
            throw new IdleTimeUnavailableException("Could not read Windows last-input time", e);
        }
    }

    @Structure.FieldOrder({"cbSize", "dwTime"})
    public static final class LastInputInfo extends Structure {
        public int cbSize;
        public int dwTime;
    }

    private interface User32Idle extends StdCallLibrary {
        User32Idle INSTANCE = Native.load("user32", User32Idle.class);
        boolean GetLastInputInfo(LastInputInfo info);
    }

    private interface Kernel32Idle extends StdCallLibrary {
        Kernel32Idle INSTANCE = Native.load("kernel32", Kernel32Idle.class);
        int GetTickCount();
    }
}
