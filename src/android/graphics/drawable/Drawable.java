package android.graphics.drawable;

import android.graphics.Canvas;
import android.graphics.Rect;

public abstract class Drawable {
    private final Rect bounds = new Rect();

    public void setBounds(int left, int top, int right, int bottom) {
        bounds.set(left, top, right, bottom);
    }

    public Rect getBounds() {
        return bounds;
    }

    public abstract void draw(Canvas canvas);
}
