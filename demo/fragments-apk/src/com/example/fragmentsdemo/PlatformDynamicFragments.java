package com.example.fragmentsdemo;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DialogFragment;
import android.app.Fragment;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class PlatformDynamicFragments {
    private PlatformDynamicFragments() {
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

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            Bundle args = getArguments();
            int step = args != null ? args.getInt("step", 0) : 0;
            String mode = args != null ? args.getString("mode", "replace") : "replace";
            log(this, "PlatStep#" + step + ".onCreateView (" + mode + ")");

            LinearLayout root = new LinearLayout(getActivity());
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(COLORS[Math.abs(step) % COLORS.length]);
            root.setPadding(16, 16, 16, 16);

            TextView tv = new TextView(getActivity());
            tv.setText("Platform Dynamic Step #" + step + " (" + mode + ")");
            tv.setTextColor(0xFF0F172A);
            tv.setTextSize(15f);
            root.addView(tv);

            TextView detail = new TextView(getActivity());
            detail.setText("Arguments passed via setArguments(Bundle). Use Hide/Show or Pop to test transactions.");
            detail.setTextColor(0xFF475569);
            detail.setPadding(0, 6, 0, 0);
            root.addView(detail);
            return root;
        }

        @Override
        public void onHiddenChanged(boolean hidden) {
            super.onHiddenChanged(hidden);
            int step = getArguments() != null ? getArguments().getInt("step", 0) : 0;
            log(this, "PlatStep#" + step + ".onHiddenChanged=" + hidden);
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            int step = getArguments() != null ? getArguments().getInt("step", 0) : 0;
            log(this, "PlatStep#" + step + ".onDestroy");
        }
    }

    public static class DemoDialogFragment extends DialogFragment {
        @Override
        public Dialog onCreateDialog(Bundle savedInstanceState) {
            log(this, "PlatDialog.onCreateDialog");
            return new AlertDialog.Builder(getActivity())
                .setTitle("Platform DialogFragment")
                .setMessage("Hosted by android.app.DialogFragment via FragmentManager.")
                .setPositiveButton("OK", (d, w) -> log(this, "PlatDialog clicked OK"))
                .setNegativeButton("Cancel", (d, w) -> log(this, "PlatDialog clicked Cancel"))
                .create();
        }
    }

    public static class NestedParentFragment extends Fragment {
        private static final int CHILD_CONTAINER_ID = 0x51000001;
        private int childIndex = 0;

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            log(this, "PlatParent.onCreateView");
            LinearLayout root = new LinearLayout(getActivity());
            root.setOrientation(LinearLayout.VERTICAL);
            root.setBackgroundColor(0xFFEDE9FE);
            root.setPadding(14, 14, 14, 14);

            LinearLayout row = new LinearLayout(getActivity());
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView title = new TextView(getActivity());
            title.setText("Platform Nested Parent");
            title.setTextColor(0xFF4C1D95);
            title.setTextSize(14f);
            row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Button swap = new Button(getActivity());
            swap.setText("Swap Child");
            swap.setOnClickListener(v -> mountNextChild());
            row.addView(swap);
            root.addView(row);

            FrameLayout childHost = new FrameLayout(getActivity());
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

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
            int idx = getArguments() != null ? getArguments().getInt("idx", 1) : 1;
            log(this, "PlatChild#" + idx + ".onCreateView");
            TextView tv = new TextView(getActivity());
            tv.setText("Child Fragment #" + idx + " (via getChildFragmentManager)");
            tv.setBackgroundColor(idx % 2 == 0 ? 0xFFDDD6FE : 0xFFC4B5FD);
            tv.setTextColor(0xFF1E1B4B);
            tv.setPadding(14, 14, 14, 14);
            return tv;
        }
    }

    public static class SettingsFragment extends PreferenceFragment {
        private int pingCount = 0;

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            addPreferencesFromResource(R.xml.prefs_platform);
            log(this, "PlatSettings.onCreate (PreferenceFragment)");

            Preference ping = findPreference("plat_ping");
            if(ping != null) {
                ping.setOnPreferenceClickListener(p -> {
                    pingCount++;
                    p.setSummary("Clicked " + pingCount + " time(s)");
                    log(this, "PlatSettings ping=" + pingCount);
                    return true;
                });
            }
            Preference enabled = findPreference("plat_enabled");
            if(enabled != null) {
                enabled.setOnPreferenceChangeListener((p, val) -> {
                    log(this, "PlatSettings enabled=" + val);
                    return true;
                });
            }
            Preference name = findPreference("plat_username");
            if(name != null) {
                name.setOnPreferenceChangeListener((p, val) -> {
                    p.setSummary(String.valueOf(val));
                    log(this, "PlatSettings username=" + val);
                    return true;
                });
            }
        }
    }
}
