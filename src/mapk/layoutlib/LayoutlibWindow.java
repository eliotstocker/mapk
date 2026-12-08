package mapk.layoutlib;

import com.android.ide.common.rendering.api.RenderSession;
import mapk.runtime.AppIconLoader;
import mapk.runtime.MacWindowChrome;
import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.geom.AffineTransform;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseMotionAdapter;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferInt;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

final class LayoutlibWindow {
    static final int CALLBACK_TIMER_MS = 16;
    private static final int DEFAULT_TITLEBAR_HEIGHT_PX = 28;

    private final String appTitle;
    private final JFrame frame;
    private final SkiaCanvasPanel canvasPanel;
    private volatile LayoutlibRuntime runtime;
    private final Timer callbackTimer;
    private final PerfStats.LiveReporter livePerf;
    private long chromeId;
    private boolean overlayMode;
    private boolean backEnabled;
    private boolean resizable = true;
    private JMenu viewMenu;
    private JMenuItem desktopItem;
    private JMenuItem tabletItem;
    private JMenuItem phoneItem;
    private int titlebarHeightPx = DEFAULT_TITLEBAR_HEIGHT_PX;

    LayoutlibWindow(String appTitle, AppIconLoader.LoadedIcon loadedIcon, int widthPx, int heightPx,
            boolean darkMode, boolean initialResizable) {
        this.appTitle = appTitle != null ? appTitle : "";
        this.livePerf = Boolean.getBoolean("mapk.perf") ? new PerfStats.LiveReporter() : null;
        this.frame = new JFrame(this.appTitle);
        if(loadedIcon != null && loadedIcon.image != null) {
            this.frame.setIconImage(loadedIcon.image);
        }
        this.frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        this.frame.setMinimumSize(new Dimension(360, 480));

        Color initialBg = darkMode ? new Color(0x12, 0x12, 0x12) : Color.WHITE;
        JPanel rootContainer = new JPanel(new BorderLayout());
        rootContainer.setBackground(initialBg);

        canvasPanel = new SkiaCanvasPanel(widthPx, heightPx, initialBg, loadedIcon);
        rootContainer.add(canvasPanel, BorderLayout.CENTER);
        frame.setContentPane(rootContainer);
        installMenuBar();
        setResizable(initialResizable);

        android.webkit.WebView.setHost(new android.webkit.WebView.Host() {
            @Override
            public String getWindowTitle() {
                return frame.getTitle();
            }

            @Override
            public int getCanvasOffsetX() {
                return frame.getRootPane() != null
                    ? SwingUtilities.convertPoint(canvasPanel, 0, 0, frame.getRootPane()).x
                    : canvasPanel.getX();
            }

            @Override
            public int getCanvasOffsetY() {
                return frame.getRootPane() != null
                    ? SwingUtilities.convertPoint(canvasPanel, 0, 0, frame.getRootPane()).y
                    : canvasPanel.getY();
            }

            @Override
            public boolean isWindowShowing() {
                return canvasPanel.isShowing() && !canvasPanel.isSplashVisible();
            }

            @Override
            public void postToUi(Runnable action) {
                LayoutlibRuntime rt = runtime;
                if(rt != null) {
                    rt.postToSession(action);
                }
            }
        });

        callbackTimer = new Timer(CALLBACK_TIMER_MS, e -> {
            LayoutlibRuntime rt = runtime;
            if(rt != null) {
                rt.tickCallbacks();
            }
        });

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                callbackTimer.stop();
                canvasPanel.stopSplashTimer();
                canvasPanel.stopToastTimer();
                if(livePerf != null) {
                    livePerf.stop();
                }
                MacWindowChrome.detach(chromeId);
                chromeId = 0L;
                mapk.runtime.MacWebView.clearOverlay(frame.getTitle());
                android.webkit.WebView.destroyAll();
                android.webkit.WebView.setHost(null);
                LayoutlibRuntime rt = runtime;
                if(rt != null) {
                    rt.getToastOverlay().setChangeListener(null);
                    rt.shutdown();
                }
                frame.dispose();
                System.exit(0);
            }
        });

        frame.pack();
        frame.setLocationRelativeTo(null);
    }

    int getTitlebarHeightPx() {
        return titlebarHeightPx;
    }

    void bindRuntimeForBoot(LayoutlibRuntime rt) {
        this.runtime = rt;
        if(rt == null) {
            return;
        }
        if(this.livePerf != null) {
            rt.setPerfSink(this.livePerf);
        }
        rt.setHostTitlebarHeight(titlebarHeightPx);
    }

    void activateRuntime(LayoutlibRuntime rt) {
        bindRuntimeForBoot(rt);
        if(rt == null) {
            return;
        }
        rt.setFrameListener(img -> {
            long queuedNs = livePerf != null ? System.nanoTime() : 0L;
            SwingUtilities.invokeLater(() -> {
                canvasPanel.setFrame(img, queuedNs);
                android.webkit.WebView.syncAllFrames();
                syncWebViewOverlay(img);
            });
        });
        rt.setTitleListener(frame::setTitle);
        rt.setBackEnabledListener(enabled -> {
            backEnabled = enabled;
            if(chromeId != 0) {
                MacWindowChrome.setBackEnabled(chromeId, enabled);
            }
        });
        rt.setEdgeToEdgeListener(this::setOverlayMode);
        setResizable(rt.isCurrentActivityResizable());
        rt.setResizableListener(this::setResizable);
        ToastOverlay overlay = rt.getToastOverlay();
        canvasPanel.setToastOverlay(overlay);
        overlay.setChangeListener(() -> SwingUtilities.invokeLater(canvasPanel::onToastChanged));

        int curW = canvasPanel.getWidth();
        int curH = canvasPanel.getHeight();
        if(curW > 0 && curH > 0 && (curW != rt.getWidthPx() || curH != rt.getHeightPx())) {
            rt.resize(curW, curH);
        }
        if(!callbackTimer.isRunning()) {
            callbackTimer.start();
        }
    }

    void dismissSplash() {
        canvasPanel.dismissSplashImmediately();
    }

    void disposeOnFailure() {
        callbackTimer.stop();
        canvasPanel.stopSplashTimer();
        canvasPanel.stopToastTimer();
        LayoutlibRuntime rt = runtime;
        if(rt != null) {
            rt.getToastOverlay().setChangeListener(null);
        }
        if(livePerf != null) {
            livePerf.stop();
        }
        MacWindowChrome.detach(chromeId);
        chromeId = 0L;
        mapk.runtime.MacWebView.clearOverlay(frame.getTitle());
        android.webkit.WebView.destroyAll();
        android.webkit.WebView.setHost(null);
        frame.dispose();
    }

    private void syncWebViewOverlay(BufferedImage img) {
        if(!android.webkit.WebView.hasVisibleNativeWebView() || img == null || canvasPanel.isSplashVisible()) {
            mapk.runtime.MacWebView.clearOverlay(frame.getTitle());
            return;
        }
        int w = img.getWidth();
        int h = img.getHeight();
        if(w < 1 || h < 1) {
            return;
        }
        int[] pixels = null;
        boolean premult = img.getType() == BufferedImage.TYPE_INT_ARGB_PRE;
        if((premult || img.getType() == BufferedImage.TYPE_INT_ARGB)
                && img.getRaster().getDataBuffer() instanceof DataBufferInt dbi
                && dbi.getOffset() == 0 && dbi.getData().length >= w * h) {
            pixels = dbi.getData();
        } else {
            pixels = img.getRGB(0, 0, w, h, null, 0, w);
            premult = false;
        }
        int offX = frame.getRootPane() != null
            ? SwingUtilities.convertPoint(canvasPanel, 0, 0, frame.getRootPane()).x
            : canvasPanel.getX();
        int offY = frame.getRootPane() != null
            ? SwingUtilities.convertPoint(canvasPanel, 0, 0, frame.getRootPane()).y
            : canvasPanel.getY();
        mapk.runtime.MacWebView.updateOverlay(frame.getTitle(), offX, offY, pixels, w, h, premult);
    }

    void show() {
        frame.setVisible(true);
        chromeId = MacWindowChrome.attach(
            frame.getTitle(),
            () -> {
                LayoutlibRuntime rt = runtime;
                if(rt != null) {
                    rt.handleBackPressed();
                }
            },
            h -> {
                titlebarHeightPx = h;
                LayoutlibRuntime rt = runtime;
                if(rt != null) {
                    rt.setHostTitlebarHeight(h);
                }
                canvasPanel.invalidateTitlebarBlur();
                canvasPanel.repaint();
            }
        );
        if(chromeId != 0L) {
            MacWindowChrome.setBackEnabled(chromeId, backEnabled);
        }
    }

    private void setOverlayMode(boolean overlay) {
        if(this.overlayMode == overlay) {
            return;
        }
        this.overlayMode = overlay;
        JRootPane rootPane = frame.getRootPane();
        if(rootPane != null) {
            rootPane.putClientProperty("apple.awt.fullWindowContent", overlay);
            rootPane.putClientProperty("apple.awt.transparentTitleBar", overlay);
            rootPane.putClientProperty("apple.awt.windowTitleVisible", !overlay);
            rootPane.revalidate();
            rootPane.repaint();
        }
        canvasPanel.invalidateTitlebarBlur();
        canvasPanel.repaint();
    }

    private void installMenuBar() {
        int cmdMask = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar menuBar = new JMenuBar();

        JMenu navMenu = new JMenu("Navigation");
        JMenuItem backItem = new JMenuItem("Back");
        backItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_OPEN_BRACKET, cmdMask));
        backItem.addActionListener(e -> {
            LayoutlibRuntime rt = runtime;
            if(rt != null) {
                rt.handleBackPressed();
            }
        });
        navMenu.add(backItem);

        viewMenu = new JMenu("View");
        desktopItem = new JMenuItem("Desktop Mode (960x680)");
        desktopItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_1, cmdMask));
        desktopItem.addActionListener(e -> applyMode(960, 680));

        tabletItem = new JMenuItem("Tablet Mode (768x1024)");
        tabletItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_2, cmdMask));
        tabletItem.addActionListener(e -> applyMode(768, 1024));

        phoneItem = new JMenuItem("Phone Mode (412x840)");
        phoneItem.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_3, cmdMask));
        phoneItem.addActionListener(e -> applyMode(412, 840));

        viewMenu.add(desktopItem);
        viewMenu.add(tabletItem);
        viewMenu.add(phoneItem);

        menuBar.add(navMenu);
        menuBar.add(viewMenu);
        frame.setJMenuBar(menuBar);
    }

    private void setResizable(boolean resizable) {
        this.resizable = resizable;
        frame.setResizable(resizable);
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
    }

    private void applyMode(int w, int h) {
        if(!resizable) {
            return;
        }
        canvasPanel.setPreferredSize(new Dimension(w, h));
        frame.pack();
        frame.setLocationRelativeTo(null);
        LayoutlibRuntime rt = runtime;
        if(rt != null) {
            rt.resize(w, h);
            android.webkit.WebView.syncAllFrames();
        }
    }

    private final class SkiaCanvasPanel extends JPanel {
        private static final long SPLASH_FADE_MS = 180L;

        private BufferedImage currentFrame;
        private BufferedImage blurredTitlebar;
        private BufferedImage blurS1;
        private BufferedImage blurS2;
        private BufferedImage blurOut;
        private boolean blurredTitlebarLight = true;
        private int blurredTitlebarHeight;
        private boolean ignoringTitlebarTouch;
        private int lastResizedW;
        private int lastResizedH;
        private long frameQueuedNs;
        private long lastBlurNs;
        private AppIconLoader.LoadedIcon splashIcon;
        private final Color splashFallbackBg;
        private BufferedImage cachedSplash;
        private int cachedSplashW;
        private int cachedSplashH;
        private int cachedSplashPxW;
        private int cachedSplashPxH;
        private boolean splashActive = true;
        private float splashAlpha = 1.0f;
        private Timer splashFadeTimer;
        private long splashFadeStartMs;
        private ToastOverlay toastOverlay;
        private Timer toastTimer;

        SkiaCanvasPanel(int widthPx, int heightPx, Color initialBg, AppIconLoader.LoadedIcon splashIcon) {
            this.lastResizedW = widthPx;
            this.lastResizedH = heightPx;
            this.splashIcon = splashIcon;
            this.splashFallbackBg = initialBg;
            setPreferredSize(new Dimension(widthPx, heightPx));
            setOpaque(true);
            setBackground(initialBg);
            setFocusable(true);

            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if(overlayMode && e.getY() < titlebarHeightPx) {
                        ignoringTitlebarTouch = true;
                        return;
                    }
                    ignoringTitlebarTouch = false;
                    requestFocusInWindow();
                    LayoutlibRuntime rt = runtime;
                    if(rt != null) {
                        rt.dispatchTouch(RenderSession.TouchEventType.PRESS, e.getX(), e.getY());
                    }
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    if(ignoringTitlebarTouch) {
                        ignoringTitlebarTouch = false;
                        return;
                    }
                    LayoutlibRuntime rt = runtime;
                    if(rt != null) {
                        rt.dispatchTouch(RenderSession.TouchEventType.RELEASE, e.getX(), e.getY());
                    }
                }
            });

            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    if(ignoringTitlebarTouch) {
                        return;
                    }
                    LayoutlibRuntime rt = runtime;
                    if(rt != null) {
                        rt.dispatchTouch(RenderSession.TouchEventType.DRAG, e.getX(), e.getY());
                    }
                }
            });

            addMouseWheelListener(e -> {
                LayoutlibRuntime rt = runtime;
                if(rt != null) {
                    rt.dispatchScroll(e.getX(), e.getY(), e.getPreciseWheelRotation());
                }
            });

            addKeyListener(new KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    LayoutlibRuntime rt = runtime;
                    if(rt != null) {
                        rt.dispatchKey(e);
                    }
                }

                @Override
                public void keyReleased(KeyEvent e) {
                    LayoutlibRuntime rt = runtime;
                    if(rt != null) {
                        rt.dispatchKey(e);
                    }
                }

                @Override
                public void keyTyped(KeyEvent e) {
                    LayoutlibRuntime rt = runtime;
                    if(rt != null) {
                        rt.dispatchKey(e);
                    }
                }
            });

            addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    if(!resizable) {
                        return;
                    }
                    int w = getWidth();
                    int h = getHeight();
                    if(w > 0 && h > 0 && (w != lastResizedW || h != lastResizedH)) {
                        lastResizedW = w;
                        lastResizedH = h;
                        LayoutlibRuntime rt = runtime;
                        if(rt != null) {
                            rt.resize(w, h);
                            android.webkit.WebView.syncAllFrames();
                        } else {
                            repaint();
                        }
                    }
                }
            });
        }

        boolean isSplashVisible() {
            return splashActive && splashAlpha > 0f;
        }

        void stopSplashTimer() {
            if(splashFadeTimer != null) {
                splashFadeTimer.stop();
                splashFadeTimer = null;
            }
        }

        void setToastOverlay(ToastOverlay overlay) {
            this.toastOverlay = overlay;
            onToastChanged();
        }

        void onToastChanged() {
            if(toastOverlay != null && toastOverlay.isActive()) {
                if(toastTimer == null) {
                    toastTimer = new Timer(CALLBACK_TIMER_MS, e -> onToastTick());
                }
                if(!toastTimer.isRunning()) {
                    toastTimer.start();
                }
            } else {
                stopToastTimer();
            }
            repaint();
        }

        private void onToastTick() {
            if(toastOverlay == null || !toastOverlay.tick()) {
                stopToastTimer();
            }
            repaint();
        }

        void stopToastTimer() {
            if(toastTimer != null) {
                toastTimer.stop();
                toastTimer = null;
            }
        }

        void dismissSplashImmediately() {
            finishSplash();
        }

        void invalidateTitlebarBlur() {
            this.blurredTitlebar = null;
        }

        void setFrame(BufferedImage img, long queuedNs) {
            this.currentFrame = img;
            this.blurredTitlebar = null;
            this.frameQueuedNs = queuedNs;
            if(img != null && splashActive && splashFadeTimer == null) {
                startSplashFadeOut();
            }
            repaint();
        }

        private void startSplashFadeOut() {
            splashFadeStartMs = System.nanoTime();
            splashFadeTimer = new Timer(CALLBACK_TIMER_MS, e -> {
                long elapsedMs = (System.nanoTime() - splashFadeStartMs) / 1_000_000L;
                float p = Math.min(1f, Math.max(0f, elapsedMs / (float) SPLASH_FADE_MS));
                splashAlpha = (1f - p) * (1f - p);
                if(p >= 1f) {
                    finishSplash();
                } else {
                    repaint();
                }
            });
            splashFadeTimer.start();
        }

        private void finishSplash() {
            stopSplashTimer();
            splashActive = false;
            splashAlpha = 0f;
            splashIcon = null;
            cachedSplash = null;
            repaint();
            android.webkit.WebView.syncAllFrames();
            syncWebViewOverlay(currentFrame);
        }

        @Override
        protected void paintComponent(Graphics g) {
            long t0 = livePerf != null ? System.nanoTime() : 0L;
            long queuedNs = frameQueuedNs;
            frameQueuedNs = 0L;
            lastBlurNs = 0L;
            super.paintComponent(g);
            if(currentFrame != null) {
                g.drawImage(currentFrame, 0, 0, null);
                if(overlayMode && titlebarHeightPx > 0) {
                    paintTranslucentTitlebar((Graphics2D) g);
                }
            }
            if(toastOverlay != null && toastOverlay.isActive()) {
                LayoutlibRuntime rt = runtime;
                toastOverlay.paint((Graphics2D) g, getWidth(), getHeight(), rt != null && rt.isDarkMode());
            }
            if(splashActive && splashAlpha > 0f) {
                paintSplash((Graphics2D) g);
            }
            if(livePerf != null && queuedNs > 0L) {
                long now = System.nanoTime();
                livePerf.onPaint(Math.max(0L, t0 - queuedNs), now - t0, lastBlurNs);
            }
        }

        private void paintSplash(Graphics2D g) {
            int w = getWidth();
            int h = getHeight();
            if(w < 1 || h < 1) {
                return;
            }
            AffineTransform tx = g.getTransform();
            double sx = Math.max(1.0, tx.getScaleX());
            double sy = Math.max(1.0, tx.getScaleY());
            int pxW = Math.max(1, (int) Math.round(w * sx));
            int pxH = Math.max(1, (int) Math.round(h * sy));
            if(cachedSplash == null || cachedSplashW != w || cachedSplashH != h
                    || cachedSplashPxW != pxW || cachedSplashPxH != pxH) {
                BufferedImage buf = new BufferedImage(pxW, pxH, BufferedImage.TYPE_INT_ARGB);
                Graphics2D sg = buf.createGraphics();
                try {
                    sg.scale(sx, sy);
                    AppIconLoader.paintSplash(sg, splashIcon, w, h, splashFallbackBg);
                } finally {
                    sg.dispose();
                }
                cachedSplash = buf;
                cachedSplashW = w;
                cachedSplashH = h;
                cachedSplashPxW = pxW;
                cachedSplashPxH = pxH;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                if(splashAlpha < 1f) {
                    g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, splashAlpha));
                }
                g2.drawImage(cachedSplash, 0, 0, w, h, null);
            } finally {
                g2.dispose();
            }
        }

        private void paintTranslucentTitlebar(Graphics2D g) {
            long blurStart = livePerf != null ? System.nanoTime() : 0L;
            int barW = getWidth();
            int barH = Math.min(titlebarHeightPx, getHeight());
            if(barW < 1 || barH < 1 || currentFrame == null) {
                return;
            }
            if(blurredTitlebar == null || blurredTitlebarHeight != barH) {
                ensureTitlebarBlur(barH);
            }
            if(blurredTitlebar == null) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.72f));
                g2.drawImage(blurredTitlebar, 0, 0, barW, barH, null);
                g2.setComposite(AlphaComposite.SrcOver);
                Color topColor = blurredTitlebarLight
                    ? new Color(255, 255, 255, 58)
                    : new Color(20, 20, 24, 72);
                Color bottomColor = blurredTitlebarLight
                    ? new Color(255, 255, 255, 16)
                    : new Color(20, 20, 24, 18);
                g2.setPaint(new GradientPaint(0, 0, topColor, 0, barH, bottomColor));
                g2.fillRect(0, 0, barW, barH);
            } finally {
                g2.dispose();
                if(livePerf != null) {
                    lastBlurNs += System.nanoTime() - blurStart;
                }
            }
        }

        private void ensureTitlebarBlur(int barH) {
            int srcW = currentFrame.getWidth();
            int srcH = Math.min(barH, currentFrame.getHeight());
            if(srcW < 1 || srcH < 1) {
                return;
            }
            int w1 = Math.max(1, srcW / 4);
            int h1 = Math.max(1, srcH / 4);
            blurS1 = ensureArgbBuffer(blurS1, w1, h1);
            Graphics2D g1 = blurS1.createGraphics();
            try {
                g1.setComposite(AlphaComposite.Src);
                g1.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g1.drawImage(currentFrame, 0, 0, w1, h1, 0, 0, srcW, srcH, null);
            } finally {
                g1.dispose();
            }

            int w2 = Math.max(1, srcW / 8);
            int h2 = Math.max(1, srcH / 8);
            blurS2 = ensureArgbBuffer(blurS2, w2, h2);
            Graphics2D g2 = blurS2.createGraphics();
            try {
                g2.setComposite(AlphaComposite.Src);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g2.drawImage(blurS1, 0, 0, w2, h2, null);
            } finally {
                g2.dispose();
            }

            double sumLum = 0.0;
            int count = w2 * h2;
            DataBuffer db = blurS2.getRaster().getDataBuffer();
            if(db instanceof DataBufferInt dbi) {
                int[] px = dbi.getData();
                int len = Math.min(count, px.length);
                for(int i = 0; i < len; i++) {
                    int rgb = px[i];
                    int r = (rgb >> 16) & 0xFF;
                    int gr = (rgb >> 8) & 0xFF;
                    int b = rgb & 0xFF;
                    sumLum += 0.299 * r + 0.587 * gr + 0.114 * b;
                }
            } else {
                for(int y = 0; y < h2; y++) {
                    for(int x = 0; x < w2; x++) {
                        int rgb = blurS2.getRGB(x, y);
                        int r = (rgb >> 16) & 0xFF;
                        int gr = (rgb >> 8) & 0xFF;
                        int b = rgb & 0xFF;
                        sumLum += 0.299 * r + 0.587 * gr + 0.114 * b;
                    }
                }
            }
            blurredTitlebarLight = count < 1 || (sumLum / count) >= 128.0;

            blurOut = ensureArgbBuffer(blurOut, srcW, srcH);
            Graphics2D gOut = blurOut.createGraphics();
            try {
                gOut.setComposite(AlphaComposite.Src);
                gOut.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                gOut.drawImage(blurS2, 0, 0, srcW, srcH, null);
            } finally {
                gOut.dispose();
            }
            blurredTitlebar = blurOut;
            blurredTitlebarHeight = barH;
        }

        private BufferedImage ensureArgbBuffer(BufferedImage buf, int w, int h) {
            if(buf != null && buf.getWidth() == w && buf.getHeight() == h) {
                return buf;
            }
            return new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        }
    }
}
