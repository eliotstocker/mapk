package android.widget;

import android.content.Context;
import android.util.AttributeSet;
import javax.swing.JCheckBox;
import javax.swing.JComponent;

public class CheckBox extends CompoundButton {
    private JCheckBox checkBox;

    public CheckBox(Context context) {
        this(context, null);
    }

    public CheckBox(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public CheckBox(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public CheckBox(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        checkBox = new JCheckBox();
        checkBox.setOpaque(false);
        return checkBox;
    }

    @Override
    protected void installClickBehavior() {
        checkBox.addActionListener(e -> {
            setChecked(checkBox.isSelected());
            performClick();
        });
    }

    @Override
    protected void applyText() {
        if(checkBox != null) {
            checkBox.setText(text);
        }
    }

    @Override
    protected void applyChecked() {
        if(checkBox != null && checkBox.isSelected() != checked) {
            checkBox.setSelected(checked);
        }
    }
}
