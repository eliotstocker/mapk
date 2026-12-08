package android.os;

public class Build {
    public static final String UNKNOWN = "unknown";
    public static final String ID = "MAPK1.0";
    public static final String DISPLAY = "mAPK";
    public static final String MANUFACTURER = "Apple";
    public static final String BRAND = "mAPK";
    public static final String MODEL = "Mac Desktop";
    public static final String DEVICE = "mapk_arm64";
    public static final String HARDWARE = "apple_silicon";
    public static final String BOARD = "apple_silicon";
    public static final String BOOTLOADER = UNKNOWN;
    public static final String PRODUCT = "mapk";
    public static final String CPU_ABI = "arm64-v8a";
    public static final String CPU_ABI2 = "";
    public static final String[] SUPPORTED_ABIS = new String[] {"arm64-v8a"};
    public static final String[] SUPPORTED_32_BIT_ABIS = new String[0];
    public static final String[] SUPPORTED_64_BIT_ABIS = new String[] {"arm64-v8a"};
    public static final String TAGS = "release-keys";
    public static final String TYPE = "user";
    public static final String USER = "mapk";
    public static final String HOST = "macos";
    public static final String SERIAL = UNKNOWN;
    public static final String RADIO = UNKNOWN;
    public static final String SKU = UNKNOWN;
    public static final String ODM_SKU = UNKNOWN;
    public static final String SOC_MANUFACTURER = "Apple";
    public static final String SOC_MODEL = "Apple Silicon";
    public static final String STRONGBOX_MANUFACTURER = UNKNOWN;
    public static final String STRONGBOX_MODEL = UNKNOWN;
    public static final String FINGERPRINT = BRAND + "/" + PRODUCT + "/" + DEVICE
        + ":" + VERSION.RELEASE + "/" + ID + "/1:" + TYPE + "/" + TAGS;

    public static class VERSION {
        public static final int SDK_INT = Integer.getInteger("mapk.sdk", 33);
        public static final String RELEASE = Integer.toString(SDK_INT);
        public static final String CODENAME = "REL";
        public static final String INCREMENTAL = "1";
        public static final String BASE_OS = "";
        public static final String SECURITY_PATCH = "2026-01-01";
        public static final String RELEASE_OR_CODENAME = RELEASE;
        public static final String RELEASE_OR_PREVIEW_DISPLAY = RELEASE;
        public static final String SDK = Integer.toString(SDK_INT);
    }

    public static class VERSION_CODES {
        public static final int CUPCAKE = 3;
        public static final int ECLAIR = 5;
        public static final int HONEYCOMB = 11;
        public static final int JELLY_BEAN = 16;
        public static final int LOLLIPOP = 21;
        public static final int M = 23;
        public static final int N = 24;
        public static final int O = 26;
        public static final int P = 28;
        public static final int Q = 29;
        public static final int R = 30;
        public static final int S = 31;
        public static final int TIRAMISU = 33;
    }
}
