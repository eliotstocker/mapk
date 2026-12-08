package android.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.AttributeSet;
import android.view.Gravity;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.JComponent;

public class Button extends TextView {
    private boolean hovered;
    private boolean pressed;

    public Button(Context context) {
        this(context, null);
    }

    public Button(Context context, AttributeSet attrs) {
        super(context, attrs);
        setGravity(Gravity.CENTER);
        setPadding(16, 10, 16, 10);
    }

    public Button(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public Button(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        return new FlatButtonCanvas();
    }

    @Override
    protected void installClickBehavior() {
        component.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                hovered = true;
                component.repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                hovered = false;
                pressed = false;
                component.repaint();
            }

            @Override
            public void mousePressed(MouseEvent e) {
                pressed = true;
                component.repaint();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                boolean wasPressed = pressed;
                pressed = false;
                component.repaint();
                if(wasPressed && getVisibility() == VISIBLE && component.contains(e.getPoint())) {
                    performClick();
                }
            }
        });
    }

    private final class FlatButtonCanvas extends TextViewCanvas {
        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return new Dimension(Math.max(72, d.width + 8), Math.max(36, d.height));
        }

        @Override
        protected void paintBackgroundLayer(Graphics2D g2) {
            int w = getWidth();
            int h = getHeight();
            if(Button.this.getBackground() instanceof ColorDrawable) {
                int argb = ((ColorDrawable) Button.this.getBackground()).getColor();
                int delta = pressed ? -24 : (hovered ? -12 : 0);
                g2.setColor(adjustColor(argb, delta));
                g2.fillRect(0, 0, w, h);
                return;
            }
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int base = pressed ? 0xFFCBD2DC : (hovered ? 0xFFD8DCE3 : 0xFFE5E7EB);
            g2.setColor(Color.toAwtColor(base));
            g2.fillRoundRect(0, 0, w, h, 8, 8);
            g2.setColor(new java.awt.Color(0xCBD5E1));
            g2.drawRoundRect(0, 0, Math.max(0, w - 1), Math.max(0, h - 1), 8, 8);
        }

        private java.awt.Color adjustColor(int argb, int delta) {
            int a = Color.alpha(argb);
            int r = Math.max(0, Math.min(255, Color.red(argb) + delta));
            int g = Math.max(0, Math.min(255, Color.green(argb) + delta));
            int b = Math.max(0, Math.min(255, Color.blue(argb) + delta));
            return new java.awt.Color(r, g, b, a);
        }
    }
}
