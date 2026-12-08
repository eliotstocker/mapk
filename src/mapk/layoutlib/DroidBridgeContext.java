package mapk.layoutlib;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.accounts.AccountManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.hardware.SensorManager;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.DeviceIdleManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerExemptionManager;
import android.os.UserManager;
import android.view.Display;
import mapk.apk.ApkPackage;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;

final class DroidBridgeContext extends ContextWrapper {
    private final LayoutlibRuntime runtime;
    private final ApkPackage apk;
    private final File dataDir;
    private final ClassLoader appClassLoader;
    private final ApplicationInfo appInfo;
    private final DroidPackageManager packageManager;
    private final Map<String, DroidSharedPreferences> prefsCache = new HashMap<>();
    private final DroidSystemServices systemServices;
    private final DroidContentResolver contentResolver;
    private Application application;
    private android.content.AttributionSource attributionSource;

    DroidBridgeContext(Context base, LayoutlibRuntime runtime, ApkPackage apk, File dataDir,
            ClassLoader appClassLoader) {
        super(base);
        this.runtime = runtime;
        this.systemServices = new DroidSystemServices(runtime);
        this.apk = apk;
        this.dataDir = dataDir;
        this.appClassLoader = appClassLoader;
        this.appInfo = new ApplicationInfo();
        this.appInfo.packageName = apk.manifest.packageName;
        this.appInfo.processName = apk.manifest.packageName;
        this.appInfo.className = apk.manifest.applicationName;
        this.appInfo.dataDir = dataDir.getAbsolutePath();
        this.appInfo.sourceDir = apk.apkFile.getAbsolutePath();
        this.appInfo.publicSourceDir = apk.apkFile.getAbsolutePath();
        this.appInfo.targetSdkVersion = apk.manifest.targetSdkVersion > 0 ? apk.manifest.targetSdkVersion : 35;
        this.appInfo.minSdkVersion = apk.manifest.minSdkVersion > 0 ? apk.manifest.minSdkVersion : 26;
        this.appInfo.theme = apk.manifest.themeResId;
        if(apk.manifest.supportsRtl) {
            this.appInfo.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        }
        this.appInfo.metaData = new Bundle();
        this.packageManager = runtime.getOrCreatePackageManager(this, apk, appInfo);
        this.contentResolver = new DroidContentResolver(this, runtime, DroidSystemServices.resolveMediaRoot());
    }

    void setApplication(Application application) {
        this.application = application;
    }

    DroidPackageManager getDroidPackageManager() {
        return packageManager;
    }

    @Override
    public Context getApplicationContext() {
        return application != null ? application : this;
    }

    @Override
    public ApplicationInfo getApplicationInfo() {
        return appInfo;
    }

    @Override
    public String getPackageName() {
        return apk.manifest.packageName;
    }

    @Override
    public String getOpPackageName() {
        return apk.manifest.packageName;
    }

    @Override
    public String getBasePackageName() {
        return apk.manifest.packageName;
    }

    @Override
    public PackageManager getPackageManager() {
        return packageManager;
    }

    @Override
    public ClassLoader getClassLoader() {
        return appClassLoader;
    }

    @Override
    public File getFilesDir() {
        return ensureDir(new File(dataDir, "files"));
    }

    @Override
    public File getFileStreamPath(String name) {
        if(name == null || name.isEmpty()) {
            return getFilesDir();
        }
        return new File(getFilesDir(), name);
    }

    @Override
    public FileInputStream openFileInput(String name) throws FileNotFoundException {
        if(name == null || name.isEmpty()) {
            throw new FileNotFoundException("Empty file name");
        }
        return new FileInputStream(getFileStreamPath(name));
    }

    @Override
    public FileOutputStream openFileOutput(String name, int mode) throws FileNotFoundException {
        if(name == null || name.isEmpty()) {
            throw new FileNotFoundException("Empty file name");
        }
        File target = getFileStreamPath(name);
        File parent = target.getParentFile();
        if(parent != null) {
            ensureDir(parent);
        }
        return new FileOutputStream(target, (mode & MODE_APPEND) != 0);
    }

    @Override
    public boolean deleteFile(String name) {
        if(name == null || name.isEmpty()) {
            return false;
        }
        return getFileStreamPath(name).delete();
    }

    @Override
    public String[] fileList() {
        String[] list = getFilesDir().list();
        return list != null ? list : new String[0];
    }

    @Override
    public File getCacheDir() {
        return ensureDir(new File(dataDir, "cache"));
    }

    @Override
    public File getCodeCacheDir() {
        return ensureDir(new File(dataDir, "code_cache"));
    }

    @Override
    public File getNoBackupFilesDir() {
        return ensureDir(new File(dataDir, "no_backup"));
    }

    @Override
    public File getExternalFilesDir(String type) {
        File base = ensureDir(new File(dataDir, "external_files"));
        return type != null ? ensureDir(new File(base, type)) : base;
    }

    @Override
    public File[] getExternalFilesDirs(String type) {
        return new File[] {getExternalFilesDir(type)};
    }

    @Override
    public File getExternalCacheDir() {
        return ensureDir(new File(dataDir, "external_cache"));
    }

    @Override
    public File[] getExternalCacheDirs() {
        return new File[] {getExternalCacheDir()};
    }

    @Override
    public File getDir(String name, int mode) {
        String safe = (name == null || name.isEmpty()) ? "app_default" : ("app_" + name);
        return ensureDir(new File(dataDir, safe));
    }

    @Override
    public File getDatabasePath(String name) {
        if(name != null && name.startsWith("/")) {
            File target = new File(name);
            File parent = target.getParentFile();
            if(parent != null) {
                ensureDir(parent);
            }
            return target;
        }
        File dbDir = ensureDir(new File(dataDir, "databases"));
        return new File(dbDir, name);
    }

    @Override
    public boolean deleteDatabase(String name) {
        if(name == null || name.isEmpty()) {
            return false;
        }
        File db = getDatabasePath(name);
        boolean deleted = db.delete();
        new File(db.getPath() + "-journal").delete();
        new File(db.getPath() + "-wal").delete();
        new File(db.getPath() + "-shm").delete();
        return deleted;
    }

    @Override
    public String[] databaseList() {
        String[] list = ensureDir(new File(dataDir, "databases")).list();
        return list != null ? list : new String[0];
    }

    @Override
    public synchronized SharedPreferences getSharedPreferences(String name, int mode) {
        String key = (name == null || name.isEmpty()) ? "default" : name;
        return prefsCache.computeIfAbsent(key, k -> {
            File prefsDir = ensureDir(new File(dataDir, "shared_prefs"));
            return new DroidSharedPreferences(new File(prefsDir, k + ".properties"));
        });
    }

    @Override
    public SharedPreferences getSharedPreferences(File file, int mode) {
        if(file == null) {
            return getSharedPreferences("default", mode);
        }
        String key = file.getAbsolutePath();
        return prefsCache.computeIfAbsent(key, k -> new DroidSharedPreferences(file));
    }

    @Override
    public int checkSelfPermission(String permission) {
        return PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public int checkCallingOrSelfPermission(String permission) {
        return PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public int checkPermission(String permission, int pid, int uid) {
        return PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void startActivity(Intent intent) {
        runtime.enqueueStartActivity(null, intent);
    }

    @Override
    public void startActivity(Intent intent, Bundle options) {
        runtime.enqueueStartActivity(null, intent);
    }

    @Override
    public ComponentName startService(Intent service) {
        return runtime.startService(service);
    }

    @Override
    public ComponentName startForegroundService(Intent service) {
        return runtime.startService(service);
    }

    @Override
    public boolean stopService(Intent name) {
        return runtime.stopService(name);
    }

    @Override
    public boolean bindService(Intent service, ServiceConnection conn, int flags) {
        return runtime.bindService(service, conn, flags);
    }

    @Override
    public void unbindService(ServiceConnection conn) {
        runtime.unbindService(conn);
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter) {
        runtime.registerBroadcastReceiver(receiver, filter);
        return null;
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter, int flags) {
        return registerReceiver(receiver, filter);
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
            String broadcastPermission, Handler scheduler) {
        return registerReceiver(receiver, filter);
    }

    @Override
    public Intent registerReceiver(BroadcastReceiver receiver, IntentFilter filter,
            String broadcastPermission, Handler scheduler, int flags) {
        return registerReceiver(receiver, filter);
    }

    @Override
    public void unregisterReceiver(BroadcastReceiver receiver) {
        runtime.unregisterBroadcastReceiver(receiver);
    }

    @Override
    public void sendBroadcast(Intent intent) {
        runtime.sendBroadcast(intent);
    }

    @Override
    public void sendBroadcast(Intent intent, String receiverPermission) {
        runtime.sendBroadcast(intent);
    }

    @Override
    public ContentResolver getContentResolver() {
        return contentResolver;
    }

    @Override
    public Object getSystemService(String name) {
        if(systemServices.handles(name)) {
            Object custom = systemServices.get(this, name);
            if(custom != null) {
                return custom;
            }
        }
        return super.getSystemService(name);
    }

    @Override
    public String getSystemServiceName(Class<?> serviceClass) {
        if(serviceClass == PowerExemptionManager.class) {
            return Context.POWER_EXEMPTION_SERVICE;
        }
        if(serviceClass == DeviceIdleManager.class) {
            return Context.DEVICE_IDLE_CONTROLLER;
        }
        if(serviceClass == UserManager.class) {
            return Context.USER_SERVICE;
        }
        if(serviceClass == BatteryManager.class) {
            return Context.BATTERY_SERVICE;
        }
        if(serviceClass == SensorManager.class) {
            return Context.SENSOR_SERVICE;
        }
        if(serviceClass == AccountManager.class) {
            return Context.ACCOUNT_SERVICE;
        }
        if(serviceClass == android.telephony.TelephonyManager.class) {
            return Context.TELEPHONY_SERVICE;
        }
        return super.getSystemServiceName(serviceClass);
    }

    @Override
    public android.content.AttributionSource getAttributionSource() {
        if(attributionSource == null) {
            attributionSource = new android.content.AttributionSource.Builder(android.os.Process.myUid())
                .setPackageName(getPackageName())
                .build();
        }
        return attributionSource;
    }

    @Override
    public boolean isDeviceProtectedStorage() {
        return false;
    }

    @Override
    public Context createConfigurationContext(Configuration overrideConfiguration) {
        return this;
    }

    @Override
    public Context createDisplayContext(Display display) {
        return this;
    }

    @Override
    public Context createDeviceProtectedStorageContext() {
        return this;
    }

    @Override
    public Context createCredentialProtectedStorageContext() {
        return this;
    }

    @Override
    public Context createAttributionContext(String attributionTag) {
        return this;
    }

    @Override
    public Context createContextForSplit(String splitName) {
        return this;
    }

    @Override
    public Context createDeviceContext(int deviceId) {
        return this;
    }

    @Override
    public Looper getMainLooper() {
        return Looper.getMainLooper();
    }

    private static File ensureDir(File dir) {
        if(!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }
}
