package com.example.droidnotes;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class HeaderBadgeView extends View {
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int noteCount;

    public HeaderBadgeView(Context context) {
        this(context, null);
    }

    public HeaderBadgeView(Context context, AttributeSet attrs) {
        super(context, attrs);
        bgPaint.setColor(Color.parseColor("#1D4ED8"));
        dotPaint.setColor(Color.parseColor("#93C5FD"));
        titlePaint.setColor(Color.WHITE);
        titlePaint.setTextSize(18f);
        titlePaint.setFakeBoldText(true);
        subPaint.setColor(Color.parseColor("#DBEAFE"));
        subPaint.setTextSize(13f);
    }

    public void setNoteCount(int count) {
        this.noteCount = count;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(w > 0 ? w : 400, 64);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        canvas.drawRoundRect(new RectF(0, 0, w, h), 12f, 12f, bgPaint);
        canvas.drawCircle(28f, h / 2.0f, 12f, dotPaint);
        canvas.drawText("DroidNotes (Pure Java APK on macOS)", 52f, 28f, titlePaint);
        canvas.drawText("Saved notes: " + noteCount + "  |  Custom Canvas View + SharedPreferences", 52f, 48f, subPaint);
    }
}
