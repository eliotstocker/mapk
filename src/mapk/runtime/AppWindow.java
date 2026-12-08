package mapk.runtime;

import android.app.Notification;
import android.app.PendingIntent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.Timer;

public final class AppWindow {
    public interface Callbacks {
        void onBackRequested();
        void onWindowClosing();
    }

    private final String appTitle;
    private final JFrame frame;
    private final JPanel contentHost;
    private final JButton backButton;
    private final JLabel titleLabel;
    private final JButton modeButton;
    private final JPanel notificationBar;
    private final ToastOverlay toastLabel;
    private Timer toastTimer;
    private View currentRoot;
    private int activeNotificationId = -1;
    private int modeIndex = 0; //0=Desktop, 1=Tablet, 2=Phone
    private boolean resizable = true;
    private JMenu viewMenu;
    private JMenuItem desktopItem;
    private JMenuItem tabletItem;
    private JMenuItem phoneItem;

    public AppWindow(String appTitle, Callbacks callbacks) {
        this(appTitle, null, callbacks);
    }

    public AppWindow(String appTitle, BufferedImage appIcon, Callbacks callbacks) {
        this.appTitle = appTitle != null ? appTitle : "";
        this.frame = new JFrame(this.appTitle);
        if(appIcon != null) {
            this.frame.setIconImage(appIcon);
        }
        this.frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        this.frame.setMinimumSize(new Dimension(360, 480));
        this.frame.setSize(960, 680);
        this.frame.setLocationRelativeTo(null);

        JPanel rootContainer = new JPanel(new BorderLayout());
        rootContainer.setBackground(Color.WHITE);

        JPanel topBar = new JPanel(new BorderLayout(8, 0));
        topBar.setBackground(new Color(0xF3F4F6));
        topBar.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xDFE2E6)),
            BorderFactory.createEmptyBorder(6, 10, 6, 10)
        ));

        backButton = new JButton("Back");
        backButton.setFocusable(false);
        backButton.setEnabled(false);
        backButton.addActionListener(e -> callbacks.onBackRequested());

        titleLabel = new JLabel(this.appTitle, SwingConstants.LEFT);
        titleLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        titleLabel.setForeground(new Color(0x1F2328));
        if(appIcon != null) {
            titleLabel.setIcon(new ImageIcon(AppIconLoader.scaleSquare(appIcon, 20)));
            titleLabel.setIconTextGap(8);
        }

        JPanel leftGroup = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        leftGroup.setOpaque(false);
        leftGroup.add(backButton);
        leftGroup.add(titleLabel);

        modeButton = new JButton("Desktop 960x680");
        modeButton.setFocusable(false);
        modeButton.addActionListener(e -> cycleWindowMode());

        topBar.add(leftGroup, BorderLayout.WEST);
        topBar.add(modeButton, BorderLayout.EAST);

        contentHost = new JPanel(new BorderLayout());
        contentHost.setBackground(Color.WHITE);

        notificationBar = new JPanel(new BorderLayout(10, 0));
        notificationBar.setBackground(new Color(0xF3F4F6));
        notificationBar.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, new Color(0xDFE2E6)),
            BorderFactory.createEmptyBorder(8, 12, 8, 12)
        ));
        notificationBar.setVisible(false);

        rootContainer.add(topBar, BorderLayout.NORTH);
        rootContainer.add(contentHost, BorderLayout.CENTER);
        rootContainer.add(notificationBar, BorderLayout.SOUTH);

        frame.setContentPane(rootContainer);

        toastLabel = new ToastOverlay();
        toastLabel.setVisible(false);
        frame.getLayeredPane().add(toastLabel, JLayeredPane.POPUP_LAYER);

        frame.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                layoutToast();
            }
        });

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                callbacks.onWindowClosing();
            }
        });

        installMenuBar(callbacks);
    }

    private void installMenuBar(Callbacks callbacks) {
        int cmdMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar menuBar = new JMenuBar();

        JMenu navMenu = new JMenu("Navigation");
        JMenuItem backItem = new JMenuItem("Back");
        backItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_OPEN_BRACKET, cmdMask));
        backItem.addActionListener(e -> callbacks.onBackRequested());
        navMenu.add(backItem);

        JMenuItem reloadItem = new JMenuItem("Reload WebView");
        reloadItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_R, cmdMask));
        reloadItem.addActionListener(e -> reloadWebViews(currentRoot));
        navMenu.add(reloadItem);

        viewMenu = new JMenu("View");
        desktopItem = new JMenuItem("Desktop Mode (960x680)");
        desktopItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_1, cmdMask));
        desktopItem.addActionListener(e -> applyMode(0, 960, 680, "Desktop 960x680"));

        tabletItem = new JMenuItem("Tablet Mode (768x1024)");
        tabletItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_2, cmdMask));
        tabletItem.addActionListener(e -> applyMode(1, 768, 1024, "Tablet 768x1024"));

        phoneItem = new JMenuItem("Phone Mode (412x840)");
        phoneItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_3, cmdMask));
        phoneItem.addActionListener(e -> applyMode(2, 412, 840, "Phone 412x840"));

        viewMenu.add(desktopItem);
        viewMenu.add(tabletItem);
        viewMenu.add(phoneItem);

        menuBar.add(navMenu);
        menuBar.add(viewMenu);
        frame.setJMenuBar(menuBar);
    }

    public void setResizable(boolean resizable) {
        this.resizable = resizable;
        frame.setResizable(resizable);
        modeButton.setVisible(resizable);
        if(viewMenu != null) {
            viewMenu.setEnabled(resizable);
        }
        if(desktopItem != null) {
            desktopItem.setEnabled(resizable);
        }
        if(tabletItem != null) {
            tabletItem.setEnabled(resizable);
        }
        if(phoneItem != null) {
            phoneItem.setEnabled(resizable);
        }
        if(!resizable && !frame.isVisible()) {
            modeIndex = 2;
            modeButton.setText("Phone 412x840");
            frame.setSize(412, 840);
            frame.setLocationRelativeTo(null);
        }
    }

    private void cycleWindowMode() {
        if(!resizable) {
            return;
        }
        int next = (modeIndex + 1) % 3;
        switch(next) {
            case 0: applyMode(0, 960, 680, "Desktop 960x680"); break;
            case 1: applyMode(1, 768, 1024, "Tablet 768x1024"); break;
            default: applyMode(2, 412, 840, "Phone 412x840"); break;
        }
    }

    private void applyMode(int idx, int w, int h, String label) {
        if(!resizable) {
            return;
        }
        modeIndex = idx;
        modeButton.setText(label);
        frame.setSize(w, h);
        frame.revalidate();
    }

    private static void reloadWebViews(View view) {
        if(view == null) {
            return;
        }
        if(view instanceof WebView) {
            ((WebView) view).reload();
        }
        if(view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for(int i = 0; i < vg.getChildCount(); i++) {
                reloadWebViews(vg.getChildAt(i));
            }
        }
    }

    public String getTitle() {
        return frame.getTitle();
    }

    public void setActivityHeader(String title, boolean canGoBack) {
        String resolved = (title != null && !title.isEmpty()) ? title : appTitle;
        titleLabel.setText(resolved);
        frame.setTitle(resolved);
        backButton.setEnabled(canGoBack);
    }

    public void setContentView(View root) {
        if(currentRoot != null && currentRoot != root) {
            ViewGroup.dispatchAttached(currentRoot, false);
        }
        contentHost.removeAll();
        currentRoot = root;
        if(root != null) {
            contentHost.add(root.getSwingComponent(), BorderLayout.CENTER);
        }
        contentHost.revalidate();
        contentHost.repaint();
        if(root != null && frame.isVisible()) {
            ViewGroup.dispatchAttached(root, true);
        }
    }

    public void show() {
        frame.setVisible(true);
        frame.toFront();
        frame.requestFocus();
        if(currentRoot != null && !currentRoot.isAttachedToWindow()) {
            ViewGroup.dispatchAttached(currentRoot, true);
        }
    }

    public void toFront() {
        frame.toFront();
        frame.requestFocus();
    }

    public void dispose() {
        if(currentRoot != null) {
            ViewGroup.dispatchAttached(currentRoot, false);
            currentRoot = null;
        }
        frame.dispose();
    }

    public void showNotification(int id, Notification notification, Consumer<PendingIntent> onAction) {
        if(notification == null) {
            return;
        }
        activeNotificationId = id;
        notificationBar.removeAll();

        JPanel infoPanel = new JPanel();
        infoPanel.setLayout(new BoxLayout(infoPanel, BoxLayout.Y_AXIS));
        infoPanel.setOpaque(false);

        String titleText = notification.title != null ? notification.title.toString() : appTitle;
        JLabel nTitle = new JLabel(titleText);
        nTitle.setFont(new Font("SansSerif", Font.BOLD, 12));
        nTitle.setForeground(new Color(0x1F2328));
        infoPanel.add(nTitle);

        if(notification.text != null && notification.text.length() > 0) {
            JLabel nSub = new JLabel(notification.text.toString());
            nSub.setFont(new Font("SansSerif", Font.PLAIN, 11));
            nSub.setForeground(new Color(0x57606A));
            infoPanel.add(nSub);
        }

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        controls.setOpaque(false);
        if(notification.contentIntent != null && onAction != null) {
            JButton toggleBtn = new JButton("Play / Pause");
            toggleBtn.setFocusable(false);
            toggleBtn.addActionListener(e -> onAction.accept(notification.contentIntent));
            controls.add(toggleBtn);
        }
        for(Notification.Action action : notification.actions) {
            if(action.actionIntent == null || onAction == null) {
                continue;
            }
            String label = action.title != null && action.title.length() > 0
                ? action.title.toString()
                : "Action";
            JButton btn = new JButton(label);
            btn.setFocusable(false);
            btn.addActionListener(e -> onAction.accept(action.actionIntent));
            controls.add(btn);
        }

        notificationBar.add(infoPanel, BorderLayout.CENTER);
        notificationBar.add(controls, BorderLayout.EAST);
        notificationBar.setVisible(true);
        notificationBar.revalidate();
        notificationBar.repaint();
    }

    public void clearNotification(int id) {
        if(id >= 0 && activeNotificationId != id) {
            return;
        }
        activeNotificationId = -1;
        notificationBar.removeAll();
        notificationBar.setVisible(false);
        notificationBar.revalidate();
        notificationBar.repaint();
    }

    public void showBackgroundServiceView(String appName, Runnable onReopen) {
        if(currentRoot != null) {
            ViewGroup.dispatchAttached(currentRoot, false);
            currentRoot = null;
        }
        contentHost.removeAll();

        JPanel bgPanel = new JPanel(new GridBagLayout());
        bgPanel.setBackground(new Color(0xF6F8FA));

        JPanel box = new JPanel();
        box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
        box.setOpaque(false);

        JLabel label = new JLabel("Running in background");
        label.setFont(new Font("SansSerif", Font.BOLD, 16));
        label.setForeground(new Color(0x1F2328));
        label.setAlignmentX(Component.CENTER_ALIGNMENT);
        box.add(label);

        box.add(Box.createVerticalStrut(12));

        String btnText = "Reopen " + (appName != null && !appName.isEmpty() ? appName : appTitle);
        JButton reopenBtn = new JButton(btnText);
        reopenBtn.setFocusable(false);
        reopenBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        reopenBtn.addActionListener(e -> {
            if(onReopen != null) {
                onReopen.run();
            }
        });
        box.add(reopenBtn);

        bgPanel.add(box);
        contentHost.add(bgPanel, BorderLayout.CENTER);
        contentHost.revalidate();
        contentHost.repaint();
    }

    public void showToast(CharSequence text, int durationMs) {
        if(toastTimer != null) {
            toastTimer.stop();
        }
        toastLabel.setText(text != null ? text.toString() : "");
        layoutToast();
        toastLabel.setVisible(true);
        toastTimer = new Timer(Math.max(800, durationMs), e -> toastLabel.setVisible(false));
        toastTimer.setRepeats(false);
        toastTimer.start();
    }

    private void layoutToast() {
        Dimension d = toastLabel.getPreferredSize();
        int pw = frame.getLayeredPane().getWidth();
        int ph = frame.getLayeredPane().getHeight();
        int x = Math.max(12, (pw - d.width) / 2);
        int y = Math.max(12, ph - d.height - 28);
        toastLabel.setBounds(x, y, d.width, d.height);
    }

    private static final class ToastOverlay extends JLabel {
        ToastOverlay() {
            setOpaque(false);
            setForeground(Color.WHITE);
            setFont(new Font("SansSerif", Font.PLAIN, 13));
            setBorder(BorderFactory.createEmptyBorder(9, 16, 9, 16));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(new Color(28, 32, 38, 225));
            g2.fillRoundRect(0, 0, getWidth(), getHeight(), 18, 18);
            g2.dispose();
            super.paintComponent(g);
        }
    }
}
