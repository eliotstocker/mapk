package android.content;

import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import mapk.runtime.AndroidHost;
import java.io.File;

public abstract class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String LAYOUT_INFLATER_SERVICE = "layout_inflater";
    public static final String NOTIFICATION_SERVICE = "notification";
    public static final String AUDIO_SERVICE = "audio";

    public abstract Resources getResources();
    public abstract AssetManager getAssets();
    public abstract String getPackageName();
    public abstract Context getApplicationContext();
    public abstract ClassLoader getClassLoader();
    public abstract Looper getMainLooper();
    public abstract File getFilesDir();
    public abstract File getCacheDir();
    public abstract File getDatabasePath(String name);
    public abstract SharedPreferences getSharedPreferences(String name, int mode);
    public abstract SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory);
    public abstract void startActivity(Intent intent);
    public abstract ComponentName startService(Intent service);
    public abstract ComponentName startForegroundService(Intent service);
    public abstract boolean stopService(Intent name);
    public abstract Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter);
    public abstract void unregisterReceiver(BroadcastReceiver receiver);
    public abstract void sendBroadcast(Intent intent);
    public abstract ContentResolver getContentResolver();
    public abstract PackageManager getPackageManager();
    public abstract int checkSelfPermission(String permission);
    public abstract Object getSystemService(String name);
    public abstract AndroidHost getMapkHost();

    public int checkPermission(String permission, int pid, int uid) {
        return checkSelfPermission(permission);
    }

    public int checkCallingOrSelfPermission(String permission) {
        return checkSelfPermission(permission);
    }

    public int checkCallingPermission(String permission) {
        return checkSelfPermission(permission);
    }

    public void enforcePermission(String permission, int pid, int uid, String message) {
        if(checkPermission(permission, pid, uid) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException(message != null ? message : ("Permission denied: " + permission));
        }
    }

    public void enforceCallingOrSelfPermission(String permission, String message) {
        if(checkCallingOrSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            throw new SecurityException(message != null ? message : ("Permission denied: " + permission));
        }
    }

    public final String getString(int resId) {
        return getResources().getString(resId);
    }

    public final CharSequence getText(int resId) {
        return getResources().getText(resId);
    }

    public final int getColor(int id) {
        return getResources().getColor(id);
    }
}
