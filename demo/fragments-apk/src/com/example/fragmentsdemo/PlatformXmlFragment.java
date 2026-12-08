package com.example.fragmentsdemo;

import android.app.Activity;
import android.app.Fragment;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public class PlatformXmlFragment extends Fragment {
    private int clicks = 0;
    private TextView countView;

    @Override
    public void onAttach(Context context) {
        super.onAttach(context);
        log("PlatXml.onAttach");
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if(savedInstanceState != null) {
            clicks = savedInstanceState.getInt("clicks", 0);
        }
        log("PlatXml.onCreate");
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        log("PlatXml.onCreateView");
        LinearLayout root = new LinearLayout(getActivity());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFCCFBF1);
        root.setPadding(12, 12, 12, 12);

        TextView title = new TextView(getActivity());
        title.setText("<fragment android:name>");
        title.setTextColor(0xFF115E59);
        title.setTextSize(13f);
        root.addView(title);

        countView = new TextView(getActivity());
        countView.setText("Clicks: " + clicks);
        countView.setTextColor(0xFF0F172A);
        countView.setPadding(0, 6, 0, 8);
        root.addView(countView);

        Button btn = new Button(getActivity());
        btn.setText("Increment");
        btn.setOnClickListener(v -> {
            clicks++;
            countView.setText("Clicks: " + clicks);
            log("PlatXml click=" + clicks);
        });
        root.addView(btn);
        return root;
    }

    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        log("PlatXml.onActivityCreated");
    }

    @Override
    public void onStart() {
        super.onStart();
        log("PlatXml.onStart");
    }

    @Override
    public void onResume() {
        super.onResume();
        log("PlatXml.onResume");
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("clicks", clicks);
    }

    private void log(String msg) {
        Activity act = getActivity();
        if(act instanceof LifecycleHost) {
            ((LifecycleHost) act).logEvent(msg);
        }
    }
}
