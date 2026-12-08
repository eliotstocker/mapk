package android.support.design.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

public final class Snackbar extends BaseTransientBottomBar<Snackbar> {
    public static class Callback extends BaseCallback<Snackbar> {
        @Override
        public void onShown(Snackbar sb) {
        }

        @Override
        public void onDismissed(Snackbar transientBottomBar, int event) {
        }
    }

    public static final class SnackbarLayout extends FrameLayout {
        public SnackbarLayout(Context context) {
            super(context);
        }

        public SnackbarLayout(Context context, AttributeSet attrs) {
            super(context, attrs);
        }
    }

    private Snackbar(View view) {
        super(view);
    }

    public static Snackbar make(View view, CharSequence text, int duration) {
        Context ctx = view != null ? view.getContext() : null;
        return new Snackbar(ctx != null ? new SnackbarLayout(ctx) : view);
    }

    public static Snackbar make(View view, int resId, int duration) {
        return make(view, "", duration);
    }
}
