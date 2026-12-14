package com.parental.client.enforcement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit test {@link ProcessBlockerManager} (Mở rộng 10 — chặn app .exe
 * 1-click): chuẩn hóa tên, persist danh sách JSON, taskkill lệnh đúng,
 * idempotent, defensive file hỏng, non-Windows no-op. Chạy với OS=false
 * (không spawn taskkill thật) + bắt lệnh qua subclass override.
 */
class ProcessBlockerManagerTest {

    @TempDir
    Path tempDir;

    /** Bắt lệnh taskkill thay vì chạy thật. */
    private static final class RecordingBlocker extends ProcessBlockerManager {
        final List<String> killed = new CopyOnWriteArrayList<>();

        RecordingBlocker(Path file, boolean windowsOs) {
            super(file, windowsOs);
        }

        @Override
        void killProcessNow(String normalizedProcessName) {
            killed.add(normalizedProcessName);
        }
    }

    private ProcessBlockerManager newManager(boolean windowsOs) {
        return new ProcessBlockerManager(
                tempDir.resolve("blocked-" + System.nanoTime() + ".json"), windowsOs);
    }

    @Test
    @DisplayName("taskkill Access Denied → policy persist nhưng accepted=false (không ACK)")
    void accessDeniedKillIsNotAccepted() throws Exception {
        Path file = tempDir.resolve("blocked-denied.json");
        ProcessBlockerManager blocker = new ProcessBlockerManager(file, true) {
            @Override
            ProcessBlockerManager.KillResult killProcessWithResult(String normalizedProcessName) {
                return ProcessBlockerManager.KillResult.ACCESS_DENIED;
            }
        };

        ProcessBlockerManager.BlockResult result = blocker.blockProcessDetailed("elevatedgame");

        assertTrue(result.persisted(), "Policy vẫn được lưu cho watchdog");
        assertEquals(ProcessBlockerManager.KillResult.ACCESS_DENIED, result.killResult());
        assertFalse(result.accepted(), "App elevated vẫn đang chạy → không được ACK thành công");
        assertTrue(blocker.getBlockedProcesses().contains("elevatedgame.exe"));
    }

    @Test
    @DisplayName("Không ghi được file danh sách → block/replace trả false, không kill giả")
    void persistFailureIsReportedAndDoesNotKill() throws Exception {
        Path notDirectory = tempDir.resolve("not-a-directory");
        Files.writeString(notDirectory, "x");
        Path impossible = notDirectory.resolve("blocked.json");
        RecordingBlocker blocker = new RecordingBlocker(impossible, true);

        assertFalse(blocker.blockProcess("somegame"),
                "File không ghi được → không được báo đã chặn");
        assertFalse(blocker.replaceBlockedProcesses(List.of("othergame")),
                "REPLACE-ALL ghi thất bại → phải báo false");
        assertTrue(blocker.killed.isEmpty(),
                "Không được kill app khi policy chưa persist (server sẽ tưởng đã chặn)");
    }

    @Test
    @DisplayName("normalizeProcessName: thêm .exe, lowercase, từ chối rỗng/ký tự lạ/..")
    void normalizeProcessName() {
        assertEquals("somegame.exe", ProcessBlockerManager.normalizeProcessName("SomeGame"));
        assertEquals("somegame.exe", ProcessBlockerManager.normalizeProcessName("  SOMEGAME.EXE  "));
        assertNull(ProcessBlockerManager.normalizeProcessName(null));
        assertNull(ProcessBlockerManager.normalizeProcessName("   "));
        assertNull(ProcessBlockerManager.normalizeProcessName(".exe"));
        assertNull(ProcessBlockerManager.normalizeProcessName("bad name!.exe"));
        assertNull(ProcessBlockerManager.normalizeProcessName("bad..name"));
    }

    @Test
    @DisplayName("blockProcess: lưu danh sách persist + kill ngay; block lặp idempotent không nhân bản")
    void blockProcessPersistsAndKills() {
        RecordingBlocker blocker = new RecordingBlocker(
                tempDir.resolve("blocked-a.json"), true);

        assertTrue(blocker.blockProcess("SomeGame"), "Hợp lệ → true");
        assertTrue(blocker.blockProcess("somegame.exe"), "Block lặp → vẫn true (idempotent)");
        assertTrue(blocker.blockProcess("anotherapp"));

        assertEquals(List.of("somegame.exe", "somegame.exe", "anotherapp.exe"),
                blocker.killed, "Mỗi lần block đều kill lại instance đang chạy");
        assertEquals(List.of("somegame.exe", "anotherapp.exe"), blocker.getBlockedProcesses(),
                "Danh sách không nhân bản (3 lần block 2 app)");
    }

    @Test
    @DisplayName("blockProcess: danh sách persist qua instance MỚI (restart giả lập)")
    void blockedListSurvivesRestart() throws Exception {
        Path file = tempDir.resolve("blocked-restart.json");
        RecordingBlocker first = new RecordingBlocker(file, true);
        first.blockProcess("eldenring");
        first.blockProcess("robloxplayerbeta");

        // Instance mới đọc lại cùng file — như client khởi động lại
        ProcessBlockerManager second = new ProcessBlockerManager(file, false);
        assertEquals(List.of("eldenring.exe", "robloxplayerbeta.exe"),
                second.getBlockedProcesses(),
                "Danh sách phải persist qua restart (blocked_processes.json)");
    }

    @Test
    @DisplayName("blockProcess: đầu vào hỏng → false, không ghi file, không kill")
    void invalidInputRejected() {
        RecordingBlocker blocker = new RecordingBlocker(
                tempDir.resolve("blocked-b.json"), true);

        assertFalse(blocker.blockProcess(null));
        assertFalse(blocker.blockProcess("   "));
        assertFalse(blocker.blockProcess("bad name!"));
        assertTrue(blocker.killed.isEmpty(), "Input hỏng không được kill gì cả");
        assertTrue(blocker.getBlockedProcesses().isEmpty());
    }

    @Test
    @DisplayName("File JSON hỏng → defensive coi như rỗng, không ném")
    void corruptedFileTreatedAsEmpty() throws Exception {
        Path file = tempDir.resolve("blocked-corrupt.json");
        Files.writeString(file, "{không phải json array");

        ProcessBlockerManager blocker = new ProcessBlockerManager(file, false);
        assertTrue(blocker.getBlockedProcesses().isEmpty(), "File hỏng → danh sách rỗng");
        assertTrue(blocker.blockProcess("newapp.exe"), "Vẫn block được — ghi đè file hỏng");
        assertEquals(List.of("newapp.exe"), blocker.getBlockedProcesses());
    }

    @Test
    @DisplayName("clearAll: xóa sạch danh sách + file (dùng khi unpair)")
    void clearAllRemovesEverything() throws Exception {
        Path file = tempDir.resolve("blocked-clear.json");
        RecordingBlocker blocker = new RecordingBlocker(file, true);
        blocker.blockProcess("somegame");

        assertTrue(blocker.clearAll());
        assertTrue(blocker.getBlockedProcesses().isEmpty());
        assertFalse(Files.exists(file), "File danh sách phải bị xóa");
        assertTrue(blocker.clearAll(), "clearAll lần 2 vẫn true (không còn gì)");
    }

    @Test
    @DisplayName("Đường dẫn mặc định dạng tên file tương đối vẫn persist được (không NPE)")
    void relativePathWithoutParentPersists() throws Exception {
        // Production dùng Path.of("blocked_processes.json") — parent == null.
        // Trước đây createTempFile(null, ...) ném NPE khiến mọi lệnh chặn thất bại.
        Path relative = Path.of("blocked-relative-" + System.nanoTime() + ".json");
        ProcessBlockerManager blocker = new ProcessBlockerManager(relative, false);
        try {
            assertTrue(blocker.blockProcess("somegame"),
                    "Đường dẫn tương đối không có parent vẫn phải lưu được");
            assertTrue(Files.exists(relative), "File danh sách phải được tạo");
            assertEquals(List.of("somegame.exe"), blocker.getBlockedProcesses());
        } finally {
            blocker.clearAll();
            Files.deleteIfExists(relative);
        }
    }

    @Test
    @DisplayName("Non-Windows: blockProcess vẫn persist danh sách nhưng không spawn taskkill")
    void nonWindowsPersistsWithoutKill() {
        ProcessBlockerManager blocker = newManager(false);

        assertTrue(blocker.blockProcess("somegame"));
        assertEquals(List.of("somegame.exe"), blocker.getBlockedProcesses(),
                "Danh sách vẫn persist trên Linux/macOS (no-op taskkill)");
    }

    /** Fake taskkill/tasklist: điều khiển exit code và trạng thái tiến trình. */
    private static final class FakeOsBlocker extends ProcessBlockerManager {
        Integer exitCode = 0;
        Boolean runningAfterKill = Boolean.FALSE;

        FakeOsBlocker(Path file) {
            super(file, true);
        }

        @Override
        Integer runTaskkill(String processName) {
            return exitCode;
        }

        @Override
        Boolean isProcessRunning(String normalizedProcessName) {
            return runningAfterKill;
        }
    }

    @Test
    @DisplayName("taskkill exit 1 (Access is denied) → ACCESS_DENIED, KHÔNG báo đã kill")
    void accessDeniedExitCodeOneIsReported() {
        FakeOsBlocker blocker = new FakeOsBlocker(tempDir.resolve("denied-1.json"));
        blocker.exitCode = 1;
        blocker.runningAfterKill = Boolean.TRUE;

        ProcessBlockerManager.BlockResult result = blocker.blockProcessDetailed("elevatedgame");

        assertTrue(result.persisted(), "Policy vẫn được lưu cho watchdog");
        assertEquals(ProcessBlockerManager.KillResult.ACCESS_DENIED, result.killResult(),
                "Windows trả mã 1 cho Access Denied — không được coi là lỗi mơ hồ");
        assertFalse(result.accepted(), "App vẫn chạy → không ACK thành công");
    }

    @Test
    @DisplayName("taskkill exit 0 nhưng tasklist vẫn thấy app → STILL_RUNNING, không báo KILLED")
    void killReportedButProcessStillRunningIsRejected() {
        FakeOsBlocker blocker = new FakeOsBlocker(tempDir.resolve("still.json"));
        blocker.exitCode = 0;
        blocker.runningAfterKill = Boolean.TRUE;

        ProcessBlockerManager.BlockResult result = blocker.blockProcessDetailed("runner");

        assertEquals(ProcessBlockerManager.KillResult.STILL_RUNNING, result.killResult());
        assertFalse(result.accepted(), "OS chưa thật sự tắt app → không ACK thành công");
        assertTrue(blocker.getBlockedProcesses().contains("runner.exe"));
    }

    @Test
    @DisplayName("taskkill exit 0 + tasklist xác nhận đã tắt → KILLED và được ACK")
    void verifiedKillIsAccepted() {
        FakeOsBlocker blocker = new FakeOsBlocker(tempDir.resolve("verified.json"));
        blocker.exitCode = 0;
        blocker.runningAfterKill = Boolean.FALSE;

        ProcessBlockerManager.BlockResult result = blocker.blockProcessDetailed("somegame");

        assertEquals(ProcessBlockerManager.KillResult.KILLED, result.killResult());
        assertTrue(result.accepted());
    }

    @Test
    @DisplayName("REPLACE-ALL báo applied=false khi app vẫn chạy; true khi đã tắt thật")
    void replaceAllReportsStillRunningProcess() {
        FakeOsBlocker blocker = new FakeOsBlocker(tempDir.resolve("replace.json"));
        blocker.exitCode = 0;
        blocker.runningAfterKill = Boolean.TRUE;

        ProcessBlockerManager.ReplaceResult stuck =
                blocker.replaceBlockedProcessesDetailed(List.of("runner"));
        assertTrue(stuck.persisted());
        assertFalse(stuck.applied(), "Tiến trình vẫn chạy → không được coi là đã áp dụng");
        assertTrue(stuck.anyProcessStillRunning());

        blocker.runningAfterKill = Boolean.FALSE;
        ProcessBlockerManager.ReplaceResult ok =
                blocker.replaceBlockedProcessesDetailed(List.of("runner"));
        assertTrue(ok.applied());
    }

    @Test
    @DisplayName("taskkill timeout/không spawn được (exit=null) → ERROR, không ACK")
    void taskkillFailureIsError() {
        FakeOsBlocker blocker = new FakeOsBlocker(tempDir.resolve("timeout.json"));
        blocker.exitCode = null;

        ProcessBlockerManager.BlockResult result = blocker.blockProcessDetailed("hungapp");

        assertEquals(ProcessBlockerManager.KillResult.ERROR, result.killResult());
        assertFalse(result.accepted());
    }

    @Test
    @DisplayName("Hằng số theo spec Mở rộng 12: watchdog 2s, taskkill timeout 5s")
    void constantsMatchSpec() {
        assertEquals(2, ProcessBlockerManager.WATCHDOG_INTERVAL_SECONDS);
        assertEquals(5, ProcessBlockerManager.TASKKILL_TIMEOUT_SECONDS);
        assertEquals("blocked_processes.json", ProcessBlockerManager.BLOCKED_PROCESSES_FILE);
    }
}
