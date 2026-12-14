package com.parental.server.gui;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableModel;

import com.parental.server.db.ClientRecord;
import com.parental.server.monitor.MonitorAlert;
import com.parental.server.monitor.MonitorAlertType;
import com.parental.server.monitor.MonitorDao;
import com.parental.server.monitor.MonitorMode;
import com.parental.server.monitor.MonitorProfile;
import com.parental.server.monitor.MonitorRuleEngine;
import com.parental.server.monitor.ai.GeminiApi;
import com.parental.server.monitor.ai.GeminiApiException;
import com.parental.server.monitor.ai.GeminiKeyStore;

/**
 * Giao diện cấu hình cảnh báo CHỈ-GIÁM-SÁT (MONITOR-ONLY).
 *
 * <p>Chỉ đọc/ghi cấu hình và bằng chứng trên Server. Không có checkbox nào
 * liên kết tới blockedDomains/blockedProcesses hay enforcement; không nút nào
 * gửi COMMAND/CONFIG_SYNC tới Client.</p>
 */
public class MonitorConfigDialog extends JDialog {

    private final MonitorDao dao;
    private final MonitorRuleEngine engine;
    private final List<ClientRecord> clients;
    private final GeminiKeyStore keyStore;
    private final GeminiApi geminiApi;
    private final Runnable statusPublisher;

    private final JRadioButton manualRadio = new JRadioButton(MonitorMode.MANUAL.displayName());
    private final JRadioButton scheduledRadio = new JRadioButton(MonitorMode.SCHEDULED.displayName());
    private final JLabel statusLabel = new JLabel("—");
    private final Map<DayOfWeek, JCheckBox> dayBoxes = new LinkedHashMap<>();
    private final JTextField startField = new JTextField(6);
    private final JTextField endField = new JTextField(6);
    private final JTextField zoneField = new JTextField(14);

    private final Map<String, JCheckBox> clientBoxes = new LinkedHashMap<>();
    private final Map<MonitorAlertType, JCheckBox> typeBoxes = new LinkedHashMap<>();
    private final JLabel clientCountLabel = new JLabel("Đã chọn 0 thiết bị");
    private final JLabel typeCountLabel = new JLabel("Đã chọn 0 loại cảnh báo");

    private final JLabel scheduleHintLabel = new JLabel();

    private final JTextField watchlistField = new JTextField();
    private final JSpinner cooldownSpinner =
            new JSpinner(new SpinnerNumberModel(300, 0, 86_400, 30));
    private final JSpinner windowSpinner =
            new JSpinner(new SpinnerNumberModel(600, 30, 86_400, 60));
    private final JSpinner thresholdSpinner =
            new JSpinner(new SpinnerNumberModel(MonitorProfile.DEFAULT_PATTERN_THRESHOLD, 2, 1000, 1));

    private final DefaultTableModel alertsModel;
    private final JTable alertsTable;
    private final Map<String, ClientRecord> clientsById = new LinkedHashMap<>();

    /** Tự cập nhật: sự kiện cảnh báo mới + timer dự phòng khi cửa sổ đang mở. */
    private final MonitorAlertFeed alertFeed;
    private final Consumer<MonitorAlert> alertListener;
    private List<Long> renderedAlertIds = new ArrayList<>();
    private MonitorAlertsWindow expandedWindow;

    // --- Nút chính (giữ tham chiếu để bật/khóa theo chế độ) ---
    private final JButton enableButton = new JButton("Bật giám sát");
    private final JButton pauseButton = new JButton("Tạm dừng");
    private final JButton refreshButton = new JButton("Làm mới cảnh báo");

    // --- AI (Gemini) ---
    private final JCheckBox aiEnabledBox = new JCheckBox("Bật tóm tắt AI (Gemini)");
    private final JComboBox<String> modelCombo = new JComboBox<>();
    private final JPasswordField apiKeyField = new JPasswordField(18);
    private final JLabel aiStatusLabel = new JLabel("AI: tắt / chưa cấu hình");
    private final JButton saveKeyButton = new JButton("Lưu khóa & kiểm tra");
    private final JButton checkKeyButton = new JButton("Kiểm tra kết nối");
    private final JButton deleteKeyButton = new JButton("Xóa khóa");

    /** Trạng thái khóa/model đọc nền — không gọi DPAPI/PowerShell trên EDT. */
    private MonitorDao.AiSettings aiSettings = MonitorDao.AiSettings.none();
    private boolean keyStoreReady;
    private boolean keyPresent;
    private boolean storedAiEnabled;
    private boolean aiBusy;

    public MonitorConfigDialog(Frame owner, MonitorDao dao, MonitorRuleEngine engine,
                               List<ClientRecord> clients, GeminiKeyStore keyStore,
                               GeminiApi geminiApi, Runnable statusPublisher) {
        super(owner, "Giám sát cảnh báo (chỉ quan sát)", false);
        this.dao = dao;
        this.engine = engine;
        this.clients = clients == null ? List.of() : new ArrayList<>(clients);
        this.keyStore = keyStore;
        this.geminiApi = geminiApi;
        this.statusPublisher = statusPublisher;
        for (ClientRecord client : this.clients) {
            this.clientsById.put(client.clientId(), client);
        }
        this.alertsModel = new DefaultTableModel(
                new Object[] {"Thời điểm", "Thiết bị", "Loại cảnh báo", "Mức", "Nội dung"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        this.alertsTable = new JTable(alertsModel);
        this.alertFeed = new MonitorAlertFeed(
                () -> dao.getRecentAlerts(MonitorAlertView.MAIN_ROW_LIMIT),
                this::applyAlerts);
        // Sự kiện là đường cập nhật chính; timer trong feed chỉ là dự phòng.
        this.alertListener = alert -> alertFeed.requestRefresh();
        engine.addAlertListener(alertListener);
        buildUi();
        loadFromStore();
        updateControlState();
        updateAiControls();
        // Trạng thái khóa đọc ở luồng nền để không treo EDT (DPAPI/PowerShell).
        refreshKeyStateAsync();
        // Audit một lần khi mở bằng chứng; các lần tự cập nhật sau đó chỉ đọc.
        dao.logAudit("VIEW_MONITOR_EVIDENCE", "dashboard");
        pack();
        setMinimumSize(new Dimension(1000, 640));
        setSize(new Dimension(1080, 720));
        setLocationRelativeTo(owner);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent event) {
                alertFeed.start();
                refreshButton.setEnabled(true);
            }

            @Override
            public void windowClosed(WindowEvent event) {
                alertFeed.stop();
                // Không còn bảng để làm mới → khóa nút để không bấm "im lặng".
                refreshButton.setEnabled(false);
            }
        });
    }

    /** Đóng dialog → dừng tự cập nhật, hủy listener, đóng cửa sổ mở rộng. */
    @Override
    public void dispose() {
        alertFeed.stop();
        engine.removeAlertListener(alertListener);
        if (expandedWindow != null) {
            expandedWindow.dispose();
            expandedWindow = null;
        }
        super.dispose();
    }

    // ------------------------------------------------------------------
    // UI
    // ------------------------------------------------------------------

    private void buildUi() {
        setLayout(new BorderLayout(0, 8));
        add(buildConfigPanel(), BorderLayout.NORTH);
        add(buildCenterPanel(), BorderLayout.CENTER);
        add(buildFooter(), BorderLayout.SOUTH);
    }

    private JPanel buildConfigPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 12, 6, 12));

        JLabel title = new JLabel("Cảnh báo chỉ để người quản lý quan sát — không chặn, không gửi lệnh");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));
        panel.add(title);
        JLabel titleNote = new JLabel(
                "Thay đổi chỉ có hiệu lực sau khi bấm \"Lưu cấu hình\" hoặc \"Bật giám sát\".");
        titleNote.setForeground(new java.awt.Color(0x64, 0x74, 0x8B));
        panel.add(titleNote);
        panel.add(Box.createVerticalStrut(6));

        javax.swing.ButtonGroup modeGroup = new javax.swing.ButtonGroup();
        modeGroup.add(manualRadio);
        modeGroup.add(scheduledRadio);
        manualRadio.addItemListener(e -> updateControlState());
        scheduledRadio.addItemListener(e -> updateControlState());

        JPanel modeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        modeRow.add(new JLabel("Chế độ:"));
        modeRow.add(manualRadio);
        modeRow.add(scheduledRadio);
        modeRow.add(new JLabel("   Trạng thái:"));
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD, 12f));
        modeRow.add(statusLabel);
        panel.add(modeRow);

        JPanel scheduleRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        scheduleRow.add(new JLabel("Ngày:"));
        for (DayOfWeek day : DayOfWeek.values()) {
            JCheckBox box = new JCheckBox(dayLabel(day));
            dayBoxes.put(day, box);
            scheduleRow.add(box);
        }
        scheduleRow.add(new JLabel("  Từ:"));
        startField.setToolTipText("HH:mm");
        scheduleRow.add(startField);
        scheduleRow.add(new JLabel("Đến:"));
        endField.setToolTipText("HH:mm — nhỏ hơn giờ bắt đầu nghĩa là qua ngày");
        scheduleRow.add(endField);
        scheduleRow.add(new JLabel("Múi giờ:"));
        zoneField.setToolTipText("ZoneId Java, ví dụ Asia/Ho_Chi_Minh");
        scheduleRow.add(zoneField);
        panel.add(scheduleRow);

        // Nói rõ vì sao các trường lịch bị khóa ở chế độ Thủ công.
        scheduleHintLabel.setForeground(new java.awt.Color(0x64, 0x74, 0x8B));
        JPanel hintRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        hintRow.add(scheduleHintLabel);
        panel.add(hintRow);

        JPanel limitsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        limitsRow.add(new JLabel("Cooldown (giây):"));
        limitsRow.add(cooldownSpinner);
        limitsRow.add(new JLabel("  Cửa sổ pattern (giây):"));
        limitsRow.add(windowSpinner);
        limitsRow.add(new JLabel("  Ngưỡng số lần chuyển:"));
        limitsRow.add(thresholdSpinner);
        limitsRow.add(new JLabel("  Bằng chứng: giữ tối đa 7 ngày rồi tự xóa"));
        panel.add(limitsRow);

        JPanel watchRow = new JPanel(new BorderLayout(6, 0));
        watchRow.add(new JLabel("Domain cần xem (cách nhau bởi dấu phẩy):"), BorderLayout.WEST);
        watchlistField.setToolTipText("Chỉ nhập hostname, ví dụ example.test");
        watchRow.add(watchlistField, BorderLayout.CENTER);
        panel.add(watchRow);

        panel.add(buildAiPanel());
        return panel;
    }

    private JPanel buildAiPanel() {
        JPanel aiPanel = new JPanel();
        aiPanel.setLayout(new BoxLayout(aiPanel, BoxLayout.Y_AXIS));
        aiPanel.setBorder(BorderFactory.createTitledBorder(
                "AI tùy chọn — chỉ quản trị viên Server cấu hình"));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        aiEnabledBox.setToolTipText("Chỉ chạy khi đang giám sát và luật đã khớp; "
                + "không kết luận ý định, không phát lệnh");
        row1.add(aiEnabledBox);
        aiStatusLabel.setForeground(new java.awt.Color(0x64, 0x74, 0x8B));
        row1.add(aiStatusLabel);
        aiPanel.add(row1);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        row2.add(new JLabel("Provider: Gemini"));
        row2.add(new JLabel("  Model:"));
        modelCombo.setEditable(false);
        modelCombo.setPreferredSize(new Dimension(220, 26));
        modelCombo.setToolTipText("Lấy từ danh sách model API hỗ trợ generateContent");
        row2.add(modelCombo);
        row2.add(new JLabel("  API key:"));
        apiKeyField.setToolTipText("Chỉ lưu bằng DPAPI trên máy Server; không log, "
                + "không gửi xuống Client, không lưu plaintext");
        row2.add(apiKeyField);

        JButton saveKey = saveKeyButton;
        saveKey.addActionListener(e -> validateAndSaveKey());
        JButton checkKey = checkKeyButton;
        checkKey.addActionListener(e -> checkStoredKey());
        JButton deleteKey = deleteKeyButton;
        deleteKey.addActionListener(e -> deleteStoredKey());
        row2.add(saveKey);
        row2.add(checkKey);
        row2.add(deleteKey);
        aiPanel.add(row2);

        JLabel note = new JLabel("Gemini chỉ nhận loại cảnh báo, số liệu tổng hợp và "
                + "mã thiết bị đã băm. Không gửi domain/URL/title/nội dung. "
                + "Chưa có key thật thì AI tắt và luật xác định vẫn chạy.");
        note.setForeground(new java.awt.Color(0x64, 0x74, 0x8B));
        aiPanel.add(note);
        return aiPanel;
    }

    private JPanel buildCenterPanel() {
        JPanel center = new JPanel(new GridLayout(1, 2, 8, 0));
        center.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
        center.add(buildClientsPanel());
        center.add(buildTypesAndAlertsPanel());
        return center;
    }

    private JPanel buildClientsPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBorder(BorderFactory.createTitledBorder("Thiết bị áp dụng"));

        JPanel list = new JPanel();
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        for (ClientRecord client : clients) {
            String label = displayName(client) + "  [" + client.status() + "]";
            JCheckBox box = new JCheckBox(label);
            box.setToolTipText("Máy offline vẫn có thể chọn — sẽ hiện GAP cho tới khi có dữ liệu");
            box.addItemListener(e -> updateCounts());
            clientBoxes.put(client.clientId(), box);
            list.add(box);
        }
        if (clients.isEmpty()) {
            list.add(new JLabel("Chưa có thiết bị nào được ghép đôi."));
        }
        JScrollPane scroll = new JScrollPane(list);
        scroll.setPreferredSize(new Dimension(0, 300));
        panel.add(scroll, BorderLayout.CENTER);

        JButton selectAll = new JButton("Chọn tất cả");
        selectAll.addActionListener(e -> setAllClients(true));
        JButton clearAll = new JButton("Bỏ chọn tất cả");
        clearAll.addActionListener(e -> setAllClients(false));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        buttons.add(selectAll);
        buttons.add(clearAll);
        buttons.add(clientCountLabel);

        JLabel note = new JLabel("Thiết bị mới ghép đôi không tự được chọn.");
        note.setForeground(new java.awt.Color(0x64, 0x74, 0x8B));
        JPanel bottom = new JPanel();
        bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
        bottom.add(buttons);
        bottom.add(note);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildTypesAndAlertsPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.setBorder(BorderFactory.createTitledBorder("Loại cảnh báo và bằng chứng"));

        JPanel typeList = new JPanel();
        typeList.setLayout(new BoxLayout(typeList, BoxLayout.Y_AXIS));
        for (MonitorAlertType type : MonitorAlertType.values()) {
            JCheckBox box = new JCheckBox(type.displayName());
            if (!type.isSupported()) {
                box.setEnabled(false);
                box.setText(type.displayName() + " — Chưa hỗ trợ");
                box.setToolTipText(type.unsupportedReason());
            } else {
                box.addItemListener(e -> updateCounts());
            }
            typeBoxes.put(type, box);
            typeList.add(box);
        }
        JScrollPane typeScroll = new JScrollPane(typeList);
        typeScroll.setPreferredSize(new Dimension(0, 176));

        JButton selectAllTypes = new JButton("Chọn tất cả loại đã hỗ trợ");
        selectAllTypes.addActionListener(e -> setAllTypes(true));
        JButton clearAllTypes = new JButton("Bỏ chọn tất cả");
        clearAllTypes.addActionListener(e -> setAllTypes(false));

        JPanel typeButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        typeButtons.add(selectAllTypes);
        typeButtons.add(clearAllTypes);
        typeButtons.add(typeCountLabel);

        alertsTable.setRowHeight(24);
        alertsTable.setFillsViewportHeight(true);
        alertsTable.getColumnModel().getColumn(0).setPreferredWidth(150);
        alertsTable.getColumnModel().getColumn(1).setPreferredWidth(210);
        alertsTable.getColumnModel().getColumn(2).setPreferredWidth(180);
        alertsTable.getColumnModel().getColumn(3).setPreferredWidth(60);
        alertsTable.getColumnModel().getColumn(4).setPreferredWidth(330);
        MonitorAlertView.installCellTooltips(alertsTable);

        JScrollPane alertsScroll = new JScrollPane(alertsTable);
        alertsScroll.setBorder(BorderFactory.createTitledBorder("Cảnh báo gần đây (tối đa 7 ngày)"));

        JLabel autoLabel = new JLabel("Tự cập nhật khi có cảnh báo mới");
        autoLabel.setForeground(new java.awt.Color(0x64, 0x74, 0x8B));
        JButton expand = new JButton("Mở rộng");
        expand.setToolTipText("Mở cửa sổ lớn, tự cập nhật, xem đầy đủ nội dung");
        expand.addActionListener(e -> openExpandedWindow());
        JPanel alertsHeader = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        alertsHeader.add(autoLabel);
        alertsHeader.add(expand);

        JPanel alertsPanel = new JPanel(new BorderLayout(0, 4));
        alertsPanel.add(alertsHeader, BorderLayout.NORTH);
        alertsPanel.add(alertsScroll, BorderLayout.CENTER);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.add(typeScroll);
        top.add(typeButtons);
        panel.add(top, BorderLayout.NORTH);
        panel.add(alertsPanel, BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildFooter() {
        JButton save = new JButton("Lưu cấu hình");
        save.addActionListener(e -> saveConfig(false));

        enableButton.addActionListener(e -> saveConfig(true));

        pauseButton.addActionListener(e -> pauseMonitoring());

        refreshButton.setToolTipText("Dự phòng — bảng đã tự cập nhật khi có cảnh báo mới");
        // Chỉ bật khi cửa sổ đang mở; ngoài ra nút không có bảng để làm mới.
        refreshButton.setEnabled(false);
        refreshButton.addActionListener(e -> refreshAlerts(true));

        JButton close = new JButton("Đóng");
        close.addActionListener(e -> dispose());

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        footer.add(save);
        footer.add(enableButton);
        footer.add(pauseButton);
        footer.add(refreshButton);
        footer.add(close);
        return footer;
    }

    // ------------------------------------------------------------------
    // Load / save
    // ------------------------------------------------------------------

    private void loadFromStore() {
        MonitorProfile profile = dao.loadProfile();
        (profile.mode() == MonitorMode.SCHEDULED ? scheduledRadio : manualRadio)
                .setSelected(true);
        for (Map.Entry<DayOfWeek, JCheckBox> entry : dayBoxes.entrySet()) {
            entry.getValue().setSelected(profile.scheduleDays().contains(entry.getKey()));
        }
        startField.setText(profile.startTime().toString());
        endField.setText(profile.endTime().toString());
        zoneField.setText(profile.zoneId().getId());
        cooldownSpinner.setValue(profile.cooldownSeconds());
        windowSpinner.setValue(profile.patternWindowSeconds());
        thresholdSpinner.setValue(profile.patternSwitchThreshold());

        Set<String> enabledClients = dao.loadEnabledClientIds();
        for (Map.Entry<String, JCheckBox> entry : clientBoxes.entrySet()) {
            entry.getValue().setSelected(enabledClients.contains(entry.getKey()));
        }

        Set<MonitorAlertType> enabledTypes = dao.loadEnabledAlertTypes();
        for (Map.Entry<MonitorAlertType, JCheckBox> entry : typeBoxes.entrySet()) {
            entry.getValue().setSelected(enabledTypes.contains(entry.getKey())
                    && entry.getKey().isSupported());
        }

        watchlistField.setText(String.join(", ", dao.loadWatchlist()));

        aiSettings = dao.loadAiSettings();
        if (!aiSettings.model().isBlank() && modelCombo.getItemCount() == 0) {
            modelCombo.addItem(aiSettings.model());
            modelCombo.setSelectedItem(aiSettings.model());
        }
        storedAiEnabled = profile.aiEnabled();
        keyStoreReady = keyStore != null && keyStore.isSupported();
        // Chưa biết có khóa hay không → để trống và khóa; luồng nền ở
        // refreshKeyStateAsync() sẽ bật lại khi đọc xong.
        keyPresent = false;
        aiEnabledBox.setSelected(false);
        updateAiStatus(aiSettings, false);

        updateCounts();
        updateStatus();
    }

    /** Đọc trạng thái khóa ở luồng nền (DPAPI có thể gọi PowerShell). */
    private void refreshKeyStateAsync() {
        if (!keyStoreReady) {
            applyKeyState(false);
            return;
        }
        new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() {
                return keyStore.load().isPresent();
            }

            @Override
            protected void done() {
                boolean hasKey;
                try {
                    hasKey = Boolean.TRUE.equals(get());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    hasKey = false;
                } catch (Exception e) {
                    hasKey = false;
                }
                applyKeyState(hasKey);
            }
        }.execute();
    }

    /** Cập nhật giao diện AI theo trạng thái khóa vừa đọc được. */
    private void applyKeyState(boolean hasKey) {
        keyPresent = hasKey;
        aiEnabledBox.setSelected(hasKey && storedAiEnabled);
        updateAiStatus(aiSettings, hasKey);
        updateAiControls();
    }

    /** Đồng bộ enable/disable + tooltip của khối AI theo trạng thái thật. */
    private void updateAiControls() {
        boolean hasModel = modelCombo.getItemCount() > 0;
        boolean toggle = MonitorConfigControls.aiToggleEnabled(keyStoreReady, keyPresent, hasModel);
        aiEnabledBox.setEnabled(toggle);
        String toggleTip = MonitorConfigControls.aiToggleTooltip(
                keyStoreReady, keyPresent, hasModel);
        aiEnabledBox.setToolTipText(toggleTip != null ? toggleTip
                : "Chỉ chạy khi đang giám sát và luật đã khớp; không phát lệnh");
        if (!toggle && aiEnabledBox.isSelected()) {
            aiEnabledBox.setSelected(false);
        }

        modelCombo.setEnabled(MonitorConfigControls.modelComboEnabled(hasModel));
        modelCombo.setToolTipText(MonitorConfigControls.modelComboTooltip(hasModel));

        boolean buttons = MonitorConfigControls.keyButtonsEnabled(keyStoreReady, aiBusy);
        String buttonsTip = MonitorConfigControls.keyButtonsTooltip(keyStoreReady, aiBusy);
        saveKeyButton.setEnabled(buttons);
        checkKeyButton.setEnabled(buttons && keyPresent);
        deleteKeyButton.setEnabled(buttons && keyPresent);
        saveKeyButton.setToolTipText(buttonsTip != null ? buttonsTip
                : "Gửi khóa qua stdin, kiểm tra API rồi mới lưu bằng DPAPI");
        checkKeyButton.setToolTipText(buttonsTip != null ? buttonsTip
                : "Kiểm tra lại key đã lưu (không hiển thị key)");
        deleteKeyButton.setToolTipText(buttonsTip != null ? buttonsTip
                : "Xóa key đã lưu trên máy Server");
    }

    private void saveConfig(boolean enableAfterSave) {
        MonitorProfile stored = dao.loadProfile();
        MonitorConfigControls.ProfileDraft draft = MonitorConfigControls.buildProfile(
                currentMode(), selectedDays(), startField.getText(), endField.getText(),
                zoneField.getText(),
                (Integer) cooldownSpinner.getValue(),
                (Integer) windowSpinner.getValue(),
                (Integer) thresholdSpinner.getValue(),
                stored);
        if (!draft.ok()) {
            JOptionPane.showMessageDialog(this, draft.error(), "Cấu hình không hợp lệ",
                    JOptionPane.WARNING_MESSAGE);
            return;
        }
        MonitorProfile toSave = enableAfterSave
                ? draft.profile().withManualEnabled(true)
                : draft.profile();

        if (aiEnabledBox.isSelected()) {
            String model = selectedModel();
            if (!keyPresent) {
                JOptionPane.showMessageDialog(this,
                        "Chưa có API key Gemini đã lưu. Hãy nhập khóa và kiểm tra kết nối trước.",
                        "AI chưa cấu hình", JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (model.isBlank()) {
                JOptionPane.showMessageDialog(this,
                        "Chưa chọn model Gemini. Hãy kiểm tra kết nối để lấy danh sách model.",
                        "Thiếu model", JOptionPane.WARNING_MESSAGE);
                return;
            }
            if (!dao.saveAiSettings("GEMINI", model)) {
                JOptionPane.showMessageDialog(this, "Không lưu được cấu hình AI.",
                        "Lỗi", JOptionPane.ERROR_MESSAGE);
                return;
            }
            toSave = toSave.withAiEnabled(true);
        } else {
            toSave = toSave.withAiEnabled(false);
            if (!keyPresent) {
                dao.saveAiSettings("NONE", "");
            }
        }

        // Báo rõ bước nào hỏng thay vì một câu chung chung.
        if (!dao.saveProfile(toSave)) {
            JOptionPane.showMessageDialog(this,
                    "Không lưu được cấu hình chung (lỗi cơ sở dữ liệu). Chưa có thay đổi nào được áp dụng.",
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!dao.saveEnabledAlertTypes(selectedTypes())) {
            JOptionPane.showMessageDialog(this,
                    "Đã lưu chế độ/lịch nhưng KHÔNG lưu được danh sách loại cảnh báo."
                            + " Hãy bấm Lưu cấu hình lại.",
                    "Lỗi một phần", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!dao.replaceEnabledClients(selectedClientIds())) {
            JOptionPane.showMessageDialog(this,
                    "Đã lưu chế độ/lịch và loại cảnh báo nhưng KHÔNG lưu được danh sách thiết bị."
                            + " Hãy bấm Lưu cấu hình lại.",
                    "Lỗi một phần", JOptionPane.ERROR_MESSAGE);
            return;
        }
        if (!dao.saveWatchlist(MonitorConfigControls.parseWatchlist(watchlistField.getText()))) {
            JOptionPane.showMessageDialog(this,
                    "Đã lưu các mục trước nhưng KHÔNG lưu được danh sách domain cần xem."
                            + " Hãy bấm Lưu cấu hình lại.",
                    "Lỗi một phần", JOptionPane.ERROR_MESSAGE);
            return;
        }
        dao.logAudit(enableAfterSave ? "ENABLE_MONITOR" : "SAVE_MONITOR_CONFIG",
                toSave.mode().name());
        engine.reloadConfig();
        publishStatus();
        updateStatus();
        updateCounts();
        updateControlState();
        JOptionPane.showMessageDialog(this,
                enableAfterSave ? "Đã lưu cấu hình và bật giám sát."
                        : "Đã lưu cấu hình.",
                "Giám sát cảnh báo", JOptionPane.INFORMATION_MESSAGE);
    }

    /** Nhập key mới → kiểm tra model qua API → chỉ lưu khi kết nối hợp lệ. */
    private void validateAndSaveKey() {
        String key = new String(apiKeyField.getPassword()).trim();
        if (key.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Hãy nhập API key Gemini.",
                    "Thiếu khóa", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!keyStoreReady) {
            JOptionPane.showMessageDialog(this,
                    "Máy Server không hỗ trợ lưu khóa an toàn (cần Windows/DPAPI).",
                    "Không hỗ trợ", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (geminiApi == null) {
            JOptionPane.showMessageDialog(this,
                    "Chưa có dịch vụ Gemini (Server chạy không cơ sở dữ liệu).",
                    "Không khả dụng", JOptionPane.WARNING_MESSAGE);
            return;
        }
        loadModels(key, true);
    }

    /** Kiểm tra lại kết nối bằng key đã lưu (không lộ key ra giao diện). */
    private void checkStoredKey() {
        if (!keyStoreReady) {
            JOptionPane.showMessageDialog(this,
                    "Máy Server không hỗ trợ đọc khóa an toàn (cần Windows/DPAPI).",
                    "Không hỗ trợ", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (geminiApi == null) {
            JOptionPane.showMessageDialog(this,
                    "Chưa có dịch vụ Gemini (Server chạy không cơ sở dữ liệu).",
                    "Không khả dụng", JOptionPane.WARNING_MESSAGE);
            return;
        }
        java.util.Optional<String> key = keyStore.load();
        if (key.isEmpty()) {
            keyPresent = false;
            updateAiControls();
            JOptionPane.showMessageDialog(this, "Chưa có API key Gemini đã lưu.",
                    "Chưa cấu hình", JOptionPane.WARNING_MESSAGE);
            return;
        }
        loadModels(key.get(), false);
    }

        private void loadModels(String key, boolean saveAfterSuccess) {
        setAiBusy(true);
        setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.WAIT_CURSOR));
        new SwingWorker<List<String>, Void>() {
            @Override
            protected List<String> doInBackground() throws Exception {
                return geminiApi.listModels(key);
            }

            @Override
            protected void done() {
                setCursor(java.awt.Cursor.getDefaultCursor());
                try {
                    List<String> models = get();
                    if (models == null || models.isEmpty()) {
                        JOptionPane.showMessageDialog(MonitorConfigDialog.this,
                                "Gemini không trả về model nào. Khóa chưa được lưu.",
                                "Không có model", JOptionPane.WARNING_MESSAGE);
                        return;
                    }
                    if (saveAfterSuccess && !keyStore.save(key)) {
                        JOptionPane.showMessageDialog(MonitorConfigDialog.this,
                                "Không lưu được khóa an toàn trên máy Server.",
                                "Lỗi", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    String current = selectedModel();
                    modelCombo.removeAllItems();
                    for (String model : models) {
                        modelCombo.addItem(model);
                    }
                    if (!current.isBlank() && models.contains(current)) {
                        modelCombo.setSelectedItem(current);
                    } else {
                        modelCombo.setSelectedItem(models.get(0));
                    }
                    if (!dao.saveAiSettings("GEMINI", selectedModel())) {
                        JOptionPane.showMessageDialog(MonitorConfigDialog.this,
                                "Đã lấy được danh sách model nhưng KHÔNG lưu được cấu hình AI"
                                        + " (lỗi cơ sở dữ liệu).",
                                "Lỗi", JOptionPane.ERROR_MESSAGE);
                        return;
                    }
                    dao.logAudit(saveAfterSuccess ? "AI_KEY_SAVED" : "AI_KEY_CHECKED",
                            "GEMINI");
                    aiSettings = dao.loadAiSettings();
                    keyPresent = true;
                    updateAiStatus(aiSettings, true);
                    updateAiControls();
                    JOptionPane.showMessageDialog(MonitorConfigDialog.this,
                            "Kết nối Gemini thành công. Tìm thấy " + models.size()
                                    + " model hỗ trợ"
                                    + (saveAfterSuccess ? ". Khóa đã được lưu." : ".")
                                    + " Chọn model rồi bấm Lưu cấu hình.",
                            "Gemini", JOptionPane.INFORMATION_MESSAGE);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (Exception e) {
                    String detail = e.getCause() instanceof GeminiApiException api
                            ? (api.httpStatus() > 0 ? " (HTTP " + api.httpStatus() + ")" : "")
                            : "";
                    JOptionPane.showMessageDialog(MonitorConfigDialog.this,
                            "Không kiểm tra được Gemini API" + detail
                                    + ". Khóa chưa được lưu.",
                            "Lỗi kết nối", JOptionPane.ERROR_MESSAGE);
                } finally {
                    apiKeyField.setText("");
                    setAiBusy(false);
                }

            }
        }.execute();
    }

    /** Khóa ba nút AI trong lúc chờ API để tránh bấm lặp gây nhiều request. */
    private void setAiBusy(boolean busy) {
        aiBusy = busy;
        updateAiControls();
    }

    private void deleteStoredKey() {
        if (!keyStoreReady) {
            JOptionPane.showMessageDialog(this,
                    "Máy Server không hỗ trợ lưu khóa an toàn (cần Windows/DPAPI).",
                    "Không hỗ trợ", JOptionPane.WARNING_MESSAGE);
            return;
        }
        int answer = JOptionPane.showConfirmDialog(this,
                "Xóa API key Gemini đã lưu trên máy Server?",
                "Xóa khóa", JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            return;
        }
        if (!keyStore.delete()) {
            JOptionPane.showMessageDialog(this,
                    "Không xóa được khóa trên máy Server. Khóa vẫn đang được giữ.",
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
            return;
        }
        boolean dbOk = dao.saveAiSettings("NONE", "")
                && dao.saveProfile(dao.loadProfile().withAiEnabled(false));
        dao.logAudit("AI_KEY_DELETED", "GEMINI");
        engine.reloadConfig();
        storedAiEnabled = false;
        keyPresent = false;
        aiSettings = dao.loadAiSettings();
        aiEnabledBox.setSelected(false);
        apiKeyField.setText("");
        modelCombo.removeAllItems();
        updateAiStatus(aiSettings, false);
        updateAiControls();
        if (!dbOk) {
            JOptionPane.showMessageDialog(this,
                    "Đã xóa khóa nhưng KHÔNG lưu được cấu hình AI (lỗi cơ sở dữ liệu).",
                    "Lỗi một phần", JOptionPane.ERROR_MESSAGE);
            return;
        }
        JOptionPane.showMessageDialog(this, "Đã xóa khóa Gemini đã lưu.",
                "AI", JOptionPane.INFORMATION_MESSAGE);
    }

    /** Nhãn trạng thái AI: nói rõ đang thiếu gì để người dùng biết bước kế tiếp. */
    private void updateAiStatus(MonitorDao.AiSettings ai, boolean hasKey) {
        boolean hasModel = ai != null && !ai.model().isBlank()
                && "GEMINI".equals(ai.provider());
        boolean ready = hasKey && hasModel;
        String text;
        if (!keyStoreReady) {
            text = "AI: tắt — máy Server không hỗ trợ lưu khóa an toàn (cần Windows/DPAPI)";
        } else if (!hasKey) {
            text = "AI: tắt — chưa có khóa (luật xác định vẫn chạy)";
        } else if (!hasModel) {
            text = "AI: đã có khóa nhưng chưa có model (luật xác định vẫn chạy)";
        } else {
            text = "AI: đã có khóa + model " + ai.model();
        }
        aiStatusLabel.setText(text);
        aiStatusLabel.setForeground(ready
                ? new java.awt.Color(0x15, 0x80, 0x3D)
                : new java.awt.Color(0x64, 0x74, 0x8B));
    }

    private String selectedModel() {
        Object value = modelCombo.getSelectedItem();
        return value == null ? "" : value.toString().trim();
    }

    private void pauseMonitoring() {
        MonitorProfile current = dao.loadProfile();
        if (current.mode() != MonitorMode.MANUAL) {
            JOptionPane.showMessageDialog(this,
                    "Chế độ Theo lịch tự bật/tắt theo lịch, không tạm dừng bằng tay."
                            + " Đổi sang Thủ công (MANUAL) rồi bấm Lưu cấu hình.",
                    "Không áp dụng", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        boolean ok = dao.saveProfile(current.withManualEnabled(false));
        if (!ok) {
            JOptionPane.showMessageDialog(this, "Không lưu được trạng thái tạm dừng.",
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
            return;
        }
        dao.logAudit("PAUSE_MONITOR", current.mode().name());
        engine.reloadConfig();
        publishStatus();
        updateStatus();
        JOptionPane.showMessageDialog(this, "Đã tạm dừng giám sát (chế độ Thủ công).",
                "Giám sát cảnh báo", JOptionPane.INFORMATION_MESSAGE);
    }

    private void publishStatus() {
        if (statusPublisher != null) {
            statusPublisher.run();
        }
    }

    private MonitorMode currentMode() {
        return scheduledRadio.isSelected() ? MonitorMode.SCHEDULED : MonitorMode.MANUAL;
    }

    private Set<DayOfWeek> selectedDays() {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (Map.Entry<DayOfWeek, JCheckBox> entry : dayBoxes.entrySet()) {
            if (entry.getValue().isSelected()) {
                days.add(entry.getKey());
            }
        }
        return days;
    }

    private Set<MonitorAlertType> selectedTypes() {
        Set<MonitorAlertType> types = EnumSet.noneOf(MonitorAlertType.class);
        for (Map.Entry<MonitorAlertType, JCheckBox> entry : typeBoxes.entrySet()) {
            if (entry.getKey().isSupported() && entry.getValue().isSelected()) {
                types.add(entry.getKey());
            }
        }
        return types;
    }

    private Set<String> selectedClientIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (Map.Entry<String, JCheckBox> entry : clientBoxes.entrySet()) {
            if (entry.getValue().isSelected()) {
                ids.add(entry.getKey());
            }
        }
        return ids;
    }

    // ------------------------------------------------------------------
    // Hiển thị
    // ------------------------------------------------------------------

    private void setAllClients(boolean selected) {
        for (JCheckBox box : clientBoxes.values()) {
            box.setSelected(selected);
        }
        updateCounts();
    }

    private void setAllTypes(boolean selected) {
        for (Map.Entry<MonitorAlertType, JCheckBox> entry : typeBoxes.entrySet()) {
            if (entry.getKey().isSupported()) {
                entry.getValue().setSelected(selected);
            }
        }
        updateCounts();
    }

    private void updateCounts() {
        clientCountLabel.setText("Đã chọn " + selectedClientIds().size() + " thiết bị");
        typeCountLabel.setText("Đã chọn " + selectedTypes().size() + " loại cảnh báo");
    }

    /**
     * Đồng bộ trạng thái enable/disable + lý do cho các điều khiển phụ thuộc
     * chế độ. Gọi mỗi khi đổi MANUAL/SCHEDULED và sau khi nạp/lưu cấu hình.
     */
    private void updateControlState() {
        MonitorMode mode = currentMode();
        boolean scheduled = MonitorConfigControls.scheduleInputsEnabled(mode);
        String fieldTip = MonitorConfigControls.scheduleFieldTooltip(mode);
        startField.setEnabled(scheduled);
        startField.setToolTipText(scheduled ? "HH:mm" : fieldTip);
        endField.setEnabled(scheduled);
        endField.setToolTipText(scheduled
                ? "HH:mm — nhỏ hơn giờ bắt đầu nghĩa là qua ngày" : fieldTip);
        zoneField.setEnabled(scheduled);
        zoneField.setToolTipText(scheduled
                ? "ZoneId Java, ví dụ Asia/Ho_Chi_Minh" : fieldTip);
        for (JCheckBox box : dayBoxes.values()) {
            box.setEnabled(scheduled);
            box.setToolTipText(scheduled ? "Ngày áp dụng lịch" : fieldTip);
        }
        scheduleHintLabel.setText(MonitorConfigControls.scheduleHint(mode));

        boolean manual = MonitorConfigControls.manualButtonsEnabled(mode);
        String manualTip = MonitorConfigControls.manualButtonsTooltip(mode);
        enableButton.setEnabled(manual);
        enableButton.setToolTipText(manualTip != null ? manualTip
                : "Lưu cấu hình và bật giám sát ngay (chế độ Thủ công)");
        pauseButton.setEnabled(manual);
        pauseButton.setToolTipText(manualTip != null ? manualTip
                : "Tạm dừng giám sát (chế độ Thủ công)");
    }

    private void updateStatus() {
        MonitorProfile profile = engine.profile();
        boolean active = engine.isActive();
        statusLabel.setText((active ? "ĐANG GIÁM SÁT" : "TẠM DỪNG")
                + " — " + profile.describeSchedule());
        statusLabel.setForeground(active
                ? new java.awt.Color(0x15, 0x80, 0x3D)
                : new java.awt.Color(0xB4, 0x53, 0x09));
    }

    /** Yêu cầu đọc lại cảnh báo; {@code manual} chỉ để ghi audit thao tác dự phòng. */
    private void refreshAlerts(boolean manual) {
        if (manual) {
            dao.logAudit("VIEW_MONITOR_EVIDENCE", "dashboard");
        }
        alertFeed.requestRefresh();
    }

    /** Vẽ bảng gọn trên EDT; chỉ dựng lại khi tập cảnh báo thật sự đổi. */
    private void applyAlerts(List<MonitorAlert> alerts) {
        if (!javax.swing.SwingUtilities.isEventDispatchThread()) {
            List<MonitorAlert> copy = alerts == null ? List.of() : alerts;
            javax.swing.SwingUtilities.invokeLater(() -> applyAlerts(copy));
            return;
        }
        List<MonitorAlert> safe = alerts == null ? List.of() : alerts;
        if (MonitorAlertView.sameIds(renderedAlertIds, safe)) {
            updateStatus();
            return;
        }
        int selectedRow = alertsTable.getSelectedRow();
        alertsModel.setRowCount(0);
        for (MonitorAlert alert : safe) {
            alertsModel.addRow(MonitorAlertView.mainRow(
                    alert, Collections.unmodifiableMap(clientsById), ZoneId.systemDefault()));
        }
        List<Long> ids = new ArrayList<>(safe.size());
        for (MonitorAlert alert : safe) {
            ids.add(alert.id());
        }
        renderedAlertIds = ids;
        if (selectedRow >= 0 && selectedRow < alertsModel.getRowCount()) {
            alertsTable.setRowSelectionInterval(selectedRow, selectedRow);
        }
        updateStatus();
    }

    /** Mở cửa sổ lớn, chỉ một cửa sổ tại một thời điểm. */
    private void openExpandedWindow() {
        if (expandedWindow != null && expandedWindow.isDisplayable()) {
            expandedWindow.toFront();
            return;
        }
        dao.logAudit("VIEW_MONITOR_EVIDENCE", "expanded");
        // Owner là chính dialog này để cửa sổ mở rộng không chìm sau Dashboard.
        expandedWindow = new MonitorAlertsWindow(this,
                () -> dao.getRecentAlerts(MonitorAlertView.EXPANDED_ROW_LIMIT),
                Collections.unmodifiableMap(clientsById),
                ZoneId.systemDefault());
        expandedWindow.setVisible(true);
    }

    private static String displayName(ClientRecord client) {
        return MonitorAlertView.displayName(client);
    }

    private static String shortId(String id) {
        return MonitorAlertView.shortId(id);
    }

    private static String dayLabel(DayOfWeek day) {
        return switch (day) {
            case MONDAY -> "T2";
            case TUESDAY -> "T3";
            case WEDNESDAY -> "T4";
            case THURSDAY -> "T5";
            case FRIDAY -> "T6";
            case SATURDAY -> "T7";
            case SUNDAY -> "CN";
        };
    }
}
