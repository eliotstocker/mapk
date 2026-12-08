package com.android.internal.lang;

import com.android.layoutlib.bridge.android.BridgeContext;
import com.android.layoutlib.bridge.impl.RenderAction;

public class System_Delegate {
    private static final long BOOT_NANOS = System.nanoTime();

    public System_Delegate() {
    }

    public static void log(String message) {
    }

    public static void log(String message, Throwable th) {
    }

    public static void setNanosTime(long time) {
        BridgeContext ctx = RenderAction.getCurrentContext();
        if(ctx != null) {
            ctx.getSessionInteractiveData().setNanosTime(time);
        }
    }

    public static void setBootTimeNanos(long time) {
    }

    public static long nanoTime() {
        long live = 1_000_000_000L + (System.nanoTime() - BOOT_NANOS);
        BridgeContext ctx = RenderAction.getCurrentOrCallingContext();
        if(ctx != null) {
            return Math.max(live, ctx.getSessionInteractiveData().getNanosTime());
        }
        return live;
    }

    public static long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    public static void loadLibrary(String libname) {
    }
}
