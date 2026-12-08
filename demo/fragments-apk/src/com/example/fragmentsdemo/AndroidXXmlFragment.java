package com.example.fragmentsdemo;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

public class AndroidXXmlFragment extends Fragment {
    public static final String RESULT_KEY = "ax_counter_result";
    private int clicks = 0;
    private TextView countView;

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        log("AxXml.onAttach");
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if(savedInstanceState != null) {
            clicks = savedInstanceState.getInt("clicks", 0);
        }
        log("AxXml.onCreate");
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        log("AxXml.onCreateView");
        Context ctx = requireContext();
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFDBEAFE);
        root.setPadding(12, 12, 12, 12);

        TextView title = new TextView(ctx);
        title.setText("<fragment> (AndroidX)");
        title.setTextColor(0xFF1E3A8A);
        title.setTextSize(13f);
        root.addView(title);

        countView = new TextView(ctx);
        countView.setText("Clicks: " + clicks);
        countView.setTextColor(0xFF0F172A);
        countView.setPadding(0, 6, 0, 8);
        root.addView(countView);

        Button btn = new Button(ctx);
        btn.setText("Send Result");
        btn.setOnClickListener(v -> {
            clicks++;
            countView.setText("Clicks: " + clicks);
            Bundle result = new Bundle();
            result.putInt("count", clicks);
            getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
            log("AxXml sent result=" + clicks);
        });
        root.addView(btn);
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        log("AxXml.onStart");
    }

    @Override
    public void onResume() {
        super.onResume();
        log("AxXml.onResume");
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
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
