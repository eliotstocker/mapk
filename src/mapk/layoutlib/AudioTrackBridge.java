package mapk.layoutlib;

import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.PlaybackParams;
import com.android.internal.lang.System_Delegate;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;

public final class AudioTrackBridge {
    private static final class TrackState {
        final int sampleRate;
        final int channelCount;
        final int audioFormat;
        final int inputFrameBytes;
        final int outputFrameBytes;
        final int bufferSizeInFrames;
        SourceDataLine line;
        volatile boolean playing;
        volatile float gain = 1.0f;
        long frameOffset;
        long writtenFrames;
        long virtualPlayedFrames;
        long playStartNanos;

        TrackState(int sampleRate, int channelCount, int audioFormat, int inputFrameBytes,
                int outputFrameBytes, int bufferSizeInFrames, SourceDataLine line) {
            this.sampleRate = sampleRate;
            this.channelCount = channelCount;
            this.audioFormat = audioFormat;
            this.inputFrameBytes = inputFrameBytes;
            this.outputFrameBytes = outputFrameBytes;
            this.bufferSizeInFrames = bufferSizeInFrames;
            this.line = line;
        }
    }

    private static final AtomicInteger NEXT_SESSION_ID = new AtomicInteger(1);
    private static final Map<Object, TrackState> TRACKS =
        Collections.synchronizedMap(new IdentityHashMap<>());
    private static final AtomicLong TOTAL_WRITTEN_FRAMES = new AtomicLong(0L);

    private AudioTrackBridge() {
    }

    public static int nextSessionId() {
        return NEXT_SESSION_ID.getAndIncrement();
    }

    public static long getTotalWrittenFrames() {
        return TOTAL_WRITTEN_FRAMES.get();
    }

    public static int getActiveTrackCount() {
        return TRACKS.size();
    }

    public static int getOutputSampleRate(int streamType) {
        return 48000;
    }

    public static int getMinBuffSize(int sampleRate, int channelCount, int audioFormat) {
        int sr = sampleRate > 0 ? sampleRate : 48000;
        int ch = channelCount > 0 ? channelCount : 2;
        int bps = bytesPerSample(audioFormat);
        return Math.max(4096, (sr / 20) * ch * bps);
    }

    public static int setup(Object track, int[] sampleRateArr, Object channelMasksObj,
            int audioFormat, int buffSizeInBytes, int[] sessionIdArr) {
        if(track == null) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        int sampleRate = 48000;
        if(sampleRateArr != null && sampleRateArr.length > 0 && sampleRateArr[0] > 0) {
            sampleRate = sampleRateArr[0];
        } else if(sampleRateArr != null && sampleRateArr.length > 0) {
            sampleRateArr[0] = sampleRate;
        }

        int channelCount = extractChannelCount(channelMasksObj);
        if(sessionIdArr != null && sessionIdArr.length > 0 && sessionIdArr[0] == 0) {
            sessionIdArr[0] = nextSessionId();
        }

        int fmt = audioFormat > 0 ? audioFormat : AudioFormat.ENCODING_PCM_16BIT;
        int inputFrameBytes = Math.max(1, channelCount * bytesPerSample(fmt));
        int outputFrameBytes = channelCount * 2;
        int bufFrames = Math.max(2048, buffSizeInBytes / inputFrameBytes);
        int outBufferBytes = Math.max(8192, bufFrames * outputFrameBytes);

        SourceDataLine line = null;
        if(!GraphicsEnvironment.isHeadless() || Boolean.getBoolean("mapk.audio.allowHeadless")) {
            line = openCoreAudioLine(sampleRate, channelCount, outputFrameBytes, outBufferBytes);
        }

        TrackState st = new TrackState(
            sampleRate, channelCount, fmt, inputFrameBytes, outputFrameBytes, bufFrames, line);
        TRACKS.put(track, st);
        return AudioTrack.SUCCESS;
    }

    public static void start(Object track) {
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return;
        }
        synchronized(st) {
            if(!st.playing) {
                st.playStartNanos = System.nanoTime();
                st.playing = true;
            }
            if(st.line != null && !st.line.isRunning()) {
                st.line.start();
            }
        }
    }

    public static void pause(Object track) {
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return;
        }
        synchronized(st) {
            if(st.line == null) {
                st.virtualPlayedFrames = currentPlayedFrames(st);
                st.playStartNanos = 0L;
            } else {
                st.line.stop();
            }
            st.playing = false;
        }
    }

    public static void stop(Object track) {
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.playing = false;
            if(st.line != null) {
                st.line.stop();
                st.line.flush();
                st.frameOffset = st.line.getLongFramePosition();
            }
            st.writtenFrames = 0L;
            st.virtualPlayedFrames = 0L;
            st.playStartNanos = 0L;
        }
    }

    public static void flush(Object track) {
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return;
        }
        synchronized(st) {
            if(st.line != null) {
                st.line.flush();
                st.frameOffset = st.line.getLongFramePosition();
            }
            st.writtenFrames = 0L;
            st.virtualPlayedFrames = 0L;
            st.playStartNanos = st.playing ? System.nanoTime() : 0L;
        }
    }

    public static void release(Object track) {
        TrackState st = TRACKS.remove(track);
        if(st == null) {
            return;
        }
        synchronized(st) {
            st.playing = false;
            if(st.line != null) {
                try {
                    st.line.stop();
                    st.line.flush();
                    st.line.close();
                } catch(Throwable ignored) {
                }
                st.line = null;
            }
        }
    }

    public static void releaseAll() {
        for(Object key : new ArrayList<>(TRACKS.keySet())) {
            release(key);
        }
    }

    public static int writeByteBuffer(Object track, ByteBuffer buf, int sizeInBytes, int writeMode) {
        if(buf == null || sizeInBytes < 0 || sizeInBytes > buf.remaining()) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        if(writeMode != AudioTrack.WRITE_BLOCKING && writeMode != AudioTrack.WRITE_NON_BLOCKING) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return AudioTrack.ERROR_INVALID_OPERATION;
        }
        if(sizeInBytes == 0) {
            return 0;
        }
        byte[] tmp = new byte[sizeInBytes];
        ByteBuffer dup = buf.duplicate();
        dup.get(tmp, 0, sizeInBytes);
        int written = writePcm(st, tmp, 0, sizeInBytes, writeMode == AudioTrack.WRITE_BLOCKING);
        if(written > 0) {
            buf.position(buf.position() + written);
        }
        return written;
    }

    public static int writeBytes(Object track, byte[] data, int offset, int size,
            int format, boolean isBlocking) {
        if(data == null || offset < 0 || size < 0 || offset + size > data.length) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return AudioTrack.ERROR_INVALID_OPERATION;
        }
        return writePcm(st, data, offset, size, isBlocking);
    }

    public static int writeShorts(Object track, short[] data, int offset, int size,
            int format, boolean isBlocking) {
        if(data == null || offset < 0 || size < 0 || offset + size > data.length) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return AudioTrack.ERROR_INVALID_OPERATION;
        }
        if(size == 0) {
            return 0;
        }
        byte[] bytes = new byte[size * 2];
        for(int i = 0; i < size; i++) {
            short s = data[offset + i];
            bytes[i * 2] = (byte) (s & 0xff);
            bytes[i * 2 + 1] = (byte) ((s >>> 8) & 0xff);
        }
        int written = writePcm(st, bytes, 0, bytes.length, isBlocking);
        return written < 0 ? written : (written / 2);
    }

    public static int writeFloats(Object track, float[] data, int offset, int size,
            int format, boolean isBlocking) {
        if(data == null || offset < 0 || size < 0 || offset + size > data.length) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return AudioTrack.ERROR_INVALID_OPERATION;
        }
        if(size == 0) {
            return 0;
        }
        byte[] bytes = new byte[size * 4];
        for(int i = 0; i < size; i++) {
            int bits = Float.floatToRawIntBits(data[offset + i]);
            int o = i * 4;
            bytes[o] = (byte) (bits & 0xff);
            bytes[o + 1] = (byte) ((bits >>> 8) & 0xff);
            bytes[o + 2] = (byte) ((bits >>> 16) & 0xff);
            bytes[o + 3] = (byte) ((bits >>> 24) & 0xff);
        }
        int written = writePcm(st, bytes, 0, bytes.length, isBlocking);
        return written < 0 ? written : (written / 4);
    }

    public static int getPosition(Object track) {
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return 0;
        }
        return (int) (currentPlayedFrames(st) & 0xffffffffL);
    }

    public static int getTimestamp(Object track, long[] out) {
        TrackState st = TRACKS.get(track);
        if(st == null || out == null || out.length < 2) {
            return AudioTrack.ERROR_BAD_VALUE;
        }
        out[0] = currentPlayedFrames(st);
        out[1] = System_Delegate.nanoTime();
        return AudioTrack.SUCCESS;
    }

    public static int getLatency(Object track) {
        return 50;
    }

    public static int getBufferSizeFrames(Object track) {
        TrackState st = TRACKS.get(track);
        return st != null ? st.bufferSizeInFrames : 2048;
    }

    public static int getPlaybackRate(Object track) {
        TrackState st = TRACKS.get(track);
        return st != null ? st.sampleRate : 48000;
    }

    public static long getWrittenFrames(Object track) {
        TrackState st = TRACKS.get(track);
        return st != null ? st.writtenFrames : 0L;
    }

    public static void setVolume(Object track, float left, float right) {
        TrackState st = TRACKS.get(track);
        if(st == null) {
            return;
        }
        float avg = (left + right) * 0.5f;
        st.gain = Math.max(0.0f, Math.min(1.0f, avg));
    }

    public static PlaybackParams getPlaybackParams(Object track) {
        return new PlaybackParams().setSpeed(1.0f).setPitch(1.0f);
    }

    private static int writePcm(TrackState st, byte[] in, int off, int len, boolean blocking) {
        int inputFrames = len / st.inputFrameBytes;
        if(inputFrames < 1) {
            return 0;
        }

        int framesToWrite = inputFrames;
        SourceDataLine line = st.line;
        if(line != null) {
            if(!blocking) {
                int availOut = line.available();
                int maxFrames = availOut / st.outputFrameBytes;
                if(maxFrames < 1) {
                    return 0;
                }
                framesToWrite = Math.min(framesToWrite, maxFrames);
            }
        } else {
            long played = currentPlayedFrames(st);
            long buffered = Math.max(0L, st.writtenFrames - played);
            long freeFrames = Math.max(0L, st.bufferSizeInFrames - buffered);
            if(freeFrames < 1L && blocking && st.playing) {
                try {
                    Thread.sleep(5L);
                } catch(InterruptedException ignored) {
                }
                played = currentPlayedFrames(st);
                buffered = Math.max(0L, st.writtenFrames - played);
                freeFrames = Math.max(0L, st.bufferSizeInFrames - buffered);
            }
            if(freeFrames < 1L) {
                return 0;
            }
            framesToWrite = (int) Math.min(framesToWrite, freeFrames);
        }

        int inBytes = framesToWrite * st.inputFrameBytes;
        if(line != null) {
            byte[] pcm16 = convertToPcm16(in, off, framesToWrite, st);
            line.write(pcm16, 0, pcm16.length);
        }
        st.writtenFrames += framesToWrite;
        TOTAL_WRITTEN_FRAMES.addAndGet(framesToWrite);
        return inBytes;
    }

    private static byte[] convertToPcm16(byte[] in, int off, int frames, TrackState st) {
        int samples = frames * st.channelCount;
        float gain = st.gain;
        boolean applyGain = Math.abs(gain - 1.0f) > 0.001f;
        if(st.audioFormat == AudioFormat.ENCODING_PCM_16BIT && !applyGain) {
            byte[] copy = new byte[samples * 2];
            System.arraycopy(in, off, copy, 0, copy.length);
            return copy;
        }

        byte[] out = new byte[samples * 2];
        for(int i = 0; i < samples; i++) {
            short sample16;
            switch(st.audioFormat) {
                case AudioFormat.ENCODING_PCM_FLOAT: {
                    int p = off + i * 4;
                    int bits = (in[p] & 0xff)
                        | ((in[p + 1] & 0xff) << 8)
                        | ((in[p + 2] & 0xff) << 16)
                        | ((in[p + 3] & 0xff) << 24);
                    float f = Float.intBitsToFloat(bits);
                    if(Float.isNaN(f)) {
                        f = 0.0f;
                    }
                    float scaled = Math.max(-1.0f, Math.min(1.0f, f)) * 32767.0f;
                    sample16 = (short) Math.round(scaled);
                    break;
                }
                case AudioFormat.ENCODING_PCM_8BIT: {
                    int u = in[off + i] & 0xff;
                    sample16 = (short) ((u - 128) << 8);
                    break;
                }
                case AudioFormat.ENCODING_PCM_24BIT_PACKED: {
                    int p = off + i * 3;
                    sample16 = (short) ((in[p + 1] & 0xff) | (in[p + 2] << 8));
                    break;
                }
                case AudioFormat.ENCODING_PCM_32BIT: {
                    int p = off + i * 4;
                    sample16 = (short) ((in[p + 2] & 0xff) | (in[p + 3] << 8));
                    break;
                }
                default: {
                    int p = off + i * 2;
                    sample16 = (short) ((in[p] & 0xff) | (in[p + 1] << 8));
                    break;
                }
            }
            if(applyGain) {
                sample16 = (short) Math.round(sample16 * gain);
            }
            out[i * 2] = (byte) (sample16 & 0xff);
            out[i * 2 + 1] = (byte) ((sample16 >>> 8) & 0xff);
        }
        return out;
    }

    private static long currentPlayedFrames(TrackState st) {
        if(st.line != null) {
            return Math.max(0L, st.line.getLongFramePosition() - st.frameOffset);
        }
        long extra = 0L;
        if(st.playing && st.playStartNanos > 0L) {
            long elapsedNanos = Math.max(0L, System.nanoTime() - st.playStartNanos);
            extra = (elapsedNanos * st.sampleRate) / 1_000_000_000L;
        }
        return Math.min(st.writtenFrames, st.virtualPlayedFrames + extra);
    }

    private static int bytesPerSample(int audioFormat) {
        switch(audioFormat) {
            case AudioFormat.ENCODING_PCM_8BIT:
                return 1;
            case AudioFormat.ENCODING_PCM_24BIT_PACKED:
                return 3;
            case AudioFormat.ENCODING_PCM_FLOAT:
            case AudioFormat.ENCODING_PCM_32BIT:
                return 4;
            default:
                return 2;
        }
    }

    private static int extractChannelCount(Object channelMasksObj) {
        if(channelMasksObj == null) {
            return 2;
        }
        try {
            Method m = channelMasksObj.getClass().getMethod("getChannelCount");
            Object res = m.invoke(channelMasksObj);
            if(res instanceof Integer) {
                int ch = (Integer) res;
                return Math.max(1, Math.min(8, ch));
            }
        } catch(Throwable ignored) {
        }
        return 2;
    }

    private static SourceDataLine openCoreAudioLine(int sampleRate, int channels,
            int outputFrameBytes, int bufferBytes) {
        try {
            javax.sound.sampled.AudioFormat fmt = new javax.sound.sampled.AudioFormat(
                javax.sound.sampled.AudioFormat.Encoding.PCM_SIGNED,
                sampleRate, 16, channels, outputFrameBytes, sampleRate, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
            if(!AudioSystem.isLineSupported(info)) {
                return null;
            }
            SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
            line.open(fmt, bufferBytes);
            return line;
        } catch(Throwable t) {
            System.err.println("[layoutlib] CoreAudio SourceDataLine unavailable: " + t.getMessage());
            return null;
        }
    }
}
