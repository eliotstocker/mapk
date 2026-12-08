package android.widget;

import android.content.Context;
import android.text.Editable;
import android.util.AttributeSet;
import android.view.KeyEvent;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

public class EditText extends TextView {
    private HintTextField field;
    private boolean updating;

    public EditText(Context context) {
        this(context, null);
    }

    public EditText(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public EditText(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public EditText(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        field = new HintTextField();
        field.setOpaque(true);
        field.setBackground(Color.WHITE);
        field.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new Color(0xC8CDD3), 1, true),
            BorderFactory.createEmptyBorder(6, 10, 6, 10)
        ));
        field.getDocument().addDocumentListener(new DocumentListener() {
            private void sync() {
                if(updating) {
                    return;
                }
                String prev = text;
                text = field.getText();
                notifyTextWatchers(prev, text);
            }

            @Override
            public void insertUpdate(DocumentEvent e) {
                sync();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                sync();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                sync();
            }
        });
        field.addActionListener(e -> {
            if(editorActionListener != null) {
                editorActionListener.onEditorAction(this, 0, new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
            }
        });
        return field;
    }

    @Override
    protected void installClickBehavior() {
        //avoid stealing focus/caret clicks
    }

    @Override
    public Editable getText() {
        if(field != null) {
            text = field.getText();
        }
        return new SimpleEditable(text);
    }

    @Override
    protected void applyText() {
        if(field == null) {
            return;
        }
        updating = true;
        try {
            if(!field.getText().equals(text)) {
                field.setText(text);
            }
        } finally {
            updating = false;
        }
    }

    @Override
    protected void applyHint() {
        if(field != null) {
            field.repaint();
        }
    }

    @Override
    protected void applyGravity() {
        //use default text alignment
    }

    private final class HintTextField extends JTextField {
        @Override
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return new Dimension(Math.max(120, d.width), Math.max(36, d.height));
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if(getText().isEmpty() && hint != null && !hint.isEmpty() && !isFocusOwner()) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g2.setColor(new Color(0x8E959E));
                g2.setFont(getFont());
                Insets ins = getInsets();
                int y = (getHeight() + g2.getFontMetrics().getAscent() - g2.getFontMetrics().getDescent()) / 2;
                g2.drawString(hint, ins.left, y);
                g2.dispose();
            }
        }
    }
}
