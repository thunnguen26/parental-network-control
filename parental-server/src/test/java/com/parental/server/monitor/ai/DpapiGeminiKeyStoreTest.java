package com.parental.server.monitor.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Test cho lớp lưu key bằng DPAPI.
 *
 * <p>Test round-trip chỉ chạy trên Windows có {@code powershell.exe} và dùng key
 * giả, không bao giờ dùng key thật. Các test thất bại không cần PowerShell.
 */
class DpapiGeminiKeyStoreTest {

    private static final String FAKE_KEY = "FAKE_DPAPI_KEY_FOR_TESTS_1234567890";

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("save lưu file mã hóa, không chứa plaintext, và load đọc lại được")
    void saveAndLoadRoundTrip() throws IOException {
        Assumptions.assumeTrue(powerShellAvailable(), "powershell.exe không có");
        Path keyFile = tempDir.resolve("store").resolve("gemini.key");
        DpapiGeminiKeyStore store = new DpapiGeminiKeyStore(keyFile);

        assertTrue(store.save(FAKE_KEY));

        assertTrue(Files.isRegularFile(keyFile));
        String stored = Files.readString(keyFile, StandardCharsets.US_ASCII);
        assertFalse(stored.isBlank());
        assertFalse(stored.contains(FAKE_KEY));

        Optional<String> loaded = new DpapiGeminiKeyStore(keyFile).load();
        assertEquals(Optional.of(FAKE_KEY), loaded);
    }

    @Test
    @DisplayName("save trả false khi không tạo được thư mục chứa file")
    void saveFailsWhenDirectoryCannotBeCreated() throws IOException {
        Path blocker = tempDir.resolve("not-a-directory");
        Files.writeString(blocker, "x");
        Path keyFile = blocker.resolve("gemini.key");
        DpapiGeminiKeyStore store = new DpapiGeminiKeyStore(keyFile);

        assertFalse(store.save(FAKE_KEY));
        assertFalse(Files.isRegularFile(keyFile));
    }

    @Test
    @DisplayName("save từ chối key rỗng hoặc null")
    void saveRejectsBlankKey() {
        DpapiGeminiKeyStore store = new DpapiGeminiKeyStore(tempDir.resolve("gemini.key"));

        assertFalse(store.save(null));
        assertFalse(store.save("   "));
        assertFalse(store.save(""));
    }

    @Test
    @DisplayName("save từ chối key quá dài")
    void saveRejectsTooLongKey() {
        DpapiGeminiKeyStore store = new DpapiGeminiKeyStore(tempDir.resolve("gemini.key"));

        assertFalse(store.save("k".repeat(513)));
    }

    @Test
    @DisplayName("load trả rỗng khi file không tồn tại")
    void loadReturnsEmptyWhenMissing() {
        Assumptions.assumeTrue(powerShellAvailable(), "powershell.exe không có");
        DpapiGeminiKeyStore store = new DpapiGeminiKeyStore(tempDir.resolve("missing.key"));

        assertTrue(store.load().isEmpty());
    }

    private static boolean powerShellAvailable() {
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        if (!os.contains("windows")) {
            return false;
        }
        try {
            Process process = new ProcessBuilder("powershell.exe", "-NoProfile",
                    "-NonInteractive", "-Command", "exit 0")
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().readAllBytes();
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
