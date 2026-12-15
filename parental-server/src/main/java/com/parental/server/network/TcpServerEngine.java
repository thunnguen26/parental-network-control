package com.parental.server.network;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.parental.common.protocol.BaseMessage;
import com.parental.common.protocol.IdleState;
import com.parental.common.protocol.JsonProtocolParser;
import com.parental.common.protocol.MessageType;
import com.parental.common.protocol.payload.IdlePolicyPayload;
import com.parental.common.protocol.payload.IdleStatusPayload;
import com.parental.common.protocol.payload.MonitorStatusPayload;
import com.parental.common.protocol.payload.UnpairPayload;
import com.parental.server.db.ActivityDao;
import com.parental.server.db.BlockedDomainDao;
import com.parental.server.db.ClientDao;
import com.parental.server.db.CommandLogDao;
import com.parental.server.db.DatabaseManager;
import com.parental.server.db.MetricsDao;
import com.parental.server.db.PairingDao;
import com.parental.server.db.RuleDao;
import com.parental.server.monitor.MonitorDao;
import com.parental.server.monitor.MonitorRuleEngine;
import com.parental.server.monitor.ai.DpapiGeminiKeyStore;
import com.parental.server.monitor.ai.GeminiApi;
import com.parental.server.monitor.ai.GeminiKeyStore;
import com.parental.server.monitor.ai.GeminiMonitorAiAdvisor;
import com.parental.server.monitor.ai.HttpGeminiApi;
import com.parental.server.rules.RuleEvaluationEngine;

/**
 * TCP Server Engine: lắng nghe {@code ServerSocket} trên background thread,
 * nhận connection và giao cho thread pool ({@link ExecutorService}).
 *
 * <p>Mặc định chạy trên cổng {@value #DEFAULT_PORT}. Hỗ trợ graceful shutdown
 * qua {@link #stop()}. Dead-session (quá lâu không HEARTBEAT) được quét định
 * kỳ bởi scheduled sweeper.</p>
 */
public class TcpServerEngine {

    public static final int DEFAULT_PORT = 8888;

    private static final Logger log = LoggerFactory.getLogger(TcpServerEngine.class);
    private static final int BACKLOG = 50;

    private final int port;
    private final int poolSize;
    private final long heartbeatTimeoutSeconds;
    private final ClientSessionManager sessionManager = new ClientSessionManager();
    private final JsonProtocolParser parser = new JsonProtocolParser();
    private final AtomicBoolean running = new AtomicBoolean(false);
    /** Per-Client runtime policy; deliberately resets to OFF when Server restarts. */
    private final Set<String> idlePolicyEnabledClientIds = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, IdleStatusPayload> idleStatuses = new ConcurrentHashMap<>();
    private final ClientConnectionListener idlePolicyListener = new ClientConnectionListener() {
        @Override
        public void onClientConnected(ClientSession session) {
            sendIdlePolicy(session);
        }

        @Override
        public void onClientDisconnected(String clientId, DisconnectReason reason) {
            idleStatuses.remove(clientId);
        }

        @Override
        public void onIdleStatus(ClientSession session, IdleStatusPayload status) {
            if (idlePolicyEnabledClientIds.contains(session.getClientId())
                    || status.state() == IdleState.DISABLED) {
                idleStatuses.put(session.getClientId(), status);
            } else {
                log.warn("[{}] Ignoring idle status while policy is disabled: {}",
                        session.getClientId(), status.state());
            }
        }
    };

    /** DB layer (Task 4.1) — nullable: null = chạy không database. */
    private final DatabaseManager databaseManager;
    private ClientDao clientDao;
    private MetricsDao metricsDao;
    private CommandLogDao commandLogDao;
    private RuleDao ruleDao;
    /** Ghép đôi (Device Pairing) — null khi chạy không database. */
    private PairingDao pairingDao;
    /** Nhật ký hoạt động (Activity Monitoring) — null khi chạy không database. */
    private ActivityDao activityDao;
    /** Quản lý danh sách tên miền bị chặn (Blacklist) — null khi chạy không DB. */
    private BlockedDomainDao blockedDomainDao;

    /** Rule Engine (Task 4.2) — null khi chạy không database. */
    private RuleEvaluationEngine ruleEvaluationEngine;

    /** Cảnh báo CHỈ-GIÁM-SÁT — null khi chạy không database. */
    private MonitorDao monitorDao;
    private MonitorRuleEngine monitorRuleEngine;
    /** Gemini chỉ là tùy chọn AI; key lưu bằng DPAPI, không gửi xuống Client. */
    private GeminiApi geminiApi;
    private GeminiKeyStore geminiKeyStore;

    /** Trạng thái giám sát đã phát gần nhất (null = chưa phát lần nào). */
    private volatile Boolean lastBroadcastMonitorActive;

    /** Chu kỳ quét Rule Engine (giây) — cấu hình được qua setter, mặc định 30s. */
    private volatile long ruleScanIntervalSeconds = 30;

    private ServerSocket serverSocket;
    private ExecutorService handlerPool;
    private java.util.concurrent.ScheduledExecutorService sweeper;

    public TcpServerEngine() {
        this(DEFAULT_PORT);
    }

    public TcpServerEngine(int port) {
        this(port, Math.max(4, Runtime.getRuntime().availableProcessors() * 2), 30);
    }

    /**
     * Constructor tiện lợi cho ứng dụng thật (ServerApp): cấu hình pool/
     * heartbeat mặc định KÈM {@link DatabaseManager} — đảm bảo mọi DAO
     * ({@link ClientDao}, {@link MetricsDao}, {@link RuleDao}...) được khởi
     * tạo, Dashboard không bao giờ nhận DAO null.
     */
    public TcpServerEngine(int port, DatabaseManager databaseManager) {
        this(port, Math.max(4, Runtime.getRuntime().availableProcessors() * 2), 30,
                databaseManager);
    }

    public TcpServerEngine(int port, int poolSize, long heartbeatTimeoutSeconds) {
        this(port, poolSize, heartbeatTimeoutSeconds, null);
    }

    /**
     * Constructor đầy đủ (Task 4.1): gắn {@link DatabaseManager} để mọi sự
     * kiện (handshake/metrics/ACK/disconnect) được ghi vào SQLite. Truyền
     * {@code null} để chạy không DB (một số test cũ không đụng database).
     */
    public TcpServerEngine(int port, int poolSize, long heartbeatTimeoutSeconds,
                           DatabaseManager databaseManager) {
        this.port = port;
        this.poolSize = poolSize;
        this.heartbeatTimeoutSeconds = heartbeatTimeoutSeconds;
        this.databaseManager = databaseManager;
        sessionManager.addConnectionListener(idlePolicyListener);
        if (databaseManager != null) {
            this.clientDao = new ClientDao(databaseManager);
            this.metricsDao = new MetricsDao(databaseManager);
            this.commandLogDao = new CommandLogDao(databaseManager);
            this.ruleDao = new RuleDao(databaseManager);
            this.pairingDao = new PairingDao(databaseManager);
            this.activityDao = new ActivityDao(databaseManager);
            this.blockedDomainDao = new BlockedDomainDao(databaseManager);
            // MONITOR-ONLY: mặc định OFF mỗi lần Server khởi động mới —
            // trạng thái bật tay KHÔNG được khôi phục âm thầm sau restart.
            this.monitorDao = new MonitorDao(databaseManager);
            this.monitorRuleEngine = new MonitorRuleEngine(monitorDao);
            monitorDao.saveProfile(monitorRuleEngine.profile());
            monitorRuleEngine.reloadConfig();

            // AI tắt mặc định. Chỉ gọi Gemini khi quản trị viên bật AI, đã lưu
            // key bằng DPAPI, đang trong thời gian giám sát và luật đã khớp.
            this.geminiApi = new HttpGeminiApi();
            this.geminiKeyStore = new DpapiGeminiKeyStore();
            this.monitorRuleEngine.setAiAdvisor(new GeminiMonitorAiAdvisor(
                    geminiApi, geminiKeyStore, () -> new GeminiMonitorAiAdvisor.Settings(
                            monitorDao.loadProfile().aiEnabled(),
                            monitorDao.loadAiSettings().model())));
        }
    }

    /**
     * Đặt chu kỳ quét của Rule Engine (giây, mặc định 30s). Gọi TRƯỚC
     * {@link #start()}; nếu server đang chạy thì Rule Engine được thay thế
     * bằng engine mới với chu kỳ mới (restart trong suốt).
     */
    public synchronized void setRuleScanIntervalSeconds(long scanIntervalSeconds) {
        this.ruleScanIntervalSeconds = Math.max(1, scanIntervalSeconds);
        if (ruleEvaluationEngine != null) {
            ruleEvaluationEngine.stop();
            ruleEvaluationEngine = new RuleEvaluationEngine(sessionManager,
                    ruleDao, metricsDao, commandLogDao, ruleScanIntervalSeconds);
            if (isRunning()) {
                ruleEvaluationEngine.start();
            }
        }
    }

    /** Mở cổng lắng nghe và khởi động accept loop trên background thread. */
    public synchronized void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(port), BACKLOG);

        handlerPool = Executors.newFixedThreadPool(poolSize, namedThreadFactory("parental-client-handler"));
        sweeper = Executors.newSingleThreadScheduledExecutor(namedThreadFactory("parental-session-sweeper"));
        long sweepPeriod = Math.max(1, heartbeatTimeoutSeconds / 2);
        sweeper.scheduleAtFixedRate(this::maintenance, Math.max(1, heartbeatTimeoutSeconds),
                Math.min(sweepPeriod, 30), TimeUnit.SECONDS);

        if (databaseManager != null) {
            // Task 4.2: Rule Engine tự phát COMMAND khi client vi phạm hạn mức
            // (khởi tạo muộn ở start() để kịp áp dụng chu kỳ quét từ setter)
            ruleEvaluationEngine = new RuleEvaluationEngine(sessionManager,
                    ruleDao, metricsDao, commandLogDao, ruleScanIntervalSeconds);
            ruleEvaluationEngine.start();

            // MONITOR-ONLY: nạp baseline/lựa chọn và bật job dọn bằng chứng
            // 7 ngày. Engine này không có quyền gửi COMMAND/CONFIG_SYNC.
            monitorRuleEngine.reloadConfig();
            monitorRuleEngine.start();

            // Task 4.1: client OFFLINE khi disconnect (mọi lý do: EOF, sweep,
            // server shutdown — đều đi qua ClientSessionManager callbacks).
            // Đăng ký listener TRƯỚC accept loop để client đầu tiên không lọt.
            sessionManager.addConnectionListener(new ClientConnectionListener() {
                @Override
                public void onClientConnected(ClientSession session) {
                    // Đồng bộ chính sách ngay sau HANDSHAKE: client vừa restart
                    // (hosts bị dọn khi tắt) hoặc cấu hình đổi lúc offline không
                    // còn phải chờ phụ huynh bấm "Lưu" mới nhận lại domain/quota.
                    if (ruleEvaluationEngine != null) {
                        ruleEvaluationEngine.syncConfigToClient(session.getClientId());
                    }
                    // Minh bạch: client biết đang/không giám sát cảnh báo.
                    sendMonitorStatus(session);
                }

                @Override
                public void onClientDisconnected(String clientId, DisconnectReason reason) {
                    clientDao.setStatus(clientId, "OFFLINE");
                    // MONITOR-ONLY: chỉ ghi cảnh báo thiếu dữ liệu (GAP) nếu
                    // tính năng đang bật và thiết bị được chọn. Không có
                    // lệnh nào được gửi.
                    monitorRuleEngine.onClientOffline(clientId);
                }

                @Override
                public void onActivityReport(ClientSession session,
                        com.parental.common.protocol.payload.ActivityReportPayload activity) {
                    monitorRuleEngine.onActivityReport(session.getClientId(), activity);
                }
            });
        }

        Thread acceptor = new Thread(this::acceptLoop, "parental-server-acceptor");
        acceptor.setDaemon(true);
        acceptor.start();

        log.info("TcpServerEngine started on port {} (pool size {}, heartbeat timeout {}s)",
                getPort(), poolSize, heartbeatTimeoutSeconds);
    }

    /**
     * Graceful shutdown (Task 2.3): đóng listener → dừng sweeper → chủ động
     * đóng TOÀN BỘ client socket (reason SERVER_SHUTDOWN, fire callback
     * {@code onClientDisconnected}) → shutdown executor với
     * {@code awaitTermination} có timeout → shutdownNow khi vượt hạn. Thứ tự
     * đóng session TRƯỚC khi await pool là bắt buộc: handler threads đang
     * block trong {@code readLine()} chỉ thoát được khi socket của chúng bị
     * đóng — await trước đó sẽ luôn chờ đủ 5s.
     */
    public synchronized void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        try {
            serverSocket.close();
        } catch (IOException e) {
            log.debug("ServerSocket close ignored: {}", e.getMessage());
        }
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
        // Task 4.2: tắt Rule Engine TRƯỚC khi đóng session — tránh nó gửi
        // COMMAND xuống phiên đang bị đóng trong graceful shutdown.
        if (ruleEvaluationEngine != null) {
            ruleEvaluationEngine.stop();
        }
        if (monitorRuleEngine != null) {
            monitorRuleEngine.stop();
        }
        // Đóng toàn bộ phiên TRƯỚC để đánh thức handler threads đang block trong readLine().
        sessionManager.closeAll(DisconnectReason.SERVER_SHUTDOWN);
        if (handlerPool != null) {
            handlerPool.shutdown();
            try {
                if (!handlerPool.awaitTermination(5, TimeUnit.SECONDS)) {
                    log.warn("Handler pool did not terminate in 5s — forcing shutdownNow");
                    handlerPool.shutdownNow();
                }
            } catch (InterruptedException e) {
                handlerPool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        log.info("TcpServerEngine stopped");
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket socket = serverSocket.accept();
                socket.setTcpNoDelay(true);
                handlerPool.execute(new ClientHandler(socket, sessionManager, parser,
                        clientDao, metricsDao, commandLogDao, pairingDao, activityDao));
            } catch (IOException e) {
                if (running.get()) {
                    log.error("Accept loop I/O error: {}", e.getMessage());
                }
            }
        }
        log.info("Acceptor thread exited");
    }

    private void maintenance() {
        sessionManager.sweepDeadSessions(heartbeatTimeoutSeconds);
        checkMonitorStateChange();
    }

    private void checkMonitorStateChange() {
        if (monitorRuleEngine == null) {
            return;
        }
        boolean active = monitorRuleEngine.isActive();
        Boolean last = lastBroadcastMonitorActive;
        if (last == null || last != active) {
            publishMonitorStatus();
        }
    }

    /**
     * Phát trạng thái giám sát hiện tại cho mọi client ONLINE (PROTOCOL.md
     * Mục 3.12). Chỉ là trạng thái minh bạch, KHÔNG chứa bằng chứng/cảnh báo.
     */
    public void publishMonitorStatus() {
        if (monitorRuleEngine == null) {
            return;
        }
        boolean active = monitorRuleEngine.isActive();
        sessionManager.broadcast(BaseMessage.of(MessageType.MONITOR_STATUS, SERVER_ID,
                monitorStatusPayload(active)));
        lastBroadcastMonitorActive = active;
    }

    private void sendMonitorStatus(ClientSession session) {
        if (monitorRuleEngine == null || session == null) {
            return;
        }
        session.send(BaseMessage.of(MessageType.MONITOR_STATUS, SERVER_ID,
                monitorStatusPayload(monitorRuleEngine.isActive())));
    }

    private MonitorStatusPayload monitorStatusPayload(boolean active) {
        return new MonitorStatusPayload(active,
                monitorRuleEngine.profile().mode().name(),
                monitorRuleEngine.profile().describeSchedule());
    }

    /**
     * Enables/disables the idle-lock policy for one managed Client. The choice
     * is in-memory only and defaults OFF after a Server restart.
     */
    public boolean setIdlePolicyEnabled(String clientId, boolean enabled) {
        if (clientId == null || clientId.isBlank()) {
            return false;
        }
        if (enabled) {
            idlePolicyEnabledClientIds.add(clientId);
            idleStatuses.remove(clientId);
        } else {
            idlePolicyEnabledClientIds.remove(clientId);
            idleStatuses.put(clientId, new IdleStatusPayload(IdleState.DISABLED));
        }
        ClientSession session = sessionManager.get(clientId);
        if (session != null) {
            sendIdlePolicy(session);
        }
        return true;
    }

    public boolean isIdlePolicyEnabled(String clientId) {
        return clientId != null && idlePolicyEnabledClientIds.contains(clientId);
    }

    /** Latest transient idle status; null means enabled but no Client report yet. */
    public IdleStatusPayload getIdleStatus(String clientId) {
        return clientId == null ? null : idleStatuses.get(clientId);
    }

    private void sendIdlePolicy(ClientSession session) {
        boolean enabled = idlePolicyEnabledClientIds.contains(session.getClientId());
        if (!session.send(BaseMessage.of(MessageType.IDLE_POLICY, SERVER_ID,
                new IdlePolicyPayload(enabled)))) {
            log.warn("[{}] Could not send IDLE_POLICY (enabled={}); state will be resent on reconnect",
                    session.getClientId(), enabled);
        }
    }

    /** Cổng thực tế đang lắng nghe (hữu ích khi khởi tạo với port 0). */
    public int getPort() {
        return serverSocket != null && serverSocket.isBound() ? serverSocket.getLocalPort() : port;
    }

    public ClientSessionManager getSessionManager() {
        return sessionManager;
    }

    /**
     * Alias rõ ràng để show remote screen dialog — trùng với
     * {@link #getSessionManager()}.</p>
     */
    public ClientSessionManager getClientSessionManager() {
        return sessionManager;
    }

    /** DAO lưu thông tin client (null nếu engine chạy không DB). */
    public ClientDao getClientDao() {
        return clientDao;
    }

    /** DAO lưu metrics (null nếu engine chạy không DB). */
    public MetricsDao getMetricsDao() {
        return metricsDao;
    }

    /** DAO log lệnh (null nếu engine chạy không DB). */
    public CommandLogDao getCommandLogDao() {
        return commandLogDao;
    }

    /** DAO cấu hình hạn mức (null nếu engine chạy không DB). */
    public RuleDao getRuleDao() {
        return ruleDao;
    }

    /** DAO mã PIN ghép đôi (null nếu engine chạy không DB). */
    public PairingDao getPairingDao() {
        return pairingDao;
    }

    /** DAO nhật ký hoạt động (null nếu engine chạy không DB). */
    public ActivityDao getActivityDao() {
        return activityDao;
    }

    /** DAO danh sách tên miền bị chặn (null nếu engine chạy không DB). */
    public BlockedDomainDao getBlockedDomainDao() {
        return blockedDomainDao;
    }

    /** DAO cấu hình/bằng chứng cảnh báo chỉ-giám-sát (null nếu không DB). */
    public MonitorDao getMonitorDao() {
        return monitorDao;
    }

    /** Bộ luật cảnh báo chỉ-giám-sát (null nếu engine chạy không DB). */
    public MonitorRuleEngine getMonitorRuleEngine() {
        return monitorRuleEngine;
    }

    /** Client Gemini API (null nếu engine chạy không DB). */
    public GeminiApi getGeminiApi() {
        return geminiApi;
    }

    /** Kho key Gemini bảo vệ bằng DPAPI (null nếu engine chạy không DB). */
    public GeminiKeyStore getGeminiKeyStore() {
        return geminiKeyStore;
    }

    /**
     * Đẩy CONFIG_SYNC (kèm danh sách blockedDomains mới nhất từ DB) xuống
     * client đang online (Domain Blacklist Management): GUI gọi ngay sau khi
     * lưu cấu hình. Client offline → không gửi được, trả false.
     *
     * @return {@code true} nếu đẩy thành công
     */
    public boolean pushConfigSync(String clientId) {
        if (ruleEvaluationEngine == null) {
            log.warn("Cannot push CONFIG_SYNC to [{}]: no rule engine (no DB)", clientId);
            return false;
        }
        return ruleEvaluationEngine.syncConfigToClient(clientId);
    }

    /**
     * Thu hồi ghép đôi một client (Delete / Unpair): nếu client đang ONLINE
     * thì gửi gói {@code UNPAIR} (PROTOCOL.md Mục 3.8) kèm lý do rồi chủ động
     * đóng phiên (callback fire kèm reason {@link DisconnectReason#UNPAIRED});
     * nếu OFFLINE thì chỉ bỏ qua bước mạng.
     *
     * @param clientId định danh client bị xóa
     * @param reason   lý do hiển thị trên máy con
     * @return {@code true} nếu đã gửi UNPAIR thành công (client đang online);
     *         {@code false} nếu client offline (vẫn coi là thu hồi xong)
     */
    public boolean unpairClient(String clientId, String reason) {
        if (clientId != null) {
            idlePolicyEnabledClientIds.remove(clientId);
            idleStatuses.remove(clientId);
        }
        ClientSession session = sessionManager.get(clientId);
        if (session == null || session.isClosed()) {
            log.info("Unpair client [{}]: offline — no UNPAIR message needed", clientId);
            return false;
        }
        boolean sent = session.send(BaseMessage.of(MessageType.UNPAIR, SERVER_ID,
                new UnpairPayload(reason != null ? reason : UnpairPayload.DEFAULT_REASON)));
        if (sent) {
            log.info("Unpair client [{}]: UNPAIR sent, closing session now", clientId);
        } else {
            log.warn("Unpair client [{}]: failed to send UNPAIR — closing session anyway", clientId);
        }
        // Đóng phiên NGAY sau khi gửi (hoặc gửi hỏng) — client sees EOF/UNPAIR.
        sessionManager.remove(clientId, DisconnectReason.UNPAIRED);
        return sent;
    }

    /** Định danh của Server trong envelope khi gửi gói xuống client. */
    public static final String SERVER_ID = ClientHandler.SERVER_ID;

    /** Rule Engine tự động thực thi hạn mức (null nếu engine chạy không DB). */
    public RuleEvaluationEngine getRuleEvaluationEngine() {
        return ruleEvaluationEngine;
    }

    public boolean isRunning() {
        return running.get();
    }

    private static ThreadFactory namedThreadFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return task -> {
            Thread thread = new Thread(task, prefix + "-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }
}
