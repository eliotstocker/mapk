package com.example.droidbench;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int MODE_ANIM = 0;
    private static final int MODE_LIST = 1;
    private static final int MODE_DRAG = 2;
    private static final int MODE_TYPE = 3;

    private static final int[] BADGE_COLORS = {
        0xFF2563EB, 0xFF0D9488, 0xFFEA580C, 0xFF7C3AED, 0xFFDB2777
    };

    private final Button[] tabButtons = new Button[4];
    private AnimStressView animView;
    private ListView listView;
    private DragPadView dragView;
    private LinearLayout typeContainer;
    private int currentMode = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("DroidBench");

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF8FAFC);

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(0xFFE2E8F0);
        tabBar.setPadding(0, 0, 0, 0);

        String[] labels = {"Anim", "List", "Drag", "Type"};
        for(int i = 0; i < 4; i++) {
            final int mode = i;
            Button btn = new Button(this);
            btn.setText(labels[i]);
            btn.setTextSize(13f);
            btn.setPadding(0, 0, 0, 0);
            btn.setMinWidth(0);
            btn.setMinimumWidth(0);
            btn.setMinHeight(0);
            btn.setMinimumHeight(0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.setMargins(0, 0, 0, 0);
            btn.setOnClickListener(v -> selectMode(mode));
            tabBar.addView(btn, lp);
            tabButtons[i] = btn;
        }
        root.addView(tabBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48));

        FrameLayout content = new FrameLayout(this);
        animView = new AnimStressView(this);
        listView = buildListView();
        dragView = new DragPadView(this);
        typeContainer = buildTypeView();

        FrameLayout.LayoutParams fill = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(animView, fill);
        content.addView(listView, fill);
        content.addView(dragView, fill);
        content.addView(typeContainer, fill);

        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        selectMode(MODE_ANIM);
    }

    private ListView buildListView() {
        List<String> items = new ArrayList<>(200);
        for(int i = 0; i < 200; i++) {
            items.add("Benchmark Item #" + i);
        }
        ListView lv = new ListView(this);
        lv.setAdapter(new ArrayAdapter<String>(this, 0, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row;
                TextView badge;
                TextView title;
                TextView subtitle;
                if(convertView instanceof LinearLayout) {
                    row = (LinearLayout) convertView;
                    badge = (TextView) row.getChildAt(0);
                    LinearLayout textCol = (LinearLayout) row.getChildAt(1);
                    title = (TextView) textCol.getChildAt(0);
                    subtitle = (TextView) textCol.getChildAt(1);
                } else {
                    row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(16, 12, 16, 12);

                    badge = new TextView(MainActivity.this);
                    badge.setGravity(Gravity.CENTER);
                    badge.setTextColor(Color.WHITE);
                    badge.setTextSize(13f);
                    row.addView(badge, new LinearLayout.LayoutParams(40, 40));

                    LinearLayout textCol = new LinearLayout(MainActivity.this);
                    textCol.setOrientation(LinearLayout.VERTICAL);
                    textCol.setPadding(14, 0, 0, 0);

                    title = new TextView(MainActivity.this);
                    title.setTextColor(0xFF0F172A);
                    title.setTextSize(15f);

                    subtitle = new TextView(MainActivity.this);
                    subtitle.setTextColor(0xFF64748B);
                    subtitle.setTextSize(12f);

                    textCol.addView(title);
                    textCol.addView(subtitle);
                    row.addView(textCol, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                }
                badge.setBackgroundColor(BADGE_COLORS[position % BADGE_COLORS.length]);
                badge.setText(String.valueOf(position));
                title.setText(getItem(position));
                subtitle.setText("Scroll benchmark row index=" + position + " mod=" + (position % 7));
                return row;
            }
        });
        return lv;
    }

    private LinearLayout buildTypeView() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(16, 16, 16, 16);
        panel.setBackgroundColor(0xFFF8FAFC);

        TextView status = new TextView(this);
        status.setText("Typed chars: 0 | last: none");
        status.setTextColor(0xFF0F172A);
        status.setTextSize(15f);
        status.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48));

        EditText input = new EditText(this);
        input.setHint("Type benchmark text here...");
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setBackgroundColor(Color.WHITE);
        input.setTextColor(0xFF0F172A);
        input.setTextSize(16f);
        input.setPadding(16, 16, 16, 16);
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                int len = s.length();
                String last = len > 0 ? String.valueOf(s.charAt(len - 1)) : "none";
                status.setText("Typed chars: " + len + " | last: " + last);
            }
        });
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 240);
        inputLp.topMargin = 12;
        panel.addView(input, inputLp);
        return panel;
    }

    private void selectMode(int mode) {
        if(currentMode == mode) {
            return;
        }
        currentMode = mode;
        animView.setVisibility(mode == MODE_ANIM ? View.VISIBLE : View.GONE);
        animView.setActive(mode == MODE_ANIM);
        listView.setVisibility(mode == MODE_LIST ? View.VISIBLE : View.GONE);
        dragView.setVisibility(mode == MODE_DRAG ? View.VISIBLE : View.GONE);
        typeContainer.setVisibility(mode == MODE_TYPE ? View.VISIBLE : View.GONE);

        for(int i = 0; i < tabButtons.length; i++) {
            boolean selected = i == mode;
            tabButtons[i].setBackgroundColor(selected ? 0xFF1D4ED8 : 0xFFE2E8F0);
            tabButtons[i].setTextColor(selected ? Color.WHITE : 0xFF0F172A);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if(currentMode == MODE_ANIM) {
            animView.setActive(true);
        }
    }

    @Override
    protected void onPause() {
        animView.setActive(false);
        super.onPause();
    }
}
