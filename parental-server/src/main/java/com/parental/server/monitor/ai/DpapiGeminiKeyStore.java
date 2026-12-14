package com.parental.server.monitor.ai;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lưu API key Gemini bằng DPAPI của Windows (user hiện tại).
 *
 * <p>Dùng PowerShell {@code ConvertTo-SecureString}/{@code ConvertFrom-SecureString}:
 * chuỗi mã hóa được ghi vào {@code %APPDATA%\parental-network-control\gemini.key}.
 * File chỉ giải mã được bởi chính tài khoản Windows đã lưu. Key được truyền
 * qua stdin (không nằm trên command line), không bao giờ ghi log.</p>
 *
 * <p><b>Chưa kiểm thử bằng key thật</b> trong môi trường này. Không hỗ trợ
 * nền tảng ngoài Windows — {@link #isSupported()} trả false.</p>
 */
public class DpapiGeminiKeyStore implements GeminiKeyStore {

    private static final Logger log = LoggerFactory.getLogger(DpapiGeminiKeyStore.class);
    private static final long POWERSHELL_TIMEOUT_SECONDS = 15;

    private final Path keyFile;
    private final boolean windows;

    private volatile String cachedKey;
    private volatile boolean cacheLoaded;

    public DpapiGeminiKeyStore() {
        this(defaultKeyFile());
    }

    DpapiGeminiKeyStore(Path keyFile) {
        this.keyFile = keyFile;
        this.windows = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT).contains("windows");
    }

    private static Path defaultKeyFile() {
        String appData = System.getenv("APPDATA");
        Path base = appData == null || appData.isBlank()
                ? Path.of(System.getProperty("user.home", "."))
                : Path.of(appData);
        return base.resolve("parental-network-control").resolve("gemini.key");
    }

    @Override
    public boolean isSupported() {
        return windows;
    }

    @Override
    public synchronized boolean save(String apiKey) {
        if (!windows || apiKey == null || apiKey.isBlank() || apiKey.length() > 512) {
            return false;
        }
        String path = quote(keyFile.toAbsolutePath().toString());
        String script = "$ErrorActionPreference='Stop'; "
                + "$k=[Console]::In.ReadToEnd().Trim(); "
                + "if([string]::IsNullOrWhiteSpace($k)){exit 2}; "
                + "$p='" + path + "'; "
                + "$t=$p+'.tmp'; "
                + "try{ "
                + "$dir=Split-Path -Parent $p; "
                + "if($dir){New-Item -ItemType Directory -Force -Path $dir | Out-Null}; "
                + "$s=ConvertTo-SecureString -String $k -AsPlainText -Force; "
                + "$enc=ConvertFrom-SecureString -SecureString $s; "
                + "if([string]::IsNullOrWhiteSpace($enc)){exit 4}; "
                + "Remove-Item -LiteralPath $t -ErrorAction SilentlyContinue; "
                + "Set-Content -LiteralPath $t -Value $enc -Encoding ASCII -ErrorAction Stop; "
                + "if(-not (Test-Path -LiteralPath $t)){exit 5}; "
                + "if((Get-Item -LiteralPath $t).Length -le 0){exit 5}; "
                + "Move-Item -LiteralPath $t -Destination $p -Force -ErrorAction Stop; "
                + "if(-not (Test-Path -LiteralPath $p)){exit 6} "
                + "}catch{ "
                + "Remove-Item -LiteralPath $t -ErrorAction SilentlyContinue; "
                + "exit 1 }";
        boolean ok = runPowerShell(script, apiKey, false);
        if (ok && !storedFileLooksUsable()) {
            log.warn("DPAPI key store reported success but the key file is missing or empty");
            ok = false;
        }
        if (ok) {
            cachedKey = apiKey;
            cacheLoaded = true;
        }
        return ok;
    }

    /** Chỉ kiểm tra sự tồn tại/kích thước file, không đọc hay giải mã key. */
    private boolean storedFileLooksUsable() {
        try {
            return Files.isRegularFile(keyFile) && Files.size(keyFile) > 0;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public synchronized Optional<String> load() {
        if (!windows) {
            return Optional.empty();
        }
        if (cacheLoaded) {
            return Optional.ofNullable(cachedKey);
        }
        if (!Files.isRegularFile(keyFile)) {
            cacheLoaded = true;
            cachedKey = null;
            return Optional.empty();
        }
        String path = quote(keyFile.toAbsolutePath().toString());
        String script = "$ErrorActionPreference='Stop'; "
                + "$p='" + path + "'; "
                + "if(-not (Test-Path -LiteralPath $p)){exit 3}; "
                + "try{ "
                + "$s=ConvertTo-SecureString ((Get-Content -Raw -LiteralPath $p).Trim()); "
                + "$b=[Runtime.InteropServices.Marshal]::SecureStringToBSTR($s); "
                + "try{[Runtime.InteropServices.Marshal]::PtrToStringBSTR($b)}"
                + "finally{[Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b)} "
                + "}catch{exit 7}";
        Optional<String> key = runPowerShellForOutput(script);
        cacheLoaded = true;
        cachedKey = key.filter(value -> !value.isBlank()).orElse(null);
        return Optional.ofNullable(cachedKey);
    }

    @Override
    public synchronized boolean delete() {
        cachedKey = null;
        cacheLoaded = true;
        try {
            boolean deleted = Files.deleteIfExists(keyFile);
            if (deleted) {
                log.info("Gemini API key removed from DPAPI store");
            }
            return true;
        } catch (IOException e) {
            log.warn("Could not delete Gemini key file: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** Đường dẫn file mã hóa (không phải key) — dùng cho chẩn đoán. */
    public Path keyFile() {
        return keyFile;
    }

    private static String quote(String value) {
        return value.replace("'", "''");
    }

    private boolean runPowerShell(String script, String stdin, boolean wantOutput) {
        Process process = null;
        try {
            process = new ProcessBuilder("powershell.exe", "-NoProfile",
                    "-NonInteractive", "-Command", script)
                    .redirectErrorStream(true)
                    .start();
            try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(
                    process.getOutputStream(), StandardCharsets.UTF_8))) {
                writer.print(stdin);
            }
            process.getInputStream().readAllBytes();
            boolean finished = process.waitFor(POWERSHELL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException e) {
            log.warn("DPAPI key store unavailable: {}", e.getClass().getSimpleName());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private Optional<String> runPowerShellForOutput(String script) {
        Process process = null;
        try {
            process = new ProcessBuilder("powershell.exe", "-NoProfile",
                    "-NonInteractive", "-Command", script)
                    .redirectErrorStream(false)
                    .start();
            byte[] output = process.getInputStream().readAllBytes();
            process.getErrorStream().readAllBytes();
            boolean finished = process.waitFor(POWERSHELL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return Optional.empty();
            }
            if (process.exitValue() != 0) {
                return Optional.empty();
            }
            return Optional.of(new String(output, StandardCharsets.UTF_8).trim());
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}
