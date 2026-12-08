package android.os;

import java.awt.GraphicsEnvironment;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.swing.SwingUtilities;

public class Handler {
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "mapk-handler");
        t.setDaemon(true);
        return t;
    });

    private final Looper looper;

    public Handler() {
        this(Looper.getMainLooper());
    }

    public Handler(Looper looper) {
        this.looper = looper != null ? looper : Looper.getMainLooper();
    }

    public Looper getLooper() {
        return looper;
    }

    public boolean post(Runnable r) {
        if(r == null) {
            return false;
        }
        if(GraphicsEnvironment.isHeadless()) {
            r.run();
        } else {
            SwingUtilities.invokeLater(r);
        }
        return true;
    }

    public boolean postDelayed(Runnable r, long delayMillis) {
        if(r == null) {
            return false;
        }
        if(delayMillis <= 0) {
            return post(r);
        }
        SCHEDULER.schedule(() -> post(r), delayMillis, TimeUnit.MILLISECONDS);
        return true;
    }

    public void removeCallbacksAndMessages(Object token) {
        //no-op in v0
    }
}
