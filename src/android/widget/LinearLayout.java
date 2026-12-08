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

public class LinearLayout extends ViewGroup {
    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;

    public static class LayoutParams extends ViewGroup.MarginLayoutParams {
        public float weight;
        public int gravity = -1;

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(int width, int height, float weight) {
            super(width, height);
            this.weight = weight;
        }

        public LayoutParams(ViewGroup.LayoutParams p) {
            super(p);
            if(p instanceof LayoutParams) {
                LayoutParams lp = (LayoutParams) p;
                this.weight = lp.weight;
                this.gravity = lp.gravity;
            }
        }
    }

    private int orientation = HORIZONTAL;
    private int gravity = Gravity.TOP | Gravity.LEFT;

    public LinearLayout(Context context) {
        this(context, null);
    }

    public LinearLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        component.setLayout(new LinearLayoutManager());
    }

    public LinearLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public LinearLayout(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    public void setOrientation(int orientation) {
        this.orientation = orientation;
        component.revalidate();
        component.repaint();
    }

    public int getOrientation() {
        return orientation;
    }

    public void setGravity(int gravity) {
        this.gravity = gravity;
        component.revalidate();
    }

    public int getGravity() {
        return gravity;
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        if(orientation == HORIZONTAL) {
            return new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private final class LinearLayoutManager implements LayoutManager2 {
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
            int totalW = 0;
            int totalH = 0;
            for(View child : children) {
                if(child.getVisibility() == GONE) {
                    continue;
                }
                ViewGroup.LayoutParams rawLp = child.getLayoutParams();
                int mL = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).leftMargin : 0;
                int mT = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).topMargin : 0;
                int mR = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).rightMargin : 0;
                int mB = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).bottomMargin : 0;

                Dimension pref = child.getSwingComponent().getPreferredSize();
                int cw = rawLp != null && rawLp.width > 0 ? rawLp.width : (pref != null ? pref.width : 0);
                int ch;
                if(orientation == VERTICAL && rawLp != null
                        && rawLp.width == ViewGroup.LayoutParams.MATCH_PARENT
                        && rawLp.height == ViewGroup.LayoutParams.WRAP_CONTENT
                        && child instanceof TextView
                        && !(child instanceof EditText)
                        && !(child instanceof CompoundButton)) {
                    int targetW = target.getWidth() > 0 ? target.getWidth() : 412;
                    int wrapW = Math.max(24, targetW - insets.left - insets.right - mL - mR);
                    cw = wrapW;
                    ch = ((TextView) child).measureHeightForWidth(wrapW);
                } else {
                    ch = rawLp != null && rawLp.height > 0 ? rawLp.height : (pref != null ? pref.height : 0);
                }

                if(orientation == VERTICAL) {
                    totalW = Math.max(totalW, cw + mL + mR);
                    totalH += ch + mT + mB;
                } else {
                    totalW += cw + mL + mR;
                    totalH = Math.max(totalH, ch + mT + mB);
                }
            }
            return new Dimension(totalW + insets.left + insets.right, totalH + insets.top + insets.bottom);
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

            float totalWeight = 0f;
            int fixedPrimary = 0;
            for(View child : children) {
                if(child.getVisibility() == GONE) {
                    continue;
                }
                ViewGroup.LayoutParams rawLp = child.getLayoutParams();
                float w = rawLp instanceof LayoutParams ? ((LayoutParams) rawLp).weight : 0f;
                int mL = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).leftMargin : 0;
                int mT = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).topMargin : 0;
                int mR = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).rightMargin : 0;
                int mB = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).bottomMargin : 0;

                if(w > 0f) {
                    totalWeight += w;
                    fixedPrimary += (orientation == VERTICAL ? (mT + mB) : (mL + mR));
                } else {
                    Dimension pref = child.getSwingComponent().getPreferredSize();
                    if(orientation == VERTICAL) {
                        int ch;
                        if(rawLp != null && rawLp.height > 0) {
                            ch = rawLp.height;
                        } else if(rawLp != null && rawLp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                            ch = availH;
                        } else if(rawLp != null
                                && rawLp.width == ViewGroup.LayoutParams.MATCH_PARENT
                                && child instanceof TextView
                                && !(child instanceof EditText)
                                && !(child instanceof CompoundButton)) {
                            ch = ((TextView) child).measureHeightForWidth(Math.max(24, availW - mL - mR));
                        } else {
                            ch = pref != null ? pref.height : 0;
                        }
                        fixedPrimary += ch + mT + mB;
                    } else {
                        int cw = rawLp != null && rawLp.width > 0 ? rawLp.width
                            : (rawLp != null && rawLp.width == ViewGroup.LayoutParams.MATCH_PARENT ? availW : (pref != null ? pref.width : 0));
                        fixedPrimary += cw + mL + mR;
                    }
                }
            }

            int extraPrimary = Math.max(0, (orientation == VERTICAL ? availH : availW) - fixedPrimary);
            int cursor = orientation == VERTICAL ? insets.top : insets.left;

            for(View child : children) {
                if(child.getVisibility() == GONE) {
                    child.getSwingComponent().setBounds(0, 0, 0, 0);
                    continue;
                }
                ViewGroup.LayoutParams rawLp = child.getLayoutParams();
                float weight = rawLp instanceof LayoutParams ? ((LayoutParams) rawLp).weight : 0f;
                int childGrav = rawLp instanceof LayoutParams ? ((LayoutParams) rawLp).gravity : -1;
                if(childGrav == -1) {
                    childGrav = gravity;
                }
                int mL = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).leftMargin : 0;
                int mT = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).topMargin : 0;
                int mR = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).rightMargin : 0;
                int mB = rawLp instanceof MarginLayoutParams ? ((MarginLayoutParams) rawLp).bottomMargin : 0;
                Dimension pref = child.getSwingComponent().getPreferredSize();

                if(orientation == VERTICAL) {
                    int cw;
                    if(rawLp != null && rawLp.width == ViewGroup.LayoutParams.MATCH_PARENT) {
                        cw = Math.max(0, availW - mL - mR);
                    } else if(rawLp != null && rawLp.width > 0) {
                        cw = rawLp.width;
                    } else {
                        cw = Math.min(Math.max(0, availW - mL - mR), pref != null ? pref.width : 0);
                    }

                    int ch;
                    if(weight > 0f && totalWeight > 0f) {
                        ch = Math.round(extraPrimary * (weight / totalWeight));
                    } else if(rawLp != null && rawLp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                        ch = Math.max(0, availH - mT - mB);
                    } else if(rawLp != null && rawLp.height > 0) {
                        ch = rawLp.height;
                    } else if(rawLp != null
                            && rawLp.width == ViewGroup.LayoutParams.MATCH_PARENT
                            && child instanceof TextView
                            && !(child instanceof EditText)
                            && !(child instanceof CompoundButton)) {
                        ch = ((TextView) child).measureHeightForWidth(cw);
                    } else {
                        ch = pref != null ? pref.height : 0;
                    }

                    int x = insets.left + mL;
                    if((childGrav & Gravity.CENTER_HORIZONTAL) == Gravity.CENTER_HORIZONTAL) {
                        x = insets.left + Math.max(mL, (availW - cw) / 2);
                    } else if((childGrav & Gravity.RIGHT) == Gravity.RIGHT) {
                        x = insets.left + Math.max(mL, availW - mR - cw);
                    }
                    int y = cursor + mT;
                    child.getSwingComponent().setBounds(x, y, cw, ch);
                    cursor = y + ch + mB;
                } else {
                    int cw;
                    if(weight > 0f && totalWeight > 0f) {
                        cw = Math.round(extraPrimary * (weight / totalWeight));
                    } else if(rawLp != null && rawLp.width == ViewGroup.LayoutParams.MATCH_PARENT) {
                        cw = Math.max(0, availW - mL - mR);
                    } else if(rawLp != null && rawLp.width > 0) {
                        cw = rawLp.width;
                    } else {
                        cw = pref != null ? pref.width : 0;
                    }

                    int ch;
                    if(rawLp != null && rawLp.height == ViewGroup.LayoutParams.MATCH_PARENT) {
                        ch = Math.max(0, availH - mT - mB);
                    } else if(rawLp != null && rawLp.height > 0) {
                        ch = rawLp.height;
                    } else {
                        ch = Math.min(Math.max(0, availH - mT - mB), pref != null ? pref.height : 0);
                    }

                    int y = insets.top + mT;
                    if((childGrav & Gravity.CENTER_VERTICAL) == Gravity.CENTER_VERTICAL) {
                        y = insets.top + Math.max(mT, (availH - ch) / 2);
                    } else if((childGrav & Gravity.BOTTOM) == Gravity.BOTTOM) {
                        y = insets.top + Math.max(mT, availH - mB - ch);
                    }
                    int x = cursor + mL;
                    child.getSwingComponent().setBounds(x, y, cw, ch);
                    cursor = x + cw + mR;
                }
            }
        }
    }
}
