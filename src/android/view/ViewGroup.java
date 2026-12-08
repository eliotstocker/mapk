package android.view;

import android.content.Context;
import android.util.AttributeSet;
import java.util.ArrayList;
import java.util.List;

public abstract class ViewGroup extends View {
    public static class LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int FILL_PARENT = -1;
        public static final int WRAP_CONTENT = -2;

        public int width;
        public int height;

        public LayoutParams(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public LayoutParams(LayoutParams source) {
            if(source != null) {
                this.width = source.width;
                this.height = source.height;
            }
        }
    }

    public static class MarginLayoutParams extends LayoutParams {
        public int leftMargin;
        public int topMargin;
        public int rightMargin;
        public int bottomMargin;

        public MarginLayoutParams(int width, int height) {
            super(width, height);
        }

        public MarginLayoutParams(LayoutParams source) {
            super(source);
            if(source instanceof MarginLayoutParams) {
                MarginLayoutParams m = (MarginLayoutParams) source;
                this.leftMargin = m.leftMargin;
                this.topMargin = m.topMargin;
                this.rightMargin = m.rightMargin;
                this.bottomMargin = m.bottomMargin;
            }
        }

        public void setMargins(int left, int top, int right, int bottom) {
            this.leftMargin = left;
            this.topMargin = top;
            this.rightMargin = right;
            this.bottomMargin = bottom;
        }
    }

    protected final List<View> children = new ArrayList<>();

    public ViewGroup(Context context) {
        super(context);
    }

    public ViewGroup(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ViewGroup(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public ViewGroup(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    public void addView(View child) {
        addView(child, -1);
    }

    public void addView(View child, int index) {
        if(child == null) {
            return;
        }
        LayoutParams lp = child.getLayoutParams();
        if(lp == null) {
            lp = generateDefaultLayoutParams();
            child.setLayoutParams(lp);
        }
        if(index < 0 || index >= children.size()) {
            children.add(child);
            addChildComponent(child, -1);
        } else {
            children.add(index, child);
            addChildComponent(child, index);
        }
        child.setParentView(this);
        if(isAttachedToWindow()) {
            dispatchAttached(child, true);
        }
        component.revalidate();
        component.repaint();
    }

    public void addView(View child, LayoutParams params) {
        if(child == null) {
            return;
        }
        child.setLayoutParams(params);
        addView(child, -1);
    }

    protected void addChildComponent(View child, int index) {
        if(index < 0) {
            component.add(child.getSwingComponent());
        } else {
            component.add(child.getSwingComponent(), index);
        }
    }

    protected void removeChildComponent(View child) {
        component.remove(child.getSwingComponent());
    }

    public void removeView(View child) {
        if(child == null || !children.remove(child)) {
            return;
        }
        if(isAttachedToWindow()) {
            dispatchAttached(child, false);
        }
        child.setParentView(null);
        removeChildComponent(child);
        component.revalidate();
        component.repaint();
    }

    public void removeAllViews() {
        for(View child : new ArrayList<>(children)) {
            if(isAttachedToWindow()) {
                dispatchAttached(child, false);
            }
            child.setParentView(null);
            removeChildComponent(child);
        }
        children.clear();
        component.revalidate();
        component.repaint();
    }

    public int getChildCount() {
        return children.size();
    }

    public View getChildAt(int index) {
        return children.get(index);
    }

    protected LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    public <T extends View> T findViewById(int id) {
        T self = super.findViewById(id);
        if(self != null) {
            return self;
        }
        for(View child : children) {
            T found = child.findViewById(id);
            if(found != null) {
                return found;
            }
        }
        return null;
    }

    public static void dispatchAttached(View view, boolean attached) {
        if(attached) {
            view.onAttachedToWindow();
        } else {
            view.onDetachedFromWindow();
        }
        if(view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for(int i = 0; i < vg.getChildCount(); i++) {
                dispatchAttached(vg.getChildAt(i), attached);
            }
        }
    }
}
