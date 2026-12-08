package mapk.layoutlib;

import android.graphics.Bitmap;
import android.graphics.HardwareRenderer;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.media.Image;
import android.media.ImageReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

public final class RenderEffectCache {
    private static final int UNBOUNDED_PAD_PX = 64;
    private static final int MAX_CONTENT_DIM = 2048;
    private static final int MAX_BAKE_DIM = 2304;

    private static final class NodeState {
        RenderNode contentNode;
        RenderEffect effect;
        Bitmap bakedBitmap;
        int width;
        int height;
        int pad;
        boolean recordingContent;
        boolean hasRecordedIntoContent;
        boolean bypassing;
    }

    private static final Object LOCK = new Object();
    private static final WeakHashMap<RenderNode, NodeState> STATES = new WeakHashMap<>();
    private static final Set<RenderNode> INTERNAL_NODES =
        Collections.newSetFromMap(new WeakHashMap<>());
    private static final Paint DRAW_PAINT = new Paint(Paint.FILTER_BITMAP_FLAG);

    private static volatile int activeCount;
    private static HardwareRenderer bakeRenderer;
    private static ImageReader bakeReader;
    private static int bakeReaderW;
    private static int bakeReaderH;
    private static RenderNode bakeRoot;

    private RenderEffectCache() {
    }

    public static RenderEffect onSetRenderEffect(RenderNode rn, RenderEffect effect) {
        if(rn == null || isInternal(rn)) {
            return effect;
        }
        if(activeCount == 0 && effect == null) {
            return null;
        }
        synchronized(LOCK) {
            NodeState st = STATES.get(rn);
            if(st != null && st.bypassing) {
                return effect;
            }
            if(effect == null) {
                if(st == null) {
                    return null;
                }
                st.effect = null;
                if(st.hasRecordedIntoContent && st.contentNode != null && st.width > 0 && st.height > 0) {
                    st.bypassing = true;
                    try {
                        st.contentNode.setRenderEffect(null);
                        RecordingCanvas c = rn.beginRecording(st.width, st.height);
                        c.drawRenderNode(st.contentNode);
                        rn.endRecording();
                    } finally {
                        st.bypassing = false;
                    }
                }
                if(st.bakedBitmap != null) {
                    st.bakedBitmap.recycle();
                    st.bakedBitmap = null;
                }
                STATES.remove(rn);
                activeCount = STATES.size();
                return null;
            }

            if(st == null) {
                st = new NodeState();
                STATES.put(rn, st);
                activeCount = STATES.size();
                st.effect = effect;
                if(rn.hasDisplayList()) {
                    return effect;
                }
                return null;
            }

            if(st.effect == effect) {
                return st.hasRecordedIntoContent ? null : (rn.hasDisplayList() ? effect : null);
            }
            st.effect = effect;
            if(st.hasRecordedIntoContent) {
                if(bakeIntoNode(rn, st)) {
                    return null;
                }
                return effect;
            }
            return rn.hasDisplayList() ? effect : null;
        }
    }

    public static RecordingCanvas onBeginRecording(RenderNode rn, int width, int height) {
        if(activeCount == 0 || rn == null || isInternal(rn)) {
            return null;
        }
        synchronized(LOCK) {
            NodeState st = STATES.get(rn);
            if(st == null || st.bypassing || st.effect == null) {
                return null;
            }
            if(st.contentNode == null) {
                st.contentNode = new RenderNode("mapk-effect-content");
                INTERNAL_NODES.add(st.contentNode);
            }
            st.width = width;
            st.height = height;
            st.recordingContent = true;
            st.contentNode.setPosition(0, 0, width, height);
            st.contentNode.setClipToBounds(rn.getClipToBounds());
            st.contentNode.setRenderEffect(null);
            return st.contentNode.beginRecording(width, height);
        }
    }

    public static boolean onEndRecording(RenderNode rn) {
        if(activeCount == 0 || rn == null || isInternal(rn)) {
            return false;
        }
        synchronized(LOCK) {
            NodeState st = STATES.get(rn);
            if(st == null || st.bypassing || !st.recordingContent) {
                return false;
            }
            st.recordingContent = false;
            st.contentNode.endRecording();
            st.hasRecordedIntoContent = true;
            if(!bakeIntoNode(rn, st)) {
                st.bypassing = true;
                try {
                    st.contentNode.setRenderEffect(st.effect);
                    rn.setRenderEffect(null);
                    RecordingCanvas c = rn.beginRecording(st.width, st.height);
                    c.drawRenderNode(st.contentNode);
                    rn.endRecording();
                } finally {
                    st.bypassing = false;
                }
            }
            return true;
        }
    }

    public static void onDiscard(RenderNode rn) {
        if(activeCount == 0 || rn == null || isInternal(rn)) {
            return;
        }
        synchronized(LOCK) {
            NodeState st = STATES.get(rn);
            if(st == null || st.bypassing) {
                return;
            }
            st.hasRecordedIntoContent = false;
            if(st.contentNode != null) {
                st.contentNode.discardDisplayList();
            }
            if(st.bakedBitmap != null) {
                st.bakedBitmap.recycle();
                st.bakedBitmap = null;
            }
        }
    }

    public static void releaseAll() {
        synchronized(LOCK) {
            for(NodeState st : STATES.values()) {
                if(st.bakedBitmap != null) {
                    st.bakedBitmap.recycle();
                    st.bakedBitmap = null;
                }
                if(st.contentNode != null) {
                    st.contentNode.discardDisplayList();
                }
            }
            STATES.clear();
            INTERNAL_NODES.clear();
            activeCount = 0;

            if(bakeRoot != null) {
                bakeRoot.discardDisplayList();
                bakeRoot = null;
            }
            if(bakeReader != null) {
                try {
                    bakeReader.close();
                } catch(Throwable ignored) {
                }
                bakeReader = null;
            }
            bakeReaderW = 0;
            bakeReaderH = 0;
            if(bakeRenderer != null) {
                try {
                    bakeRenderer.destroy();
                } catch(Throwable ignored) {
                }
                bakeRenderer = null;
            }
        }
    }

    private static boolean isInternal(RenderNode rn) {
        synchronized(LOCK) {
            return INTERNAL_NODES.contains(rn);
        }
    }

    private static boolean bakeIntoNode(RenderNode rn, NodeState st) {
        if(st.width < 1 || st.height < 1 || st.width > MAX_CONTENT_DIM || st.height > MAX_CONTENT_DIM) {
            return false;
        }
        if(st.contentNode == null || st.effect == null) {
            return false;
        }
        int pad = rn.getClipToBounds() ? 0 : UNBOUNDED_PAD_PX;
        int bakeW = st.width + pad * 2;
        int bakeH = st.height + pad * 2;
        if(bakeW > MAX_BAKE_DIM || bakeH > MAX_BAKE_DIM) {
            return false;
        }
        try {
            if(bakeRenderer == null) {
                bakeRenderer = new HardwareRenderer();
                bakeRenderer.setOpaque(false);
            }
            if(bakeReader == null || bakeReaderW != bakeW || bakeReaderH != bakeH) {
                if(bakeReader != null) {
                    bakeReader.close();
                }
                bakeReader = ImageReader.newInstance(bakeW, bakeH, PixelFormat.RGBA_8888, 1);
                bakeReaderW = bakeW;
                bakeReaderH = bakeH;
                bakeRenderer.setSurface(bakeReader.getSurface());
            }
            if(bakeRoot == null) {
                bakeRoot = new RenderNode("mapk-effect-bake");
                INTERNAL_NODES.add(bakeRoot);
            }
            bakeRoot.setPosition(0, 0, bakeW, bakeH);
            bakeRoot.setClipToBounds(false);

            st.contentNode.setPosition(pad, pad, pad + st.width, pad + st.height);
            st.contentNode.setClipToBounds(rn.getClipToBounds());
            st.contentNode.setRenderEffect(st.effect);

            RecordingCanvas bc = bakeRoot.beginRecording(bakeW, bakeH);
            bc.drawRenderNode(st.contentNode);
            bakeRoot.endRecording();

            bakeRenderer.setContentRoot(bakeRoot);
            bakeRenderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();

            Image img = bakeReader.acquireNextImage();
            if(img == null) {
                return false;
            }
            try {
                Image.Plane plane = img.getPlanes()[0];
                ByteBuffer buf = plane.getBuffer();
                if(buf == null) {
                    return false;
                }
                int rowStride = plane.getRowStride();
                if(st.bakedBitmap == null || st.bakedBitmap.getWidth() != bakeW
                        || st.bakedBitmap.getHeight() != bakeH) {
                    if(st.bakedBitmap != null) {
                        st.bakedBitmap.recycle();
                    }
                    st.bakedBitmap = Bitmap.createBitmap(bakeW, bakeH, Bitmap.Config.ARGB_8888, true);
                }
                buf.order(ByteOrder.nativeOrder());
                IntBuffer intBuf = buf.asIntBuffer();
                int[] rgba = new int[bakeW * bakeH];
                int srcStrideInts = rowStride / 4;
                if(srcStrideInts == bakeW) {
                    intBuf.get(rgba, 0, rgba.length);
                } else {
                    for(int y = 0; y < bakeH; y++) {
                        intBuf.position(y * srcStrideInts);
                        intBuf.get(rgba, y * bakeW, bakeW);
                    }
                }
                st.bakedBitmap.copyPixelsFromBuffer(IntBuffer.wrap(rgba));
            } finally {
                img.close();
            }

            st.contentNode.setRenderEffect(null);
            st.contentNode.setPosition(0, 0, st.width, st.height);
            st.pad = pad;

            st.bypassing = true;
            try {
                rn.setRenderEffect(null);
                RecordingCanvas out = rn.beginRecording(st.width, st.height);
                out.drawBitmap(st.bakedBitmap, -pad, -pad, DRAW_PAINT);
                rn.endRecording();
            } finally {
                st.bypassing = false;
            }
            return true;
        } catch(Throwable ignored) {
            return false;
        }
    }
}
