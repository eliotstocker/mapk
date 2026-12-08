package com.example.fragmentsdemo;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

public class AndroidXContainerFragment extends Fragment {
    private TextView receivedView;

    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);
        log("AxContainer.onAttach");
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        log("AxContainer.onCreate");
        getParentFragmentManager().setFragmentResultListener(
            AndroidXXmlFragment.RESULT_KEY, this, (key, bundle) -> {
                int count = bundle.getInt("count", 0);
                if(receivedView != null) {
                    receivedView.setText("Last FragmentResult: #" + count);
                }
                log("AxContainer received result=" + count);
            });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        log("AxContainer.onCreateView");
        Context ctx = requireContext();
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFE0E7FF);
        root.setPadding(12, 12, 12, 12);

        TextView title = new TextView(ctx);
        title.setText("<FragmentContainerView>");
        title.setTextColor(0xFF312E81);
        title.setTextSize(13f);
        root.addView(title);

        receivedView = new TextView(ctx);
        receivedView.setText("Waiting for FragmentResult...");
        receivedView.setTextColor(0xFF1E293B);
        receivedView.setPadding(0, 8, 0, 0);
        root.addView(receivedView);
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        log("AxContainer.onStart");
    }

    @Override
    public void onResume() {
        super.onResume();
        log("AxContainer.onResume");
    }

    private void log(String msg) {
        Activity act = getActivity();
        if(act instanceof LifecycleHost) {
            ((LifecycleHost) act).logEvent(msg);
        }
    }
}
