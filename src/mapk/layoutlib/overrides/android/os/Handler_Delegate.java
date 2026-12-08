package android.os;

import com.android.ide.common.rendering.api.ILayoutLog;
import com.android.layoutlib.bridge.Bridge;
import com.android.layoutlib.bridge.android.BridgeContext;
import com.android.layoutlib.bridge.impl.RenderAction;
import com.android.layoutlib.bridge.util.HandlerMessageQueue;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class Handler_Delegate {
    private static volatile BridgeContext sLastContext;
    private static final AtomicLong sExecutionCount = new AtomicLong(0L);

    public Handler_Delegate() {
    }

    public static long getExecutionCount() {
        return sExecutionCount.get();
    }

    public static BridgeContext getLastContext() {
        return sLastContext;
    }

    private static BridgeContext resolveContext() {
        BridgeContext ctx = RenderAction.getCurrentOrCallingContext();
        if(ctx != null) {
            sLastContext = ctx;
            return ctx;
        }
        return sLastContext;
    }

    static boolean sendMessageAtTime(Handler handler, Message msg, long uptimeMillis) {
        Looper looper = handler != null ? handler.getLooper() : null;
        Looper main = Looper.getMainLooper();
        if(looper != null && main != null && looper != main) {
            return handler.sendMessageAtTime_Original(msg, uptimeMillis);
        }
        enqueue(handler, msg, uptimeMillis);
        return true;
    }

    static boolean sendMessageAtFrontOfQueue(Handler handler, Message msg) {
        Looper looper = handler != null ? handler.getLooper() : null;
        Looper main = Looper.getMainLooper();
        if(looper != null && main != null && looper != main) {
            return handler.sendMessageAtFrontOfQueue_Original(msg);
        }
        enqueue(handler, msg, 0L);
        return true;
    }

    private static void enqueue(Handler handler, Message msg, long uptimeMillis) {
        if(handler == null || msg == null) {
            return;
        }
        BridgeContext context = resolveContext();
        if(context == null) {
            return;
        }
        HandlerMessageQueue queue = context.getSessionInteractiveData().getHandlerMessageQueue();
        if(msg.callback != null) {
            queue.add(handler, uptimeMillis, msg.callback);
            return;
        }
        if(!handler.getClass().getName().startsWith("android.view.ViewRootImpl")) {
            //dispatch Message.what handlers such as AlertController$ButtonHandler
            Message copy = Message.obtain(msg);
            queue.add(handler, uptimeMillis, () -> handler.dispatchMessage(copy));
        }
    }

    public static boolean executeCallbacks(long timeNanos) {
        BridgeContext context = RenderAction.getCurrentContext();
        if(context == null) {
            return false;
        }
        sLastContext = context;
        long currentTimeMs = timeNanos / 1_000_000L;
        HandlerMessageQueue queue = context.getSessionInteractiveData().getHandlerMessageQueue();
        //snapshot currently due callbacks so re-posted runnables wait for Choreographer doFrame
        List<Runnable> batch = new ArrayList<>();
        for(Runnable r = queue.extractFirst(currentTimeMs); r != null; r = queue.extractFirst(currentTimeMs)) {
            batch.add(r);
        }
        if(!batch.isEmpty()) {
            sExecutionCount.addAndGet(batch.size());
            for(Runnable r : batch) {
                executeSafely(r);
            }
        }
        return !batch.isEmpty();
    }

    private static void executeSafely(Runnable r) {
        try {
            r.run();
        } catch(Throwable t) {
            Bridge.getLog().error(ILayoutLog.TAG_BROKEN, "Failed executing Handler callback", t, null, null);
        }
    }
}
