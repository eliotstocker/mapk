package android.graphics;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;

public class Canvas {
    private final Graphics2D g;
    private final int width;
    private final int height;

    public Canvas(Graphics2D g, int width, int height) {
        this.g = g;
        this.width = width;
        this.height = height;
    }

    public Canvas(Bitmap bitmap) {
        this.g = bitmap.getAwtImage().createGraphics();
        this.width = bitmap.getWidth();
        this.height = bitmap.getHeight();
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public Graphics2D getGraphics2D() {
        return g;
    }

    private void applyPaint(Paint paint) {
        if(paint == null) {
            return;
        }
        g.setColor(Color.toAwtColor(paint.getColor()));
        g.setStroke(new BasicStroke(Math.max(1f, paint.getStrokeWidth())));
        g.setRenderingHint(
            RenderingHints.KEY_ANTIALIASING,
            paint.isAntiAlias() ? RenderingHints.VALUE_ANTIALIAS_ON : RenderingHints.VALUE_ANTIALIAS_OFF
        );
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int style = paint.isFakeBoldText() ? Font.BOLD : Font.PLAIN;
        g.setFont(new Font("SansSerif", style, Math.max(8, Math.round(paint.getTextSize()))));
    }

    public void drawColor(int color) {
        g.setColor(Color.toAwtColor(color));
        g.fillRect(0, 0, width, height);
    }

    public void drawRect(float left, float top, float right, float bottom, Paint paint) {
        applyPaint(paint);
        Rectangle2D.Float rect = new Rectangle2D.Float(left, top, right - left, bottom - top);
        if(paint != null && paint.getStyle() == Paint.Style.STROKE) {
            g.draw(rect);
        } else {
            g.fill(rect);
        }
    }

    public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
        if(rect == null) {
            return;
        }
        drawRoundRect(rect.left, rect.top, rect.right, rect.bottom, rx, ry, paint);
    }

    public void drawRoundRect(float left, float top, float right, float bottom, float rx, float ry, Paint paint) {
        applyPaint(paint);
        RoundRectangle2D.Float rr = new RoundRectangle2D.Float(left, top, right - left, bottom - top, rx * 2f, ry * 2f);
        if(paint != null && paint.getStyle() == Paint.Style.STROKE) {
            g.draw(rr);
        } else {
            g.fill(rr);
        }
    }

    public void drawCircle(float cx, float cy, float radius, Paint paint) {
        applyPaint(paint);
        Ellipse2D.Float circle = new Ellipse2D.Float(cx - radius, cy - radius, radius * 2f, radius * 2f);
        if(paint != null && paint.getStyle() == Paint.Style.STROKE) {
            g.draw(circle);
        } else {
            g.fill(circle);
        }
    }

    public void drawLine(float startX, float startY, float stopX, float stopY, Paint paint) {
        applyPaint(paint);
        g.draw(new Line2D.Float(startX, startY, stopX, stopY));
    }

    public void drawText(String text, float x, float y, Paint paint) {
        if(text == null) {
            return;
        }
        applyPaint(paint);
        float drawX = x;
        if(paint != null && paint.getTextAlign() != Paint.Align.LEFT) {
            FontMetrics fm = g.getFontMetrics();
            int w = fm.stringWidth(text);
            if(paint.getTextAlign() == Paint.Align.CENTER) {
                drawX -= w / 2.0f;
            } else if(paint.getTextAlign() == Paint.Align.RIGHT) {
                drawX -= w;
            }
        }
        g.drawString(text, drawX, y);
    }

    public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {
        if(bitmap == null) {
            return;
        }
        g.drawImage(bitmap.getAwtImage(), Math.round(left), Math.round(top), null);
    }

    public int save() {
        return 0;
    }

    public void restore() {
    }

    public void translate(float dx, float dy) {
        g.translate(dx, dy);
    }
}
