package android.view;

public class HandlerActionQueue_Delegate {
    public HandlerActionQueue_Delegate() {
    }

    static void postDelayed(HandlerActionQueue queue, Runnable action, long delayMillis) {
        //preserve pre-attach View.post/postOnAnimation runnables until dispatchAttachedToWindow
        if(queue != null && action != null) {
            queue.postDelayed_Original(action, delayMillis);
        }
    }
}
