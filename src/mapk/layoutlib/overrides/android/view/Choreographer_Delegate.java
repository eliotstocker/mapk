package android.view;

import android.os.Handler_Delegate;
import android.os.SystemClock_Delegate;
import com.android.ide.common.rendering.api.ILayoutLog;
import com.android.layoutlib.bridge.Bridge;
import com.android.layoutlib.bridge.android.BridgeContext;
import com.android.layoutlib.bridge.impl.RenderAction;

public class Choreographer_Delegate {
    private static DisplayEventReceiver.VsyncEventData sVsyncEventData;
    private static volatile BridgeContext sLastContext;

    public Choreographer_Delegate() {
    }

    private static BridgeContext resolveContext() {
        BridgeContext ctx = RenderAction.getCurrentOrCallingContext();
        if(ctx != null) {
            sLastContext = ctx;
            return ctx;
        }
        if(sLastContext != null) {
            return sLastContext;
        }
        return Handler_Delegate.getLastContext();
    }

    public static float getRefreshRate() {
        return 60.0f;
    }

    public static void postCallbackDelayedInternal(Choreographer choreographer, int callbackType,
            Object action, Object token, long delayMillis) {
        BridgeContext context = resolveContext();
        if(context == null) {
            return;
        }
        if(callbackType != Choreographer.CALLBACK_ANIMATION && callbackType != Choreographer.CALLBACK_TRAVERSAL) {
            return;
        }
        if(action == null) {
            Bridge.getLog().error(ILayoutLog.TAG_BROKEN, "Callback with null action", null, null);
        }
        context.getSessionInteractiveData().getChoreographerCallbacks().add(
            callbackType, action, token, delayMillis);
    }

    public static void removeCallbacksInternal(Choreographer choreographer, int callbackType,
            Object action, Object token) {
        BridgeContext context = resolveContext();
        if(context == null) {
            return;
        }
        if(callbackType != Choreographer.CALLBACK_ANIMATION && callbackType != Choreographer.CALLBACK_TRAVERSAL) {
            return;
        }
        context.getSessionInteractiveData().getChoreographerCallbacks().remove(callbackType, action, token);
    }

    public static void doCallbacks(Choreographer choreographer, int callbackType) {
        BridgeContext context = RenderAction.getCurrentContext();
        if(context == null) {
            return;
        }
        sLastContext = context;
        if(callbackType != Choreographer.CALLBACK_ANIMATION && callbackType != Choreographer.CALLBACK_TRAVERSAL) {
            return;
        }
        choreographer.mCallbacksRunning = true;
        context.getSessionInteractiveData().getChoreographerCallbacks().execute(
            callbackType, SystemClock_Delegate.uptimeNanos(), Bridge.getLog());
        choreographer.mCallbacksRunning = false;
    }

    public static void doFrame(long frameTimeNanos) {
        if(sVsyncEventData == null) {
            sVsyncEventData = new DisplayEventReceiver.VsyncEventData();
            sVsyncEventData.frameTimelinesLength = 1;
        }
        Choreographer choreographer = Choreographer.getInstance();
        choreographer.mFrameScheduled = true;
        choreographer.doFrame(frameTimeNanos, 0, sVsyncEventData);
    }
}
