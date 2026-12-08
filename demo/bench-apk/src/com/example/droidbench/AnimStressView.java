package com.example.droidbench;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Choreographer;
import android.view.View;

public class AnimStressView extends View {
    private static final int CARD_COUNT = 24;
    private static final int[] PALETTE = {
        0xFF2563EB, 0xFF0D9488, 0xFFEA580C, 0xFF7C3AED, 0xFFDB2777, 0xFF059669
    };

    private final Paint bgPaint = new Paint();
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF arcRect = new RectF();
    private final RectF barRect = new RectF();

    private boolean active;
    private long frameCount;
    private long startNanos;
    private double phase;

    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if(!active) {
                return;
            }
            if(startNanos == 0L) {
                startNanos = frameTimeNanos;
            }
            frameCount++;
            long elapsed = frameTimeNanos - startNanos;
            phase = (elapsed / 1_000_000_000.0) * 2.4;
            invalidate();
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    public AnimStressView(Context context) {
        super(context);
        bgPaint.setColor(0xFFF8FAFC);

        arcBgPaint.setColor(0xFFE2E8F0);
        arcBgPaint.setStyle(Paint.Style.STROKE);
        arcBgPaint.setStrokeWidth(8f);

        arcPaint.setColor(0xFF2563EB);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        arcPaint.setStrokeWidth(8f);

        barBgPaint.setColor(0xFFE2E8F0);
        barPaint.setColor(0xFFEA580C);

        textPaint.setColor(0xFF0F172A);
        textPaint.setTextSize(15f);
        textPaint.setFakeBoldText(true);
    }

    public void setActive(boolean active) {
        if(this.active == active) {
            return;
        }
        this.active = active;
        if(active) {
            if(isAttachedToWindow()) {
                Choreographer.getInstance().postFrameCallback(frameCallback);
            }
        } else {
            Choreographer.getInstance().removeFrameCallback(frameCallback);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if(active) {
            Choreographer.getInstance().postFrameCallback(frameCallback);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(frameCallback);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if(w < 1 || h < 1) {
            return;
        }
        canvas.drawRect(0, 0, w, h, bgPaint);

        String header = String.format("Anim frames: %d | phase: %.2f", frameCount, phase);
        canvas.drawText(header, 16f, 28f, textPaint);

        float barLeft = 16f;
        float barRight = Math.max(barLeft + 40f, w - 84f);
        barRect.set(barLeft, 40f, barRight, 50f);
        canvas.drawRoundRect(barRect, 5f, 5f, barBgPaint);
        float progress = (float) (0.5 + 0.5 * Math.sin(phase));
        float fillRight = barLeft + (barRight - barLeft) * progress;
        barRect.set(barLeft, 40f, fillRight, 50f);
        canvas.drawRoundRect(barRect, 5f, 5f, barPaint);

        float arcSize = 44f;
        float arcLeft = Math.max(barRight + 14f, w - arcSize - 16f);
        arcRect.set(arcLeft, 14f, arcLeft + arcSize, 14f + arcSize);
        canvas.drawOval(arcRect, arcBgPaint);
        float startAngle = (float) ((phase * 140.0) % 360.0);
        canvas.drawArc(arcRect, startAngle, 120f, false, arcPaint);

        int cols = 4;
        int rows = CARD_COUNT / cols;
        float topY = 74f;
        float areaW = Math.max(120f, w - 32f);
        float areaH = Math.max(120f, h - topY - 16f);
        float cellW = areaW / cols;
        float cellH = areaH / rows;
        float cardW = Math.max(24f, cellW - 14f);
        float cardH = Math.max(24f, cellH - 14f);

        for(int i = 0; i < CARD_COUNT; i++) {
            int col = i % cols;
            int row = i / cols;
            double offset = phase + i * 0.35;
            float dx = (float) (Math.cos(offset) * 8.0);
            float dy = (float) (Math.sin(offset * 1.3) * 8.0);
            float cx = 16f + col * cellW + (cellW - cardW) * 0.5f + dx;
            float cy = topY + row * cellH + (cellH - cardH) * 0.5f + dy;
            cardRect.set(cx, cy, cx + cardW, cy + cardH);
            cardPaint.setColor(PALETTE[i % PALETTE.length]);
            canvas.drawRoundRect(cardRect, 12f, 12f, cardPaint);
        }
    }
}
