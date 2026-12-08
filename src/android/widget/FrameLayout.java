package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager2;

public class FrameLayout extends ViewGroup {
    public static class LayoutParams extends ViewGroup.MarginLayoutParams {
        public int gravity = Gravity.TOP | Gravity.LEFT;

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(int width, int height, int gravity) {
            super(width, height);
            this.gravity = gravity;
        }
    }

    public FrameLayout(Context context) {
        this(context, null);
    }

    public FrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        component.setLayout(new FrameLayoutManager());
    }

    public FrameLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public FrameLayout(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private final class FrameLayoutManager implements LayoutManager2 {
        @Override
        public void addLayoutComponent(Component comp, Object constraints) {
        }

        @Override
        public void addLayoutComponent(String name, Component comp) {
        }

        @Override
        public void removeLayoutComponent(Component comp) {
        }

        @Override
        public float getLayoutAlignmentX(Container target) {
            return 0f;
        }

        @Override
        public float getLayoutAlignmentY(Container target) {
            return 0f;
        }

        @Override
        public void invalidateLayout(Container target) {
        }

        @Override
        public Dimension maximumLayoutSize(Container target) {
            return new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE);
        }

        @Override
        public Dimension preferredLayoutSize(Container target) {
            Insets insets = target.getInsets();
            int maxW = 0;
            int maxH = 0;
            for(View child : children) {
                if(child.getVisibility() == GONE) {
                    continue;
                }
                Dimension pref = child.getSwingComponent().getPreferredSize();
                ViewGroup.LayoutParams lp = child.getLayoutParams();
                int cw = lp != null && lp.width > 0 ? lp.width : (pref != null ? pref.width : 0);
                int ch = lp != null && lp.height > 0 ? lp.height : (pref != null ? pref.height : 0);
                maxW = Math.max(maxW, cw);
                maxH = Math.max(maxH, ch);
            }
            return new Dimension(maxW + insets.left + insets.right, maxH + insets.top + insets.bottom);
        }

        @Override
        public Dimension minimumLayoutSize(Container target) {
            return new Dimension(0, 0);
        }

        @Override
        public void layoutContainer(Container target) {
            Insets insets = target.getInsets();
            int availW = Math.max(0, target.getWidth() - insets.left - insets.right);
            int availH = Math.max(0, target.getHeight() - insets.top - insets.bottom);

            for(View child : children) {
                if(child.getVisibility() == GONE) {
                    child.getSwingComponent().setBounds(0, 0, 0, 0);
                    continue;
                }
                ViewGroup.LayoutParams lp = child.getLayoutParams();
                int mL = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).leftMargin : 0;
                int mT = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).topMargin : 0;
                int mR = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).rightMargin : 0;
                int mB = lp instanceof MarginLayoutParams ? ((MarginLayoutParams) lp).bottomMargin : 0;
                int grav = lp instanceof LayoutParams ? ((LayoutParams) lp).gravity : (Gravity.TOP | Gravity.LEFT);

                Dimension pref = child.getSwingComponent().getPreferredSize();
                int cw = lp != null && lp.width == ViewGroup.LayoutParams.MATCH_PARENT
                    ? Math.max(0, availW - mL - mR)
                    : (lp != null && lp.width > 0 ? lp.width : (pref != null ? pref.width : 0));
                int ch = lp != null && lp.height == ViewGroup.LayoutParams.MATCH_PARENT
                    ? Math.max(0, availH - mT - mB)
                    : (lp != null && lp.height > 0 ? lp.height : (pref != null ? pref.height : 0));

                int x = insets.left + mL;
                if((grav & Gravity.CENTER_HORIZONTAL) == Gravity.CENTER_HORIZONTAL) {
                    x = insets.left + Math.max(mL, (availW - cw) / 2);
                } else if((grav & Gravity.RIGHT) == Gravity.RIGHT) {
                    x = insets.left + Math.max(mL, availW - mR - cw);
                }

                int y = insets.top + mT;
                if((grav & Gravity.CENTER_VERTICAL) == Gravity.CENTER_VERTICAL) {
                    y = insets.top + Math.max(mT, (availH - ch) / 2);
                } else if((grav & Gravity.BOTTOM) == Gravity.BOTTOM) {
                    y = insets.top + Math.max(mT, availH - mB - ch);
                }

                child.getSwingComponent().setBounds(x, y, cw, ch);
            }
        }
    }
}
