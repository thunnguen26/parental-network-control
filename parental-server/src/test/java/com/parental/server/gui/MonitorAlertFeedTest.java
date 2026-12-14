package com.parental.server.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.parental.server.monitor.MonitorAlert;
import com.parental.server.monitor.MonitorAlertType;

/**
 * Test {@link MonitorAlertFeed} — tự cập nhật bảng cảnh báo mà KHÔNG cần bấm
 * "Làm mới", truy vấn ngoài EDT, và dừng hẳn khi đóng cửa sổ.
 *
 * <p>Headless: chỉ dùng Timer/SwingWorker/EDT, không tạo cửa sổ thật.</p>
 */
class MonitorAlertFeedTest {

    private static MonitorAlert alert(long id) {
        return MonitorAlert.create("client-0123456789", MonitorAlertType.FOREGROUND_APP_CHANGED,
                        "a.exe", "b.exe", "activity_report", "FOREGROUND_APP_CHANGED",
                        "OK", "Đổi ứng dụng foreground", Instant.parse("2026-12-15T02:00:00Z"),
                        Instant.parse("2026-12-15T02:00:00Z"))
                .withId(id);
    }

    private static final class FakeSource implements Supplier<List<MonitorAlert>> {
        final List<MonitorAlert> alerts = new CopyOnWriteArrayList<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicBoolean ranOnEdt = new AtomicBoolean(false);
        volatile CountDownLatch block;
        volatile CountDownLatch entered;

        @Override
        public List<MonitorAlert> get() {
            calls.incrementAndGet();
            ranOnEdt.set(SwingUtilities.isEventDispatchThread());
            if (entered != null) {
                entered.countDown();
            }
            if (block != null) {
                try {
                    block.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new ArrayList<>(alerts);
        }
    }

    @Test
    @DisplayName("start() tự nạp cảnh báo — người quản lý không bấm 'Làm mới'")
    void startLoadsAlertsWithoutManualRefresh() throws Exception {
        FakeSource source = new FakeSource();
        source.alerts.add(alert(1));
        CountDownLatch delivered = new CountDownLatch(1);
        List<List<MonitorAlert>> seen = new CopyOnWriteArrayList<>();

        MonitorAlertFeed feed = new MonitorAlertFeed(source, list -> {
            seen.add(list);
            delivered.countDown();
        }, 60_000);
        feed.start();

        assertTrue(delivered.await(5, TimeUnit.SECONDS), "kết quả phải được đẩy về");
        assertFalse(seen.isEmpty());
        assertEquals(1, seen.get(seen.size() - 1).size());
        assertEquals(1L, seen.get(seen.size() - 1).get(0).id());
        feed.stop();
    }

    @Test
    @DisplayName("timer dự phòng tự nạp cảnh báo mới không cần thao tác nào")
    void timerPicksUpNewAlerts() throws Exception {
        FakeSource source = new FakeSource();
        List<List<MonitorAlert>> seen = new CopyOnWriteArrayList<>();
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);

        MonitorAlertFeed feed = new MonitorAlertFeed(source, list -> {
            seen.add(new ArrayList<>(list));
            if (seen.size() >= 2) {
                second.countDown();
            } else {
                first.countDown();
            }
        }, 100);
        feed.start();
        assertTrue(first.await(5, TimeUnit.SECONDS));
        // Cảnh báo mới xuất hiện sau lần đọc đầu — không gọi "Làm mới".
        source.alerts.add(alert(2));
        assertTrue(second.await(5, TimeUnit.SECONDS), "timer phải nạp cảnh báo mới");
        assertEquals(1, seen.get(seen.size() - 1).size());
        assertEquals(2L, seen.get(seen.size() - 1).get(0).id());
        feed.stop();
    }

    @Test
    @DisplayName("truy vấn cảnh báo chạy NGOÀI EDT")
    void queryRunsOffEventDispatchThread() throws Exception {
        FakeSource source = new FakeSource();
        CountDownLatch delivered = new CountDownLatch(1);
        MonitorAlertFeed feed = new MonitorAlertFeed(source, list -> delivered.countDown(), 60_000);
        feed.start();
        assertTrue(delivered.await(5, TimeUnit.SECONDS));
        assertFalse(source.ranOnEdt.get(), "không chạy truy vấn DB trên EDT");
        feed.stop();
    }

    @Test
    @DisplayName("stop() dừng timer và chặn mọi yêu cầu đọc mới")
    void stopStopsTimerAndFurtherReads() throws Exception {
        FakeSource source = new FakeSource();
        CountDownLatch delivered = new CountDownLatch(1);
        MonitorAlertFeed feed = new MonitorAlertFeed(source, list -> delivered.countDown(), 60_000);
        feed.start();
        assertTrue(delivered.await(5, TimeUnit.SECONDS));
        assertTrue(feed.isRunning());
        assertTrue(feed.isTimerRunning());

        feed.stop();

        assertFalse(feed.isRunning());
        assertFalse(feed.isTimerRunning());
        assertFalse(feed.requestRefresh(), "đã dừng thì không đọc DB nữa");
    }

    @Test
    @DisplayName("đóng cửa sổ khi đang đọc: kết quả về muộn bị bỏ, không đụng UI")
    void lateResultAfterStopIsDiscarded() throws Exception {
        FakeSource source = new FakeSource();
        source.entered = new CountDownLatch(1);
        source.block = new CountDownLatch(1);
        AtomicInteger deliveries = new AtomicInteger();
        MonitorAlertFeed feed = new MonitorAlertFeed(source, list -> deliveries.incrementAndGet(),
                60_000);
        feed.start();
        assertTrue(source.entered.await(5, TimeUnit.SECONDS));

        feed.stop();
        source.block.countDown();
        Thread.sleep(300);
        SwingUtilities.invokeAndWait(() -> { });
        assertEquals(0, deliveries.get(), "sau khi đóng không được vẽ lại bảng");
    }
}
