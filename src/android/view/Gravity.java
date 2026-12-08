package android.view;

public class Gravity {
    public static final int NO_GRAVITY = 0x0000;
    public static final int TOP = 0x0030;
    public static final int BOTTOM = 0x0050;
    public static final int LEFT = 0x0003;
    public static final int RIGHT = 0x0005;
    public static final int CENTER_VERTICAL = 0x0010;
    public static final int CENTER_HORIZONTAL = 0x0001;
    public static final int CENTER = CENTER_VERTICAL | CENTER_HORIZONTAL;
    public static final int START = 0x00800003;
    public static final int END = 0x00800005;

    public static int parse(String val) {
        if(val == null || val.isEmpty()) {
            return NO_GRAVITY;
        }
        String trimmed = val.trim();
        if(trimmed.matches("^(0x[0-9a-fA-F]+|[0-9]+)$")) {
            try {
                return Integer.decode(trimmed);
            } catch(NumberFormatException ignored) {
                //fall through to named flags
            }
        }
        int g = NO_GRAVITY;
        for(String part : trimmed.split("\\|")) {
            switch(part.trim().toLowerCase()) {
                case "top": g |= TOP; break;
                case "bottom": g |= BOTTOM; break;
                case "left":
                case "start": g |= LEFT; break;
                case "right":
                case "end": g |= RIGHT; break;
                case "center_vertical": g |= CENTER_VERTICAL; break;
                case "center_horizontal": g |= CENTER_HORIZONTAL; break;
                case "center": g |= CENTER; break;
                default: break;
            }
        }
        return g;
    }
}
