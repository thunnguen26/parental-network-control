package com.parental.server.gui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;

import com.parental.server.db.ClientRecord;
import com.parental.server.monitor.MonitorAlert;

/**
 * Cửa sổ rộng "Xem toàn bộ cảnh báo gần đây" — chỉ đọc, chỉ trên Server.
 *
 * <p>Cửa sổ resize/maximize được, tự cập nhật qua {@link MonitorAlertFeed}
 * (sự kiện cảnh báo mới + timer dự phòng) và dừng hẳn khi đóng: timer dừng,
 * không còn truy vấn DB nền nào chạy tiếp.</p>
 */
final class MonitorAlertsWindow extends JDialog {

    private static final Color CANVAS_BG = new Color(0xF5, 0xF7, 0xFA);

    private final Supplier<List<MonitorAlert>> source;
    private final Map<String, ClientRecord> clientsById;
    private final ZoneId zone;
    private final DefaultTableModel model;
    private final JTable table;
    private final MonitorAlertFeed feed;
    private List<Long> renderedIds = new ArrayList<>();

    MonitorAlertsWindow(Window owner, Supplier<List<MonitorAlert>> source,
                        Map<String, ClientRecord> clientsById, ZoneId zone) {
        super(owner, "Toàn bộ cảnh báo gần đây (chỉ quan sát)",
                java.awt.Dialog.ModalityType.MODELESS);
        this.source = source;
        this.clientsById = clientsById;
        this.zone = zone == null ? ZoneId.systemDefault() : zone;
        this.model = new DefaultTableModel(
                new Object[] {"Thời điểm", "Thiết bị", "ID thiết bị",
                        "Loại cảnh báo", "Mức", "Nội dung", "Hết hạn lưu"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        this.table = new JTable(model);
        this.feed = new MonitorAlertFeed(this.source, this::applyAlerts);
        buildUi();
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent event) {
                feed.start();
            }

            @Override
            public void windowClosed(WindowEvent event) {
                feed.stop();
            }
        });
        pack();
        setMinimumSize(new Dimension(900, 520));
        setSize(new Dimension(1240, 760));
        setResizable(true);
        setLocationRelativeTo(owner);
    }

    private void buildUi() {
        setLayout(new BorderLayout(8, 8));
        getContentPane().setBackground(CANVAS_BG);

        JLabel title = new JLabel("Cảnh báo chỉ để quan sát — tối đa 7 ngày, mới nhất ở trên");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));
        JLabel autoLabel = new JLabel("Tự cập nhật: sự kiện cảnh báo mới + mỗi "
                + (MonitorAlertFeed.DEFAULT_REFRESH_INTERVAL_MS / 1000) + " giây");
        autoLabel.setForeground(new Color(0x64, 0x74, 0x8B));

        JPanel header = new JPanel(new BorderLayout(0, 2));
        header.setOpaque(false);
        header.add(title, BorderLayout.NORTH);
        header.add(autoLabel, BorderLayout.SOUTH);
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 0, 12));

        table.setRowHeight(28);
        table.setFillsViewportHeight(true);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(300);
        table.getColumnModel().getColumn(2).setPreferredWidth(100);
        table.getColumnModel().getColumn(3).setPreferredWidth(190);
        table.getColumnModel().getColumn(4).setPreferredWidth(80);
        table.getColumnModel().getColumn(5).setPreferredWidth(520);
        table.getColumnModel().getColumn(6).setPreferredWidth(160);
        MonitorAlertView.installCellTooltips(table);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(0xD8, 0xE2, 0xEE), 1));

        JButton close = new JButton("Đóng");
        close.addActionListener(event -> dispose());
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        footer.setOpaque(false);
        footer.add(close);

        JPanel content = new JPanel(new BorderLayout(8, 8));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        content.add(scroll, BorderLayout.CENTER);
        content.add(footer, BorderLayout.SOUTH);

        add(header, BorderLayout.NORTH);
        add(content, BorderLayout.CENTER);
    }

    /** Vẽ lại bảng trên EDT; chỉ dựng lại khi tập cảnh báo thật sự đổi. */
    private void applyAlerts(List<MonitorAlert> alerts) {
        List<MonitorAlert> safe = alerts == null ? List.of() : alerts;
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> applyAlerts(safe));
            return;
        }
        List<Long> ids = new ArrayList<>(safe.size());
        for (MonitorAlert alert : safe) {
            ids.add(alert.id());
        }
        if (MonitorAlertView.sameIds(renderedIds, safe)) {
            return;
        }
        int selectedRow = table.getSelectedRow();
        model.setRowCount(0);
        for (MonitorAlert alert : safe) {
            model.addRow(MonitorAlertView.expandedRow(alert, clientsById, zone));
        }
        renderedIds = ids;
        if (selectedRow >= 0 && selectedRow < model.getRowCount()) {
            table.setRowSelectionInterval(selectedRow, selectedRow);
        }
    }

    /** Đóng cửa sổ → dừng timer/truy vấn nền. */
    @Override
    public void dispose() {
        feed.stop();
        super.dispose();
    }
}
