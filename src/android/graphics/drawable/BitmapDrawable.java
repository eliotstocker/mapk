package android.graphics.drawable;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;

public class BitmapDrawable extends Drawable {
    private final Bitmap bitmap;

    public BitmapDrawable(Resources res, Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    public Bitmap getBitmap() {
        return bitmap;
    }

    @Override
    public void draw(Canvas canvas) {
        if(bitmap == null) {
            return;
        }
        Rect b = getBounds();
        if(b.width() > 0 && b.height() > 0) {
            canvas.getGraphics2D().drawImage(bitmap.getAwtImage(), b.left, b.top, b.width(), b.height(), null);
        } else {
            canvas.drawBitmap(bitmap, 0, 0, null);
        }
    }
}
