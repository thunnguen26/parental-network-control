package com.parental.client.idle;

import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.parental.client.power.PowerCommandExecutor;
import com.parental.common.protocol.ActionType;
import com.parental.common.protocol.IdleState;
import com.parental.common.protocol.payload.IdleStatusPayload;

/** Locally evaluates idle thresholds only after the Server enables the policy. */
public final class ClientIdlePolicyController implements AutoCloseable {

    static final long YELLOW_AFTER_MS = 5_000;
    static final long RED_AFTER_MS = 10_000;
    static final long LOCK_AFTER_MS = 15_000;
    static final long POLL_INTERVAL_MS = 250;

    private static final Logger log = LoggerFactory.getLogger(ClientIdlePolicyController.class);

    private final IdleTimeProvider idleTimeProvider;
    private final PowerCommandExecutor powerCommandExecutor;
    private final IdleWarningPresenter warningPresenter;
    private final Consumer<IdleStatusPayload> statusSender;
    private final ScheduledExecutorService scheduler;

    private ScheduledFuture<?> pollingTask;
    private boolean enabled;
    private boolean closed;
    private boolean lockAttempted;
    private long idleBaselineMs;
    private long lastObservedIdleMs;
    private IdleState currentState = IdleState.DISABLED;

    public ClientIdlePolicyController(IdleTimeProvider idleTimeProvider,
                                      PowerCommandExecutor powerCommandExecutor,
                                      IdleWarningPresenter warningPresenter,
                                      Consumer<IdleStatusPayload> statusSender) {
        this.idleTimeProvider = Objects.requireNonNull(idleTimeProvider, "idleTimeProvider");
        this.powerCommandExecutor = Objects.requireNonNull(powerCommandExecutor, "powerCommandExecutor");
        this.warningPresenter = Objects.requireNonNull(warningPresenter, "warningPresenter");
        this.statusSender = Objects.requireNonNull(statusSender, "statusSender");
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "parental-client-idle-policy");
            thread.setDaemon(true);
            return thread;
        };
        scheduler = Executors.newSingleThreadScheduledExecutor(factory);
    }

    public synchronized void setEnabled(boolean shouldEnable) {
        if (closed) {
            log.warn("Ignoring idle policy update after controller is closed");
            return;
        }
        if (!shouldEnable) {
            stopPolling();
            enabled = false;
            lockAttempted = false;
            transitionTo(IdleState.DISABLED, true);
            return;
        }
        if (enabled) {
            pollSafely(true);
            return;
        }
        try {
            long nowIdle = idleTimeProvider.getIdleMillis();
            idleBaselineMs = nowIdle;
            lastObservedIdleMs = nowIdle;
            lockAttempted = false;
            enabled = true;
            transitionTo(IdleState.ACTIVE, true);
            pollingTask = scheduler.scheduleAtFixedRate(
                    () -> pollSafely(false), 0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);
        } catch (IdleTimeUnavailableException e) {
            log.warn("Idle policy unavailable: {}", e.getMessage());
            enabled = false;
            transitionTo(IdleState.UNSUPPORTED, true);
        }
    }

    synchronized void pollNow() {
        pollSafely(false);
    }

    private synchronized void pollSafely(boolean forcePublish) {
        if (!enabled || closed) {
            return;
        }
        final long idleMillis;
        try {
            idleMillis = idleTimeProvider.getIdleMillis();
        } catch (IdleTimeUnavailableException e) {
            log.warn("Stopping idle policy because input activity is unavailable: {}", e.getMessage());
            stopPolling();
            enabled = false;
            transitionTo(IdleState.UNSUPPORTED, true);
            return;
        }

        if (idleMillis < lastObservedIdleMs) {
            idleBaselineMs = idleMillis;
            lastObservedIdleMs = idleMillis;
            lockAttempted = false;
            transitionTo(IdleState.ACTIVE, forcePublish);
            return;
        }
        lastObservedIdleMs = idleMillis;
        if (lockAttempted) {
            transitionTo(currentState, forcePublish);
            return;
        }

        long idleSinceEnabled = Math.max(0, idleMillis - idleBaselineMs);
        if (idleSinceEnabled >= LOCK_AFTER_MS && !lockAttempted) {
            lockAttempted = true;
            PowerCommandExecutor.Result result = powerCommandExecutor.execute(ActionType.LOCK_SESSION);
            IdleState state = result != null && result.accepted()
                    ? IdleState.LOCKED : IdleState.LOCK_FAILED;
            log.info("Idle lock threshold reached; result={}", state);
            transitionTo(state, true);
            return;
        }

        IdleState nextState = idleSinceEnabled >= RED_AFTER_MS
                ? IdleState.WARNING_RED
                : idleSinceEnabled >= YELLOW_AFTER_MS
                        ? IdleState.WARNING_YELLOW
                        : IdleState.ACTIVE;
        transitionTo(nextState, forcePublish);
    }

    private void transitionTo(IdleState nextState, boolean forcePublish) {
        if (!forcePublish && nextState == currentState) {
            return;
        }
        currentState = nextState;
        try {
            warningPresenter.show(nextState);
        } catch (RuntimeException e) {
            log.warn("Could not present idle state {}: {}", nextState, e.getMessage());
        }
        try {
            statusSender.accept(new IdleStatusPayload(nextState));
        } catch (RuntimeException e) {
            log.warn("Could not report idle state {} to Server: {}", nextState, e.getMessage());
        }
    }

    private void stopPolling() {
        ScheduledFuture<?> task = pollingTask;
        pollingTask = null;
        if (task != null) {
            task.cancel(false);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        enabled = false;
        stopPolling();
        scheduler.shutdownNow();
        try {
            warningPresenter.show(IdleState.DISABLED);
        } catch (RuntimeException e) {
            log.warn("Could not hide idle warning during shutdown: {}", e.getMessage());
        }
    }
}
