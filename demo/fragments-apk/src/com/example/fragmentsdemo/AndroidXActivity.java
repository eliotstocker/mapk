package com.example.fragmentsdemo;

import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import java.util.ArrayList;
import java.util.List;

public class AndroidXActivity extends AppCompatActivity implements LifecycleHost {
    private final List<String> pendingLogs = new ArrayList<>();
    private TextView logView;
    private TextView statusView;
    private ScrollView logScroll;
    private int stepCounter = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_androidx);

        logView = findViewById(R.id.tv_ax_log);
        statusView = findViewById(R.id.tv_ax_status);
        logScroll = findViewById(R.id.sv_ax_log);
        flushLogs();

        getSupportFragmentManager().addOnBackStackChangedListener(this::updateStatus);

        findViewById(R.id.btn_switch_platform).setOnClickListener(v -> finish());

        findViewById(R.id.btn_ax_add).setOnClickListener(v -> {
            stepCounter++;
            getSupportFragmentManager().beginTransaction()
                .add(R.id.androidx_container, AndroidXDynamicFragments.StepFragment.create(stepCounter, "add"))
                .addToBackStack("add-" + stepCounter)
                .commit();
        });

        findViewById(R.id.btn_ax_replace).setOnClickListener(v -> {
            stepCounter++;
            getSupportFragmentManager().beginTransaction()
                .replace(R.id.androidx_container, AndroidXDynamicFragments.StepFragment.create(stepCounter, "replace"))
                .addToBackStack("replace-" + stepCounter)
                .commit();
        });

        findViewById(R.id.btn_ax_toggle).setOnClickListener(v -> {
            Fragment cur = getSupportFragmentManager().findFragmentById(R.id.androidx_container);
            if(cur == null) {
                logEvent("Ax toggle: no fragment in container");
                return;
            }
            FragmentTransaction tx = getSupportFragmentManager().beginTransaction();
            if(cur.isHidden()) {
                tx.show(cur);
            } else {
                tx.hide(cur);
            }
            tx.commit();
        });

        findViewById(R.id.btn_ax_pop).setOnClickListener(v -> {
            FragmentManager fm = getSupportFragmentManager();
            if(fm.getBackStackEntryCount() > 0) {
                fm.popBackStack();
            } else {
                logEvent("Ax backstack empty");
            }
        });

        findViewById(R.id.btn_ax_dialog).setOnClickListener(v ->
            new AndroidXDynamicFragments.DemoDialogFragment().show(getSupportFragmentManager(), "ax_dialog"));

        findViewById(R.id.btn_ax_nested).setOnClickListener(v ->
            getSupportFragmentManager().beginTransaction()
                .replace(R.id.androidx_container, new AndroidXDynamicFragments.NestedParentFragment())
                .addToBackStack("nested")
                .commit());

        findViewById(R.id.btn_ax_settings).setOnClickListener(v ->
            getSupportFragmentManager().beginTransaction()
                .replace(R.id.androidx_container, new AndroidXDynamicFragments.SettingsFragment())
                .addToBackStack("settings")
                .commit());

        if(savedInstanceState == null) {
            stepCounter++;
            getSupportFragmentManager().beginTransaction()
                .replace(R.id.androidx_container, AndroidXDynamicFragments.StepFragment.create(stepCounter, "initial"))
                .commit();
        }
        updateStatus();
    }

    @Override
    public void logEvent(String message) {
        pendingLogs.add(message);
        if(pendingLogs.size() > 40) {
            pendingLogs.remove(0);
        }
        flushLogs();
    }

    private void flushLogs() {
        if(logView == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < pendingLogs.size(); i++) {
            if(i > 0) {
                sb.append('\n');
            }
            sb.append(pendingLogs.get(i));
        }
        logView.setText(sb.toString());
        if(logScroll != null) {
            logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
        }
    }

    private void updateStatus() {
        if(statusView != null) {
            statusView.setText("Lifecycle Log (backstack: " + getSupportFragmentManager().getBackStackEntryCount() + ")");
        }
    }
}
