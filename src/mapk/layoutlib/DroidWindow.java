package mapk.layoutlib;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.util.TypedValue;
import android.view.InputQueue;
import android.view.InsetsState;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimationControlListener;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class DroidWindow extends Window {
    private final FrameLayout decorView;
    private final FrameLayout contentParent;
    private final int targetSdkVersion;
    private final Consumer<String> onTitleChanged;
    private final Consumer<Boolean> onEdgeToEdgeChanged;
    private final Runnable onBackCallbacksChanged;
    private int statusBarColor = 0;
    private int navigationBarColor = 0;
    private int volumeControlStream = 0;
    private boolean decorFitsSystemWindowsExplicit;
    private boolean decorFitsSystemWindows = true;
    private int systemUiVisibility;
    private boolean themeTranslucentStatus;
    private boolean themeOptOutEdgeToEdge;
    private boolean lastEdgeToEdge;
    private int requestedVisibleTypes = WindowInsets.Type.defaultVisible();
    private int systemBarsAppearance = 0;
    private int systemBarsBehavior = WindowInsetsController.BEHAVIOR_DEFAULT;
    private final InsetsState insetsState = new InsetsState();
    private final List<WindowInsetsController.OnControllableInsetsChangedListener> insetsListeners = new ArrayList<>();

    private final WindowInsetsController windowInsetsController = new WindowInsetsController() {
        @Override
        public void show(int types) {
            requestedVisibleTypes |= types;
        }

        @Override
        public void hide(int types) {
            requestedVisibleTypes &= ~types;
        }

        @Override
        public void controlWindowInsetsAnimation(int types, long durationMillis, Interpolator interpolator,
                CancellationSignal cancellationSignal, WindowInsetsAnimationControlListener listener) {
            if(listener != null) {
                listener.onCancelled(null);
            }
        }

        @Override
        public void setSystemDrivenInsetsAnimationLoggingListener(WindowInsetsAnimationControlListener listener) {
        }

        @Override
        public void setSystemBarsAppearance(int appearance, int mask) {
            systemBarsAppearance = (systemBarsAppearance & ~mask) | (appearance & mask);
        }

        @Override
        public void setSystemBarsAppearanceFromResource(int appearance, int mask) {
            setSystemBarsAppearance(appearance, mask);
        }

        @Override
        public int getSystemBarsAppearance() {
            return systemBarsAppearance;
        }

        @Override
        public void setSystemBarsBehavior(int behavior) {
            systemBarsBehavior = behavior;
        }

        @Override
        public int getSystemBarsBehavior() {
            return systemBarsBehavior;
        }

        @Override
        public void setAnimationsDisabled(boolean disable) {
        }

        @Override
        public InsetsState getState() {
            return insetsState;
        }

        @Override
        public int getRequestedVisibleTypes() {
            return requestedVisibleTypes;
        }

        @Override
        public void addOnControllableInsetsChangedListener(OnControllableInsetsChangedListener listener) {
            if(listener != null && !insetsListeners.contains(listener)) {
                insetsListeners.add(listener);
                listener.onControllableInsetsChanged(this, 0);
            }
        }

        @Override
        public void removeOnControllableInsetsChangedListener(OnControllableInsetsChangedListener listener) {
            insetsListeners.remove(listener);
        }
    };

    private final class DecorFrameLayout extends FrameLayout {
        DecorFrameLayout(Context context) {
            super(context);
        }

        @Override
        public WindowInsetsController getWindowInsetsController() {
            return windowInsetsController;
        }

        @Override
        @SuppressWarnings("deprecation")
        public void setSystemUiVisibility(int visibility) {
            super.setSystemUiVisibility(visibility);
            systemUiVisibility = visibility;
            updateEdgeToEdge();
        }
    }

    DroidWindow(Context context, int targetSdkVersion, Consumer<String> onTitleChanged,
            Consumer<Boolean> onEdgeToEdgeChanged, Runnable onBackCallbacksChanged) {
        super(context);
        this.targetSdkVersion = targetSdkVersion;
        this.onTitleChanged = onTitleChanged;
        this.onEdgeToEdgeChanged = onEdgeToEdgeChanged;
        this.onBackCallbacksChanged = onBackCallbacksChanged;
        this.decorView = new DecorFrameLayout(context);
        this.contentParent = new FrameLayout(context);
        this.contentParent.setId(android.R.id.content);
        this.decorView.addView(this.contentParent, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        this.lastEdgeToEdge = isEdgeToEdge();
    }

    void applyThemeWindowBackground() {
        applyThemeWindowBackground(getContext());
    }

    private void applyThemeWindowBackground(Context context) {
        try {
            TypedValue tv = new TypedValue();
            if(context.getTheme() != null
                    && context.getTheme().resolveAttribute(android.R.attr.windowBackground, tv, true)) {
                if(tv.type >= TypedValue.TYPE_FIRST_COLOR_INT
                        && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
                    decorView.setBackground(new ColorDrawable(tv.data));
                } else if(tv.resourceId != 0) {
                    Drawable d = context.getResources().getDrawable(tv.resourceId, context.getTheme());
                    if(d != null) {
                        decorView.setBackground(d);
                    }
                }
            }
            if(context.getTheme() != null
                    && context.getTheme().resolveAttribute(android.R.attr.windowTranslucentStatus, tv, true)) {
                themeTranslucentStatus = tv.data != 0;
            }
            int optOutAttr = context.getResources().getIdentifier(
                "windowOptOutEdgeToEdgeEnforcement", "attr", "android");
            if(optOutAttr != 0 && context.getTheme() != null
                    && context.getTheme().resolveAttribute(optOutAttr, tv, true)) {
                themeOptOutEdgeToEdge = tv.data != 0;
            }
        } catch(Exception ignored) {
            //fallback when windowBackground cannot be resolved
        }
        updateEdgeToEdge();
    }

    @Override
    public void setDecorFitsSystemWindows(boolean decorFitsSystemWindows) {
        this.decorFitsSystemWindowsExplicit = true;
        this.decorFitsSystemWindows = decorFitsSystemWindows;
        updateEdgeToEdge();
    }

    @Override
    public void setFlags(int flags, int mask) {
        super.setFlags(flags, mask);
        updateEdgeToEdge();
    }

    boolean isEdgeToEdge() {
        int flags = getAttributes().flags;
        if((flags & (WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)) != 0) {
            return true;
        }
        if((systemUiVisibility & View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN) != 0) {
            return true;
        }
        if(themeTranslucentStatus) {
            return true;
        }
        if(decorFitsSystemWindowsExplicit) {
            return !decorFitsSystemWindows;
        }
        return targetSdkVersion >= 35 && !themeOptOutEdgeToEdge;
    }

    private void updateEdgeToEdge() {
        boolean current = isEdgeToEdge();
        if(current != lastEdgeToEdge) {
            lastEdgeToEdge = current;
            if(onEdgeToEdgeChanged != null) {
                onEdgeToEdgeChanged.accept(current);
            }
        }
    }

    private void notifyContentChanged() {
        Window.Callback cb = getCallback();
        if(cb != null) {
            cb.onContentChanged();
        }
    }

    @Override
    public View getDecorView() {
        return decorView;
    }

    @Override
    public View peekDecorView() {
        return decorView;
    }

    @Override
    public LayoutInflater getLayoutInflater() {
        return LayoutInflater.from(getContext());
    }

    @Override
    public void setContentView(int layoutResID) {
        contentParent.removeAllViews();
        getLayoutInflater().inflate(layoutResID, contentParent, true);
        notifyContentChanged();
    }

    @Override
    public void setContentView(View view) {
        setContentView(view, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    public void setContentView(View view, ViewGroup.LayoutParams params) {
        contentParent.removeAllViews();
        if(view != null) {
            ViewGroup.LayoutParams lp = params != null ? params : new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            contentParent.addView(view, lp);
        }
        notifyContentChanged();
    }

    @Override
    public void addContentView(View view, ViewGroup.LayoutParams params) {
        if(view != null) {
            ViewGroup.LayoutParams lp = params != null ? params : new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            contentParent.addView(view, lp);
        }
        notifyContentChanged();
    }

    @Override
    public void clearContentView() {
        contentParent.removeAllViews();
        notifyContentChanged();
    }

    @Override
    public View getCurrentFocus() {
        return decorView.findFocus();
    }

    @Override
    public void setTitle(CharSequence title) {
        if(onTitleChanged != null && title != null) {
            onTitleChanged.accept(title.toString());
        }
    }

    @Override
    public void setTitleColor(int textColor) {
    }

    @Override
    public void setBackgroundDrawable(Drawable drawable) {
        decorView.setBackground(drawable);
    }

    @Override
    public boolean superDispatchTouchEvent(MotionEvent event) {
        return decorView.dispatchTouchEvent(event);
    }

    @Override
    public boolean superDispatchKeyEvent(KeyEvent event) {
        return decorView.dispatchKeyEvent(event);
    }

    @Override
    public boolean superDispatchKeyShortcutEvent(KeyEvent event) {
        return decorView.dispatchKeyShortcutEvent(event);
    }

    @Override
    public boolean superDispatchTrackballEvent(MotionEvent event) {
        return decorView.dispatchTrackballEvent(event);
    }

    @Override
    public boolean superDispatchGenericMotionEvent(MotionEvent event) {
        return decorView.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean isFloating() {
        return false;
    }

    @Override
    public void takeSurface(SurfaceHolder.Callback2 callback) {
    }

    @Override
    public void takeInputQueue(InputQueue.Callback callback) {
    }

    @Override
    public void alwaysReadCloseOnTouchAttr() {
    }

    @Override
    public void openPanel(int featureId, KeyEvent event) {
    }

    @Override
    public void closePanel(int featureId) {
    }

    @Override
    public void togglePanel(int featureId, KeyEvent event) {
    }

    @Override
    public void invalidatePanelMenu(int featureId) {
    }

    @Override
    public boolean performPanelShortcut(int featureId, int keyCode, KeyEvent event, int flags) {
        return false;
    }

    @Override
    public boolean performPanelIdentifierAction(int featureId, int id, int flags) {
        return false;
    }

    @Override
    public void closeAllPanels() {
    }

    @Override
    public boolean performContextMenuIdentifierAction(int id, int flags) {
        return false;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
    }

    @Override
    public void setFeatureDrawableResource(int featureId, int resId) {
    }

    @Override
    public void setFeatureDrawableUri(int featureId, Uri uri) {
    }

    @Override
    public void setFeatureDrawable(int featureId, Drawable drawable) {
    }

    @Override
    public void setFeatureDrawableAlpha(int featureId, int alpha) {
    }

    @Override
    public void setFeatureInt(int featureId, int value) {
    }

    @Override
    public void takeKeyEvents(boolean get) {
    }

    @Override
    public Bundle saveHierarchyState() {
        return new Bundle();
    }

    @Override
    public void restoreHierarchyState(Bundle savedInstanceState) {
    }

    @Override
    protected void onActive() {
    }

    @Override
    public void setChildDrawable(int featureId, Drawable drawable) {
    }

    @Override
    public void setChildInt(int featureId, int value) {
    }

    @Override
    public boolean isShortcutKey(int keyCode, KeyEvent event) {
        return false;
    }

    @Override
    public void setVolumeControlStream(int streamType) {
        this.volumeControlStream = streamType;
    }

    @Override
    public int getVolumeControlStream() {
        return volumeControlStream;
    }

    @Override
    public int getStatusBarColor() {
        return statusBarColor;
    }

    @Override
    public void setStatusBarColor(int color) {
        this.statusBarColor = color;
    }

    @Override
    public int getNavigationBarColor() {
        return navigationBarColor;
    }

    @Override
    public void setNavigationBarColor(int color) {
        this.navigationBarColor = color;
    }

    @Override
    public void setDecorCaptionShade(int decorCaptionShade) {
    }

    @Override
    public void setResizingCaptionDrawable(Drawable drawable) {
    }

    @Override
    public void onMultiWindowModeChanged() {
    }

    private static final class BackEntry {
        final int priority;
        final OnBackInvokedCallback callback;

        BackEntry(int priority, OnBackInvokedCallback callback) {
            this.priority = priority;
            this.callback = callback;
        }
    }

    private final List<BackEntry> backCallbacks = new ArrayList<>();

    private final OnBackInvokedDispatcher backInvokedDispatcher = new OnBackInvokedDispatcher() {
        @Override
        public void registerOnBackInvokedCallback(int priority, OnBackInvokedCallback callback) {
            if(callback == null) {
                return;
            }
            backCallbacks.removeIf(e -> e.callback == callback);
            backCallbacks.add(new BackEntry(priority, callback));
            notifyBackCallbacksChanged();
        }

        @Override
        public void unregisterOnBackInvokedCallback(OnBackInvokedCallback callback) {
            if(callback == null) {
                return;
            }
            if(backCallbacks.removeIf(e -> e.callback == callback)) {
                notifyBackCallbacksChanged();
            }
        }
    };

    private void notifyBackCallbacksChanged() {
        if(onBackCallbacksChanged != null) {
            onBackCallbacksChanged.run();
        }
    }

    boolean hasBackCallbacks() {
        for(BackEntry e : backCallbacks) {
            if(e.priority >= 0) {
                return true;
            }
        }
        return false;
    }

    boolean dispatchBackInvoked() {
        BackEntry chosen = null;
        for(BackEntry e : backCallbacks) {
            if(e.priority < 0) {
                //notify system-navigation observers without consuming back
                e.callback.onBackInvoked();
            } else if(chosen == null || e.priority >= chosen.priority) {
                chosen = e;
            }
        }
        if(chosen == null) {
            return false;
        }
        chosen.callback.onBackInvoked();
        return true;
    }

    @Override
    public WindowInsetsController getInsetsController() {
        return windowInsetsController;
    }

    @Override
    public OnBackInvokedDispatcher getOnBackInvokedDispatcher() {
        return backInvokedDispatcher;
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode) {
    }
}
