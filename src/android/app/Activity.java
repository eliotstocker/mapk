package android.app;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import mapk.runtime.AndroidHost;
import java.awt.GraphicsEnvironment;
import javax.swing.SwingUtilities;

public class Activity extends ContextThemeWrapper {
    public static final int RESULT_CANCELED = 0;
    public static final int RESULT_OK = -1;

    private Intent intent = new Intent();
    private View contentView;
    private CharSequence title = "";
    private boolean finished;

    public Activity() {
        super();
    }

    public final void attachMapkContext(Context base, Intent intent, CharSequence title) {
        if(getBaseContext() == null) {
            attachBaseContext(base);
        }
        this.intent = intent != null ? intent : new Intent();
        this.title = title != null ? title : "";
    }

    public final void performCreate(Bundle savedInstanceState) {
        onCreate(savedInstanceState);
    }

    public final void performStart() {
        onStart();
    }

    public final void performResume() {
        onResume();
    }

    public final void performPause() {
        onPause();
    }

    public final void performStop() {
        onStop();
    }

    public final void performDestroy() {
        onDestroy();
    }

    public final void performNewIntent(Intent newIntent) {
        onNewIntent(newIntent);
    }

    public final void performActivityResult(int requestCode, int resultCode, Intent data) {
        onActivityResult(requestCode, resultCode, data);
    }

    public final void performRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    public final void requestPermissions(String[] permissions, int requestCode) {
        AndroidHost host = getMapkHost();
        if(host != null) {
            host.requestPermissions(this, permissions, requestCode);
        }
    }

    public final void requestPermissions(String[] permissions, int requestCode, int deviceId) {
        requestPermissions(permissions, requestCode);
    }

    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    }

    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults, int deviceId) {
        onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    public boolean shouldShowRequestPermissionRationale(String permission) {
        AndroidHost host = getMapkHost();
        return host != null && host.shouldShowRequestPermissionRationale(permission);
    }

    public boolean shouldShowRequestPermissionRationale(String permission, int deviceId) {
        return shouldShowRequestPermissionRationale(permission);
    }

    protected void onCreate(Bundle savedInstanceState) {
    }

    protected void onNewIntent(Intent intent) {
    }

    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    }

    protected void onStart() {
    }

    protected void onResume() {
    }

    protected void onPause() {
    }

    protected void onStop() {
    }

    protected void onDestroy() {
    }

    public void onBackPressed() {
        finish();
    }

    public void onConfigurationChanged(Configuration newConfig) {
    }

    public void setContentView(int layoutResID) {
        View inflated = getLayoutInflater().inflate(layoutResID, null, false);
        setContentView(inflated);
    }

    public void setContentView(View view) {
        setContentView(view, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ));
    }

    public void setContentView(View view, ViewGroup.LayoutParams params) {
        this.contentView = view;
        if(view != null && params != null) {
            view.setLayoutParams(params);
        }
        AndroidHost host = getMapkHost();
        if(host != null) {
            host.setActivityContentView(this, view);
        }
    }

    public View getContentView() {
        return contentView;
    }

    public <T extends View> T findViewById(int id) {
        return contentView != null ? contentView.findViewById(id) : null;
    }

    public LayoutInflater getLayoutInflater() {
        return LayoutInflater.from(this);
    }

    public Intent getIntent() {
        return intent;
    }

    public void setIntent(Intent newIntent) {
        this.intent = newIntent;
    }

    public void setTitle(CharSequence title) {
        this.title = title != null ? title : "";
        AndroidHost host = getMapkHost();
        if(host != null) {
            host.setActivityTitle(this, this.title);
        }
    }

    public void setTitle(int titleId) {
        setTitle(getString(titleId));
    }

    public CharSequence getTitle() {
        return title;
    }

    @Override
    public void startActivity(Intent intent) {
        AndroidHost host = getMapkHost();
        if(host != null) {
            host.startActivity(this, intent);
        }
    }

    public void startActivityForResult(Intent intent, int requestCode) {
        AndroidHost host = getMapkHost();
        if(host != null) {
            host.startActivityForResult(this, intent, requestCode);
        }
    }

    public void finish() {
        if(finished) {
            return;
        }
        finished = true;
        AndroidHost host = getMapkHost();
        if(host != null) {
            host.finishActivity(this);
        }
    }

    public void finishAndRemoveTask() {
        finish();
    }

    public boolean isFinishing() {
        return finished;
    }

    public final void runOnUiThread(Runnable action) {
        if(action == null) {
            return;
        }
        if(GraphicsEnvironment.isHeadless() || SwingUtilities.isEventDispatchThread()) {
            action.run();
        } else {
            SwingUtilities.invokeLater(action);
        }
    }
}
