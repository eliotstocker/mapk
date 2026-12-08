package mapk.runtime;

public final class MacAudioCodec {
    private static final boolean AVAILABLE = MacSystemBridge.isNativeLoaded();

    private MacAudioCodec() {
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static long open(String mime, int sampleRate, int channels, byte[] csd0) {
        if(!AVAILABLE || mime == null) {
            return 0L;
        }
        return nativeOpen(mime, sampleRate, channels, csd0);
    }

    public static int decode(long handle, byte[] inData, int offset, int size, byte[] outPcm) {
        if(!AVAILABLE || handle == 0L || inData == null || outPcm == null || size < 1) {
            return 0;
        }
        return nativeDecode(handle, inData, offset, size, outPcm);
    }

    public static void reset(long handle) {
        if(AVAILABLE && handle != 0L) {
            nativeReset(handle);
        }
    }

    public static void close(long handle) {
        if(AVAILABLE && handle != 0L) {
            nativeClose(handle);
        }
    }

    private static native long nativeOpen(String mime, int sampleRate, int channels, byte[] csd0);
    private static native int nativeDecode(long handle, byte[] inData, int offset, int size, byte[] outPcm);
    private static native void nativeReset(long handle);
    private static native void nativeClose(long handle);
}
