package com.parental.server.gui;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.SwingWorker;
import javax.swing.Timer;

import com.parental.server.monitor.MonitorAlert;

/**
 * Bộ điều phối tự cập nhật bảng cảnh báo gần đây (MONITOR-ONLY).
 *
 * <p><b>Chỉ ĐỌC:</b> lớp này chỉ gọi {@link Supplier} để đọc cảnh báo đã lưu.
 * Không ghi DB, không tạo cảnh báo, không gửi lệnh tới Client.</p>
 *
 * <p><b>Luồng:</b> truy vấn chạy trong {@link SwingWorker} (ngoài EDT), kết quả
 * được đẩy cho {@code sink} trên EDT. Nhiều yêu cầu dồn dập được gộp thành một
 * lần đọc (coalesce) nên refresh UI không nhân bản truy vấn.</p>
 *
 * <p><b>Vòng đời:</b> {@link #start()} bật timer dự phòng và đọc ngay;
 * {@link #stop()} dừng timer và bỏ mọi kết quả về muộn. Khi đã dừng thì
 * {@link #requestRefresh()} không làm gì — không có truy vấn nền sau khi đóng
 * cửa sổ.</p>
 *
 * <p>Hai nguồn kích hoạt: sự kiện "cảnh báo vừa lưu" (listener ở
 * {@code MonitorRuleEngine}) gọi {@link #requestRefresh()}, và timer dự phòng
 * định kỳ để không bỏ lỡ thay đổi khác (ví dụ job dọn cảnh báo hết hạn).</p>
 */
final class MonitorAlertFeed {

    /** Chu kỳ timer dự phòng (ms) — sự kiện vẫn là đường cập nhật chính. */
    static final int DEFAULT_REFRESH_INTERVAL_MS = 5_000;

    private final Supplier<List<MonitorAlert>> source;
    private final Consumer<List<MonitorAlert>> sink;
    private final Timer timer;

    private volatile boolean running;
    private volatile boolean refreshInFlight;
    private volatile boolean refreshQueued;

    MonitorAlertFeed(Supplier<List<MonitorAlert>> source,
                     Consumer<List<MonitorAlert>> sink) {
        this(source, sink, DEFAULT_REFRESH_INTERVAL_MS);
    }

    MonitorAlertFeed(Supplier<List<MonitorAlert>> source,
                     Consumer<List<MonitorAlert>> sink,
                     int refreshIntervalMs) {
        this.source = Objects.requireNonNull(source, "source must not be null");
        this.sink = Objects.requireNonNull(sink, "sink must not be null");
        this.timer = new Timer(Math.max(200, refreshIntervalMs), event -> requestRefresh());
        this.timer.setRepeats(true);
        this.timer.setCoalesce(true);
    }

    /** Bật tự cập nhật và đọc ngay một lần. Idempotent. */
    void start() {
        if (running) {
            return;
        }
        running = true;
        timer.start();
        requestRefresh();
    }

    /** Dừng timer; kết quả đang đọc dở sẽ bị bỏ. Idempotent. */
    void stop() {
        running = false;
        timer.stop();
    }

    boolean isRunning() {
        return running;
    }

    /** Chỉ để test/kiểm tra: timer dự phòng có đang chạy không. */
    boolean isTimerRunning() {
        return timer.isRunning();
    }

    int refreshIntervalMs() {
        return timer.getDelay();
    }

    /**
     * Yêu cầu đọc lại danh sách cảnh báo. Trả false khi đã dừng (không đọc).
     * Truy vấn chạy ngoài EDT; sink nhận kết quả trên EDT.
     */
    boolean requestRefresh() {
        if (!running) {
            return false;
        }
        if (refreshInFlight) {
            refreshQueued = true;
            return true;
        }
        refreshInFlight = true;
        new SwingWorker<List<MonitorAlert>, Void>() {
            @Override
            protected List<MonitorAlert> doInBackground() {
                return source.get();
            }

            @Override
            protected void done() {
                refreshInFlight = false;
                if (!running) {
                    return;
                }
                List<MonitorAlert> alerts;
                try {
                    alerts = get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    // Lỗi đọc DB không được làm sập giao diện.
                    alerts = List.of();
                }
                sink.accept(alerts == null ? List.of() : alerts);
                if (refreshQueued) {
                    refreshQueued = false;
                    requestRefresh();
                }
            }
        }.execute();
        return true;
    }
}
