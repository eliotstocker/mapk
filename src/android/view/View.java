package android.view;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.util.AttributeSet;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JPanel;

public class View {
    public static final int NO_ID = -1;
    public static final int VISIBLE = 0x00000000;
    public static final int INVISIBLE = 0x00000004;
    public static final int GONE = 0x00000008;

    public interface OnClickListener {
        void onClick(View v);
    }

    public static class MeasureSpec {
        public static final int UNSPECIFIED = 0 << 30;
        public static final int EXACTLY = 1 << 30;
        public static final int AT_MOST = 2 << 30;
        private static final int MODE_MASK = 0x3 << 30;

        public static int makeMeasureSpec(int size, int mode) {
            return (size & ~MODE_MASK) | (mode & MODE_MASK);
        }

        public static int getMode(int measureSpec) {
            return measureSpec & MODE_MASK;
        }

        public static int getSize(int measureSpec) {
            return measureSpec & ~MODE_MASK;
        }
    }

    private final Context context;
    private int id = NO_ID;
    private Object tag;
    private int visibility = VISIBLE;
    private int paddingLeft;
    private int paddingTop;
    private int paddingRight;
    private int paddingBottom;
    private Drawable background;
    private ViewGroup.LayoutParams layoutParams;
    private OnClickListener onClickListener;
    private ViewGroup parent;
    private int measuredWidth;
    private int measuredHeight;
    private boolean attached;
    protected final JComponent component;

    public View(Context context) {
        this(context, null);
    }

    public View(Context context, AttributeSet attrs) {
        this.context = context;
        this.component = createSwingComponent();
        this.component.setOpaque(false);
        installClickBehavior();
    }

    public View(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public View(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    protected JComponent createSwingComponent() {
        return new ViewPanel();
    }

    protected void installClickBehavior() {
        component.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if(onClickListener != null && visibility == VISIBLE) {
                    onClickListener.onClick(View.this);
                }
            }
        });
    }

    public Context getContext() {
        return context;
    }

    public JComponent getSwingComponent() {
        return component;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public Object getTag() {
        return tag;
    }

    public void setTag(Object tag) {
        this.tag = tag;
    }

    public int getVisibility() {
        return visibility;
    }

    public void setVisibility(int visibility) {
        this.visibility = visibility;
        component.setVisible(visibility == VISIBLE);
        if(parent != null) {
            parent.getSwingComponent().revalidate();
        }
        invalidate();
    }

    public void setPadding(int left, int top, int right, int bottom) {
        this.paddingLeft = left;
        this.paddingTop = top;
        this.paddingRight = right;
        this.paddingBottom = bottom;
        updateComponentBorder();
        invalidate();
    }

    protected void updateComponentBorder() {
        if(paddingLeft > 0 || paddingTop > 0 || paddingRight > 0 || paddingBottom > 0) {
            component.setBorder(BorderFactory.createEmptyBorder(paddingTop, paddingLeft, paddingBottom, paddingRight));
        } else {
            component.setBorder(null);
        }
    }

    public int getPaddingLeft() {
        return paddingLeft;
    }

    public int getPaddingTop() {
        return paddingTop;
    }

    public int getPaddingRight() {
        return paddingRight;
    }

    public int getPaddingBottom() {
        return paddingBottom;
    }

    public void setBackgroundColor(int color) {
        setBackground(new ColorDrawable(color));
    }

    public void setBackground(Drawable background) {
        this.background = background;
        if(background instanceof ColorDrawable) {
            int c = ((ColorDrawable) background).getColor();
            component.setOpaque(Color.alpha(c) == 255);
            component.setBackground(Color.toAwtColor(c));
        } else {
            component.setOpaque(false);
        }
        invalidate();
    }

    public Drawable getBackground() {
        return background;
    }

    public ViewGroup.LayoutParams getLayoutParams() {
        return layoutParams;
    }

    public void setLayoutParams(ViewGroup.LayoutParams params) {
        this.layoutParams = params;
        if(parent != null) {
            parent.getSwingComponent().revalidate();
        }
    }

    public void setOnClickListener(OnClickListener l) {
        this.onClickListener = l;
        component.setCursor(l != null ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
    }

    public boolean performClick() {
        if(onClickListener != null) {
            onClickListener.onClick(this);
            return true;
        }
        return false;
    }

    public View getParentView() {
        return parent;
    }

    void setParentView(ViewGroup parent) {
        this.parent = parent;
    }

    public <T extends View> T findViewById(int id) {
        if(id != NO_ID && this.id == id) {
            @SuppressWarnings("unchecked")
            T self = (T) this;
            return self;
        }
        return null;
    }

    public int getWidth() {
        return component.getWidth() > 0 ? component.getWidth() : measuredWidth;
    }

    public int getHeight() {
        return component.getHeight() > 0 ? component.getHeight() : measuredHeight;
    }

    public int getMeasuredWidth() {
        return measuredWidth;
    }

    public int getMeasuredHeight() {
        return measuredHeight;
    }

    protected final void setMeasuredDimension(int measuredWidth, int measuredHeight) {
        this.measuredWidth = measuredWidth;
        this.measuredHeight = measuredHeight;
    }

    public void measure(int widthMeasureSpec, int heightMeasureSpec) {
        onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int wMode = MeasureSpec.getMode(widthMeasureSpec);
        int wSize = MeasureSpec.getSize(widthMeasureSpec);
        int hMode = MeasureSpec.getMode(heightMeasureSpec);
        int hSize = MeasureSpec.getSize(heightMeasureSpec);

        int fallbackW = layoutParams != null && layoutParams.width > 0
            ? layoutParams.width
            : (paddingLeft + paddingRight);
        int fallbackH = layoutParams != null && layoutParams.height > 0
            ? layoutParams.height
            : (paddingTop + paddingBottom);

        if(!(component instanceof ViewPanel)) {
            Dimension pref = component.getPreferredSize();
            if(pref != null) {
                fallbackW = pref.width;
                fallbackH = pref.height;
            }
        }

        int w = wMode == MeasureSpec.EXACTLY ? wSize : fallbackW;
        int h = hMode == MeasureSpec.EXACTLY ? hSize : fallbackH;
        setMeasuredDimension(w, h);
    }

    protected void onDraw(Canvas canvas) {
    }

    public void invalidate() {
        component.repaint();
    }

    public void requestLayout() {
        component.revalidate();
        if(parent != null) {
            parent.getSwingComponent().revalidate();
        }
    }

    public boolean post(Runnable action) {
        return new Handler().post(action);
    }

    public void onAttachedToWindow() {
        attached = true;
    }

    public void onDetachedFromWindow() {
        attached = false;
    }

    public boolean isAttachedToWindow() {
        return attached;
    }

    protected void paintViewBackground(Graphics2D g2, int w, int h) {
        if(background != null && !(background instanceof ColorDrawable)) {
            background.setBounds(0, 0, w, h);
            background.draw(new Canvas(g2, w, h));
        }
    }

    private final class ViewPanel extends JPanel {
        ViewPanel() {
            setLayout(null);
        }

        @Override
        public Dimension getPreferredSize() {
            if(getLayout() != null) {
                return super.getPreferredSize();
            }
            View.this.onMeasure(
                MeasureSpec.makeMeasureSpec(960, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(680, MeasureSpec.AT_MOST)
            );
            int w = measuredWidth > 0 ? measuredWidth : (layoutParams != null && layoutParams.width > 0 ? layoutParams.width : 48);
            int h = measuredHeight > 0 ? measuredHeight : (layoutParams != null && layoutParams.height > 0 ? layoutParams.height : 48);
            return new Dimension(w, h);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if(visibility != VISIBLE) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                paintViewBackground(g2, getWidth(), getHeight());
                View.this.onDraw(new Canvas(g2, getWidth(), getHeight()));
            } finally {
                g2.dispose();
            }
        }
    }
}
