package mapk.runtime;

import java.awt.GraphicsEnvironment;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntConsumer;
import javax.swing.SwingUtilities;

public final class MacWindowChrome {
    private static final class ChromeCallbacks {
        final Runnable onBack;
        final IntConsumer onTitlebarHeight;

        ChromeCallbacks(Runnable onBack, IntConsumer onTitlebarHeight) {
            this.onBack = onBack;
            this.onTitlebarHeight = onTitlebarHeight;
        }
    }

    private static final boolean NATIVE_LOADED;
    private static final AtomicLong NEXT_ID = new AtomicLong(1);
    private static final Map<Long, ChromeCallbacks> CALLBACKS = new ConcurrentHashMap<>();

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("macbridge");
            loaded = true;
        } catch(UnsatisfiedLinkError e) {
            //allow headless/non-native fallback
        }
        NATIVE_LOADED = loaded;
    }

    private MacWindowChrome() {
    }

    public static long attach(String windowTitle, Runnable onBackPressed, IntConsumer onTitlebarHeight) {
        if(!NATIVE_LOADED || GraphicsEnvironment.isHeadless()) {
            return 0L;
        }
        long id = NEXT_ID.getAndIncrement();
        CALLBACKS.put(id, new ChromeCallbacks(onBackPressed, onTitlebarHeight));
        nativeAttach(id, windowTitle != null ? windowTitle : "");
        return id;
    }

    public static void setBackEnabled(long windowId, boolean enabled) {
        if(windowId == 0L || !NATIVE_LOADED) {
            return;
        }
        nativeSetBackEnabled(windowId, enabled);
    }

    public static void detach(long windowId) {
        if(windowId == 0L) {
            return;
        }
        CALLBACKS.remove(windowId);
        if(NATIVE_LOADED) {
            nativeDetach(windowId);
        }
    }

    private static void onBackClicked(long windowId) {
        ChromeCallbacks cb = CALLBACKS.get(windowId);
        if(cb == null || cb.onBack == null) {
            return;
        }
        //hop off appkit main thread before touching runtime executor
        SwingUtilities.invokeLater(cb.onBack);
    }

    private static void onTitlebarHeight(long windowId, int heightPx) {
        ChromeCallbacks cb = CALLBACKS.get(windowId);
        if(cb == null || cb.onTitlebarHeight == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> cb.onTitlebarHeight.accept(heightPx));
    }

    private static native void nativeAttach(long windowId, String windowTitle);
    private static native void nativeSetBackEnabled(long windowId, boolean enabled);
    private static native void nativeDetach(long windowId);
}
