package com.parental.client.activity;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.IDN;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Receives an active Chromium tab's hostname from the opt-in browser extension.
 * The HTTP listener binds only to loopback and accepts requests only from the
 * extension's fixed Chromium origin; no page content or full URL is accepted.
 */
public final class BrowserDomainBridge implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(BrowserDomainBridge.class);

    static final int DEFAULT_PORT = 8765;
    static final String EXTENSION_ORIGIN = "chrome-extension://ijdcimofagalnffdgbffkefpaljagfce";
    static final String ENDPOINT_PATH = "/v1/domain";
    static final Set<String> SUPPORTED_BROWSER_IDS = Set.of(
            "coccoc", "chrome", "edge", "brave", "opera", "vivaldi");
    private static final int MAX_BODY_BYTES = 1024;
    private static final long DEFAULT_FRESHNESS_MS = 60_000;

    private final HttpServer server;
    private final ExecutorService requestExecutor;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConcurrentHashMap<String, DomainSnapshot> latestDomains = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final long freshnessMs;

    private BrowserDomainBridge(int port, long freshnessMs) throws IOException {
        this.freshnessMs = freshnessMs;
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 0);
        server.createContext(ENDPOINT_PATH, this::handleRequest);
        requestExecutor = Executors.newSingleThreadExecutor(daemonThreadFactory());
        server.setExecutor(requestExecutor);
        server.start();
        log.info("Chromium domain bridge listening on 127.0.0.1:{} (loopback only)",
                server.getAddress().getPort());
    }

    public static BrowserDomainBridge startDefault() throws IOException {
        return start(DEFAULT_PORT, DEFAULT_FRESHNESS_MS);
    }

    static BrowserDomainBridge start(int port, long freshnessMs) throws IOException {
        if (port < 0 || port > 65_535 || freshnessMs <= 0) {
            throw new IllegalArgumentException("Invalid bridge port or freshness interval");
        }
        return new BrowserDomainBridge(port, freshnessMs);
    }

    int getPort() {
        return server.getAddress().getPort();
    }

    /**
     * Returns only a recent domain. A paused or disconnected extension cannot
     * leave a stale site attached to a later activity report.
     */
    public String getCurrentDomain(String activeProcessName) {
        String browserId = browserIdForProcess(activeProcessName);
        if (browserId == null) {
            return "";
        }
        DomainSnapshot snapshot = latestDomains.get(browserId);
        if (snapshot == null) {
            return "";
        }
        if (System.currentTimeMillis() - snapshot.receivedAtMs() > freshnessMs) {
            latestDomains.remove(browserId, snapshot);
            log.debug("Cached domain for profile={} expired (no extension update within {} ms)",
                    browserId, freshnessMs);
            return "";
        }
        return snapshot.domain();
    }

    static String browserIdForProcess(String processName) {
        if (processName == null) {
            return null;
        }
        String executable = processName.toLowerCase(Locale.ROOT);
        if (executable.endsWith(".exe")) {
            executable = executable.substring(0, executable.length() - 4);
        }
        return switch (executable) {
            case "browser" -> "coccoc";
            case "chrome" -> "chrome";
            case "msedge" -> "edge";
            case "brave" -> "brave";
            case "opera", "opera_gx" -> "opera";
            case "vivaldi" -> "vivaldi";
            default -> null;
        };
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        try {
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            if (!EXTENSION_ORIGIN.equals(origin) || !exchange.getRemoteAddress().getAddress().isLoopbackAddress()) {
                sendResponse(exchange, 403);
                return;
            }

            boolean privateNetworkRequested = "true".equalsIgnoreCase(
                    exchange.getRequestHeaders().getFirst("Access-Control-Request-Private-Network"));
            addCorsHeaders(exchange.getResponseHeaders(), origin, privateNetworkRequested);
            if (!ENDPOINT_PATH.equals(exchange.getRequestURI().getPath())) {
                sendResponse(exchange, 404);
                return;
            }
            if ("OPTIONS".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendResponse(exchange, 204);
                return;
            }
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendResponse(exchange, 405);
                return;
            }

            String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
            if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json")) {
                sendResponse(exchange, 415);
                return;
            }

            byte[] body = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
            if (body.length > MAX_BODY_BYTES) {
                sendResponse(exchange, 413);
                return;
            }

            JsonNode root;
            try {
                root = objectMapper.readTree(body);
            } catch (JsonProcessingException e) {
                sendResponse(exchange, 400);
                return;
            }
            if (root == null || !root.isObject() || root.size() != 2
                    || !root.has("browserId") || !root.get("browserId").isTextual()
                    || !root.has("domain") || !root.get("domain").isTextual()) {
                sendResponse(exchange, 400);
                return;
            }

            String browserId = root.get("browserId").asText();
            if (!SUPPORTED_BROWSER_IDS.contains(browserId)) {
                sendResponse(exchange, 400);
                return;
            }
            String submittedDomain = root.get("domain").asText();
            if (submittedDomain.isEmpty()) {
                if (latestDomains.remove(browserId) != null) {
                    log.info("Browser domain cache cleared (profile={})", browserId);
                }
                sendResponse(exchange, 204);
                return;
            }
            String normalizedDomain = normalizeDomain(submittedDomain);
            if (normalizedDomain == null) {
                sendResponse(exchange, 400);
                return;
            }

            DomainSnapshot previous = latestDomains.put(browserId,
                    new DomainSnapshot(normalizedDomain, System.currentTimeMillis()));
            if (previous == null || !previous.domain().equals(normalizedDomain)) {
                log.info("Browser domain received (profile={})", browserId);
            }
            sendResponse(exchange, 204);
        } finally {
            exchange.close();
        }
    }

    private static void addCorsHeaders(Headers headers, String origin, boolean privateNetworkRequested) {
        headers.set("Access-Control-Allow-Origin", origin);
        headers.set("Access-Control-Allow-Methods", "POST, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Content-Type");
        headers.set("Access-Control-Max-Age", "600");
        headers.set("Vary", "Origin");
        if (privateNetworkRequested) {
            headers.set("Access-Control-Allow-Private-Network", "true");
        }
    }

    private static String normalizeDomain(String input) {
        String candidate = input.trim();
        if (candidate.isEmpty() || candidate.length() > 254
                || candidate.contains("://") || candidate.contains("/")
                || candidate.contains("?") || candidate.contains("#")
                || candidate.contains(":")) {
            return null;
        }
        if (candidate.endsWith(".")) {
            candidate = candidate.substring(0, candidate.length() - 1);
        }

        final String ascii;
        try {
            ascii = IDN.toASCII(candidate, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (ascii.isEmpty() || ascii.length() > 253) {
            return null;
        }
        for (String label : ascii.split("\\.", -1)) {
            if (label.isEmpty() || label.length() > 63
                    || !label.matches("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")) {
                return null;
            }
        }
        return ascii;
    }

    private static void sendResponse(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
    }

    private static ThreadFactory daemonThreadFactory() {
        return runnable -> {
            Thread thread = new Thread(runnable, "parental-coccoc-domain-bridge");
            thread.setDaemon(true);
            return thread;
        };
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            server.stop(0);
            requestExecutor.shutdownNow();
            latestDomains.clear();
        }
    }

    private record DomainSnapshot(String domain, long receivedAtMs) {
    }
}
