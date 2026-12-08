package mapk.layoutlib;

import android.app.ITransientNotificationCallback;
import android.os.IBinder;
import android.widget.Toast;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;

final class ToastOverlay {
    private static final long SHORT_DURATION_MS = 2000L;
    private static final long LONG_DURATION_MS = 3500L;
    private static final long FADE_IN_MS = 150L;
    private static final long FADE_OUT_MS = 220L;
    private static final int MAX_QUEUED = 5;

    private static final class Entry {
        final IBinder token;
        final String text;
        final long durationMs;
        final ITransientNotificationCallback callback;
        long startNs;

        Entry(IBinder token, String text, long durationMs, ITransientNotificationCallback callback) {
            this.token = token;
            this.text = text;
            this.durationMs = durationMs;
            this.callback = callback;
        }
    }

    private final Consumer<Runnable> sessionPoster;
    private final Deque<Entry> queue = new ArrayDeque<>();
    private Entry active;
    private volatile Runnable onChange;

    ToastOverlay(Consumer<Runnable> sessionPoster) {
        this.sessionPoster = sessionPoster;
    }

    void setChangeListener(Runnable listener) {
        this.onChange = listener;
    }

    static long resolveDurationMs(int duration) {
        return duration == Toast.LENGTH_LONG ? LONG_DURATION_MS : SHORT_DURATION_MS;
    }

    void enqueue(IBinder token, CharSequence rawText, int duration, ITransientNotificationCallback callback) {
        if(rawText == null) {
            return;
        }
        String text = rawText.toString().trim();
        if(text.length() < 1) {
            return;
        }
        List<ITransientNotificationCallback> toHide = new ArrayList<>();
        List<ITransientNotificationCallback> toShow = new ArrayList<>();
        synchronized(this) {
            long now = System.nanoTime();
            advanceExpiredLocked(now, toHide, toShow);
            if(active != null && active.text.equals(text)) {
                //restart hold phase without re-playing fade-in on duplicate consecutive toast
                active.startNs = now - FADE_IN_MS * 1_000_000L;
                if(callback != null) {
                    toShow.add(callback);
                }
            } else {
                if(queue.size() >= MAX_QUEUED) {
                    Entry dropped = queue.pollFirst();
                    if(dropped != null && dropped.callback != null) {
                        toHide.add(dropped.callback);
                    }
                }
                Entry entry = new Entry(token, text, resolveDurationMs(duration), callback);
                if(active == null) {
                    active = entry;
                    active.startNs = now;
                    if(entry.callback != null) {
                        toShow.add(entry.callback);
                    }
                } else {
                    queue.addLast(entry);
                }
            }
        }
        dispatchCallbacks(toHide, toShow);
        notifyChanged();
    }

    void cancel(IBinder token) {
        if(token == null) {
            return;
        }
        List<ITransientNotificationCallback> toHide = new ArrayList<>();
        List<ITransientNotificationCallback> toShow = new ArrayList<>();
        boolean changed = false;
        synchronized(this) {
            Iterator<Entry> it = queue.iterator();
            while(it.hasNext()) {
                Entry e = it.next();
                if(token.equals(e.token)) {
                    it.remove();
                    changed = true;
                    if(e.callback != null) {
                        toHide.add(e.callback);
                    }
                }
            }
            if(active != null && token.equals(active.token)) {
                changed = true;
                if(active.callback != null) {
                    toHide.add(active.callback);
                }
                active = queue.pollFirst();
                if(active != null) {
                    active.startNs = System.nanoTime();
                    if(active.callback != null) {
                        toShow.add(active.callback);
                    }
                }
            }
        }
        dispatchCallbacks(toHide, toShow);
        if(changed) {
            notifyChanged();
        }
    }

    void clear() {
        synchronized(this) {
            active = null;
            queue.clear();
        }
    }

    boolean isActive() {
        synchronized(this) {
            return active != null || !queue.isEmpty();
        }
    }

    boolean tick() {
        List<ITransientNotificationCallback> toHide = new ArrayList<>();
        List<ITransientNotificationCallback> toShow = new ArrayList<>();
        boolean stillActive;
        synchronized(this) {
            advanceExpiredLocked(System.nanoTime(), toHide, toShow);
            stillActive = active != null;
        }
        dispatchCallbacks(toHide, toShow);
        return stillActive;
    }

    void paint(Graphics2D g, int surfaceW, int surfaceH, boolean darkMode) {
        if(g == null || surfaceW < 1 || surfaceH < 1) {
            return;
        }
        tick();
        String text;
        long elapsedMs;
        long durationMs;
        synchronized(this) {
            if(active == null) {
                return;
            }
            text = active.text;
            elapsedMs = Math.max(0L, (System.nanoTime() - active.startNs) / 1_000_000L);
            durationMs = active.durationMs;
        }
        float alpha;
        int slideOffsetPx;
        if(elapsedMs < FADE_IN_MS) {
            float p = clamp01(elapsedMs / (float) FADE_IN_MS);
            float ease = 1f - (1f - p) * (1f - p);
            alpha = ease;
            slideOffsetPx = Math.round(6f * (1f - ease));
        } else if(elapsedMs < FADE_IN_MS + durationMs) {
            alpha = 1f;
            slideOffsetPx = 0;
        } else {
            float p = clamp01((elapsedMs - FADE_IN_MS - durationMs) / (float) FADE_OUT_MS);
            alpha = (1f - p) * (1f - p);
            slideOffsetPx = 0;
        }
        if(alpha <= 0.005f) {
            return;
        }

        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Font font = new Font("SansSerif", Font.PLAIN, 13);
            g2.setFont(font);
            FontMetrics fm = g2.getFontMetrics();

            int maxTextW = Math.max(80, Math.min(surfaceW - 64, 380));
            List<String> lines = wrapText(text, fm, maxTextW);
            int textW = 0;
            for(String line : lines) {
                int w = fm.stringWidth(line);
                if(w > textW) {
                    textW = w;
                }
            }
            int lineH = fm.getHeight();
            int padX = 18;
            int padY = 10;
            int pillW = Math.min(surfaceW - 24, textW + padX * 2);
            int pillH = lines.size() * lineH + padY * 2;
            int x = Math.max(12, (surfaceW - pillW) / 2);
            int y = Math.max(16, surfaceH - pillH - 36) + slideOffsetPx;
            int arc = lines.size() == 1 ? pillH : 20;

            g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
            g2.setColor(new Color(0, 0, 0, 56));
            g2.fillRoundRect(x, y + 2, pillW, pillH, arc, arc);

            g2.setColor(darkMode ? new Color(50, 52, 58, 240) : new Color(28, 32, 38, 232));
            g2.fillRoundRect(x, y, pillW, pillH, arc, arc);

            g2.setColor(darkMode ? new Color(255, 255, 255, 34) : new Color(255, 255, 255, 18));
            g2.drawRoundRect(x, y, pillW - 1, pillH - 1, arc, arc);

            g2.setColor(Color.WHITE);
            for(int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                int lw = fm.stringWidth(line);
                int lx = x + (pillW - lw) / 2;
                int ly = y + padY + fm.getAscent() + i * lineH;
                g2.drawString(line, lx, ly);
            }
        } finally {
            g2.dispose();
        }
    }

    BufferedImage compositeOnto(BufferedImage src, boolean darkMode) {
        if(src == null) {
            return null;
        }
        tick();
        if(!isActive()) {
            return src;
        }
        BufferedImage copy = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = copy.createGraphics();
        try {
            g2.drawImage(src, 0, 0, null);
            paint(g2, copy.getWidth(), copy.getHeight(), darkMode);
        } finally {
            g2.dispose();
        }
        return copy;
    }

    private void advanceExpiredLocked(long now,
            List<ITransientNotificationCallback> toHide,
            List<ITransientNotificationCallback> toShow) {
        while(active != null) {
            long elapsedMs = (now - active.startNs) / 1_000_000L;
            long totalMs = FADE_IN_MS + active.durationMs + FADE_OUT_MS;
            if(elapsedMs < totalMs) {
                break;
            }
            if(active.callback != null) {
                toHide.add(active.callback);
            }
            active = queue.pollFirst();
            if(active != null) {
                active.startNs = now;
                if(active.callback != null) {
                    toShow.add(active.callback);
                }
            }
        }
    }

    private void dispatchCallbacks(List<ITransientNotificationCallback> toHide,
            List<ITransientNotificationCallback> toShow) {
        if(sessionPoster == null) {
            return;
        }
        for(ITransientNotificationCallback cb : toHide) {
            sessionPoster.accept(() -> {
                try {
                    cb.onToastHidden();
                } catch(Throwable ignored) {
                }
            });
        }
        for(ITransientNotificationCallback cb : toShow) {
            sessionPoster.accept(() -> {
                try {
                    cb.onToastShown();
                } catch(Throwable ignored) {
                }
            });
        }
    }

    private void notifyChanged() {
        Runnable listener = onChange;
        if(listener != null) {
            listener.run();
        }
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static List<String> wrapText(String text, FontMetrics fm, int maxWidth) {
        List<String> lines = new ArrayList<>();
        String[] paragraphs = text.split("\n", -1);
        for(String para : paragraphs) {
            if(para.length() < 1) {
                lines.add("");
                continue;
            }
            String[] words = para.split("\\s+");
            StringBuilder cur = new StringBuilder();
            for(String word : words) {
                if(word.length() < 1) {
                    continue;
                }
                if(cur.length() < 1) {
                    if(fm.stringWidth(word) <= maxWidth) {
                        cur.append(word);
                    } else {
                        appendWrappedToken(word, fm, maxWidth, lines, cur);
                    }
                } else {
                    String candidate = cur + " " + word;
                    if(fm.stringWidth(candidate) <= maxWidth) {
                        cur.append(' ').append(word);
                    } else {
                        lines.add(cur.toString());
                        cur.setLength(0);
                        if(fm.stringWidth(word) <= maxWidth) {
                            cur.append(word);
                        } else {
                            appendWrappedToken(word, fm, maxWidth, lines, cur);
                        }
                    }
                }
            }
            if(cur.length() > 0) {
                lines.add(cur.toString());
            }
        }
        if(lines.size() < 1) {
            lines.add("");
        }
        return lines;
    }

    private static void appendWrappedToken(String token, FontMetrics fm, int maxWidth,
            List<String> lines, StringBuilder cur) {
        for(int i = 0; i < token.length(); i++) {
            char ch = token.charAt(i);
            String candidate = cur.toString() + ch;
            if(cur.length() > 0 && fm.stringWidth(candidate) > maxWidth) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            cur.append(ch);
        }
    }
}
