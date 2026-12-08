package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import javax.swing.JComponent;
import javax.swing.JProgressBar;

public class ProgressBar extends View {
    private JProgressBar bar;

    public ProgressBar(Context context) {
        this(context, null);
    }

    public ProgressBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ProgressBar(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public ProgressBar(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        bar = new JProgressBar(0, 100);
        return bar;
    }

    public void setIndeterminate(boolean indeterminate) {
        bar.setIndeterminate(indeterminate);
    }

    public void setMax(int max) {
        bar.setMaximum(max);
    }

    public void setProgress(int progress) {
        bar.setValue(progress);
    }
}
