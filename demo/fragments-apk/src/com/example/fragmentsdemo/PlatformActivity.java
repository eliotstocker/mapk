package com.example.fragmentsdemo;

import android.app.Activity;
import android.app.Fragment;
import android.app.FragmentManager;
import android.app.FragmentTransaction;
import android.content.Intent;
import android.os.Bundle;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

public class PlatformActivity extends Activity implements LifecycleHost {
    private final List<String> pendingLogs = new ArrayList<>();
    private TextView logView;
    private TextView statusView;
    private ScrollView logScroll;
    private int stepCounter = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_platform);

        logView = findViewById(R.id.tv_plat_log);
        statusView = findViewById(R.id.tv_plat_status);
        logScroll = findViewById(R.id.sv_plat_log);
        flushLogs();

        getFragmentManager().addOnBackStackChangedListener(this::updateStatus);

        findViewById(R.id.btn_switch_androidx).setOnClickListener(v ->
            startActivity(new Intent(this, AndroidXActivity.class)));

        findViewById(R.id.btn_plat_add).setOnClickListener(v -> {
            stepCounter++;
            getFragmentManager().beginTransaction()
                .add(R.id.platform_container, PlatformDynamicFragments.StepFragment.create(stepCounter, "add"))
                .addToBackStack("add-" + stepCounter)
                .commit();
        });

        findViewById(R.id.btn_plat_replace).setOnClickListener(v -> {
            stepCounter++;
            getFragmentManager().beginTransaction()
                .replace(R.id.platform_container, PlatformDynamicFragments.StepFragment.create(stepCounter, "replace"))
                .addToBackStack("replace-" + stepCounter)
                .commit();
        });

        findViewById(R.id.btn_plat_toggle).setOnClickListener(v -> {
            Fragment cur = getFragmentManager().findFragmentById(R.id.platform_container);
            if(cur == null) {
                logEvent("Plat toggle: no fragment in container");
                return;
            }
            FragmentTransaction tx = getFragmentManager().beginTransaction();
            if(cur.isHidden()) {
                tx.show(cur);
            } else {
                tx.hide(cur);
            }
            tx.commit();
        });

        findViewById(R.id.btn_plat_pop).setOnClickListener(v -> {
            FragmentManager fm = getFragmentManager();
            if(fm.getBackStackEntryCount() > 0) {
                fm.popBackStack();
            } else {
                logEvent("Plat backstack empty");
            }
        });

        findViewById(R.id.btn_plat_dialog).setOnClickListener(v ->
            new PlatformDynamicFragments.DemoDialogFragment().show(getFragmentManager(), "plat_dialog"));

        findViewById(R.id.btn_plat_nested).setOnClickListener(v ->
            getFragmentManager().beginTransaction()
                .replace(R.id.platform_container, new PlatformDynamicFragments.NestedParentFragment())
                .addToBackStack("nested")
                .commit());

        findViewById(R.id.btn_plat_settings).setOnClickListener(v ->
            getFragmentManager().beginTransaction()
                .replace(R.id.platform_container, new PlatformDynamicFragments.SettingsFragment())
                .addToBackStack("settings")
                .commit());

        if(savedInstanceState == null) {
            stepCounter++;
            getFragmentManager().beginTransaction()
                .replace(R.id.platform_container, PlatformDynamicFragments.StepFragment.create(stepCounter, "initial"))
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
            statusView.setText("Lifecycle Log (backstack: " + getFragmentManager().getBackStackEntryCount() + ")");
        }
    }
}
