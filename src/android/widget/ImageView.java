package android.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;

public class ImageView extends View {
    public enum ScaleType {
        CENTER,
        CENTER_CROP,
        CENTER_INSIDE,
        FIT_CENTER,
        FIT_XY
    }

    private Drawable drawable;
    private ScaleType scaleType = ScaleType.FIT_CENTER;

    public ImageView(Context context) {
        this(context, null);
    }

    public ImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public ImageView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    public void setImageResource(int resId) {
        setImageDrawable(getContext().getResources().getDrawable(resId));
    }

    public void setImageBitmap(Bitmap bm) {
        setImageDrawable(bm != null ? new BitmapDrawable(getContext().getResources(), bm) : null);
    }

    public void setImageDrawable(Drawable drawable) {
        this.drawable = drawable;
        invalidate();
    }

    public Drawable getDrawable() {
        return drawable;
    }

    public void setScaleType(ScaleType scaleType) {
        if(scaleType != null) {
            this.scaleType = scaleType;
            invalidate();
        }
    }

    public ScaleType getScaleType() {
        return scaleType;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if(drawable == null) {
            return;
        }
        drawable.setBounds(
            getPaddingLeft(),
            getPaddingTop(),
            Math.max(getPaddingLeft(), getWidth() - getPaddingRight()),
            Math.max(getPaddingTop(), getHeight() - getPaddingBottom())
        );
        drawable.draw(canvas);
    }
}
