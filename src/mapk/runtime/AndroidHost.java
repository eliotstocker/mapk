package mapk.runtime;

import android.app.Activity;
import android.app.Notification;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.view.View;
import mapk.apk.ApkPackage;
import java.io.File;

public interface AndroidHost {
    ApkPackage getApkPackage();
    ClassLoader getAppClassLoader();
    File getDataDir();
    float getDensity();
    boolean isHeadless();
    String getWindowTitle();
    void setActivityContentView(Activity activity, View root);
    void setActivityTitle(Activity activity, CharSequence title);
    void startActivity(Activity from, Intent intent);
    void startActivityForResult(Activity from, Intent intent, int requestCode);
    void finishActivity(Activity activity);
    ComponentName startService(Intent intent);
    boolean stopService(Intent intent);
    void stopServiceInstance(Service service);
    int checkSelfPermission(String permission);
    boolean shouldShowRequestPermissionRationale(String permission);
    void requestPermissions(Activity activity, String[] permissions, int requestCode);
    boolean areNotificationsEnabled();
    void showNotification(String tag, int id, Notification notification);
    void cancelNotification(String tag, int id);
    void cancelAllNotifications();
    void showToast(CharSequence text, int durationMs);

    default void showNotification(int id, Notification notification) {
        showNotification(null, id, notification);
    }

    default void cancelNotification(int id) {
        cancelNotification(null, id);
    }
}
