package mapk.layoutlib;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.view.Surface;
import java.lang.reflect.Constructor;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import mapk.runtime.MacAudioCodec;
import mapk.runtime.MacVideoCodec;

public final class MediaCodecBridge {
    private static final String[][] CODEC_TABLE = {
        {"c2.mapk.aac.decoder", "audio/mp4a-latm"},
        {"c2.mapk.mp3.decoder", "audio/mpeg"},
        {"c2.mapk.alac.decoder", "audio/alac"},
        {"c2.mapk.flac.decoder", "audio/flac"},
        {"c2.mapk.avc.decoder", "video/avc"},
        {"c2.mapk.hevc.decoder", "video/hevc"},
    };
    private static final int AUDIO_INPUT_COUNT = 4;
    private static final int AUDIO_INPUT_CAP = 65536;
    private static final int VIDEO_INPUT_COUNT = 8;
    private static final int VIDEO_INPUT_CAP = 2 * 1024 * 1024;
    private static final int INITIAL_OUTPUT_COUNT = 8;
    private static final int OUTPUT_CAP = 131072;
    private static final int VIDEO_REORDER_WINDOW = 5;
    private static final int VIDEO_MAX_IN_FLIGHT_OUTPUTS = 6;
    private static final int FLAG_IS_SOFTWARE_ONLY = 1 << 2;
    private static final boolean DEBUG_VIDEO = "1".equals(System.getenv("MAPK_DEBUG_VIDEO"));

    private static final class ReadyOutput {
        final int index;
        final int size;
        final long ptsUs;
        final int flags;

        ReadyOutput(int index, int size, long ptsUs, int flags) {
            this.index = index;
            this.size = size;
            this.ptsUs = ptsUs;
            this.flags = flags;
        }
    }

    private static final class VideoFrame {
        final int[] argb;
        final int width;
        final int height;
        final long ptsUs;

        VideoFrame(int[] argb, int width, int height, long ptsUs) {
            this.argb = argb;
            this.width = width;
            this.height = height;
            this.ptsUs = ptsUs;
        }
    }

    private static final class CodecState {
        String codecName = CODEC_TABLE[0][0];
        String mime = CODEC_TABLE[0][1];
        boolean isVideo;
        int sampleRate = 44100;
        int channelCount = 2;
        int width;
        int height;
        byte[] csd0;
        byte[] csd1;
        Surface outputSurface;
        long nativeHandle;
        boolean configured;
        boolean running;
        boolean asyncMode;
        boolean outputFormatSent;
        int generation;
        int inFlightOutputs;
        int debugQueuedCount;
        int debugReleasedCount;
        MediaCodec.Callback callback;
        Handler callbackHandler;
        MediaCodec.OnFrameRenderedListener frameRenderedListener;
        Handler frameRenderedHandler;
        ByteBuffer[] inputBuffers;
        final ArrayDeque<Integer> freeInputs = new ArrayDeque<>();
        final ArrayDeque<Integer> deferredInputs = new ArrayDeque<>();
        final List<ByteBuffer> outputBuffers = new ArrayList<>();
        final List<VideoFrame> videoOutputFrames = new ArrayList<>();
        final ArrayDeque<Integer> freeOutputs = new ArrayDeque<>();
        final ArrayDeque<ReadyOutput> readyOutputs = new ArrayDeque<>();
        final PriorityQueue<VideoFrame> reorderQueue =
            new PriorityQueue<>(Comparator.comparingLong(f -> f.ptsUs));
        final byte[] decodeScratch = new byte[OUTPUT_CAP];

        CodecState(boolean isVideo) {
            this.isVideo = isVideo;
            initInputBuffers(isVideo);
            for(int i = 0; i < INITIAL_OUTPUT_COUNT; i++) {
                outputBuffers.add(
                    isVideo ? null : ByteBuffer.allocate(OUTPUT_CAP).order(ByteOrder.LITTLE_ENDIAN));
                videoOutputFrames.add(null);
            }
        }

        void initInputBuffers(boolean video) {
            int count = video ? VIDEO_INPUT_COUNT : AUDIO_INPUT_COUNT;
            int cap = video ? VIDEO_INPUT_CAP : AUDIO_INPUT_CAP;
            if(inputBuffers != null && inputBuffers.length == count
                    && inputBuffers[0] != null && inputBuffers[0].capacity() == cap) {
                return;
            }
            inputBuffers = new ByteBuffer[count];
            for(int i = 0; i < count; i++) {
                inputBuffers[i] = ByteBuffer.allocate(cap).order(ByteOrder.LITTLE_ENDIAN);
            }
        }
    }

    private static final Map<Object, CodecState> CODECS =
        Collections.synchronizedMap(new IdentityHashMap<>());

    private MediaCodecBridge() {
    }

    public static int getCodecCount() {
        return (MacAudioCodec.isAvailable() || MacVideoCodec.isAvailable()) ? CODEC_TABLE.length : 0;
    }

    public static String getCodecName(int idx) {
        if(idx < 0 || idx >= CODEC_TABLE.length) {
            return null;
        }
        return CODEC_TABLE[idx][0];
    }

    public static String getCanonicalName(int idx) {
        return getCodecName(idx);
    }

    public static int getAttributes(int idx) {
        return FLAG_IS_SOFTWARE_ONLY;
    }

    public static int getSecurityModel(int idx) {
        return 0;
    }

    public static String[] getSupportedTypes(int idx) {
        if(idx < 0 || idx >= CODEC_TABLE.length) {
            return new String[0];
        }
        return new String[] {CODEC_TABLE[idx][1]};
    }

    public static int findCodecByName(String name) {
        if(name == null) {
            return -1;
        }
        for(int i = 0; i < CODEC_TABLE.length; i++) {
            if(CODEC_TABLE[i][0].equals(name)) {
                return i;
            }
        }
        return -1;
    }

    public static Map<String, Object> getGlobalSettings() {
        return new HashMap<>();
    }

    public static MediaCodecInfo.CodecCapabilities getCodecCapabilities(int idx, String type) {
        if(idx < 0 || idx >= CODEC_TABLE.length) {
            return null;
        }
        String mime = type != null ? type : CODEC_TABLE[idx][1];
        boolean isVideo = mime.startsWith("video/");
        try {
            Class<?> intfCls = Class.forName(
                "android.media.MediaCodecInfo$CodecCapabilities$CodecCapsIntf");
            Class<?> legacyCls = Class.forName(
                "android.media.MediaCodecInfo$CodecCapabilities$CodecCapsLegacyImpl");
            Constructor<?> legacyCtor = legacyCls.getDeclaredConstructor(
                MediaCodecInfo.CodecProfileLevel[].class,
                int[].class,
                boolean.class,
                Map.class,
                Map.class);
            legacyCtor.setAccessible(true);

            Map<String, Object> defaultMap = new HashMap<>();
            defaultMap.put("mime", mime);

            Map<String, Object> capMap = new HashMap<>();
            capMap.put("mime", mime);

            MediaCodecInfo.CodecProfileLevel[] profileLevels;
            int[] colorFormats;
            if(isVideo) {
                capMap.put("size-range", "16x16-4096x2160");
                capMap.put("alignment", "2x2");
                capMap.put("block-size", "16x16");
                capMap.put("block-count-range", "1-36864");
                capMap.put("blocks-per-second-range", "1-2073600");
                capMap.put("frame-rate-range", "1-120");
                capMap.put("bitrate-range", "1-100000000");
                capMap.put("max-concurrent-instances", "16");
                capMap.put("measured-frame-rate-1920x1080", "60-120");
                profileLevels = buildVideoProfileLevels(mime);
                colorFormats = new int[] {
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
                };
            } else {
                capMap.put("sample-rate-ranges", "8000-96000");
                capMap.put("max-channel-count", "8");
                capMap.put("bitrate-range", "1-10000000");
                capMap.put("max-concurrent-instances", "32");
                profileLevels = new MediaCodecInfo.CodecProfileLevel[0];
                colorFormats = new int[0];
            }

            Object impl = legacyCtor.newInstance(
                profileLevels,
                colorFormats,
                Boolean.FALSE,
                defaultMap,
                capMap);

            Constructor<MediaCodecInfo.CodecCapabilities> capsCtor =
                MediaCodecInfo.CodecCapabilities.class.getDeclaredConstructor(intfCls);
            capsCtor.setAccessible(true);
            return capsCtor.newInstance(impl);
        } catch(Throwable t) {
            throw new RuntimeException("Failed constructing CodecCapabilities for " + mime, t);
        }
    }

    private static MediaCodecInfo.CodecProfileLevel[] buildVideoProfileLevels(String mime) {
        if("video/hevc".equalsIgnoreCase(mime)) {
            int[] profiles = {
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10,
                MediaCodecInfo.CodecProfileLevel.HEVCProfileMainStill,
            };
            MediaCodecInfo.CodecProfileLevel[] out = new MediaCodecInfo.CodecProfileLevel[profiles.length];
            for(int i = 0; i < profiles.length; i++) {
                out[i] = makeProfileLevel(profiles[i], MediaCodecInfo.CodecProfileLevel.HEVCMainTierLevel52);
            }
            return out;
        }
        int[] profiles = {
            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
            MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline,
            MediaCodecInfo.CodecProfileLevel.AVCProfileMain,
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
            MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh,
            MediaCodecInfo.CodecProfileLevel.AVCProfileExtended,
        };
        MediaCodecInfo.CodecProfileLevel[] out = new MediaCodecInfo.CodecProfileLevel[profiles.length];
        for(int i = 0; i < profiles.length; i++) {
            out[i] = makeProfileLevel(profiles[i], MediaCodecInfo.CodecProfileLevel.AVCLevel52);
        }
        return out;
    }

    private static MediaCodecInfo.CodecProfileLevel makeProfileLevel(int profile, int level) {
        MediaCodecInfo.CodecProfileLevel pl = new MediaCodecInfo.CodecProfileLevel();
        pl.profile = profile;
        pl.level = level;
        return pl;
    }

    public static void setup(Object codec, String name, boolean nameIsType, boolean encoder) {
        if(codec == null) {
            return;
        }
        String resolvedName = CODEC_TABLE[0][0];
        String resolvedMime = CODEC_TABLE[0][1];
        if(name != null) {
            if(nameIsType) {
                resolvedMime = name;
                for(String[] row : CODEC_TABLE) {
                    if(row[1].equalsIgnoreCase(name)) {
                        resolvedName = row[0];
                        resolvedMime = row[1];
                        break;
                    }
                }
            } else {
                resolvedName = name;
                for(String[] row : CODEC_TABLE) {
                    if(row[0].equals(name)) {
                        resolvedMime = row[1];
                        break;
                    }
                }
            }
        }
        CodecState st = new CodecState(resolvedMime.startsWith("video/"));
        st.codecName = resolvedName;
        st.mime = resolvedMime;
        CODECS.put(codec, st);
    }

    public static String getName(Object codec) {
        CodecState st = CODECS.get(codec);
        return st != null ? st.codecName : CODEC_TABLE[0][0];
    }

    public static void setCallback(Object codec, MediaCodec.Callback cb, Handler handler) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.callback = cb;
            st.asyncMode = (cb != null);
            if(cb != null) {
                if(handler != null) {
                    st.callbackHandler = handler;
                } else {
                    Looper l = Looper.myLooper();
                    if(l == null) {
                        l = Looper.getMainLooper();
                    }
                    st.callbackHandler = l != null ? new Handler(l) : null;
                }
            } else {
                st.callbackHandler = null;
            }
        }
    }

    public static void setOnFrameRenderedListener(Object codec,
            MediaCodec.OnFrameRenderedListener listener, Handler handler) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.frameRenderedListener = listener;
            st.frameRenderedHandler = handler;
        }
    }

    public static void setOutputSurface(Object codec, Surface surface) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.outputSurface = surface;
            if(DEBUG_VIDEO && st.isVideo) {
                System.err.println("[VideoCodec] setOutputSurface surface=" + surface
                    + " valid=" + VideoSurfaceRegistry.isSurfaceValid(surface));
            }
        }
    }

    public static void detachOutputSurface(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.outputSurface = null;
            if(DEBUG_VIDEO && st.isVideo) {
                System.err.println("[VideoCodec] detachOutputSurface");
            }
        }
    }

    public static PersistableBundle getMetrics(Object codec) {
        return new PersistableBundle();
    }

    public static void configure(Object codec, MediaFormat format, Surface surface,
            MediaCrypto crypto, int flags) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            closeNative(st);
            st.outputSurface = surface;
            byte[] csd2 = null;
            if(format != null) {
                String mime = format.getString(MediaFormat.KEY_MIME);
                if(mime != null && !mime.isEmpty()) {
                    st.mime = mime;
                }
                st.isVideo = st.mime.startsWith("video/");
                st.initInputBuffers(st.isVideo);
                if(st.isVideo) {
                    if(format.containsKey(MediaFormat.KEY_WIDTH)) {
                        st.width = format.getInteger(MediaFormat.KEY_WIDTH);
                    }
                    if(format.containsKey(MediaFormat.KEY_HEIGHT)) {
                        st.height = format.getInteger(MediaFormat.KEY_HEIGHT);
                    }
                } else {
                    if(format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        st.sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if(format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        st.channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
                if(format.containsKey("csd-0")) {
                    st.csd0 = copyRemaining(format.getByteBuffer("csd-0"));
                }
                if(format.containsKey("csd-1")) {
                    st.csd1 = copyRemaining(format.getByteBuffer("csd-1"));
                }
                if(format.containsKey("csd-2")) {
                    csd2 = copyRemaining(format.getByteBuffer("csd-2"));
                }
            } else {
                st.isVideo = st.mime.startsWith("video/");
                st.initInputBuffers(st.isVideo);
            }
            if(st.isVideo) {
                st.nativeHandle = MacVideoCodec.open(st.mime, st.width, st.height, st.csd0, st.csd1);
                if(csd2 != null && csd2.length > 0) {
                    MacVideoCodec.setConfig(st.nativeHandle, csd2);
                }
                if(DEBUG_VIDEO) {
                    System.err.println("[VideoCodec] configure mime=" + st.mime
                        + " " + st.width + "x" + st.height
                        + " csd0=" + (st.csd0 != null ? st.csd0.length : 0)
                        + " csd1=" + (st.csd1 != null ? st.csd1.length : 0)
                        + " surface=" + surface + " handle=" + st.nativeHandle);
                }
            } else {
                if(st.sampleRate < 1) {
                    st.sampleRate = 44100;
                }
                if(st.channelCount < 1) {
                    st.channelCount = 2;
                }
                st.nativeHandle = MacAudioCodec.open(st.mime, st.sampleRate, st.channelCount, st.csd0);
            }
            st.configured = true;
        }
    }

    public static void start(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        boolean postAsync;
        Handler h;
        MediaCodec.Callback cb;
        int gen;
        MediaFormat outFmt;
        int[] initialInputs;
        synchronized(st) {
            if(st.nativeHandle == 0L) {
                if(st.isVideo) {
                    st.nativeHandle = MacVideoCodec.open(st.mime, st.width, st.height, st.csd0, st.csd1);
                } else {
                    st.nativeHandle = MacAudioCodec.open(st.mime, st.sampleRate, st.channelCount, st.csd0);
                }
            }
            resetQueuesLocked(st);
            st.outputFormatSent = false;
            st.running = true;
            st.generation++;
            gen = st.generation;
            if(DEBUG_VIDEO && st.isVideo) {
                System.err.println("[VideoCodec] start gen=" + gen + " async=" + st.asyncMode
                    + " " + st.width + "x" + st.height);
            }
            postAsync = st.asyncMode && st.callback != null && st.callbackHandler != null;
            h = st.callbackHandler;
            cb = st.callback;
            boolean emitFmtNow = postAsync && (!st.isVideo || (st.width > 0 && st.height > 0));
            outFmt = emitFmtNow ? buildOutputFormat(st) : null;
            if(postAsync) {
                int count = st.inputBuffers.length;
                initialInputs = new int[count];
                for(int i = 0; i < count; i++) {
                    Integer idx = st.freeInputs.poll();
                    initialInputs[i] = idx != null ? idx : i;
                    st.inputBuffers[initialInputs[i]].clear();
                }
            } else {
                initialInputs = new int[0];
            }
        }
        if(postAsync && codec instanceof MediaCodec) {
            MediaCodec mc = (MediaCodec) codec;
            h.post(() -> {
                if(outFmt != null) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                        st.outputFormatSent = true;
                    }
                    cb.onOutputFormatChanged(mc, outFmt);
                }
                for(int idx : initialInputs) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                    }
                    cb.onInputBufferAvailable(mc, idx);
                }
            });
        }
    }

    public static int dequeueInputBuffer(Object codec, long timeoutUs) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return MediaCodec.INFO_TRY_AGAIN_LATER;
        }
        synchronized(st) {
            if(!st.running) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            Integer idx = st.freeInputs.poll();
            if(idx == null) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            st.inputBuffers[idx].clear();
            return idx;
        }
    }

    public static ByteBuffer getInputBuffer(Object codec, int index) {
        CodecState st = CODECS.get(codec);
        if(st == null || index < 0 || index >= st.inputBuffers.length) {
            return null;
        }
        synchronized(st) {
            return st.inputBuffers[index];
        }
    }

    public static void queueInputBuffer(Object codec, int index, int offset, int size,
            long ptsUs, int flags) {
        CodecState st = CODECS.get(codec);
        if(st == null || index < 0 || index >= st.inputBuffers.length) {
            return;
        }
        if(st.isVideo) {
            queueVideoInputBuffer(codec, st, index, offset, size, ptsUs, flags);
            return;
        }

        int outIdx = -1;
        int outSize = 0;
        int outFlags = flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM;
        int eosOutIdx = -1;
        boolean postAsync;
        Handler h;
        MediaCodec.Callback cb;
        int gen;

        synchronized(st) {
            if(!st.running) {
                return;
            }
            gen = st.generation;
            postAsync = st.asyncMode && st.callback != null && st.callbackHandler != null;
            h = st.callbackHandler;
            cb = st.callback;

            ByteBuffer inBuf = st.inputBuffers[index];
            byte[] inBytes = null;
            if(size > 0 && offset >= 0 && offset + size <= inBuf.capacity()) {
                inBytes = new byte[size];
                byte[] backing = inBuf.array();
                System.arraycopy(backing, offset, inBytes, 0, size);
            }
            inBuf.clear();

            if((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                if(inBytes != null && inBytes.length > 0) {
                    st.csd0 = inBytes;
                    closeNative(st);
                    st.nativeHandle = MacAudioCodec.open(st.mime, st.sampleRate, st.channelCount, st.csd0);
                }
            } else {
                if(inBytes != null && inBytes.length > 0 && st.nativeHandle != 0L) {
                    int decoded = MacAudioCodec.decode(
                        st.nativeHandle, inBytes, 0, inBytes.length, st.decodeScratch);
                    if(decoded > 0) {
                        outIdx = acquireOutputSlotLocked(st, decoded);
                        ByteBuffer outBuf = st.outputBuffers.get(outIdx);
                        outBuf.clear();
                        outBuf.put(st.decodeScratch, 0, decoded);
                        outBuf.flip();
                        outSize = decoded;
                        if(!postAsync) {
                            st.readyOutputs.add(new ReadyOutput(outIdx, outSize, ptsUs, outFlags));
                        }
                    }
                }
                if((flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    eosOutIdx = acquireOutputSlotLocked(st, 0);
                    ByteBuffer eosBuf = st.outputBuffers.get(eosOutIdx);
                    eosBuf.clear();
                    eosBuf.limit(0);
                    if(!postAsync) {
                        st.readyOutputs.add(new ReadyOutput(
                            eosOutIdx, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM));
                    }
                }
            }

            if(!postAsync) {
                st.freeInputs.add(index);
            }
        }

        if(postAsync && codec instanceof MediaCodec) {
            MediaCodec mc = (MediaCodec) codec;
            final int emitOutIdx = outIdx;
            final int emitOutSize = outSize;
            final int emitOutFlags = outFlags;
            final int emitEosIdx = eosOutIdx;
            h.post(() -> {
                if(emitOutIdx >= 0) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                    }
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    info.set(0, emitOutSize, ptsUs, emitOutFlags);
                    cb.onOutputBufferAvailable(mc, emitOutIdx, info);
                }
                if(emitEosIdx >= 0) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                    }
                    MediaCodec.BufferInfo eosInfo = new MediaCodec.BufferInfo();
                    eosInfo.set(0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    cb.onOutputBufferAvailable(mc, emitEosIdx, eosInfo);
                }
                synchronized(st) {
                    if(!st.running || st.generation != gen) {
                        return;
                    }
                }
                cb.onInputBufferAvailable(mc, index);
            });
        }
    }

    private static void queueVideoInputBuffer(Object codec, CodecState st, int index,
            int offset, int size, long ptsUs, int flags) {
        List<ReadyOutput> emitted = new ArrayList<>();
        boolean postAsync;
        boolean deferInput = false;
        Handler h;
        MediaCodec.Callback cb;
        int gen;
        MediaFormat fmtUpdate = null;

        synchronized(st) {
            if(!st.running) {
                return;
            }
            gen = st.generation;
            postAsync = st.asyncMode && st.callback != null && st.callbackHandler != null;
            h = st.callbackHandler;
            cb = st.callback;

            ByteBuffer inBuf = st.inputBuffers[index];
            byte[] inBytes = null;
            if(size > 0 && offset >= 0 && offset + size <= inBuf.capacity()) {
                inBytes = new byte[size];
                System.arraycopy(inBuf.array(), offset, inBytes, 0, size);
            }
            inBuf.clear();

            if((flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                if(inBytes != null && inBytes.length > 0 && st.nativeHandle != 0L) {
                    MacVideoCodec.setConfig(st.nativeHandle, inBytes);
                }
            } else {
                boolean decodedOk = false;
                if(inBytes != null && inBytes.length > 0 && st.nativeHandle != 0L) {
                    int[] dims = new int[2];
                    int[] argb = MacVideoCodec.decode(
                        st.nativeHandle, inBytes, 0, inBytes.length, ptsUs, dims);
                    if(argb != null && dims[0] > 0 && dims[1] > 0) {
                        decodedOk = true;
                        if(dims[0] != st.width || dims[1] != st.height || !st.outputFormatSent) {
                            st.width = dims[0];
                            st.height = dims[1];
                            st.outputFormatSent = true;
                            if(postAsync) {
                                fmtUpdate = buildOutputFormat(st);
                            }
                        }
                        st.reorderQueue.add(new VideoFrame(argb, dims[0], dims[1], ptsUs));
                        while(st.reorderQueue.size() > VIDEO_REORDER_WINDOW) {
                            VideoFrame vf = st.reorderQueue.poll();
                            emitVideoFrameLocked(st, vf, postAsync, emitted);
                        }
                    }
                }
                if((flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    while(!st.reorderQueue.isEmpty()) {
                        VideoFrame vf = st.reorderQueue.poll();
                        emitVideoFrameLocked(st, vf, postAsync, emitted);
                    }
                    int eosIdx = acquireOutputSlotLocked(st, 0);
                    st.videoOutputFrames.set(eosIdx, null);
                    st.inFlightOutputs++;
                    ReadyOutput eos = new ReadyOutput(eosIdx, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    if(postAsync) {
                        emitted.add(eos);
                    } else {
                        st.readyOutputs.add(eos);
                    }
                }
                int qn = ++st.debugQueuedCount;
                if(DEBUG_VIDEO && (qn <= 15 || qn % 30 == 0 || !decodedOk || flags != 0)) {
                    System.err.println("[VideoCodec] queue #" + qn + " idx=" + index
                        + " size=" + size + " ptsUs=" + ptsUs + " flags=" + flags
                        + " decoded=" + decodedOk + " reorder=" + st.reorderQueue.size()
                        + " inFlight=" + st.inFlightOutputs
                        + " deferred=" + st.deferredInputs.size());
                }
            }

            if(st.inFlightOutputs >= VIDEO_MAX_IN_FLIGHT_OUTPUTS) {
                st.deferredInputs.add(index);
                deferInput = true;
            } else if(!postAsync) {
                st.freeInputs.add(index);
            }
        }

        if(postAsync && codec instanceof MediaCodec) {
            MediaCodec mc = (MediaCodec) codec;
            final MediaFormat emitFmt = fmtUpdate;
            final boolean shouldEmitInput = !deferInput;
            h.post(() -> {
                if(emitFmt != null) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                    }
                    cb.onOutputFormatChanged(mc, emitFmt);
                }
                for(ReadyOutput ro : emitted) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                    }
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    info.set(0, ro.size, ro.ptsUs, ro.flags);
                    cb.onOutputBufferAvailable(mc, ro.index, info);
                }
                if(shouldEmitInput) {
                    synchronized(st) {
                        if(!st.running || st.generation != gen) {
                            return;
                        }
                    }
                    cb.onInputBufferAvailable(mc, index);
                }
            });
        }
    }

    private static void emitVideoFrameLocked(CodecState st, VideoFrame vf,
            boolean postAsync, List<ReadyOutput> emitted) {
        if(vf == null) {
            return;
        }
        int outIdx = acquireOutputSlotLocked(st, 0);
        st.videoOutputFrames.set(outIdx, vf);
        st.inFlightOutputs++;
        ReadyOutput ro = new ReadyOutput(outIdx, vf.width * vf.height * 4, vf.ptsUs, 0);
        if(postAsync) {
            emitted.add(ro);
        } else {
            st.readyOutputs.add(ro);
        }
    }

    public static int dequeueOutputBuffer(Object codec, MediaCodec.BufferInfo info, long timeoutUs) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return MediaCodec.INFO_TRY_AGAIN_LATER;
        }
        synchronized(st) {
            if(!st.running) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            if(!st.outputFormatSent && (!st.isVideo || (st.width > 0 && st.height > 0))) {
                st.outputFormatSent = true;
                return MediaCodec.INFO_OUTPUT_FORMAT_CHANGED;
            }
            ReadyOutput ro = st.readyOutputs.poll();
            if(ro == null) {
                return MediaCodec.INFO_TRY_AGAIN_LATER;
            }
            if(info != null) {
                info.set(0, ro.size, ro.ptsUs, ro.flags);
            }
            return ro.index;
        }
    }

    public static ByteBuffer getOutputBuffer(Object codec, int index) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return null;
        }
        synchronized(st) {
            if(st.isVideo && st.outputSurface != null) {
                return null;
            }
            if(index < 0 || index >= st.outputBuffers.size()) {
                return null;
            }
            return st.outputBuffers.get(index);
        }
    }

    public static void releaseOutputBuffer(Object codec, int index) {
        releaseOutputBuffer(codec, index, false);
    }

    public static void releaseOutputBuffer(Object codec, int index, boolean render) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        VideoFrame frame = null;
        Surface surface = null;
        MediaCodec.OnFrameRenderedListener frListener = null;
        Handler frHandler = null;
        List<Integer> releasedInputs = null;
        boolean postAsync = false;
        Handler h = null;
        MediaCodec.Callback cb = null;
        int gen = 0;

        synchronized(st) {
            if(!st.isVideo) {
                if(index >= 0 && index < st.outputBuffers.size()) {
                    ByteBuffer buf = st.outputBuffers.get(index);
                    if(buf != null) {
                        buf.clear();
                    }
                    st.freeOutputs.add(index);
                }
                return;
            }
            if(index >= 0 && index < st.videoOutputFrames.size()) {
                frame = st.videoOutputFrames.get(index);
                st.videoOutputFrames.set(index, null);
                st.inFlightOutputs = Math.max(0, st.inFlightOutputs - 1);
                st.freeOutputs.add(index);
            }
            surface = st.outputSurface;
            frListener = st.frameRenderedListener;
            frHandler = st.frameRenderedHandler;
            postAsync = st.asyncMode && st.running && st.callback != null && st.callbackHandler != null;
            h = st.callbackHandler;
            cb = st.callback;
            gen = st.generation;

            while(!st.deferredInputs.isEmpty() && st.inFlightOutputs < VIDEO_MAX_IN_FLIGHT_OUTPUTS) {
                int inIdx = st.deferredInputs.poll();
                if(postAsync) {
                    if(releasedInputs == null) {
                        releasedInputs = new ArrayList<>();
                    }
                    releasedInputs.add(inIdx);
                } else {
                    st.freeInputs.add(inIdx);
                }
            }
            int rn = ++st.debugReleasedCount;
            if(DEBUG_VIDEO && (rn <= 15 || rn % 30 == 0 || !render)) {
                System.err.println("[VideoCodec] release #" + rn + " idx=" + index
                    + " render=" + render + " ptsUs=" + (frame != null ? frame.ptsUs : -1L)
                    + " hasSurface=" + (surface != null) + " inFlight=" + st.inFlightOutputs
                    + " deferred=" + st.deferredInputs.size());
            }
        }

        if(render && frame != null && surface != null) {
            VideoSurfaceRegistry.deliverFrame(surface, frame.argb, frame.width, frame.height);
            if(frListener != null && codec instanceof MediaCodec) {
                MediaCodec mc = (MediaCodec) codec;
                long pts = frame.ptsUs;
                long nano = System.nanoTime();
                MediaCodec.OnFrameRenderedListener l = frListener;
                if(frHandler != null) {
                    frHandler.post(() -> l.onFrameRendered(mc, pts, nano));
                } else {
                    l.onFrameRendered(mc, pts, nano);
                }
            }
        }

        if(releasedInputs != null && postAsync && codec instanceof MediaCodec) {
            MediaCodec mc = (MediaCodec) codec;
            List<Integer> inputsToEmit = releasedInputs;
            int emitGen = gen;
            Handler emitH = h;
            MediaCodec.Callback emitCb = cb;
            emitH.post(() -> {
                for(int inIdx : inputsToEmit) {
                    synchronized(st) {
                        if(!st.running || st.generation != emitGen) {
                            return;
                        }
                    }
                    emitCb.onInputBufferAvailable(mc, inIdx);
                }
            });
        }
    }

    public static void releaseOutputBufferAtTime(Object codec, int index, long renderTimestampNs) {
        releaseOutputBuffer(codec, index, true);
    }

    public static MediaFormat getOutputFormat(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            MediaFormat fallback = new MediaFormat();
            fallback.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_RAW);
            fallback.setInteger(MediaFormat.KEY_SAMPLE_RATE, 44100);
            fallback.setInteger(MediaFormat.KEY_CHANNEL_COUNT, 2);
            fallback.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            return fallback;
        }
        synchronized(st) {
            return buildOutputFormat(st);
        }
    }

    public static Map<String, Object> getOutputFormatMap(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st != null) {
            synchronized(st) {
                if(st.isVideo) {
                    int w = st.width > 0 ? st.width : 1920;
                    int h = st.height > 0 ? st.height : 1080;
                    Map<String, Object> map = new HashMap<>();
                    map.put(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_VIDEO_RAW);
                    map.put(MediaFormat.KEY_WIDTH, w);
                    map.put(MediaFormat.KEY_HEIGHT, h);
                    map.put(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                    map.put("crop-left", 0);
                    map.put("crop-top", 0);
                    map.put("crop-right", w - 1);
                    map.put("crop-bottom", h - 1);
                    return map;
                }
                Map<String, Object> map = new HashMap<>();
                map.put(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_RAW);
                map.put(MediaFormat.KEY_SAMPLE_RATE, st.sampleRate);
                map.put(MediaFormat.KEY_CHANNEL_COUNT, st.channelCount);
                map.put(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
                return map;
            }
        }
        Map<String, Object> map = new HashMap<>();
        map.put(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_RAW);
        map.put(MediaFormat.KEY_SAMPLE_RATE, 44100);
        map.put(MediaFormat.KEY_CHANNEL_COUNT, 2);
        map.put(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        return map;
    }

    public static void flush(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.generation++;
            if(DEBUG_VIDEO && st.isVideo) {
                System.err.println("[VideoCodec] flush gen=" + st.generation
                    + " async=" + st.asyncMode + " inFlight=" + st.inFlightOutputs
                    + " reorder=" + st.reorderQueue.size());
            }
            if(st.isVideo) {
                MacVideoCodec.reset(st.nativeHandle);
            } else {
                MacAudioCodec.reset(st.nativeHandle);
            }
            resetQueuesLocked(st);
        }
    }

    public static void stop(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.generation++;
            st.running = false;
            resetQueuesLocked(st);
            closeNative(st);
        }
    }

    public static void reset(Object codec) {
        CodecState st = CODECS.get(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.generation++;
            st.running = false;
            st.configured = false;
            st.asyncMode = false;
            st.callback = null;
            st.callbackHandler = null;
            st.frameRenderedListener = null;
            st.frameRenderedHandler = null;
            st.outputSurface = null;
            st.csd0 = null;
            st.csd1 = null;
            st.width = 0;
            st.height = 0;
            st.sampleRate = 44100;
            st.channelCount = 2;
            resetQueuesLocked(st);
            closeNative(st);
        }
    }

    public static void release(Object codec) {
        CodecState st = CODECS.remove(codec);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.generation++;
            st.running = false;
            st.outputSurface = null;
            resetQueuesLocked(st);
            closeNative(st);
        }
    }

    public static void releaseAll() {
        List<CodecState> snapshot;
        synchronized(CODECS) {
            snapshot = new ArrayList<>(CODECS.values());
            CODECS.clear();
        }
        for(CodecState st : snapshot) {
            synchronized(st) {
                st.generation++;
                st.running = false;
                st.outputSurface = null;
                closeNative(st);
            }
        }
    }

    private static MediaFormat buildOutputFormat(CodecState st) {
        MediaFormat fmt = new MediaFormat();
        if(st.isVideo) {
            int w = st.width > 0 ? st.width : 1920;
            int h = st.height > 0 ? st.height : 1080;
            fmt.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_VIDEO_RAW);
            fmt.setInteger(MediaFormat.KEY_WIDTH, w);
            fmt.setInteger(MediaFormat.KEY_HEIGHT, h);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            fmt.setInteger("crop-left", 0);
            fmt.setInteger("crop-top", 0);
            fmt.setInteger("crop-right", w - 1);
            fmt.setInteger("crop-bottom", h - 1);
            return fmt;
        }
        fmt.setString(MediaFormat.KEY_MIME, MediaFormat.MIMETYPE_AUDIO_RAW);
        fmt.setInteger(MediaFormat.KEY_SAMPLE_RATE, st.sampleRate);
        fmt.setInteger(MediaFormat.KEY_CHANNEL_COUNT, st.channelCount);
        fmt.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        return fmt;
    }

    private static int acquireOutputSlotLocked(CodecState st, int neededBytes) {
        Integer idx = st.freeOutputs.poll();
        int slot;
        if(idx != null) {
            slot = idx;
        } else {
            slot = st.outputBuffers.size();
            st.outputBuffers.add(
                st.isVideo ? null : ByteBuffer.allocate(Math.max(OUTPUT_CAP, neededBytes)).order(ByteOrder.LITTLE_ENDIAN));
            st.videoOutputFrames.add(null);
        }
        if(!st.isVideo) {
            ByteBuffer buf = st.outputBuffers.get(slot);
            if(buf == null || buf.capacity() < neededBytes) {
                buf = ByteBuffer.allocate(Math.max(OUTPUT_CAP, neededBytes)).order(ByteOrder.LITTLE_ENDIAN);
                st.outputBuffers.set(slot, buf);
            }
        }
        return slot;
    }

    private static void resetQueuesLocked(CodecState st) {
        st.freeInputs.clear();
        st.deferredInputs.clear();
        for(int i = 0; i < st.inputBuffers.length; i++) {
            st.inputBuffers[i].clear();
            st.freeInputs.add(i);
        }
        st.freeOutputs.clear();
        for(int i = 0; i < st.outputBuffers.size(); i++) {
            ByteBuffer buf = st.outputBuffers.get(i);
            if(buf != null) {
                buf.clear();
            }
            st.videoOutputFrames.set(i, null);
            st.freeOutputs.add(i);
        }
        st.readyOutputs.clear();
        st.reorderQueue.clear();
        st.inFlightOutputs = 0;
    }

    private static void closeNative(CodecState st) {
        if(st.nativeHandle != 0L) {
            if(st.isVideo) {
                MacVideoCodec.close(st.nativeHandle);
            } else {
                MacAudioCodec.close(st.nativeHandle);
            }
            st.nativeHandle = 0L;
        }
    }

    private static byte[] copyRemaining(ByteBuffer buf) {
        if(buf == null || !buf.hasRemaining()) {
            return null;
        }
        ByteBuffer dup = buf.duplicate();
        byte[] out = new byte[dup.remaining()];
        dup.get(out);
        return out;
    }
}
