package com.parental.client.idle;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Rectangle;

import javax.swing.BorderFactory;
import javax.swing.JWindow;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.parental.common.protocol.IdleState;

/** Non-modal, non-focusable, color-coded idle warning on the Client desktop. */
public final class IdleWarningWindow implements IdleWarningPresenter {

    private static final Logger log = LoggerFactory.getLogger(IdleWarningWindow.class);

    private final boolean headless;
    private JWindow window;
    private JLabel messageLabel;
    private JPanel contentPanel;

    public IdleWarningWindow() {
        this(GraphicsEnvironment.isHeadless());
    }

    IdleWarningWindow(boolean headless) {
        this.headless = headless;
    }

    @Override
    public void show(IdleState state) {
        if (state == null || state == IdleState.DISABLED || state == IdleState.ACTIVE) {
            onEdt(this::hideWindow);
            return;
        }
        if (headless) {
            log.warn("Idle warning {} cannot be displayed in headless mode", state);
            return;
        }
        onEdt(() -> display(state));
    }

    private void display(IdleState state) {
        try {
            ensureWindow();
            Color background;
            Color foreground;
            String text;
            switch (state) {
                case WARNING_YELLOW -> {
                    background = new Color(0xFE, 0xF3, 0xC7);
                    foreground = new Color(0x92, 0x4A, 0x00);
                    text = "Không có thao tác trong 5 giây.";
                }
                case WARNING_RED -> {
                    background = new Color(0xFE, 0xE2, 0xE2);
                    foreground = new Color(0xB9, 0x1C, 0x1C);
                    text = "Không thao tác 10 giây — màn hình sẽ khóa sau 5 giây.";
                }
                case LOCKED -> {
                    background = new Color(0xDC, 0x26, 0x26);
                    foreground = Color.WHITE;
                    text = "Đã gửi yêu cầu khóa màn hình.";
                }
                case LOCK_FAILED -> {
                    background = new Color(0xFE, 0xE2, 0xE2);
                    foreground = new Color(0xB9, 0x1C, 0x1C);
                    text = "Không thể khóa màn hình. Hãy liên hệ quản trị viên.";
                }
                case UNSUPPORTED -> {
                    background = new Color(0xE2, 0xE8, 0xF0);
                    foreground = new Color(0x33, 0x41, 0x55);
                    text = "Thiết bị không hỗ trợ theo dõi thời gian không thao tác.";
                }
                default -> {
                    hideWindow();
                    return;
                }
            }
            contentPanel.setBackground(background);
            contentPanel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(foreground, 2),
                    BorderFactory.createEmptyBorder(12, 16, 12, 16)));
            messageLabel.setForeground(foreground);
            messageLabel.setText(text);
            window.pack();
            placeAtBottomRight(window);
            window.setVisible(true);
            window.toFront();
        } catch (RuntimeException e) {
            log.warn("Could not display idle warning {}: {}", state, e.getMessage());
        }
    }

    private void ensureWindow() {
        if (window != null) {
            return;
        }
        window = new JWindow();
        window.setFocusableWindowState(false);
        window.setAlwaysOnTop(true);
        messageLabel = new JLabel("", SwingConstants.CENTER);
        messageLabel.setFont(messageLabel.getFont().deriveFont(Font.BOLD, 14f));
        contentPanel = new JPanel(new BorderLayout());
        contentPanel.add(messageLabel, BorderLayout.CENTER);
        window.setContentPane(contentPanel);
    }

    private static void placeAtBottomRight(JWindow window) {
        GraphicsConfiguration configuration = GraphicsEnvironment
                .getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
        Rectangle bounds = configuration.getBounds();
        window.setLocation(bounds.x + bounds.width - window.getWidth() - 24,
                bounds.y + bounds.height - window.getHeight() - 48);
    }

    private void hideWindow() {
        if (window != null) {
            window.setVisible(false);
        }
    }

    private static void onEdt(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }
}
