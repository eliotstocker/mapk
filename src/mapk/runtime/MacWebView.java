package mapk.runtime;

import java.awt.GraphicsEnvironment;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class MacWebView {
    public interface Listener {
        void onPageStarted(String url);
        void onPageFinished(String url);
        String onJsCall(String iface, String method, String argsJson);
    }

    private static final boolean NATIVE_LOADED;
    private static final AtomicLong NEXT_ID = new AtomicLong(1);
    private static final AtomicLong NEXT_REQ_ID = new AtomicLong(1);
    private static final Map<Long, MacWebView> INSTANCES = new ConcurrentHashMap<>();
    private static final Map<Long, Consumer<String>> EVAL_CALLBACKS = new ConcurrentHashMap<>();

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

    public static boolean isNativeLoaded() {
        return NATIVE_LOADED;
    }

    public static boolean isAvailable() {
        return NATIVE_LOADED && !GraphicsEnvironment.isHeadless();
    }

    private final long id;
    private final Listener listener;
    private volatile boolean created;

    public MacWebView(Listener listener) {
        this.id = NEXT_ID.getAndIncrement();
        this.listener = listener;
        INSTANCES.put(this.id, this);
    }

    public void create(String windowTitle, double x, double y, double w, double h) {
        if(!isAvailable() || created) {
            return;
        }
        created = true;
        nativeCreate(id, windowTitle != null ? windowTitle : "", x, y, w, h);
    }

    public void setFrame(double x, double y, double w, double h) {
        if(!isAvailable() || !created) {
            return;
        }
        nativeSetFrame(id, x, y, w, h);
    }

    public void setVisible(boolean visible) {
        if(!isAvailable() || !created) {
            return;
        }
        nativeSetVisible(id, visible);
    }

    public void loadUrl(String url) {
        if(!isAvailable() || !created || url == null) {
            return;
        }
        nativeLoadUrl(id, url);
    }

    public void loadHtml(String html, String baseUrl) {
        if(!isAvailable() || !created || html == null) {
            return;
        }
        nativeLoadHtml(id, html, baseUrl != null ? baseUrl : "about:blank");
    }

    public void evalJs(String script, Consumer<String> callback) {
        if(!isAvailable() || !created || script == null) {
            if(callback != null) {
                callback.accept(null);
            }
            return;
        }
        long reqId = NEXT_REQ_ID.getAndIncrement();
        if(callback != null) {
            EVAL_CALLBACKS.put(reqId, callback);
        }
        nativeEvalJs(id, reqId, script);
    }

    public void goBack() {
        if(isAvailable() && created) {
            nativeGoBack(id);
        }
    }

    public void goForward() {
        if(isAvailable() && created) {
            nativeGoForward(id);
        }
    }

    public void reload() {
        if(isAvailable() && created) {
            nativeReload(id);
        }
    }

    public void registerJsInterface(String name, String[] methods) {
        if(!isAvailable() || !created || name == null || methods == null) {
            return;
        }
        nativeRegisterJsInterface(id, name, methods);
    }

    public void destroy() {
        INSTANCES.remove(id);
        if(isAvailable() && created) {
            created = false;
            nativeDestroy(id);
        }
    }

    public static void onPageStarted(long id, String url) {
        MacWebView view = INSTANCES.get(id);
        if(view != null && view.listener != null) {
            view.listener.onPageStarted(url);
        }
    }

    public static void onPageFinished(long id, String url) {
        MacWebView view = INSTANCES.get(id);
        if(view != null && view.listener != null) {
            view.listener.onPageFinished(url);
        }
    }

    public static String onJsBridgeCall(long id, String iface, String method, String argsJson) {
        MacWebView view = INSTANCES.get(id);
        if(view != null && view.listener != null) {
            return view.listener.onJsCall(iface, method, argsJson);
        }
        return "";
    }

    public static void onEvalResult(long id, long reqId, String result) {
        Consumer<String> cb = EVAL_CALLBACKS.remove(reqId);
        if(cb != null) {
            cb.accept(result);
        }
    }

    public static void updateOverlay(String windowTitle, double offsetX, double offsetY,
            int[] pixels, int width, int height, boolean premultiplied) {
        if(!isAvailable() || pixels == null || width < 1 || height < 1) {
            return;
        }
        nativeUpdateOverlay(windowTitle != null ? windowTitle : "", offsetX, offsetY, pixels, width, height, premultiplied);
    }

    public static void clearOverlay(String windowTitle) {
        if(!isAvailable()) {
            return;
        }
        nativeClearOverlay(windowTitle != null ? windowTitle : "");
    }

    private static native void nativeCreate(long id, String windowTitle, double x, double y, double w, double h);
    private static native void nativeSetFrame(long id, double x, double y, double w, double h);
    private static native void nativeSetVisible(long id, boolean visible);
    private static native void nativeLoadUrl(long id, String url);
    private static native void nativeLoadHtml(long id, String html, String baseUrl);
    private static native void nativeEvalJs(long id, long reqId, String script);
    private static native void nativeGoBack(long id);
    private static native void nativeGoForward(long id);
    private static native void nativeReload(long id);
    private static native void nativeRegisterJsInterface(long id, String name, String[] methods);
    private static native void nativeDestroy(long id);
    private static native void nativeUpdateOverlay(String windowTitle, double offsetX, double offsetY,
            int[] pixels, int width, int height, boolean premultiplied);
    private static native void nativeClearOverlay(String windowTitle);
}
