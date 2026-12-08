package android.view;

import android.content.Context;
import android.content.ContextWrapper;

public class ContextThemeWrapper extends ContextWrapper {
    private int themeResId;

    public ContextThemeWrapper() {
        super(null);
    }

    public ContextThemeWrapper(Context base, int themeResId) {
        super(base);
        this.themeResId = themeResId;
    }

    public void setTheme(int resId) {
        this.themeResId = resId;
    }

    public int getThemeResId() {
        return themeResId;
    }
}
