package com.parental.server.monitor.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.parental.server.monitor.MonitorAiAdvisor;
import com.parental.server.monitor.MonitorAlertType;

/**
 * Tùy chọn tóm tắt cảnh báo bằng Gemini Developer API.
 *
 * <p><b>Chỉ nhận dữ liệu tổng hợp:</b> loại cảnh báo, mức chất lượng, số lần,
 * độ dài cửa sổ và một mã tham chiếu thiết bị đã băm. KHÔNG gửi domain,
 * hostname, URL/path/query, tiêu đề cửa sổ, nội dung trang, dữ liệu nhập,
 * token hay PII. Không kết luận ý định/gian lận và không gửi lệnh.</p>
 *
 * <p><b>Chống gọi quá nhiều:</b> tối đa một request mỗi
 * {@value #MIN_INTERVAL_SECONDS} giây cho mỗi (thiết bị băm, loại cảnh báo),
 * và tối đa {@value #MAX_CALLS_PER_WINDOW} request trong
 * {@value #CALL_WINDOW_SECONDS} giây toàn Server. AI tắt/chưa có key/model →
 * không gọi. Mọi lỗi trả empty để cảnh báo do luật vẫn còn.</p>
 */
public class GeminiMonitorAiAdvisor implements MonitorAiAdvisor {

    private static final Logger log = LoggerFactory.getLogger(GeminiMonitorAiAdvisor.class);

    static final long MIN_INTERVAL_SECONDS = 300;
    static final int MAX_CALLS_PER_WINDOW = 10;
    static final long CALL_WINDOW_SECONDS = 300;
    static final int MAX_SUMMARY_CHARS = 400;

    /** Cấu hình AI hiện hành (đọc từ DB mỗi lần cần, do quản trị viên đặt). */
    public record Settings(boolean enabled, String model) {
        public Settings {
            model = model == null ? "" : model.trim();
        }
    }

    private final GeminiApi api;
    private final GeminiKeyStore keyStore;
    private final Supplier<Settings> settingsSupplier;
    private final Clock clock;

    private final Map<String, Instant> lastCallBySubject = new ConcurrentHashMap<>();
    private final Deque<Instant> recentCalls = new ArrayDeque<>();

    public GeminiMonitorAiAdvisor(GeminiApi api, GeminiKeyStore keyStore,
                                  Supplier<Settings> settingsSupplier) {
        this(api, keyStore, settingsSupplier, Clock.systemUTC());
    }

    GeminiMonitorAiAdvisor(GeminiApi api, GeminiKeyStore keyStore,
                           Supplier<Settings> settingsSupplier, Clock clock) {
        this.api = api;
        this.keyStore = keyStore;
        this.settingsSupplier = settingsSupplier;
        this.clock = clock;
    }

    @Override
    public boolean isConfigured() {
        Settings settings = settingsSupplier.get();
        return settings != null && settings.enabled() && !settings.model().isBlank()
                && keyStore.load().isPresent();
    }

    @Override
    public Optional<String> summarize(SummaryRequest request) {
        if (request == null || !isConfigured()) {
            return Optional.empty();
        }
        Settings settings = settingsSupplier.get();
        String refHash = hashRef(request.clientRef());
        String subject = request.type().name() + "|" + refHash;
        Instant now = clock.instant();

        synchronized (recentCalls) {
            Instant last = lastCallBySubject.get(subject);
            if (last != null && now.isBefore(last.plusSeconds(MIN_INTERVAL_SECONDS))) {
                return Optional.empty();
            }
            Instant cutoff = now.minusSeconds(CALL_WINDOW_SECONDS);
            while (!recentCalls.isEmpty() && recentCalls.peekFirst().isBefore(cutoff)) {
                recentCalls.removeFirst();
            }
            if (recentCalls.size() >= MAX_CALLS_PER_WINDOW) {
                return Optional.empty();
            }
            lastCallBySubject.put(subject, now);
            recentCalls.addLast(now);
        }

        Optional<String> apiKey = keyStore.load();
        if (apiKey.isEmpty()) {
            return Optional.empty();
        }
        try {
            String summary = api.generateText(apiKey.get(), settings.model(),
                    buildPrompt(request, refHash));
            if (summary == null || summary.isBlank()) {
                return Optional.empty();
            }
            String trimmed = summary.trim();
            return Optional.of(trimmed.length() > MAX_SUMMARY_CHARS
                    ? trimmed.substring(0, MAX_SUMMARY_CHARS) : trimmed);
        } catch (GeminiApiException e) {
            // Không log message nếu có khả năng chứa dữ liệu; chỉ log mã.
            log.warn("Gemini summary failed (HTTP {}) — rule alert kept", e.httpStatus());
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Gemini summary failed ({} ) — rule alert kept",
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /**
     * Prompt chỉ chứa dữ liệu tổng hợp. Hàm thuần để test offline: không được
     * chứa domain/URL/title/PII hay API key.
     */
    public static String buildPrompt(SummaryRequest request, String clientRefHash) {
        String kind = request.type().kind().name();
        return "Bạn là trợ lý tóm tắt cho người quản lý thiết bị. "
                + "Chỉ nhận dữ liệu tổng hợp dưới đây, không có domain hay nội dung người dùng. "
                + "Hãy viết một câu tiếng Việt ngắn (tối đa 200 ký tự) mô tả mức ưu tiên để "
                + "người quản lý xem. Không kết luận ý định, không nói gian lận, "
                + "không đề xuất chặn/phạt/khoá máy.\n"
                + "Loại cảnh báo: " + request.type().name() + "\n"
                + "Nhóm: " + kind + "\n"
                + "Số lần ghi nhận: " + request.occurrences() + "\n"
                + "Cửa sổ thời gian (giây): " + request.windowSeconds() + "\n"
                + "Chất lượng dữ liệu: " + request.quality() + "\n"
                + "Mã tham chiếu thiết bị: " + clientRefHash;
    }

    /** Băm một chiều, chỉ lấy 8 ký tự hex — không gửi clientId thô. */
    public static String hashRef(String clientId) {
        if (clientId == null) {
            return "unknown";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(clientId.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                hex.append(String.format(Locale.ROOT, "%02x", hash[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            return "unknown";
        }
    }

    @Override
    public String toString() {
        return "GeminiMonitorAiAdvisor";
    }
}
