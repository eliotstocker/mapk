package android.graphics;

public class Paint {
    public static final int ANTI_ALIAS_FLAG = 0x01;

    public enum Style {
        FILL,
        STROKE,
        FILL_AND_STROKE
    }

    public enum Align {
        LEFT,
        CENTER,
        RIGHT
    }

    private int color = Color.BLACK;
    private float textSize = 14f;
    private float strokeWidth = 1f;
    private Style style = Style.FILL;
    private Align textAlign = Align.LEFT;
    private boolean antiAlias = true;
    private boolean fakeBoldText;

    public Paint() {
    }

    public Paint(int flags) {
        this.antiAlias = (flags & ANTI_ALIAS_FLAG) != 0;
    }

    public void setColor(int color) {
        this.color = color;
    }

    public int getColor() {
        return color;
    }

    public void setTextSize(float textSize) {
        this.textSize = textSize;
    }

    public float getTextSize() {
        return textSize;
    }

    public void setStrokeWidth(float width) {
        this.strokeWidth = width;
    }

    public float getStrokeWidth() {
        return strokeWidth;
    }

    public void setStyle(Style style) {
        if(style != null) {
            this.style = style;
        }
    }

    public Style getStyle() {
        return style;
    }

    public void setTextAlign(Align align) {
        if(align != null) {
            this.textAlign = align;
        }
    }

    public Align getTextAlign() {
        return textAlign;
    }

    public void setAntiAlias(boolean aa) {
        this.antiAlias = aa;
    }

    public boolean isAntiAlias() {
        return antiAlias;
    }

    public void setFakeBoldText(boolean fakeBoldText) {
        this.fakeBoldText = fakeBoldText;
    }

    public boolean isFakeBoldText() {
        return fakeBoldText;
    }
}
