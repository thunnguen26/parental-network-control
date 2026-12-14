package com.parental.client.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserDomainBridgeTest {

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    @Test
    @DisplayName("Accepts and normalizes a domain from the fixed Chromium extension origin")
    void acceptsDomainFromExtension() throws Exception {
        try (BrowserDomainBridge bridge = BrowserDomainBridge.start(0, 60_000)) {
            HttpResponse<Void> response = post(bridge, BrowserDomainBridge.EXTENSION_ORIGIN,
                    "{\"browserId\":\"chrome\",\"domain\":\"BÜCHER.DE\"}");

            assertEquals(204, response.statusCode());
            assertEquals(BrowserDomainBridge.EXTENSION_ORIGIN,
                    response.headers().firstValue("Access-Control-Allow-Origin").orElse(""));
            assertEquals("xn--bcher-kva.de", bridge.getCurrentDomain("chrome.exe"));
        }
    }

    @Test
    @DisplayName("Allows the extension's loopback CORS preflight, including private-network checks")
    void allowsPrivateNetworkPreflightFromExtension() throws Exception {
        try (BrowserDomainBridge bridge = BrowserDomainBridge.start(0, 60_000)) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + bridge.getPort() + BrowserDomainBridge.ENDPOINT_PATH))
                    .timeout(Duration.ofSeconds(2))
                    .header("Origin", BrowserDomainBridge.EXTENSION_ORIGIN)
                    .header("Access-Control-Request-Method", "POST")
                    .header("Access-Control-Request-Private-Network", "true")
                    .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.discarding());

            assertEquals(204, response.statusCode());
            assertEquals("true", response.headers()
                    .firstValue("Access-Control-Allow-Private-Network").orElse(""));
        }
    }

    @Test
    @DisplayName("Rejects other origins and never accepts a full URL or path")
    void rejectsUntrustedOriginAndFullUrl() throws Exception {
        try (BrowserDomainBridge bridge = BrowserDomainBridge.start(0, 60_000)) {
            HttpResponse<Void> untrusted = post(bridge, "https://example.com",
                    "{\"browserId\":\"chrome\",\"domain\":\"example.com\"}");
            HttpResponse<Void> fullUrl = post(bridge, BrowserDomainBridge.EXTENSION_ORIGIN,
                    "{\"browserId\":\"chrome\",\"domain\":\"https://example.com/path?query=private\"}");

            assertEquals(403, untrusted.statusCode());
            assertEquals(400, fullUrl.statusCode());
            assertEquals("", bridge.getCurrentDomain("chrome.exe"));
        }
    }

    @Test
    @DisplayName("Domain caches remain isolated per browser and Pause clears only its profile")
    void domainsAreIsolatedByBrowserProfile() throws Exception {
        try (BrowserDomainBridge bridge = BrowserDomainBridge.start(0, 60_000)) {
            post(bridge, BrowserDomainBridge.EXTENSION_ORIGIN,
                    "{\"browserId\":\"chrome\",\"domain\":\"chrome.example\"}");
            post(bridge, BrowserDomainBridge.EXTENSION_ORIGIN,
                    "{\"browserId\":\"edge\",\"domain\":\"edge.example\"}");
            HttpResponse<Void> clearChrome = post(bridge, BrowserDomainBridge.EXTENSION_ORIGIN,
                    "{\"browserId\":\"chrome\",\"domain\":\"\"}");

            assertEquals(204, clearChrome.statusCode());
            assertEquals("", bridge.getCurrentDomain("chrome.exe"));
            assertEquals("edge.example", bridge.getCurrentDomain("msedge.exe"));
        }
    }

    @Test
    @DisplayName("Rejects browser profiles outside the supported Chromium allowlist")
    void rejectsUnknownBrowserProfile() throws Exception {
        try (BrowserDomainBridge bridge = BrowserDomainBridge.start(0, 60_000)) {
            HttpResponse<Void> response = post(bridge, BrowserDomainBridge.EXTENSION_ORIGIN,
                    "{\"browserId\":\"firefox\",\"domain\":\"example.com\"}");

            assertEquals(400, response.statusCode());
            assertEquals("", bridge.getCurrentDomain("chrome.exe"));
        }
    }

    /**
     * Extension ID = 32 ký tự đầu của SHA-256 khóa công khai trong manifest,
     * mỗi nibble đổi thành 'a'..'p'. Nếu ai sửa/xóa {@code key} trong manifest,
     * Chrome/Cốc Cốc cấp ID khác và mọi request sẽ bị bridge từ chối 403 —
     * test này bắt lệch đó trước khi chạy runtime.
     */
    @Test
    @DisplayName("Allowed origin equals the extension ID derived from the manifest key")
    void allowedOriginMatchesPinnedManifestKey() throws Exception {
        Path manifest = Path.of("..", "browser-extension", "chromium-domain-monitor",
                "manifest.json");
        assertTrue(Files.exists(manifest), "manifest missing: " + manifest.toAbsolutePath());
        Matcher matcher = Pattern.compile("\"key\"\s*:\s*\"([^\"]+)\"")
                .matcher(Files.readString(manifest, StandardCharsets.UTF_8));
        assertTrue(matcher.find(), "manifest has no pinned key");

        byte[] der = Base64.getDecoder().decode(matcher.group(1));
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(der);
        StringBuilder extensionId = new StringBuilder(32);
        for (int i = 0; i < 16; i++) {
            int value = digest[i] & 0xFF;
            extensionId.append((char) ('a' + (value >> 4)));
            extensionId.append((char) ('a' + (value & 0x0F)));
        }

        assertEquals(BrowserDomainBridge.EXTENSION_ORIGIN,
                "chrome-extension://" + extensionId);
    }

    private HttpResponse<Void> post(BrowserDomainBridge bridge, String origin, String json)
            throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(
                        "http://127.0.0.1:" + bridge.getPort() + BrowserDomainBridge.ENDPOINT_PATH))
                .timeout(Duration.ofSeconds(2))
                .header("Origin", origin)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.discarding());
    }
}
