package android.widget;

import android.content.Context;
import mapk.runtime.AndroidHost;

public class Toast {
    public static final int LENGTH_SHORT = 0;
    public static final int LENGTH_LONG = 1;

    private final Context context;
    private final CharSequence text;
    private final int duration;

    private Toast(Context context, CharSequence text, int duration) {
        this.context = context;
        this.text = text;
        this.duration = duration;
    }

    public static Toast makeText(Context context, CharSequence text, int duration) {
        return new Toast(context, text != null ? text : "", duration);
    }

    public static Toast makeText(Context context, int resId, int duration) {
        String s = context != null ? context.getString(resId) : "";
        return makeText(context, s, duration);
    }

    public void show() {
        int ms = duration == LENGTH_LONG ? 3500 : 2000;
        AndroidHost host = context != null ? context.getMapkHost() : null;
        if(host != null) {
            host.showToast(text, ms);
        } else {
            System.out.println("[Toast] " + text);
        }
    }
}
