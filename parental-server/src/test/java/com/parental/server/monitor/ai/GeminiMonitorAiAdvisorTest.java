package com.parental.server.monitor.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.server.monitor.MonitorAiAdvisor;
import com.parental.server.monitor.MonitorAlertType;

/**
 * Test OFFLINE cho phần Gemini: prompt không chứa dữ liệu nhận dạng, throttle,
 * xử lý lỗi và parser phản hồi. KHÔNG gọi Gemini thật, KHÔNG dùng API key thật
 * — đây không phải live API smoke test.
 */
class GeminiMonitorAiAdvisorTest {

    private static final String FAKE_KEY = "FAKE_GEMINI_KEY_FOR_TESTS";

    private static final class FakeApi implements GeminiApi {
        final List<String> prompts = new ArrayList<>();
        boolean fail;

        @Override
        public List<String> listModels(String apiKey) throws GeminiApiException {
            if (fail) {
                throw new GeminiApiException("HTTP 401", 401);
            }
            return List.of("model-a", "model-b");
        }

        @Override
        public String generateText(String apiKey, String model, String prompt)
                throws GeminiApiException {
            if (fail) {
                throw new GeminiApiException("HTTP 500", 500);
            }
            prompts.add(prompt);
            return "Nên xem cảnh báo này cùng các cảnh báo gần đây.";
        }
    }

    private static final class FakeKeyStore implements GeminiKeyStore {
        String key;

        FakeKeyStore(String key) {
            this.key = key;
        }

        @Override
        public boolean isSupported() {
            return true;
        }

        @Override
        public boolean save(String apiKey) {
            key = apiKey;
            return true;
        }

        @Override
        public Optional<String> load() {
            return Optional.ofNullable(key);
        }

        @Override
        public boolean delete() {
            key = null;
            return true;
        }
    }

    private GeminiMonitorAiAdvisor advisor(FakeApi api, FakeKeyStore store,
                                           boolean enabled, String model) {
        return new GeminiMonitorAiAdvisor(api, store,
                () -> new GeminiMonitorAiAdvisor.Settings(enabled, model),
                Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC));
    }

    private static MonitorAiAdvisor.SummaryRequest request() {
        return new MonitorAiAdvisor.SummaryRequest("client-1",
                MonitorAlertType.DOMAIN_OBSERVED_CHANGED, 3, 600, "OK");
    }

    @Test
    @DisplayName("AI tắt hoặc chưa có key/model → không gọi API")
    void noCallWhenDisabledOrMissingKeyOrModel() {
        FakeApi api = new FakeApi();
        assertTrue(advisor(api, new FakeKeyStore(FAKE_KEY), false, "model-a")
                .summarize(request()).isEmpty());
        assertTrue(advisor(api, new FakeKeyStore(null), true, "model-a")
                .summarize(request()).isEmpty());
        assertTrue(advisor(api, new FakeKeyStore(FAKE_KEY), true, "")
                .summarize(request()).isEmpty());
        assertEquals(0, api.prompts.size());
    }

    @Test
    @DisplayName("Prompt chỉ chứa dữ liệu tổng hợp — không clientId/domain/URL/title/key")
    void promptIsAggregatedOnly() {
        FakeApi api = new FakeApi();
        GeminiMonitorAiAdvisor advisor = advisor(api, new FakeKeyStore(FAKE_KEY),
                true, "model-a");
        Optional<String> result = advisor.summarize(request());

        assertTrue(result.isPresent());
        assertEquals(1, api.prompts.size());
        String prompt = api.prompts.get(0);
        assertTrue(prompt.contains("DOMAIN_OBSERVED_CHANGED"));
        assertTrue(prompt.contains("OK"));
        assertTrue(prompt.contains("Số lần ghi nhận: 3"));
        assertFalse(prompt.contains("client-1"), "Không gửi clientId thô");
        assertFalse(prompt.contains("example.test"), "Không gửi domain");
        assertFalse(prompt.contains("http"), "Không gửi URL");
        assertFalse(prompt.contains(FAKE_KEY), "Không gửi API key vào prompt");
        assertFalse(prompt.toLowerCase().contains("gian lận là"), "Không kết luận ý định");
    }

    @Test
    @DisplayName("Throttle: request lặp trong cửa sổ chỉ gọi API một lần")
    void throttlesRepeatedRequests() {
        FakeApi api = new FakeApi();
        GeminiMonitorAiAdvisor advisor = advisor(api, new FakeKeyStore(FAKE_KEY),
                true, "model-a");
        assertTrue(advisor.summarize(request()).isPresent());
        assertTrue(advisor.summarize(request()).isEmpty());
        assertEquals(1, api.prompts.size());
    }

    @Test
    @DisplayName("API lỗi → trả empty, không ném ra ngoài")
    void apiFailureIsContained() {
        FakeApi api = new FakeApi();
        api.fail = true;
        GeminiMonitorAiAdvisor advisor = advisor(api, new FakeKeyStore(FAKE_KEY),
                true, "model-a");
        assertTrue(advisor.summarize(request()).isEmpty());
    }

    @Test
    @DisplayName("Parser offline lọc model generateContent và ghép text; JSON hỏng an toàn")
    void parserOfflineValidation() {
        String modelsJson = "{\"models\":["
                + "{\"name\":\"models/model-a\",\"supportedGenerationMethods\":[\"generateContent\"]},"
                + "{\"name\":\"models/embed-only\",\"supportedGenerationMethods\":[\"embedContent\"]},"
                + "{\"name\":\"models/model-b\",\"supportedGenerationMethods\":[\"generateContent\"]}]}";
        assertEquals(List.of("model-a", "model-b"), HttpGeminiApi.parseModelNames(modelsJson));
        assertTrue(HttpGeminiApi.parseModelNames("not json").isEmpty());

        String generateJson = "{\"candidates\":[{\"content\":{\"parts\":["
                + "{\"text\":\"Tóm tắt một\"},{\"text\":\"và hai\"}]}}]}";
        assertEquals("Tóm tắt một và hai", HttpGeminiApi.parseGeneratedText(generateJson));
        assertEquals("", HttpGeminiApi.parseGeneratedText("{}"));
    }
}
