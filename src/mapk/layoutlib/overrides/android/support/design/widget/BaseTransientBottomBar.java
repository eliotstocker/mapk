package android.support.design.widget;

import android.view.View;

public abstract class BaseTransientBottomBar<B extends BaseTransientBottomBar<B>> {
    public static abstract class BaseCallback<B> {
        public void onDismissed(B transientBottomBar, int event) {
        }

        public void onShown(B transientBottomBar) {
        }
    }

    protected final View view;

    protected BaseTransientBottomBar(View view) {
        this.view = view;
    }

    public View getView() {
        return view;
    }

    public void show() {
    }

    public void dismiss() {
    }

    @SuppressWarnings("unchecked")
    public B addCallback(BaseCallback<B> callback) {
        return (B) this;
    }
}
