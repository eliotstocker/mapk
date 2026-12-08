package com.example.droidbench;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

public class DragPadView extends View {
    private static final int TRAIL_CAP = 48;

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bannerPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final float[] trailX = new float[TRAIL_CAP];
    private final float[] trailY = new float[TRAIL_CAP];
    private int trailHead;
    private int trailCount;

    private float lastX = -1f;
    private float lastY = -1f;
    private long eventCount;
    private String lastAction = "IDLE";

    public DragPadView(Context context) {
        super(context);
        bgPaint.setColor(0xFFF1F5F9);
        gridPaint.setColor(0xFFCBD5E1);
        gridPaint.setStrokeWidth(1f);

        trailPaint.setColor(0xFF2563EB);
        trailPaint.setStyle(Paint.Style.STROKE);
        trailPaint.setStrokeWidth(4f);
        trailPaint.setStrokeCap(Paint.Cap.ROUND);

        cursorPaint.setColor(0xFFEA580C);
        cursorPaint.setStyle(Paint.Style.FILL);

        crossPaint.setColor(0xFF0F172A);
        crossPaint.setStrokeWidth(2f);

        bannerPaint.setColor(0xFFE2E8F0);
        textPaint.setColor(0xFF0F172A);
        textPaint.setTextSize(15f);
        textPaint.setFakeBoldText(true);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getX();
        float y = event.getY();
        lastX = x;
        lastY = y;
        eventCount++;

        switch(action) {
            case MotionEvent.ACTION_DOWN:
                lastAction = "DOWN";
                trailHead = 0;
                trailCount = 0;
                pushPoint(x, y);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                lastAction = "MOVE";
                pushPoint(x, y);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                lastAction = action == MotionEvent.ACTION_UP ? "UP" : "CANCEL";
                pushPoint(x, y);
                invalidate();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    private void pushPoint(float x, float y) {
        trailX[trailHead] = x;
        trailY[trailHead] = y;
        trailHead = (trailHead + 1) % TRAIL_CAP;
        if(trailCount < TRAIL_CAP) {
            trailCount++;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if(w < 1 || h < 1) {
            return;
        }
        canvas.drawRect(0, 0, w, h, bgPaint);

        for(int x = 40; x < w; x += 40) {
            canvas.drawLine(x, 36, x, h, gridPaint);
        }
        for(int y = 76; y < h; y += 40) {
            canvas.drawLine(0, y, w, y, gridPaint);
        }

        if(trailCount > 1) {
            int start = (trailHead - trailCount + TRAIL_CAP) % TRAIL_CAP;
            float prevX = trailX[start];
            float prevY = trailY[start];
            for(int i = 1; i < trailCount; i++) {
                int idx = (start + i) % TRAIL_CAP;
                float nx = trailX[idx];
                float ny = trailY[idx];
                canvas.drawLine(prevX, prevY, nx, ny, trailPaint);
                prevX = nx;
                prevY = ny;
            }
        }

        if(lastX >= 0f && lastY >= 0f) {
            canvas.drawCircle(lastX, lastY, 16f, cursorPaint);
            canvas.drawLine(lastX - 24f, lastY, lastX + 24f, lastY, crossPaint);
            canvas.drawLine(lastX, lastY - 24f, lastX, lastY + 24f, crossPaint);
        }

        canvas.drawRect(0, 0, w, 36, bannerPaint);
        String status = String.format("Drag events: %d (%s) at %.0f, %.0f", eventCount, lastAction, lastX, lastY);
        canvas.drawText(status, 12f, 24f, textPaint);
    }
}
