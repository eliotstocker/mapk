package mapk.runtime;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.media.AudioManager;
import android.os.Looper;
import android.view.LayoutInflater;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class DroidContext extends Context {
    private final AndroidHost host;
    private final Resources resources;
    private final AssetManager assets;
    private final ContentResolver contentResolver;
    private final NotificationManager notificationManager;
    private final AudioManager audioManager;
    private final PackageManager packageManager;
    private final Map<String, SharedPreferences> prefsCache = new ConcurrentHashMap<>();
    private final List<BroadcastReceiver> receivers = new CopyOnWriteArrayList<>();

    public DroidContext(AndroidHost host) {
        this.host = host;
        this.resources = new Resources(host.getApkPackage(), host.getDensity());
        this.assets = new AssetManager(host.getApkPackage());
        this.contentResolver = new ContentResolver(this);
        this.notificationManager = new NotificationManager(this);
        this.audioManager = new AudioManager();
        this.packageManager = new DroidPackageManager(host);
    }

    @Override
    public Resources getResources() {
        return resources;
    }

    @Override
    public AssetManager getAssets() {
        return assets;
    }

    @Override
    public String getPackageName() {
        return host.getApkPackage().manifest.packageName;
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @Override
    public ClassLoader getClassLoader() {
        return host.getAppClassLoader();
    }

    @Override
    public Looper getMainLooper() {
        return Looper.getMainLooper();
    }

    @Override
    public File getFilesDir() {
        File dir = new File(host.getDataDir(), "files");
        if(!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    @Override
    public File getCacheDir() {
        File dir = new File(host.getDataDir(), "cache");
        if(!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    @Override
    public File getDatabasePath(String name) {
        File dir = new File(host.getDataDir(), "databases");
        if(!dir.exists()) {
            dir.mkdirs();
        }
        return new File(dir, name);
    }

    @Override
    public SharedPreferences getSharedPreferences(String name, int mode) {
        String safeName = (name == null || name.isEmpty()) ? "default" : name;
        return prefsCache.computeIfAbsent(safeName, key -> {
            File prefsDir = new File(host.getDataDir(), "prefs");
            if(!prefsDir.exists()) {
                prefsDir.mkdirs();
            }
            return new SharedPreferences.PropertiesSharedPreferences(new File(prefsDir, key + ".properties"));
        });
    }

    @Override
    public SQLiteDatabase openOrCreateDatabase(String name, int mode, SQLiteDatabase.CursorFactory factory) {
        return SQLiteDatabase.openOrCreateDatabase(getDatabasePath(name), factory);
    }

    @Override
    public void startActivity(Intent intent) {
        host.startActivity(null, intent);
    }

    @Override
    public ComponentName startService(Intent service) {
        return host.startService(service);
    }

    @Override
    public ComponentName startForegroundService(Intent service) {
        return host.startService(service);
    }

    @Override
    public boolean stopService(Intent name) {
        return host.stopService(name);
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
        if(receiver != null && !receivers.contains(receiver)) {
            receivers.add(receiver);
        }
        return null;
    }

    @Override
    public void unregisterReceiver(BroadcastReceiver receiver) {
        receivers.remove(receiver);
    }

    @Override
    public void sendBroadcast(Intent intent) {
        for(BroadcastReceiver r : receivers) {
            r.onReceive(this, intent);
        }
    }

    @Override
    public ContentResolver getContentResolver() {
        return contentResolver;
    }

    @Override
    public PackageManager getPackageManager() {
        return packageManager;
    }

    @Override
    public int checkSelfPermission(String permission) {
        return host.checkSelfPermission(permission);
    }

    @Override
    public Object getSystemService(String name) {
        if(LAYOUT_INFLATER_SERVICE.equals(name)) {
            return LayoutInflater.from(this);
        }
        if(NOTIFICATION_SERVICE.equals(name)) {
            return notificationManager;
        }
        if(AUDIO_SERVICE.equals(name)) {
            return audioManager;
        }
        return null;
    }

    @Override
    public AndroidHost getMapkHost() {
        return host;
    }

    private static final class DroidPackageManager extends PackageManager {
        private final AndroidHost host;

        DroidPackageManager(AndroidHost host) {
            this.host = host;
        }

        @Override
        public int checkPermission(String permName, String pkgName) {
            return host.checkSelfPermission(permName);
        }
    }
}
