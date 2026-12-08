package mapk.runtime;

public final class MacVideoCodec {
    private static final boolean AVAILABLE = MacSystemBridge.isNativeLoaded();

    private MacVideoCodec() {
    }

    public static boolean isAvailable() {
        return AVAILABLE;
    }

    public static long open(String mime, int width, int height, byte[] csd0, byte[] csd1) {
        if(!AVAILABLE || mime == null) {
            return 0L;
        }
        return nativeOpen(mime, width, height, csd0, csd1);
    }

    public static void setConfig(long handle, byte[] csd) {
        if(AVAILABLE && handle != 0L && csd != null && csd.length > 0) {
            nativeSetConfig(handle, csd);
        }
    }

    public static int[] decode(long handle, byte[] inData, int offset, int size, long ptsUs, int[] outDims) {
        if(!AVAILABLE || handle == 0L || inData == null || size < 1) {
            return null;
        }
        return nativeDecode(handle, inData, offset, size, ptsUs, outDims);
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

    public static int[] extractFrame(String path, long timeUs, int[] outDims) {
        if(!AVAILABLE || path == null || path.isEmpty()) {
            return null;
        }
        return nativeExtractFrame(path, timeUs, outDims);
    }

    public static long[] extractMetadata(String path) {
        if(!AVAILABLE || path == null || path.isEmpty()) {
            return null;
        }
        return nativeExtractMetadata(path);
    }

    private static native long nativeOpen(String mime, int width, int height, byte[] csd0, byte[] csd1);
    private static native void nativeSetConfig(long handle, byte[] csd);
    private static native int[] nativeDecode(long handle, byte[] inData, int offset, int size, long ptsUs, int[] outDims);
    private static native void nativeReset(long handle);
    private static native void nativeClose(long handle);
    private static native int[] nativeExtractFrame(String path, long timeUs, int[] outDims);
    private static native long[] nativeExtractMetadata(String path);
}
