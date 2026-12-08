package mapk.layoutlib;

import android.view.Surface;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

public final class VideoSurfaceRegistry {
    public static final class FrameSnapshot {
        public final int[] pixels;
        public final int width;
        public final int height;
        public final long seq;

        FrameSnapshot(int[] pixels, int width, int height, long seq) {
            this.pixels = pixels;
            this.width = width;
            this.height = height;
            this.seq = seq;
        }
    }

    private static final class SurfaceState {
        volatile boolean valid = true;
        WeakReference<View> viewRef;
        int[] pixels;
        int width;
        int height;
        long seq;
        int viewWidth;
        int viewHeight;
    }

    private static final Map<Surface, SurfaceState> SURFACES =
        Collections.synchronizedMap(new IdentityHashMap<>());
    private static final AtomicBoolean DIRTY = new AtomicBoolean(false);
    private static volatile Runnable onFrameAvailable;

    private VideoSurfaceRegistry() {
    }

    public static void setOnFrameAvailableListener(Runnable listener) {
        onFrameAvailable = listener;
    }

    public static void registerSurface(Surface surface, View view, int width, int height) {
        if(surface == null) {
            return;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            if(st == null) {
                st = new SurfaceState();
                SURFACES.put(surface, st);
            }
            st.valid = true;
            if(view != null) {
                st.viewRef = new WeakReference<>(view);
            }
            if(width > 0 && height > 0) {
                st.viewWidth = width;
                st.viewHeight = height;
            }
        }
    }

    public static void updateSurfaceSize(Surface surface, int width, int height) {
        if(surface == null) {
            return;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            if(st == null) {
                st = new SurfaceState();
                SURFACES.put(surface, st);
            }
            st.viewWidth = width;
            st.viewHeight = height;
        }
    }

    public static void invalidateSurface(Surface surface) {
        if(surface == null) {
            return;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            if(st != null) {
                st.valid = false;
                st.pixels = null;
            }
        }
    }

    public static void releaseSurface(Object surface) {
        if(!(surface instanceof Surface)) {
            return;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.remove(surface);
            if(st != null) {
                st.valid = false;
                st.pixels = null;
            }
        }
    }

    public static boolean isRegistered(Object surface) {
        if(!(surface instanceof Surface)) {
            return false;
        }
        synchronized(SURFACES) {
            return SURFACES.containsKey(surface);
        }
    }

    public static boolean isSurfaceValid(Object surface) {
        if(!(surface instanceof Surface)) {
            return false;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            return st != null && st.valid;
        }
    }

    public static int getSurfaceWidth(Surface surface) {
        if(surface == null) {
            return 0;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            return st != null ? st.viewWidth : 0;
        }
    }

    public static int getSurfaceHeight(Surface surface) {
        if(surface == null) {
            return 0;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            return st != null ? st.viewHeight : 0;
        }
    }

    public static void deliverFrame(Surface surface, int[] argb, int width, int height) {
        if(surface == null || argb == null || width < 1 || height < 1) {
            return;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            if(st == null) {
                st = new SurfaceState();
                SURFACES.put(surface, st);
            }
            st.pixels = argb;
            st.width = width;
            st.height = height;
            st.seq++;
        }
        DIRTY.set(true);
        Runnable cb = onFrameAvailable;
        if(cb != null) {
            cb.run();
        }
    }

    public static FrameSnapshot snapshotFrame(Surface surface) {
        if(surface == null) {
            return null;
        }
        synchronized(SURFACES) {
            SurfaceState st = SURFACES.get(surface);
            if(st == null || st.pixels == null || st.width < 1 || st.height < 1) {
                return null;
            }
            return new FrameSnapshot(st.pixels, st.width, st.height, st.seq);
        }
    }

    public static boolean hasDirty() {
        return DIRTY.get();
    }

    public static void invalidateIfDirty() {
        if(!DIRTY.getAndSet(false)) {
            return;
        }
        List<View> toInvalidate = null;
        synchronized(SURFACES) {
            for(SurfaceState st : SURFACES.values()) {
                if(st.valid && st.viewRef != null) {
                    View v = st.viewRef.get();
                    if(v != null) {
                        if(toInvalidate == null) {
                            toInvalidate = new ArrayList<>();
                        }
                        toInvalidate.add(v);
                    }
                }
            }
        }
        if(toInvalidate != null) {
            for(View v : toInvalidate) {
                v.invalidate();
            }
        }
    }

    public static void releaseAll() {
        synchronized(SURFACES) {
            for(SurfaceState st : SURFACES.values()) {
                st.valid = false;
                st.pixels = null;
            }
            SURFACES.clear();
        }
        DIRTY.set(false);
    }
}
