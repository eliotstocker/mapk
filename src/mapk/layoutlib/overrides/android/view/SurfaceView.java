package android.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Region;
import android.os.IBinder;
import android.util.AttributeSet;
import java.util.Collection;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import mapk.layoutlib.VideoSurfaceRegistry;

public class SurfaceView extends View {
    private final Surface surface = new Surface();
    private final CopyOnWriteArrayList<SurfaceHolder.Callback> callbacks = new CopyOnWriteArrayList<>();
    private final Paint framePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect dstRect = new Rect();
    private boolean surfaceCreated;
    private Bitmap frameBitmap;
    private long lastSeq = -1L;

    private final SurfaceHolder surfaceHolder = new SurfaceHolder() {
        @Override
        public void addCallback(Callback callback) {
            if(callback == null || callbacks.contains(callback)) {
                return;
            }
            callbacks.add(callback);
            if(surfaceCreated) {
                callback.surfaceCreated(this);
                int w = getWidth();
                int h = getHeight();
                if(w > 0 && h > 0) {
                    callback.surfaceChanged(this, PixelFormat.RGBA_8888, w, h);
                }
            }
        }

        @Override
        public void removeCallback(Callback callback) {
            callbacks.remove(callback);
        }

        @Override
        public boolean isCreating() {
            return false;
        }

        @Override
        public void setType(int type) {
        }

        @Override
        public void setFixedSize(int width, int height) {
        }

        @Override
        public void setSizeFromLayout() {
        }

        @Override
        public void setFormat(int format) {
        }

        @Override
        public void setKeepScreenOn(boolean screenOn) {
        }

        @Override
        public Canvas lockCanvas() {
            return null;
        }

        @Override
        public Canvas lockCanvas(Rect dirty) {
            return null;
        }

        @Override
        public void unlockCanvasAndPost(Canvas canvas) {
        }

        @Override
        public Rect getSurfaceFrame() {
            return new Rect(0, 0, getWidth(), getHeight());
        }

        @Override
        public Surface getSurface() {
            return surface;
        }
    };

    public SurfaceView(Context context) {
        this(context, null);
    }

    public SurfaceView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, 0);
    }

    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs, defStyleAttr, defStyleRes, false);
    }

    public SurfaceView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes,
            boolean disableBackgroundLayer) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setWillNotDraw(false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureSurfaceCreated();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if(w > 0 && h > 0) {
            boolean wasCreated = surfaceCreated;
            ensureSurfaceCreated();
            VideoSurfaceRegistry.updateSurfaceSize(surface, w, h);
            if(wasCreated) {
                for(SurfaceHolder.Callback cb : callbacks) {
                    cb.surfaceChanged(surfaceHolder, PixelFormat.RGBA_8888, w, h);
                }
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if(surfaceCreated) {
            surfaceCreated = false;
            for(SurfaceHolder.Callback cb : callbacks) {
                cb.surfaceDestroyed(surfaceHolder);
            }
            VideoSurfaceRegistry.invalidateSurface(surface);
        }
        if(frameBitmap != null) {
            frameBitmap.recycle();
            frameBitmap = null;
            lastSeq = -1L;
        }
        super.onDetachedFromWindow();
    }

    private void ensureSurfaceCreated() {
        if(surfaceCreated) {
            return;
        }
        surfaceCreated = true;
        int w = getWidth();
        int h = getHeight();
        VideoSurfaceRegistry.registerSurface(surface, this, w, h);
        for(SurfaceHolder.Callback cb : callbacks) {
            cb.surfaceCreated(surfaceHolder);
            if(w > 0 && h > 0) {
                cb.surfaceChanged(surfaceHolder, PixelFormat.RGBA_8888, w, h);
            }
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int vw = getWidth();
        int vh = getHeight();
        if(vw < 1 || vh < 1) {
            return;
        }
        canvas.drawColor(Color.BLACK);
        VideoSurfaceRegistry.FrameSnapshot snap = VideoSurfaceRegistry.snapshotFrame(surface);
        if(snap == null || snap.pixels == null || snap.width < 1 || snap.height < 1) {
            return;
        }
        if(frameBitmap == null || frameBitmap.getWidth() != snap.width
                || frameBitmap.getHeight() != snap.height) {
            if(frameBitmap != null) {
                frameBitmap.recycle();
            }
            frameBitmap = Bitmap.createBitmap(snap.width, snap.height, Bitmap.Config.ARGB_8888);
            lastSeq = -1L;
        }
        if(snap.seq != lastSeq) {
            frameBitmap.setPixels(snap.pixels, 0, snap.width, 0, 0, snap.width, snap.height);
            lastSeq = snap.seq;
        }

        //aspect-fit video frame inside surface view bounds
        float scale = Math.min((float) vw / snap.width, (float) vh / snap.height);
        int drawW = Math.max(1, Math.round(snap.width * scale));
        int drawH = Math.max(1, Math.round(snap.height * scale));
        int left = (vw - drawW) / 2;
        int top = (vh - drawH) / 2;
        dstRect.set(left, top, left + drawW, top + drawH);
        canvas.drawBitmap(frameBitmap, null, dstRect, framePaint);
    }

    @Override
    public boolean gatherTransparentRegion(Region region) {
        return false;
    }

    public void setZOrderMediaOverlay(boolean isMediaOverlay) {
    }

    public void setZOrderOnTop(boolean onTop) {
    }

    public boolean isZOrderedOnTop() {
        return false;
    }

    public boolean setZOrderedOnTop(boolean onTop, boolean allowDynamicChange) {
        return true;
    }

    public void setSecure(boolean isSecure) {
    }

    public SurfaceHolder getHolder() {
        return surfaceHolder;
    }

    public void setUseAlpha() {
    }

    public void setEnableSurfaceClipping(boolean enableSurfaceClipping) {
    }

    public void setCornerRadius(float cornerRadius) {
    }

    public float getCornerRadius() {
        return 0f;
    }

    public void setSurfaceLifecycle(int lifecycleStrategy) {
    }

    public String getName() {
        return "MapkSurfaceView";
    }

    public void requestUpdateSurfacePositionAndScale() {
    }

    public Rect getSurfaceRenderPosition() {
        return new Rect(0, 0, getWidth(), getHeight());
    }

    public boolean isFixedSize() {
        return false;
    }

    public void setResizeBackgroundColor(int bgColor) {
    }

    public void setResizeBackgroundColor(SurfaceControl.Transaction t, int bgColor) {
    }

    public SurfaceControl getSurfaceControl() {
        return null;
    }

    public IBinder getHostToken() {
        return null;
    }

    public void setChildSurfacePackage(SurfaceControlViewHost.SurfacePackage p) {
    }

    public void syncNextFrame(Consumer<SurfaceControl.Transaction> t) {
    }

    public void applyTransactionToFrame(SurfaceControl.Transaction t) {
    }

    public void setBlurRegions(Collection<?> regions) {
    }
}
