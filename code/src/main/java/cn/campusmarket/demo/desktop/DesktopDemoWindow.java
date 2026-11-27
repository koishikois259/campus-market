package cn.campusmarket.demo.desktop;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

/** Native Windows launcher window for the local Campus Market demo application. */
final class DesktopDemoWindow {
    private static final Color PRIMARY = new Color(37, 99, 235);
    private static final Color SURFACE = new Color(248, 250, 252);
    private static final Color MUTED = new Color(71, 85, 105);

    private final JFrame frame;
    private final JLabel statusLabel;
    private final JLabel urlLabel;
    private final JButton openButton;
    private final JButton resetButton;
    private volatile String demoUrl;

    DesktopDemoWindow(Runnable onReset, Runnable onExit) {
        applyNativeLook();
        frame = new JFrame("校园集市 · 本地演示应用");
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setResizable(false);
        frame.addWindowListener(
                new WindowAdapter() {
                    @Override
                    public void windowClosing(WindowEvent event) {
                        onExit.run();
                    }
                });

        var root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(SURFACE);
        root.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));

        root.add(headerPanel(), BorderLayout.NORTH);

        var center = new JPanel(new GridLayout(3, 1, 0, 6));
        center.setOpaque(false);
        statusLabel = new JLabel("状态：正在启动本地演示服务…");
        statusLabel.setFont(uiFont(Font.BOLD, 13));
        urlLabel = new JLabel("本地地址：准备中");
        urlLabel.setFont(uiFont(Font.PLAIN, 12));
        urlLabel.setForeground(MUTED);
        var accountsLabel = new JLabel("内置演示身份：周同学（买方） · 林同学（卖方） · 审核员（管理员）");
        accountsLabel.setFont(uiFont(Font.PLAIN, 12));
        accountsLabel.setForeground(MUTED);
        center.add(statusLabel);
        center.add(urlLabel);
        center.add(accountsLabel);
        root.add(center, BorderLayout.CENTER);

        openButton = styledButton("打开演示界面", true);
        openButton.setEnabled(false);
        openButton.addActionListener(event -> openDemoSurface());

        resetButton = styledButton("重置演示数据", false);
        resetButton.setEnabled(false);
        resetButton.addActionListener(event -> confirmReset(onReset));

        var exitButton = styledButton("退出应用", false);
        exitButton.addActionListener(event -> onExit.run());

        var actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        actions.setOpaque(false);
        actions.add(resetButton);
        actions.add(exitButton);
        actions.add(openButton);
        root.add(actions, BorderLayout.SOUTH);

        frame.setContentPane(root);
        frame.setPreferredSize(new Dimension(500, 260));
        frame.pack();
        frame.setLocationRelativeTo(null);
    }

    void showWindow() {
        SwingUtilities.invokeLater(() -> frame.setVisible(true));
    }

    void markReady(String url) {
        demoUrl = url;
        SwingUtilities.invokeLater(
                () -> {
                    statusLabel.setText("状态：本地演示服务运行中（模拟支付，未接入真实外部接口）");
                    urlLabel.setText("本地地址：" + url);
                    openButton.setEnabled(true);
                    resetButton.setEnabled(true);
                });
        openDemoSurface();
    }

    void markFailed(Throwable error) {
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        SwingUtilities.invokeLater(
                () -> {
                    statusLabel.setText("状态：启动失败");
                    urlLabel.setText(message);
                    JOptionPane.showMessageDialog(
                            frame,
                            "本地演示服务启动失败：" + message,
                            "启动失败",
                            JOptionPane.ERROR_MESSAGE);
                });
    }

    void closeWindow() {
        SwingUtilities.invokeLater(frame::dispose);
    }

    void openDemoSurface() {
        String target = demoUrl;
        if (target == null) {
            return;
        }
        if (launchAppWindow(target)) {
            return;
        }
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().browse(URI.create(target));
            }
        } catch (IOException ignored) {
            SwingUtilities.invokeLater(
                    () ->
                            JOptionPane.showMessageDialog(
                                    frame,
                                    "请手动在浏览器中打开：" + target,
                                    "提示",
                                    JOptionPane.INFORMATION_MESSAGE));
        }
    }

    private void confirmReset(Runnable onReset) {
        int choice =
                JOptionPane.showConfirmDialog(
                        frame,
                        "确定重置本地演示数据并恢复默认的 4 件示例商品吗？",
                        "重置演示数据",
                        JOptionPane.YES_NO_OPTION);
        if (choice != JOptionPane.YES_OPTION) {
            return;
        }
        resetButton.setEnabled(false);
        statusLabel.setText("状态：正在重置本地演示数据…");
        new Thread(
                        () -> {
                            try {
                                onReset.run();
                                SwingUtilities.invokeLater(
                                        () -> {
                                            statusLabel.setText("状态：已恢复默认演示数据，请刷新演示界面");
                                            resetButton.setEnabled(true);
                                        });
                            } catch (RuntimeException failure) {
                                SwingUtilities.invokeLater(
                                        () -> {
                                            statusLabel.setText("状态：重置失败，请重试");
                                            resetButton.setEnabled(true);
                                            JOptionPane.showMessageDialog(
                                                    frame,
                                                    failure.getMessage(),
                                                    "重置失败",
                                                    JOptionPane.ERROR_MESSAGE);
                                        });
                            }
                        },
                        "demo-reset")
                .start();
    }

    private static boolean launchAppWindow(String url) {
        for (Path browser : browserCandidates()) {
            if (Files.isExecutable(browser)) {
                try {
                    new ProcessBuilder(
                                    browser.toString(),
                                    "--app=" + url,
                                    "--window-size=1280,840")
                            .start();
                    return true;
                } catch (IOException ignored) {
                    // Fall through to next browser or system default.
                }
            }
        }
        return false;
    }

    private static List<Path> browserCandidates() {
        String localAppData = System.getenv("LOCALAPPDATA");
        String programFiles = System.getenv("ProgramFiles");
        String programFilesX86 = System.getenv("ProgramFiles(x86)");
        return List.of(
                pathOrEmpty(programFilesX86, "Microsoft", "Edge", "Application", "msedge.exe"),
                pathOrEmpty(programFiles, "Microsoft", "Edge", "Application", "msedge.exe"),
                pathOrEmpty(programFiles, "Google", "Chrome", "Application", "chrome.exe"),
                pathOrEmpty(programFilesX86, "Google", "Chrome", "Application", "chrome.exe"),
                pathOrEmpty(localAppData, "Google", "Chrome", "Application", "chrome.exe"));
    }

    private static Path pathOrEmpty(String root, String... parts) {
        return root == null || root.isBlank() ? Path.of("") : Path.of(root, parts);
    }

    private static JPanel headerPanel() {
        var header = new JPanel(new GridLayout(2, 1, 0, 4));
        header.setOpaque(false);
        var title = new JLabel("校园集市 · 桌面演示应用");
        title.setFont(uiFont(Font.BOLD, 18));
        var subtitle = new JLabel("本地独立运行（内置嵌入式数据库与模拟支付，用于功能演示）");
        subtitle.setFont(uiFont(Font.PLAIN, 12));
        subtitle.setForeground(MUTED);
        header.add(title);
        header.add(subtitle);
        return header;
    }

    private static JButton styledButton(String text, boolean primary) {
        var button = new JButton(text);
        button.setFont(uiFont(primary ? Font.BOLD : Font.PLAIN, 13));
        button.setFocusPainted(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        if (primary) {
            button.setBackground(PRIMARY);
            button.setForeground(Color.WHITE);
            button.setOpaque(true);
            button.setBorderPainted(false);
            button.setBorder(BorderFactory.createEmptyBorder(8, 16, 8, 16));
        }
        return button;
    }

    private static Font uiFont(int style, int size) {
        return new Font("Microsoft YaHei UI", style, size);
    }

    private static void applyNativeLook() {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Keep default Swing look and feel.
        }
    }
}
