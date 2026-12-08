package android.widget;

import android.content.Context;
import android.util.AttributeSet;

public abstract class AbsListView extends AdapterView<ListAdapter> {
    public AbsListView(Context context) {
        this(context, null);
    }

    public AbsListView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public AbsListView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public AbsListView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    public void setAdapter(ListAdapter adapter) {
    }
}
