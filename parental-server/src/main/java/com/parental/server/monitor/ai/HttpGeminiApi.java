package com.parental.server.monitor.ai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Gọi Gemini Developer API qua HTTPS.
 *
 * <p>API key chỉ nằm trong query string của request HTTPS, KHÔNG được log,
 * không đưa vào exception message, không gửi xuống Client. Timeout ngắn để
 * không giữ thread. Phản hồi lỗi chỉ lưu HTTP status.</p>
 */
public class HttpGeminiApi implements GeminiApi {

    static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final int MAX_RESPONSE_CHARS = 2_000_000;

    private final HttpClient httpClient;
    private final ObjectMapper mapper = new ObjectMapper();

    public HttpGeminiApi() {
        this(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    }

    HttpGeminiApi(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    @Override
    public List<String> listModels(String apiKey) throws GeminiApiException {
        requireKey(apiKey);
        URI uri = URI.create(BASE_URL + "/models?key=" + apiKey);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .GET()
                .build();
        String body = send(request);
        List<String> models = parseModelNames(body);
        if (models.isEmpty()) {
            throw new GeminiApiException("Không tìm thấy model hỗ trợ generateContent", 200);
        }
        return models;
    }

    @Override
    public String generateText(String apiKey, String model, String prompt)
            throws GeminiApiException {
        requireKey(apiKey);
        if (model == null || model.isBlank()) {
            throw new GeminiApiException("Chưa chọn model", 0);
        }
        String cleanModel = model.startsWith("models/") ? model.substring(7) : model;
        String payload;
        try {
            payload = mapper.writeValueAsString(java.util.Map.of(
                    "contents", List.of(java.util.Map.of(
                            "parts", List.of(java.util.Map.of("text", prompt))))));
        } catch (IOException e) {
            throw new GeminiApiException("Không tạo được request", 0, e);
        }
        URI uri = URI.create(BASE_URL + "/models/" + cleanModel
                + ":generateContent?key=" + apiKey);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        String body = send(request);
        return parseGeneratedText(body);
    }

    private String send(HttpRequest request) throws GeminiApiException {
        try {
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.body() != null && response.body().length() > MAX_RESPONSE_CHARS) {
                throw new GeminiApiException("Phản hồi quá lớn", response.statusCode());
            }
            if (response.statusCode() / 100 != 2) {
                throw new GeminiApiException("Gemini API trả HTTP " + response.statusCode(),
                        response.statusCode());
            }
            return response.body() == null ? "" : response.body();
        } catch (IOException e) {
            throw new GeminiApiException("Không kết nối được Gemini API", 0, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeminiApiException("Request bị ngắt", 0, e);
        }
    }

    private static void requireKey(String apiKey) throws GeminiApiException {
        if (apiKey == null || apiKey.isBlank()) {
            throw new GeminiApiException("Chưa có API key", 0);
        }
    }

    /**
     * Lọc model có {@code generateContent} trong
     * {@code supportedGenerationMethods}; trả tên không kèm {@code models/}.
     * Hàm thuần để test offline bằng fixture JSON.
     */
    public static List<String> parseModelNames(String json) {
        List<String> models = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return models;
        }
        try {
            JsonNode root = new ObjectMapper().readTree(json);
            JsonNode list = root.path("models");
            if (!list.isArray()) {
                return models;
            }
            for (JsonNode model : list) {
                String name = model.path("name").asText("");
                if (name.isEmpty()) {
                    continue;
                }
                boolean supports = false;
                for (JsonNode method : model.path("supportedGenerationMethods")) {
                    if ("generateContent".equals(method.asText())) {
                        supports = true;
                        break;
                    }
                }
                if (supports) {
                    models.add(name.startsWith("models/") ? name.substring(7) : name);
                }
            }
        } catch (IOException ignored) {
            return new ArrayList<>();
        }
        return models;
    }

    /** Ghép các phần text của candidate đầu tiên; rỗng nếu không có. */
    public static String parseGeneratedText(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        try {
            JsonNode root = new ObjectMapper().readTree(json);
            JsonNode parts = root.path("candidates").path(0).path("content").path("parts");
            StringBuilder text = new StringBuilder();
            for (JsonNode part : parts) {
                String value = part.path("text").asText("");
                if (!value.isEmpty()) {
                    if (text.length() > 0) {
                        text.append(' ');
                    }
                    text.append(value);
                }
            }
            return text.toString().trim();
        } catch (IOException ignored) {
            return "";
        }
    }

    /** Không cho vô tình log key: chỉ giữ tên class. */
    @Override
    public String toString() {
        return "HttpGeminiApi";
    }
}
