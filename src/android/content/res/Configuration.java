package android.content.res;

public class Configuration {
    public static final int ORIENTATION_UNDEFINED = 0;
    public static final int ORIENTATION_PORTRAIT = 1;
    public static final int ORIENTATION_LANDSCAPE = 2;

    public static final int UI_MODE_TYPE_MASK = 0x0f;
    public static final int UI_MODE_TYPE_UNDEFINED = 0x00;
    public static final int UI_MODE_TYPE_NORMAL = 0x01;
    public static final int UI_MODE_TYPE_TELEVISION = 0x04;
    public static final int UI_MODE_NIGHT_MASK = 0x30;
    public static final int UI_MODE_NIGHT_UNDEFINED = 0x00;
    public static final int UI_MODE_NIGHT_NO = 0x10;
    public static final int UI_MODE_NIGHT_YES = 0x20;

    public int orientation = ORIENTATION_LANDSCAPE;
    public int screenWidthDp = 960;
    public int screenHeightDp = 680;
    public float fontScale = 1.0f;
    public int uiMode = UI_MODE_TYPE_NORMAL | UI_MODE_NIGHT_NO;

    public Configuration() {
    }

    public Configuration(Configuration o) {
        if(o != null) {
            this.orientation = o.orientation;
            this.screenWidthDp = o.screenWidthDp;
            this.screenHeightDp = o.screenHeightDp;
            this.fontScale = o.fontScale;
            this.uiMode = o.uiMode;
        }
    }

    public boolean isNightModeActive() {
        return (uiMode & UI_MODE_NIGHT_MASK) == UI_MODE_NIGHT_YES;
    }
}
