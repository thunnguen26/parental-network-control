package com.parental.server.gui;

import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import javax.swing.JTable;
import javax.swing.table.TableModel;

import com.parental.server.db.ClientRecord;
import com.parental.server.monitor.MonitorAlert;

/**
 * Logic THUẦN dựng hàng bảng cảnh báo (tách khỏi Swing để test headless):
 * nhãn thiết bị dễ đọc + ID rút gọn, dòng bảng, tooltip ô bị cắt.
 *
 * <p>ID rút gọn lấy từ chính clientId nên ổn định qua mọi lần refresh; không
 * dùng số thứ tự dòng làm số máy.</p>
 */
final class MonitorAlertView {

    /** Số cảnh báo tối đa bảng gọn nạp (giữ nguyên hành vi cũ). */
    static final int MAIN_ROW_LIMIT = 100;

    /** Số cảnh báo tối đa cửa sổ mở rộng nạp. */
    static final int EXPANDED_ROW_LIMIT = 200;

    /** Số ký tự clientId hiển thị để phân biệt khi tên trùng. */
    static final int SHORT_ID_LENGTH = 8;

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss dd/MM/yyyy");

    private MonitorAlertView() {
        // utility class — không khởi tạo
    }

    /** clientId rút gọn cố định (8 ký tự đầu); null/rỗng → "—". */
    static String shortId(String clientId) {
        if (clientId == null || clientId.isBlank()) {
            return "—";
        }
        String trimmed = clientId.trim();
        return trimmed.length() > SHORT_ID_LENGTH
                ? trimmed.substring(0, SHORT_ID_LENGTH)
                : trimmed;
    }

    /** Tên hiển thị của thiết bị: alias → tên máy → ID rút gọn. */
    static String displayName(ClientRecord client) {
        if (client == null) {
            return "—";
        }
        boolean hasAlias = client.alias() != null && !client.alias().isBlank();
        boolean hasName = client.deviceName() != null && !client.deviceName().isBlank();
        if (hasAlias && hasName) {
            return client.alias().trim() + " (" + client.deviceName().trim() + ")";
        }
        if (hasAlias) {
            return client.alias().trim();
        }
        if (hasName) {
            return client.deviceName().trim();
        }
        return shortId(client.clientId());
    }

    /**
     * Nhãn cột "Thiết bị" cho cảnh báo: tên dễ đọc + ID rút gọn.
     * Cảnh báo của máy offline vẫn tra được tên trong bảng clients; máy không
     * còn trong danh sách thì dùng "Không rõ tên" + ID rút gọn.
     */
    static String deviceLabel(String clientId, Map<String, ClientRecord> clientsById) {
        String shortId = shortId(clientId);
        ClientRecord client = clientsById == null ? null : clientsById.get(clientId);
        String name = client == null ? null : displayName(client);
        if (name == null || name.isBlank() || "—".equals(name)) {
            return "Không rõ tên · " + shortId;
        }
        return name + " · " + shortId;
    }

    /** Thời điểm quan sát dạng chuỗi theo múi giờ cho trước. */
    static String timeText(MonitorAlert alert, ZoneId zone) {
        if (alert == null || alert.observedAt() == null) {
            return "—";
        }
        ZoneId safeZone = zone == null ? ZoneId.systemDefault() : zone;
        return TIME_FMT.format(alert.observedAt().atZone(safeZone));
    }

    /** Dòng bảng gọn: Thời điểm | Thiết bị | Loại | Mức | Nội dung. */
    static Object[] mainRow(MonitorAlert alert, Map<String, ClientRecord> clientsById,
                            ZoneId zone) {
        return new Object[] {
                timeText(alert, zone),
                deviceLabel(alert.clientId(), clientsById),
                alert.type().displayName(),
                alert.quality(),
                alert.summary()
        };
    }

    /**
     * Dòng bảng mở rộng: thêm ID rút gọn riêng và hạn lưu để đọc rõ hơn.
     * Nội dung giữ nguyên văn (không cắt) — cửa sổ lớn có scroll ngang.
     */
    static Object[] expandedRow(MonitorAlert alert, Map<String, ClientRecord> clientsById,
                                ZoneId zone) {
        return new Object[] {
                timeText(alert, zone),
                deviceLabel(alert.clientId(), clientsById),
                shortId(alert.clientId()),
                alert.type().displayName(),
                alert.quality(),
                alert.summary(),
                alert.expiresAt() == null ? "—"
                        : TIME_FMT.format(alert.expiresAt().atZone(
                                zone == null ? ZoneId.systemDefault() : zone))
        };
    }

    /**
     * Bật tooltip cho ô bị cắt: rê chuột lên ô nào thì hiện nguyên văn ô đó.
     * Không đổi dữ liệu model, chỉ đọc.
     */
    static void installCellTooltips(JTable table) {
        if (table == null) {
            return;
        }
        table.setToolTipText("");
        table.addMouseMotionListener(new MouseMotionAdapter() {
            @Override
            public void mouseMoved(MouseEvent event) {
                int row = table.rowAtPoint(event.getPoint());
                int column = table.columnAtPoint(event.getPoint());
                if (row < 0 || column < 0) {
                    table.setToolTipText(null);
                    return;
                }
                int modelRow = table.convertRowIndexToModel(row);
                int modelColumn = table.convertColumnIndexToModel(column);
                TableModel model = table.getModel();
                Object value = model.getValueAt(modelRow, modelColumn);
                String text = value == null ? "" : String.valueOf(value);
                table.setToolTipText(text.isBlank() ? null : text);
            }
        });
    }

    /** Dòng cảnh báo đã dựng sẵn để so sánh có cần vẽ lại bảng không. */
    static boolean sameIds(List<Long> previous, List<MonitorAlert> current) {
        if (previous == null || current == null || previous.size() != current.size()) {
            return false;
        }
        for (int i = 0; i < previous.size(); i++) {
            if (!previous.get(i).equals(current.get(i).id())) {
                return false;
            }
        }
        return true;
    }
}
