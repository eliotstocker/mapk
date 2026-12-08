package android.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.View;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Rectangle;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.Scrollable;

public class ScrollView extends FrameLayout {
    private final JScrollPane scrollPane;
    private final ViewportPanel viewportContent;

    public ScrollView(Context context) {
        this(context, null);
    }

    public ScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        component.setLayout(new BorderLayout());
        viewportContent = new ViewportPanel();
        viewportContent.setOpaque(false);
        scrollPane = new JScrollPane(
            viewportContent,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        );
        scrollPane.setBorder(null);
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        component.add(scrollPane, BorderLayout.CENTER);
    }

    public ScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public ScrollView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    public void setBackground(Drawable background) {
        super.setBackground(background);
        if(scrollPane == null) {
            return;
        }
        if(background instanceof ColorDrawable) {
            java.awt.Color awt = Color.toAwtColor(((ColorDrawable) background).getColor());
            scrollPane.setOpaque(true);
            scrollPane.setBackground(awt);
            scrollPane.getViewport().setOpaque(true);
            scrollPane.getViewport().setBackground(awt);
            viewportContent.setOpaque(true);
            viewportContent.setBackground(awt);
        }
    }

    @Override
    protected void addChildComponent(View child, int index) {
        viewportContent.removeAll();
        viewportContent.add(child.getSwingComponent(), BorderLayout.NORTH);
    }

    @Override
    protected void removeChildComponent(View child) {
        viewportContent.remove(child.getSwingComponent());
    }

    public JPanel getViewportContentPanel() {
        return viewportContent;
    }

    private static final class ViewportPanel extends JPanel implements Scrollable {
        ViewportPanel() {
            super(new BorderLayout());
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 16;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return Math.max(16, visibleRect.height - 16);
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }
}
