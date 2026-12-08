package android.graphics.drawable;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

public class ColorDrawable extends Drawable {
    private int color;
    private final Paint paint = new Paint();

    public ColorDrawable(int color) {
        this.color = color;
    }

    public int getColor() {
        return color;
    }

    public void setColor(int color) {
        this.color = color;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        paint.setColor(color);
        canvas.drawRect(b.left, b.top, b.right, b.bottom, paint);
    }
}
