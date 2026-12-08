package android.widget;

import android.content.Context;
import android.database.DataSetObserver;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;

public class ListView extends AbsListView {
    private ListAdapter adapter;
    private JPanel listPanel;
    private JScrollPane scrollPane;
    private final List<View> renderedRows = new ArrayList<>();
    private final DataSetObserver observer = new DataSetObserver() {
        @Override
        public void onChanged() {
            rebuildRows();
        }

        @Override
        public void onInvalidated() {
            rebuildRows();
        }
    };

    public ListView(Context context) {
        this(context, null);
    }

    public ListView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ListView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public ListView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        JPanel root = new JPanel(new BorderLayout());
        root.setOpaque(false);

        listPanel = new JPanel() {
            @Override
            public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                int w = scrollPane != null && scrollPane.getViewport().getWidth() > 0
                    ? scrollPane.getViewport().getWidth()
                    : d.width;
                return new Dimension(w, d.height);
            }
        };
        listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
        listPanel.setOpaque(false);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setOpaque(false);
        wrapper.add(listPanel, BorderLayout.NORTH);

        scrollPane = new JScrollPane(
            wrapper,
            ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
            ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        );
        scrollPane.setBorder(BorderFactory.createLineBorder(new Color(0xE1E5EA), 1));
        scrollPane.setOpaque(true);
        scrollPane.setBackground(Color.WHITE);
        scrollPane.getViewport().setBackground(Color.WHITE);
        scrollPane.getVerticalScrollBar().setUnitIncrement(16);
        root.add(scrollPane, BorderLayout.CENTER);
        return root;
    }

    @Override
    public ListAdapter getAdapter() {
        return adapter;
    }

    @Override
    public void setAdapter(ListAdapter adapter) {
        if(this.adapter != null) {
            this.adapter.unregisterDataSetObserver(observer);
        }
        this.adapter = adapter;
        if(this.adapter != null) {
            this.adapter.registerDataSetObserver(observer);
        }
        rebuildRows();
    }

    private void rebuildRows() {
        renderedRows.clear();
        children.clear();
        listPanel.removeAll();

        if(adapter == null) {
            listPanel.revalidate();
            listPanel.repaint();
            return;
        }

        int count = adapter.getCount();
        for(int i = 0; i < count; i++) {
            final int pos = i;
            final View rowView = adapter.getView(i, null, this);
            if(rowView == null) {
                continue;
            }
            renderedRows.add(rowView);
            children.add(rowView);

            JPanel rowHolder = new JPanel(new BorderLayout());
            rowHolder.setOpaque(true);
            rowHolder.setBackground(Color.WHITE);
            rowHolder.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xECEFF3)));
            rowHolder.add(rowView.getSwingComponent(), BorderLayout.CENTER);
            rowHolder.setMaximumSize(new Dimension(Integer.MAX_VALUE, rowHolder.getPreferredSize().height));
            rowHolder.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

            MouseAdapter clicker = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if(itemClickListener != null && adapter.isEnabled(pos)) {
                        itemClickListener.onItemClick(ListView.this, rowView, pos, adapter.getItemId(pos));
                    }
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    rowHolder.setBackground(new Color(0xF5F7FA));
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    rowHolder.setBackground(Color.WHITE);
                }
            };
            attachMouseRecursive(rowHolder, clicker);
            listPanel.add(rowHolder);
        }
        listPanel.revalidate();
        listPanel.repaint();
    }

    private static void attachMouseRecursive(Component comp, MouseAdapter adapter) {
        comp.addMouseListener(adapter);
        if(comp instanceof java.awt.Container) {
            for(Component child : ((java.awt.Container) comp).getComponents()) {
                attachMouseRecursive(child, adapter);
            }
        }
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
