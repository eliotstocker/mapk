package android.widget;

import android.content.Context;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JComponent;

public class TextView extends View {
    public interface OnEditorActionListener {
        boolean onEditorAction(TextView v, int actionId, KeyEvent event);
    }

    protected String text = "";
    protected String hint = "";
    protected float textSizeSp = 15f;
    protected int textColor = Color.BLACK;
    protected boolean bold;
    protected int gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
    protected boolean singleLine;
    protected int maxLines = Integer.MAX_VALUE;
    protected int inputType;
    protected final List<TextWatcher> watchers = new ArrayList<>();
    protected OnEditorActionListener editorActionListener;

    public TextView(Context context) {
        this(context, null);
    }

    public TextView(Context context, AttributeSet attrs) {
        super(context, attrs);
        applyFont();
        applyTextColor();
        applyText();
        applyGravity();
    }

    public TextView(Context context, AttributeSet attrs, int defStyleAttr) {
        this(context, attrs);
    }

    public TextView(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        this(context, attrs);
    }

    @Override
    protected JComponent createSwingComponent() {
        return new TextViewCanvas();
    }

    public CharSequence getText() {
        return text;
    }

    public void setText(CharSequence text) {
        String next = text != null ? text.toString() : "";
        String prev = this.text;
        this.text = next;
        applyText();
        notifyTextWatchers(prev, next);
        requestLayout();
    }

    public void setText(int resId) {
        setText(getContext().getResources().getString(resId));
    }

    public CharSequence getHint() {
        return hint;
    }

    public void setHint(CharSequence hint) {
        this.hint = hint != null ? hint.toString() : "";
        applyHint();
    }

    public void setTextSize(float sizeSp) {
        this.textSizeSp = sizeSp;
        applyFont();
        requestLayout();
    }

    public void setTextColor(int color) {
        this.textColor = color;
        applyTextColor();
    }

    public void setBold(boolean bold) {
        this.bold = bold;
        applyFont();
    }

    public void setGravity(int gravity) {
        this.gravity = gravity;
        applyGravity();
    }

    public void setSingleLine(boolean singleLine) {
        this.singleLine = singleLine;
        applyText();
    }

    public void setMaxLines(int maxLines) {
        this.maxLines = maxLines;
    }

    public void setInputType(int type) {
        this.inputType = type;
    }

    public void addTextChangedListener(TextWatcher watcher) {
        if(watcher != null) {
            watchers.add(watcher);
        }
    }

    public void setOnEditorActionListener(OnEditorActionListener l) {
        this.editorActionListener = l;
    }

    protected int getLineHeight(FontMetrics fm) {
        float density = getContext() != null ? getContext().getResources().getDisplayMetrics().density : 1f;
        int androidLineH = Math.round(textSizeSp * density * 1.40f);
        return Math.max(fm.getHeight(), androidLineH);
    }

    public int measureHeightForWidth(int widthPx) {
        Font font = component.getFont();
        if(font == null) {
            return 24;
        }
        FontMetrics fm = component.getFontMetrics(font);
        int innerW = Math.max(24, widthPx - getPaddingLeft() - getPaddingRight());
        List<String> lines = wrapLines(text, fm, innerW);
        int lineCount = Math.max(1, Math.min(maxLines, lines.size()));
        return lineCount * getLineHeight(fm) + getPaddingTop() + getPaddingBottom();
    }

    protected List<String> wrapLines(String raw, FontMetrics fm, int maxWidth) {
        List<String> out = new ArrayList<>();
        String content = raw != null ? raw : "";
        if(content.isEmpty()) {
            out.add("");
            return out;
        }
        String[] paragraphs = content.split("\n", -1);
        for(String para : paragraphs) {
            if(singleLine || maxWidth <= 0) {
                out.add(para);
                continue;
            }
            if(para.isEmpty()) {
                out.add("");
                continue;
            }
            String[] words = para.split(" ", -1);
            StringBuilder current = new StringBuilder();
            for(String word : words) {
                String candidate = current.length() < 1 ? word : (current + " " + word);
                if(fm.stringWidth(candidate) <= maxWidth || current.length() < 1) {
                    current.setLength(0);
                    current.append(candidate);
                } else {
                    out.add(current.toString());
                    current.setLength(0);
                    current.append(word);
                }
            }
            if(current.length() > 0) {
                out.add(current.toString());
            }
        }
        if(out.size() > maxLines) {
            return out.subList(0, maxLines);
        }
        return out;
    }

    protected void applyText() {
        component.repaint();
    }

    protected void applyHint() {
        if(text.isEmpty() && !hint.isEmpty()) {
            component.setToolTipText(hint);
        }
    }

    protected void applyFont() {
        float density = getContext() != null ? getContext().getResources().getDisplayMetrics().density : 1f;
        int px = Math.max(10, Math.round(textSizeSp * density));
        int style = bold ? Font.BOLD : Font.PLAIN;
        component.setFont(new Font("Helvetica Neue", style, px));
    }

    protected void applyTextColor() {
        component.setForeground(Color.toAwtColor(textColor));
        component.repaint();
    }

    protected void applyGravity() {
        component.repaint();
    }

    protected void notifyTextWatchers(String before, String after) {
        if(watchers.size() < 1) {
            return;
        }
        Editable editable = new SimpleEditable(after);
        for(TextWatcher w : watchers) {
            w.beforeTextChanged(before, 0, before.length(), after.length());
            w.onTextChanged(after, 0, before.length(), after.length());
            w.afterTextChanged(editable);
        }
    }

    protected class TextViewCanvas extends JComponent {
        @Override
        public Dimension getPreferredSize() {
            Font font = getFont();
            if(font == null) {
                return new Dimension(48, 24);
            }
            FontMetrics fm = getFontMetrics(font);
            int padW = getPaddingLeft() + getPaddingRight();
            int padH = getPaddingTop() + getPaddingBottom();
            int availW = getWidth() > 0 ? Math.max(24, getWidth() - padW) : 0;
            if(availW > 0) {
                List<String> lines = wrapLines(text, fm, availW);
                int maxLineW = 0;
                for(String line : lines) {
                    maxLineW = Math.max(maxLineW, fm.stringWidth(line));
                }
                int h = Math.max(1, lines.size()) * getLineHeight(fm) + padH;
                return new Dimension(maxLineW + padW, h);
            }
            String[] lines = (text != null ? text : "").split("\n", -1);
            int maxW = 0;
            for(String line : lines) {
                maxW = Math.max(maxW, fm.stringWidth(line));
            }
            int h = Math.max(1, lines.length) * getLineHeight(fm) + padH;
            return new Dimension(maxW + padW, h);
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if(getVisibility() != VISIBLE) {
                return;
            }
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                paintBackgroundLayer(g2);
                paintTextLines(g2);
            } finally {
                g2.dispose();
            }
        }

        protected void paintBackgroundLayer(Graphics2D g2) {
            if(isOpaque() && getBackground() != null) {
                g2.setColor(getBackground());
                g2.fillRect(0, 0, getWidth(), getHeight());
            } else {
                paintViewBackground(g2, getWidth(), getHeight());
            }
        }

        protected void paintTextLines(Graphics2D g2) {
            if(text == null || text.isEmpty()) {
                return;
            }
            g2.setFont(getFont());
            g2.setColor(Color.toAwtColor(textColor));
            FontMetrics fm = g2.getFontMetrics();
            int padL = getPaddingLeft();
            int padT = getPaddingTop();
            int padR = getPaddingRight();
            int padB = getPaddingBottom();
            int innerW = Math.max(1, getWidth() - padL - padR);
            int innerH = Math.max(1, getHeight() - padT - padB);

            List<String> lines = wrapLines(text, fm, innerW);
            int lineH = getLineHeight(fm);
            int totalTextH = lines.size() * lineH;
            int lineInsetY = Math.max(0, (lineH - fm.getHeight()) / 2);

            int startY = padT + lineInsetY + fm.getAscent();
            if((gravity & Gravity.CENTER_VERTICAL) == Gravity.CENTER_VERTICAL) {
                startY = padT + Math.max(0, (innerH - totalTextH) / 2) + lineInsetY + fm.getAscent();
            } else if((gravity & Gravity.BOTTOM) == Gravity.BOTTOM) {
                startY = padT + Math.max(0, innerH - totalTextH) + lineInsetY + fm.getAscent();
            }

            for(int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                int lineW = fm.stringWidth(line);
                int x = padL;
                if((gravity & Gravity.CENTER_HORIZONTAL) == Gravity.CENTER_HORIZONTAL) {
                    x = padL + Math.max(0, (innerW - lineW) / 2);
                } else if((gravity & Gravity.RIGHT) == Gravity.RIGHT) {
                    x = padL + Math.max(0, innerW - lineW);
                }
                g2.drawString(line, x, startY + i * lineH);
            }
        }
    }

    protected static final class SimpleEditable extends StringBuilderWrapper implements Editable {
        SimpleEditable(String initial) {
            super(initial);
        }
    }

    private static class StringBuilderWrapper implements CharSequence {
        protected final StringBuilder sb;

        StringBuilderWrapper(String initial) {
            this.sb = new StringBuilder(initial != null ? initial : "");
        }

        @Override
        public int length() {
            return sb.length();
        }

        @Override
        public char charAt(int index) {
            return sb.charAt(index);
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return sb.subSequence(start, end);
        }

        @Override
        public String toString() {
            return sb.toString();
        }

        public Editable append(CharSequence text) {
            sb.append(text);
            return (Editable) this;
        }

        public Editable replace(int st, int en, CharSequence text) {
            sb.replace(st, en, text.toString());
            return (Editable) this;
        }

        public void clear() {
            sb.setLength(0);
        }
    }
}
