package com.parental.server.monitor;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.parental.common.protocol.payload.ActivityReportPayload;

/**
 * Bộ luật xác định cho cảnh báo CHỈ-GIÁM-SÁT (MONITOR-ONLY).
 *
 * <p><b>Ranh giới an toàn:</b></p>
 * <ul>
 *   <li>Chỉ ghi cảnh báo/bằng chứng trên Server. Không có tham chiếu tới
 *       {@code ClientSession}, {@code COMMAND}, {@code CONFIG_SYNC}, hosts hay
 *       firewall — không thể gửi lệnh/chặn/pause/khóa máy từ lớp này.</li>
 *   <li>Nguồn dữ liệu là {@code ACTIVITY_REPORT} hiện có (snapshot foreground
 *       mỗi ~5 giây). Vì vậy chỉ khẳng định điều quan sát được: "đổi
 *       foreground", "domain active thay đổi", "app không còn foreground ở
 *       snapshot sau". KHÔNG bao giờ nói app đã đóng hoặc tab mới được tạo.</li>
 *   <li>Loại cảnh báo cần telemetry chưa có (process start/exit, tab
 *       lifecycle) bị bỏ qua vì {@link MonitorAlertType#isSupported()} false.</li>
 *   <li>Ngoài lịch hoặc OFF: không đánh giá luật, không gọi AI.</li>
 *   <li>Không log giá trị app/domain; bằng chứng đã giảm định danh.</li>
 * </ul>
 */
public class MonitorRuleEngine {

    private static final Logger log = LoggerFactory.getLogger(MonitorRuleEngine.class);

    /** Chu kỳ dọn bằng chứng hết hạn mặc định (giây). */
    static final long DEFAULT_PURGE_INTERVAL_SECONDS = 3600;

    private final MonitorDao dao;
    private final Clock clock;

    private volatile MonitorProfile profile;
    private volatile Set<MonitorAlertType> enabledTypes =
            EnumSet.copyOf(MonitorDao.defaultEnabledTypes());
    private volatile Set<String> enabledClients = new LinkedHashSet<>();
    private volatile Set<String> watchlist = new LinkedHashSet<>();
    private volatile MonitorAiAdvisor aiAdvisor = new MonitorAiAdvisor.Disabled();

    private final Map<String, Observation> previous = new ConcurrentHashMap<>();
    private final Map<String, Instant> cooldownUntil = new ConcurrentHashMap<>();
    private final Map<String, Deque<Instant>> transitions = new ConcurrentHashMap<>();

    /**
     * Người nghe sự kiện "cảnh báo vừa lưu thành công" (chỉ giao diện Server
     * đăng ký để tự làm mới bảng). Không phải kênh gửi dữ liệu tới Client.
     */
    private final List<java.util.function.Consumer<MonitorAlert>> alertListeners =
            new CopyOnWriteArrayList<>();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private ScheduledExecutorService purgeScheduler;
    private volatile long purgeIntervalSeconds = DEFAULT_PURGE_INTERVAL_SECONDS;

    /** Snapshot đã giảm định danh: chỉ process basename + hostname. */
    record Observation(String process, String domain, Instant observedAt) {
    }

    public MonitorRuleEngine(MonitorDao dao) {
        this(dao, Clock.systemDefaultZone());
    }

    public MonitorRuleEngine(MonitorDao dao, Clock clock) {
        this.dao = java.util.Objects.requireNonNull(dao, "dao must not be null");
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
        this.profile = dao.loadProfileForStartup();
    }

    // ------------------------------------------------------------------
    // Sự kiện cảnh báo mới (dùng cho giao diện tự cập nhật)
    // ------------------------------------------------------------------

    public void addAlertListener(java.util.function.Consumer<MonitorAlert> listener) {
        if (listener != null) {
            alertListeners.add(listener);
        }
    }

    public void removeAlertListener(java.util.function.Consumer<MonitorAlert> listener) {
        if (listener != null) {
            alertListeners.remove(listener);
        }
    }

    /** Thông báo sau khi cảnh báo đã ghi thành công. Lỗi listener bị nuốt. */
    private void fireAlertSaved(MonitorAlert alert) {
        if (alert == null) {
            return;
        }
        for (java.util.function.Consumer<MonitorAlert> listener : alertListeners) {
            try {
                listener.accept(alert);
            } catch (RuntimeException e) {
                log.warn("Monitor alert listener failed: {}", e.getClass().getSimpleName());
            }
        }
    }

    // ------------------------------------------------------------------
    // Vòng đời
    // ------------------------------------------------------------------

    /** Nạp lại cấu hình/lựa chọn sau khi người quản lý lưu trên Dashboard. */
    public synchronized void reloadConfig() {
        this.profile = dao.loadProfile();
        this.enabledTypes = EnumSet.copyOf(dao.loadEnabledAlertTypes());
        this.enabledClients = new LinkedHashSet<>(dao.loadEnabledClientIds());
        this.watchlist = new LinkedHashSet<>(dao.loadWatchlist());
    }

    /** Bật job dọn bằng chứng hết hạn (idempotent). */
    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        purgeScheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "parental-monitor-retention");
            thread.setDaemon(true);
            return thread;
        });
        purgeScheduler.scheduleWithFixedDelay(() -> {
            try {
                dao.purgeExpired(clock.instant());
            } catch (RuntimeException e) {
                log.warn("Monitor retention purge failed: {}", e.getMessage());
            }
        }, purgeIntervalSeconds, purgeIntervalSeconds, TimeUnit.SECONDS);
    }

    public synchronized void stop() {
        running.set(false);
        if (purgeScheduler != null) {
            purgeScheduler.shutdownNow();
            purgeScheduler = null;
        }
    }

    /** Chu kỳ dọn (giây) — test đặt nhỏ; gọi trước {@link #start()}. */
    public void setPurgeIntervalSeconds(long seconds) {
        this.purgeIntervalSeconds = Math.max(1, seconds);
    }

    public void setAiAdvisor(MonitorAiAdvisor advisor) {
        this.aiAdvisor = advisor == null ? new MonitorAiAdvisor.Disabled() : advisor;
    }

    public MonitorProfile profile() {
        return profile;
    }

    public Set<MonitorAlertType> enabledTypes() {
        return EnumSet.copyOf(enabledTypes);
    }

    public Set<String> enabledClients() {
        return new LinkedHashSet<>(enabledClients);
    }

    /** Trạng thái hoạt động hiện tại theo đồng hồ engine. */
    public boolean isActive() {
        return profile.isActive(clock.instant());
    }

    // ------------------------------------------------------------------
    // Đánh giá
    // ------------------------------------------------------------------

    /**
     * Đánh giá một snapshot hoạt động. Chạy trên handler thread của Server nên
     * phải nhanh và không bao giờ ném ra ngoài.
     */
    public void onActivityReport(String clientId, ActivityReportPayload payload) {
        if (clientId == null || clientId.isBlank() || payload == null) {
            return;
        }
        Instant now = clock.instant();
        if (!profile.isActive(now)) {
            // OFF/ngoài lịch: dừng đánh giá và xóa baseline để lần bật sau
            // snapshot đầu tiên là mốc, không tạo cảnh báo giả.
            previous.remove(clientId);
            transitions.remove(clientId);
            return;
        }
        if (!enabledClients.contains(clientId)) {
            return;
        }

        String process = MonitorValues.sanitizeProcessName(payload.activeProcessName());
        String domain = MonitorValues.sanitizeHost(payload.activeUrlOrDomain());
        Observation current = new Observation(process, domain, now);
        Observation prior = previous.put(clientId, current);
        if (prior == null) {
            return; // lần đầu chỉ lập mốc, không kết luận
        }
        boolean processChanged = !prior.process().equals(process);
        boolean domainChanged = !prior.domain().equals(domain);
        if (!processChanged && !domainChanged) {
            return;
        }

        if (processChanged && !prior.process().isEmpty()) {
            emit(clientId, MonitorAlertType.APP_LEFT_FOREGROUND,
                    prior.process(), process,
                    "R2_APP_LEFT_FOREGROUND", "OK",
                    "Ứng dụng " + prior.process()
                            + " không còn foreground ở snapshot sau (snapshot kế tiếp: "
                            + (process.isEmpty() ? "không xác định" : process) + ")",
                    prior.process() + "->" + process, now);
        }
        if (processChanged) {
            emit(clientId, MonitorAlertType.FOREGROUND_APP_CHANGED,
                    prior.process(), process,
                    "R1_APP_CHANGED", "OK",
                    "Ứng dụng foreground đổi từ "
                            + (prior.process().isEmpty() ? "không xác định" : prior.process())
                            + " sang " + (process.isEmpty() ? "không xác định" : process),
                    prior.process() + "->" + process, now);
        }
        if (domainChanged && !prior.domain().isEmpty() && !domain.isEmpty()) {
            emit(clientId, MonitorAlertType.DOMAIN_OBSERVED_CHANGED,
                    prior.domain(), domain,
                    "R3_DOMAIN_CHANGED", "OK",
                    "Domain active đổi từ " + prior.domain() + " sang " + domain,
                    prior.domain() + "->" + domain, now);
        }
        if (!domain.isEmpty() && !domain.equals(prior.domain())
                && MonitorValues.matchesWatchlist(domain, watchlist)) {
            emit(clientId, MonitorAlertType.DOMAIN_WATCHLIST_MATCH,
                    prior.domain(), domain,
                    "R4_DOMAIN_WATCHLIST", "OK",
                    "Domain active " + domain
                            + " khớp danh sách cần xem do quản trị viên cấu hình",
                    domain, now);
        }

        if (processChanged || domainChanged) {
            recordTransition(clientId, now);
        }
    }

    /**
     * Ghi nhận thiếu dữ liệu khi client offline. Đây là cảnh báo CHẤT LƯỢNG
     * DỮ LIỆU, không phải hành vi: "không đủ dữ liệu", không phải "không hoạt
     * động" và không phải vi phạm.
     */
    public void onClientOffline(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return;
        }
        Instant now = clock.instant();
        previous.remove(clientId);
        transitions.remove(clientId);
        if (!profile.isActive(now) || !enabledClients.contains(clientId)) {
            return;
        }
        emit(clientId, MonitorAlertType.CLIENT_GAP, null, null,
                "R5_CLIENT_GAP", "GAP",
                "Thiết bị offline — không đủ dữ liệu để đánh giá hoạt động",
                "offline", now);
    }

    private void recordTransition(String clientId, Instant now) {
        Deque<Instant> times = transitions.computeIfAbsent(clientId,
                key -> new ArrayDeque<>());
        synchronized (times) {
            times.addLast(now);
            Instant cutoff = now.minusSeconds(profile.patternWindowSeconds());
            while (!times.isEmpty() && times.peekFirst().isBefore(cutoff)) {
                times.removeFirst();
            }
            int count = times.size();
            if (count >= profile.patternSwitchThreshold()) {
                emit(clientId, MonitorAlertType.PATTERN_FOREGROUND_SWITCH_REPEAT,
                        null, null, "R6_PATTERN_SWITCH", "DEGRADED",
                        "Ghi nhận " + count + " lần đổi ứng dụng/domain trong "
                                + profile.patternWindowSeconds()
                                + " giây (ngưỡng " + profile.patternSwitchThreshold()
                                + ", giá trị tạm thời do quản trị viên chỉnh)",
                        "pattern", now);
            }
        }
    }

    // ------------------------------------------------------------------
    // Ghi cảnh báo
    // ------------------------------------------------------------------

    private MonitorAlert emit(String clientId, MonitorAlertType type,
                              String previousValue, String currentValue,
                              String ruleId, String quality, String summary,
                              String detailKey, Instant now) {
        if (!type.isSupported() || !enabledTypes.contains(type)) {
            return null;
        }
        String cooldownKey = type.name() + "|" + clientId + "|" + detailKey;
        Instant until = cooldownUntil.get(cooldownKey);
        if (until != null && now.isBefore(until)) {
            return null;
        }
        cooldownUntil.put(cooldownKey, now.plusSeconds(profile.cooldownSeconds()));

        String finalSummary = summary;
        if (profile.aiEnabled() && aiAdvisor.isConfigured()) {
            try {
                Optional<String> ai = aiAdvisor.summarize(
                        new MonitorAiAdvisor.SummaryRequest(clientId, type, 1,
                                profile.patternWindowSeconds(), quality));
                if (ai.isPresent() && !ai.get().isBlank()) {
                    finalSummary = summary + " | Tóm tắt: " + ai.get().trim();
                }
            } catch (RuntimeException e) {
                // AI lỗi/timeout không được làm mất cảnh báo do luật tạo.
                log.warn("Monitor AI advisor failed (rule alert kept): {}",
                        e.getClass().getSimpleName());
            }
        }

        MonitorAlert alert = MonitorAlert.create(clientId, type, previousValue,
                currentValue, "activity_report", ruleId, quality, finalSummary, now, now);
        MonitorAlert saved = dao.insertAlert(alert);
        if (saved == null) {
            log.warn("Monitor alert not persisted for rule {}", ruleId);
        } else {
            fireAlertSaved(saved);
        }
        return saved;
    }
}
