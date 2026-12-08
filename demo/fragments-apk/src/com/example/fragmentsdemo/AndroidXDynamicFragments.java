package com.example.fragmentsdemo;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

public final class AndroidXDynamicFragments {
    private AndroidXDynamicFragments() {
    }

    private static void log(Fragment f, String msg) {
        Activity act = f.getActivity();
        if(act instanceof LifecycleHost) {
            ((LifecycleHost) act).logEvent(msg);
        }
    }

    public static class StepFragment extends Fragment {
        private static final int[] COLORS = {0xFFE0F2FE, 0xFFFEF3C7, 0xFFFCE7F3, 0xFFDCFCE7};

        public static StepFragment create(int step, String mode) {
            StepFragment f = new StepFragment();
            Bundle args = new Bundle();
            args.putInt("step", step);
            args.putString("mode", mode);
            f.setArguments(args);
            return f;
        }

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                @Nullable Bundle savedInstanceState) {
            Bundle args = getArguments();
            int step = args != null ? args.getInt("step", 0) : 0;
            String mode = args != null ? args.getString("mode", "replace") : "replace";
            log(this, "AxStep#" + step + ".onCreateView (" + mode + ")");

            Context ctx = requireContext();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(COLORS[Math.abs(step) % COLORS.length]);
            root.setPadding(16, 16, 16, 16);

            TextView tv = new TextView(ctx);
            tv.setText("AndroidX Dynamic Step #" + step + " (" + mode + ")");
            tv.setTextColor(0xFF0F172A);
            tv.setTextSize(15f);
            root.addView(tv);

            TextView detail = new TextView(ctx);
            detail.setText("Hosted inside FragmentContainerView via getSupportFragmentManager().");
            detail.setTextColor(0xFF475569);
            detail.setPadding(0, 6, 0, 0);
            root.addView(detail);
            return root;
        }

        @Override
        public void onHiddenChanged(boolean hidden) {
            super.onHiddenChanged(hidden);
            int step = getArguments() != null ? getArguments().getInt("step", 0) : 0;
            log(this, "AxStep#" + step + ".onHiddenChanged=" + hidden);
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            int step = getArguments() != null ? getArguments().getInt("step", 0) : 0;
            log(this, "AxStep#" + step + ".onDestroy");
        }
    }

    public static class DemoDialogFragment extends DialogFragment {
        @NonNull
        @Override
        public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
            log(this, "AxDialog.onCreateDialog");
            return new AlertDialog.Builder(requireContext())
                .setTitle("AndroidX DialogFragment")
                .setMessage("Hosted by androidx.fragment.app.DialogFragment + AppCompat AlertDialog.")
                .setPositiveButton("OK", (d, w) -> log(this, "AxDialog clicked OK"))
                .setNegativeButton("Cancel", (d, w) -> log(this, "AxDialog clicked Cancel"))
                .create();
        }
    }

    public static class NestedParentFragment extends Fragment {
        private static final int CHILD_CONTAINER_ID = 0x52000001;
        private int childIndex = 0;

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                @Nullable Bundle savedInstanceState) {
            log(this, "AxParent.onCreateView");
            Context ctx = requireContext();
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(0xFFDBEAFE);
            root.setPadding(14, 14, 14, 14);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView title = new TextView(ctx);
            title.setText("AndroidX Nested Parent");
            title.setTextColor(0xFF1E3A8A);
            title.setTextSize(14f);
            row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button swap = new Button(ctx);
            swap.setText("Swap Child");
            swap.setOnClickListener(v -> mountNextChild());
            row.addView(swap);
            root.addView(row);

            FrameLayout childHost = new FrameLayout(ctx);
            childHost.setId(CHILD_CONTAINER_ID);
            childHost.setPadding(0, 8, 0, 0);
            root.addView(childHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if(savedInstanceState == null) {
                mountNextChild();
            }
            return root;
        }

        private void mountNextChild() {
            childIndex++;
            getChildFragmentManager().beginTransaction()
                .replace(CHILD_CONTAINER_ID, NestedChildFragment.create(childIndex))
                .commit();
        }
    }

    public static class NestedChildFragment extends Fragment {
        public static NestedChildFragment create(int idx) {
            NestedChildFragment f = new NestedChildFragment();
            Bundle args = new Bundle();
            args.putInt("idx", idx);
            f.setArguments(args);
            return f;
        }

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                @Nullable Bundle savedInstanceState) {
            int idx = getArguments() != null ? getArguments().getInt("idx", 1) : 1;
            log(this, "AxChild#" + idx + ".onCreateView");
            TextView tv = new TextView(requireContext());
            tv.setText("AndroidX Child #" + idx + " (via getChildFragmentManager)");
            tv.setBackgroundColor(idx % 2 == 0 ? 0xFFBFDBFE : 0xFF93C5FD);
            tv.setTextColor(0xFF1E3A8A);
            tv.setPadding(14, 14, 14, 14);
            return tv;
        }
    }

    public static class SettingsFragment extends PreferenceFragmentCompat {
        private int pingCount = 0;

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            setPreferencesFromResource(R.xml.prefs_androidx, rootKey);
            log(this, "AxSettings.onCreatePreferences (PreferenceFragmentCompat)");

            Preference ping = findPreference("ax_ping");
            if(ping != null) {
                ping.setOnPreferenceClickListener(p -> {
                    pingCount++;
                    p.setSummary("Clicked " + pingCount + " time(s)");
                    log(this, "AxSettings ping=" + pingCount);
                    return true;
                });
            }
            Preference enabled = findPreference("ax_enabled");
            if(enabled != null) {
                enabled.setOnPreferenceChangeListener((p, val) -> {
                    log(this, "AxSettings enabled=" + val);
                    return true;
                });
            }
            Preference vol = findPreference("ax_volume");
            if(vol != null) {
                vol.setOnPreferenceChangeListener((p, val) -> {
                    log(this, "AxSettings cacheMB=" + val);
                    return true;
                });
            }
        }
    }
}
