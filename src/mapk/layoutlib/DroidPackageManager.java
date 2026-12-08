package mapk.layoutlib;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.pm.VersionedPackage;
import android.os.Bundle;
import com.android.layoutlib.bridge.android.BridgePackageManager;
import mapk.apk.ApkPackage;
import mapk.apk.ManifestInfo;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class DroidPackageManager extends BridgePackageManager {
    private static final String FALLBACK_CERT_B64 =
        "MIICAzCCAagCCQDRLf11m5kvWzAKBggqhkjOPQQDAjAPMQ0wCwYDVQQDDARtQVBL"
        + "MB4XDTI2MTIwNzIxNDk0N1oXDTM2MTIwNDIxNDk0N1owDzENMAsGA1UEAwwEbUFQ"
        + "SzCCAUswggEDBgcqhkjOPQIBMIH3AgEBMCwGByqGSM49AQECIQD/////AAAAAQAA"
        + "AAAAAAAAAAAAAP///////////////zBbBCD/////AAAAAQAAAAAAAAAAAAAAAP//"
        + "/////////////AQgWsY12Ko6k+ez671VdpiGvGUdBrDMU7D2O848PifSYEsDFQDE"
        + "nTYIhucEk2pmeOETnSa3gZ9+kARBBGsX0fLhLEJH+Lzm5WOkQPJ3A32BLeszoPSh"
        + "OUXYmMKWT+NC4v4af5uO5+tKfA+eFivOM1drMV7Oy7ZAaDe/UfUCIQD/////AAAA"
        + "AP//////////vOb6racXnoTzucrC/GMlUQIBAQNCAAQN1UFIviD7+s4W3r0Z7LbY"
        + "sxEa3HKoogdBCWF4MIH0L/O2xIExDSd+xHKNOaMcV61flSyTSSoR3x7goZAHPUfF"
        + "MAoGCCqGSM49BAMCA0kAMEYCIQD418YEM6j4KHeAJz88k4OY2yS7YZ2Y+ZiLEBHK"
        + "+b5TSAIhAOaEdUkRRV88/YhmqHWgy3HRYQrZzK1IyhmnkGgsC/QG";
    private static final Signature FALLBACK_SIGNATURE = new Signature(Base64.getDecoder().decode(FALLBACK_CERT_B64));

    static final class InstalledRecord {
        final PackageInfo packageInfo;
        final ApplicationInfo appInfo;
        final String label;
        final String launcherActivity;
        final File apkFile;
        final long apkLastModified;

        InstalledRecord(PackageInfo packageInfo, ApplicationInfo appInfo, String label,
                String launcherActivity, File apkFile, long apkLastModified) {
            this.packageInfo = packageInfo;
            this.appInfo = appInfo;
            this.label = label;
            this.launcherActivity = launcherActivity;
            this.apkFile = apkFile;
            this.apkLastModified = apkLastModified;
        }
    }

    private final LayoutlibRuntime runtime;
    private final ApkPackage apk;
    private final ApplicationInfo appInfo;
    private PackageInstaller packageInstaller;
    private Signature[] cachedApkSignatures;
    private Map<String, InstalledRecord> installedCache;
    private long installedAppsDirMtime = Long.MIN_VALUE;
    private boolean installedCacheDirty = true;

    DroidPackageManager(Context context, LayoutlibRuntime runtime, ApkPackage apk, ApplicationInfo appInfo) {
        super(context);
        this.runtime = runtime;
        this.apk = apk;
        this.appInfo = appInfo;
    }

    synchronized void invalidateInstalledCache() {
        installedCacheDirty = true;
    }

    boolean isInstalledPackage(String packageName) {
        if(packageName == null || packageName.isEmpty()) {
            return false;
        }
        if(apk.manifest.packageName.equals(packageName)) {
            return true;
        }
        return findInstalledRecord(packageName) != null;
    }

    InstalledRecord findInstalledRecord(String packageName) {
        if(packageName == null || packageName.isEmpty()) {
            return null;
        }
        return getInstalledRecords().get(packageName);
    }

    private synchronized Map<String, InstalledRecord> getInstalledRecords() {
        File appsRoot = new File(System.getProperty("user.home"), ".mapk/apps");
        long dirMtime = appsRoot.isDirectory() ? appsRoot.lastModified() : -1L;
        if(!installedCacheDirty && installedCache != null && dirMtime == installedAppsDirMtime) {
            return installedCache;
        }
        Map<String, InstalledRecord> next = new LinkedHashMap<>();
        File[] dirs = appsRoot.isDirectory() ? appsRoot.listFiles(File::isDirectory) : null;
        if(dirs != null) {
            for(File dir : dirs) {
                File apkFile = new File(dir, "app.apk");
                if(!apkFile.isFile()) {
                    continue;
                }
                InstalledRecord existing = installedCache != null ? installedCache.get(dir.getName()) : null;
                long mtime = apkFile.lastModified();
                if(existing != null && existing.apkFile.equals(apkFile) && existing.apkLastModified == mtime) {
                    next.put(existing.packageInfo.packageName, existing);
                    continue;
                }
                InstalledRecord rec = loadInstalledRecord(apkFile);
                if(rec != null) {
                    next.put(rec.packageInfo.packageName, rec);
                }
            }
        }
        installedCache = next;
        installedAppsDirMtime = dirMtime;
        installedCacheDirty = false;
        return installedCache;
    }

    private static InstalledRecord loadInstalledRecord(File apkFile) {
        try(ApkPackage parsed = ApkPackage.open(apkFile)) {
            String pkg = parsed.manifest.packageName;
            if(pkg == null || pkg.isEmpty()) {
                return null;
            }
            String label = (parsed.manifest.label != null && !parsed.manifest.label.isEmpty())
                ? parsed.manifest.label : pkg;
            File dataDir = new File(System.getProperty("user.home"), ".mapk/data/" + pkg);
            ApplicationInfo ai = new ApplicationInfo();
            ai.packageName = pkg;
            ai.processName = pkg;
            ai.className = parsed.manifest.applicationName;
            ai.nonLocalizedLabel = label;
            ai.dataDir = dataDir.getAbsolutePath();
            ai.sourceDir = apkFile.getAbsolutePath();
            ai.publicSourceDir = apkFile.getAbsolutePath();
            ai.targetSdkVersion = parsed.manifest.targetSdkVersion > 0 ? parsed.manifest.targetSdkVersion : 35;
            ai.minSdkVersion = parsed.manifest.minSdkVersion > 0 ? parsed.manifest.minSdkVersion : 26;
            ai.enabled = true;
            ai.flags = ApplicationInfo.FLAG_INSTALLED;
            if(parsed.manifest.supportsRtl) {
                ai.flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            }
            ai.metaData = new Bundle();

            PackageInfo pi = new PackageInfo();
            pi.packageName = pkg;
            pi.versionName = parsed.manifest.versionName;
            pi.versionCode = parsed.manifest.versionCode;
            pi.setLongVersionCode(parsed.manifest.versionCode);
            long mtime = apkFile.lastModified();
            pi.firstInstallTime = mtime;
            pi.lastUpdateTime = mtime;
            pi.applicationInfo = ai;
            pi.requestedPermissions = parsed.manifest.permissions.toArray(new String[0]);
            pi.signatures = extractApkSignatures(apkFile);
            pi.signingInfo = buildDefaultSigningInfo(pi.signatures);
            return new InstalledRecord(pi, ai, label, parsed.manifest.launcherActivity, apkFile, mtime);
        } catch(Throwable ignored) {
            return null;
        }
    }

    @Override
    public PackageInfo getPackageInfo(String packageName, int flags) throws NameNotFoundException {
        if(apk.manifest.packageName.equals(packageName)) {
            return buildPackageInfo();
        }
        InstalledRecord rec = findInstalledRecord(packageName);
        if(rec != null) {
            return rec.packageInfo;
        }
        if("android".equals(packageName)) {
            PackageInfo sys = new PackageInfo();
            sys.packageName = "android";
            sys.versionName = "15";
            sys.versionCode = 35;
            sys.setLongVersionCode(35L);
            ApplicationInfo sysApp = new ApplicationInfo();
            sysApp.packageName = "android";
            sys.applicationInfo = sysApp;
            sys.signatures = new Signature[] {FALLBACK_SIGNATURE};
            sys.signingInfo = buildDefaultSigningInfo(sys.signatures);
            return sys;
        }
        throw new NameNotFoundException(packageName);
    }

    @Override
    public PackageInfo getPackageInfo(String packageName, PackageInfoFlags flags) throws NameNotFoundException {
        return getPackageInfo(packageName, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public PackageInfo getPackageInfo(VersionedPackage versionedPackage, int flags) throws NameNotFoundException {
        if(versionedPackage != null) {
            String pkg = versionedPackage.getPackageName();
            if(apk.manifest.packageName.equals(pkg)) {
                return buildPackageInfo();
            }
            InstalledRecord rec = findInstalledRecord(pkg);
            if(rec != null) {
                return rec.packageInfo;
            }
        }
        throw new NameNotFoundException(versionedPackage != null ? versionedPackage.getPackageName() : "null");
    }

    @Override
    public PackageInfo getPackageInfo(VersionedPackage versionedPackage, PackageInfoFlags flags)
            throws NameNotFoundException {
        return getPackageInfo(versionedPackage, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public boolean hasSigningCertificate(String packageName, byte[] certificate, int type) {
        return false;
    }

    @Override
    public boolean hasSigningCertificate(int uid, byte[] certificate, int type) {
        return false;
    }

    @Override
    public ApplicationInfo getApplicationInfo(String packageName, int flags) throws NameNotFoundException {
        if(apk.manifest.packageName.equals(packageName)) {
            return appInfo;
        }
        InstalledRecord rec = findInstalledRecord(packageName);
        if(rec != null) {
            return rec.appInfo;
        }
        return super.getApplicationInfo(packageName, flags);
    }

    @Override
    public ApplicationInfo getApplicationInfo(String packageName, ApplicationInfoFlags flags) throws NameNotFoundException {
        return getApplicationInfo(packageName, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public CharSequence getApplicationLabel(ApplicationInfo info) {
        if(info == null) {
            return "";
        }
        if(info.nonLocalizedLabel != null && info.nonLocalizedLabel.length() > 0) {
            return info.nonLocalizedLabel;
        }
        if(apk.manifest.packageName.equals(info.packageName) && apk.manifest.label != null) {
            return apk.manifest.label;
        }
        InstalledRecord rec = findInstalledRecord(info.packageName);
        if(rec != null && rec.label != null) {
            return rec.label;
        }
        return info.packageName != null ? info.packageName : "";
    }

    @Override
    public boolean canRequestPackageInstalls() {
        return true;
    }

    @Override
    public List<PackageInfo> getInstalledPackages(int flags) {
        Map<String, PackageInfo> byPkg = new LinkedHashMap<>();
        byPkg.put(apk.manifest.packageName, buildPackageInfo());
        for(InstalledRecord rec : getInstalledRecords().values()) {
            byPkg.putIfAbsent(rec.packageInfo.packageName, rec.packageInfo);
        }
        return new ArrayList<>(byPkg.values());
    }

    @Override
    public List<PackageInfo> getInstalledPackages(PackageInfoFlags flags) {
        return getInstalledPackages(flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public List<PackageInfo> getInstalledPackagesAsUser(int flags, int userId) {
        return getInstalledPackages(flags);
    }

    @Override
    public List<PackageInfo> getInstalledPackagesAsUser(PackageInfoFlags flags, int userId) {
        return getInstalledPackages(flags);
    }

    @Override
    public List<ApplicationInfo> getInstalledApplications(int flags) {
        Map<String, ApplicationInfo> byPkg = new LinkedHashMap<>();
        byPkg.put(apk.manifest.packageName, appInfo);
        for(InstalledRecord rec : getInstalledRecords().values()) {
            byPkg.putIfAbsent(rec.appInfo.packageName, rec.appInfo);
        }
        return new ArrayList<>(byPkg.values());
    }

    @Override
    public List<ApplicationInfo> getInstalledApplications(ApplicationInfoFlags flags) {
        return getInstalledApplications(flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public List<ApplicationInfo> getInstalledApplicationsAsUser(int flags, int userId) {
        return getInstalledApplications(flags);
    }

    @Override
    public List<ApplicationInfo> getInstalledApplicationsAsUser(ApplicationInfoFlags flags, int userId) {
        return getInstalledApplications(flags);
    }

    @Override
    public PackageInfo getPackageArchiveInfo(String archiveFilePath, int flags) {
        if(archiveFilePath == null || archiveFilePath.isEmpty()) {
            return null;
        }
        File file = new File(archiveFilePath);
        if(!file.isFile()) {
            return null;
        }
        InstalledRecord rec = loadInstalledRecord(file);
        return rec != null ? rec.packageInfo : null;
    }

    @Override
    public PackageInfo getPackageArchiveInfo(String archiveFilePath, PackageInfoFlags flags) {
        return getPackageArchiveInfo(archiveFilePath, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public Intent getLaunchIntentForPackage(String packageName) {
        if(packageName == null || packageName.isEmpty()) {
            return null;
        }
        String launcher = null;
        if(apk.manifest.packageName.equals(packageName)) {
            launcher = apk.manifest.launcherActivity;
        } else {
            InstalledRecord rec = findInstalledRecord(packageName);
            if(rec != null) {
                launcher = rec.launcherActivity;
            }
        }
        if(launcher == null || launcher.isEmpty()) {
            return null;
        }
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.setPackage(packageName);
        intent.setComponent(new ComponentName(packageName, launcher));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }

    @Override
    public String getInstallerPackageName(String packageName) {
        return isInstalledPackage(packageName) ? apk.manifest.packageName : null;
    }

    @Override
    public InstallSourceInfo getInstallSourceInfo(String packageName) throws NameNotFoundException {
        if(!isInstalledPackage(packageName)) {
            throw new NameNotFoundException(packageName);
        }
        String self = apk.manifest.packageName;
        return new InstallSourceInfo(self, null, self, self);
    }

    @Override
    public ActivityInfo getActivityInfo(ComponentName component, int flags) throws NameNotFoundException {
        if(component != null && apk.manifest.packageName.equals(component.getPackageName())) {
            return buildActivityInfo(component.getClassName());
        }
        return super.getActivityInfo(component, flags);
    }

    @Override
    public ActivityInfo getActivityInfo(ComponentName component, ComponentInfoFlags flags) throws NameNotFoundException {
        return getActivityInfo(component, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public ActivityInfo getReceiverInfo(ComponentName component, int flags) throws NameNotFoundException {
        if(component != null && apk.manifest.packageName.equals(component.getPackageName())) {
            return buildActivityInfo(component.getClassName());
        }
        return super.getReceiverInfo(component, flags);
    }

    @Override
    public ActivityInfo getReceiverInfo(ComponentName component, ComponentInfoFlags flags) throws NameNotFoundException {
        return getReceiverInfo(component, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public ProviderInfo getProviderInfo(ComponentName component, int flags) throws NameNotFoundException {
        if(component != null && apk.manifest.packageName.equals(component.getPackageName())) {
            return buildProviderInfo(component.getClassName());
        }
        return super.getProviderInfo(component, flags);
    }

    @Override
    public synchronized PackageInstaller getPackageInstaller() {
        if(packageInstaller == null) {
            packageInstaller = runtime.getPackageInstaller().createPackageInstaller(apk.manifest.packageName);
        }
        return packageInstaller;
    }

    @Override
    public ProviderInfo getProviderInfo(ComponentName component, ComponentInfoFlags flags) throws NameNotFoundException {
        return getProviderInfo(component, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public ServiceInfo getServiceInfo(ComponentName component, int flags) throws NameNotFoundException {
        if(component != null && apk.manifest.packageName.equals(component.getPackageName())
                && apk.manifest.services.contains(component.getClassName())) {
            return buildServiceInfo(component.getClassName());
        }
        return super.getServiceInfo(component, flags);
    }

    @Override
    public ServiceInfo getServiceInfo(ComponentName component, ComponentInfoFlags flags) throws NameNotFoundException {
        return getServiceInfo(component, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public int checkPermission(String permName, String packageName) {
        return PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public String[] getPackagesForUid(int uid) {
        return new String[] {apk.manifest.packageName};
    }

    @Override
    public String getNameForUid(int uid) {
        return apk.manifest.packageName;
    }

    @Override
    public int getPackageUid(String packageName, int flags) throws NameNotFoundException {
        if(apk.manifest.packageName.equals(packageName)) {
            return appInfo.uid;
        }
        throw new NameNotFoundException(packageName);
    }

    @Override
    public int getPackageUid(String packageName, PackageInfoFlags flags) throws NameNotFoundException {
        return getPackageUid(packageName, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public ResolveInfo resolveActivity(Intent intent, int flags) {
        ResolveInfo match = resolveLocalActivity(intent);
        if(match != null) {
            return match;
        }
        ResolveInfo installer = resolveInstallerActivity(intent);
        if(installer != null) {
            return installer;
        }
        ResolveInfo installed = resolveInstalledAppActivity(intent);
        if(installed != null) {
            return installed;
        }
        ResolveInfo picker = resolvePickerActivity(intent);
        if(picker != null) {
            return picker;
        }
        try {
            return super.resolveActivity(intent, flags);
        } catch(Exception e) {
            return null;
        }
    }

    @Override
    public ResolveInfo resolveActivity(Intent intent, ResolveInfoFlags flags) {
        return resolveActivity(intent, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public ResolveInfo resolveService(Intent intent, int flags) {
        List<ResolveInfo> matches = queryLocalServices(intent);
        if(!matches.isEmpty()) {
            return matches.get(0);
        }
        return null;
    }

    @Override
    public ResolveInfo resolveService(Intent intent, ResolveInfoFlags flags) {
        return resolveService(intent, flags != null ? (int) flags.getValue() : 0);
    }

    @Override
    public List<ResolveInfo> queryIntentServices(Intent intent, int flags) {
        return queryLocalServices(intent);
    }

    @Override
    public List<ResolveInfo> queryIntentServices(Intent intent, ResolveInfoFlags flags) {
        return queryLocalServices(intent);
    }

    @Override
    public List<ResolveInfo> queryIntentActivities(Intent intent, int flags) {
        ResolveInfo match = resolveLocalActivity(intent);
        if(match != null) {
            return Collections.singletonList(match);
        }
        ResolveInfo installer = resolveInstallerActivity(intent);
        if(installer != null) {
            return Collections.singletonList(installer);
        }
        ResolveInfo installed = resolveInstalledAppActivity(intent);
        if(installed != null) {
            return Collections.singletonList(installed);
        }
        ResolveInfo picker = resolvePickerActivity(intent);
        if(picker != null) {
            return Collections.singletonList(picker);
        }
        return Collections.emptyList();
    }

    @Override
    public List<ResolveInfo> queryIntentActivities(Intent intent, ResolveInfoFlags flags) {
        return queryIntentActivities(intent, flags != null ? (int) flags.getValue() : 0);
    }

    private List<ResolveInfo> queryLocalServices(Intent intent) {
        if(intent == null) {
            return Collections.emptyList();
        }
        ComponentName comp = intent.getComponent();
        String pkg = comp != null ? comp.getPackageName() : intent.getPackage();
        String action = intent.getAction();
        if(pkg != null && !apk.manifest.packageName.equals(pkg)) {
            return Collections.emptyList();
        }
        if(comp != null && comp.getClassName() != null) {
            String cls = comp.getClassName();
            if(!apk.manifest.services.contains(cls)) {
                return Collections.emptyList();
            }
            if(action != null) {
                Set<String> acts = apk.manifest.serviceActions.get(cls);
                if(acts == null || !acts.contains(action)) {
                    return Collections.emptyList();
                }
            }
            ResolveInfo info = new ResolveInfo();
            info.serviceInfo = buildServiceInfo(cls);
            return Collections.singletonList(info);
        }
        if(action != null) {
            List<ResolveInfo> matches = new ArrayList<>();
            for(Map.Entry<String, Set<String>> entry : apk.manifest.serviceActions.entrySet()) {
                if(entry.getValue().contains(action)) {
                    ResolveInfo info = new ResolveInfo();
                    info.serviceInfo = buildServiceInfo(entry.getKey());
                    matches.add(info);
                }
            }
            return matches;
        }
        return Collections.emptyList();
    }

    private ResolveInfo resolveLocalActivity(Intent intent) {
        if(intent == null) {
            return null;
        }
        ComponentName comp = intent.getComponent();
        String pkg = comp != null ? comp.getPackageName() : intent.getPackage();
        String cls = comp != null ? comp.getClassName() : null;
        if(cls == null && Intent.ACTION_MAIN.equals(intent.getAction())
                && (pkg == null || apk.manifest.packageName.equals(pkg))) {
            cls = apk.manifest.launcherActivity;
            pkg = apk.manifest.packageName;
        }
        if(pkg == null || !apk.manifest.packageName.equals(pkg) || cls == null) {
            return null;
        }
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = buildActivityInfo(cls);
        return info;
    }

    private ResolveInfo resolveInstallerActivity(Intent intent) {
        if(intent == null) {
            return null;
        }
        String action = intent.getAction();
        boolean isInstall = Intent.ACTION_INSTALL_PACKAGE.equals(action);
        if(!isInstall && Intent.ACTION_VIEW.equals(action)) {
            String type = intent.getType();
            if("application/vnd.android.package-archive".equalsIgnoreCase(type)) {
                isInstall = true;
            } else if(intent.getData() != null
                    && intent.getData().toString().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                isInstall = true;
            }
        }
        if(!isInstall) {
            return null;
        }
        ResolveInfo info = new ResolveInfo();
        ActivityInfo ai = new ActivityInfo();
        ai.packageName = "com.android.packageinstaller";
        ai.name = "com.android.packageinstaller.InstallStart";
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = ai.packageName;
        ai.applicationInfo = app;
        ai.exported = true;
        ai.enabled = true;
        info.activityInfo = ai;
        return info;
    }

    private ResolveInfo resolveInstalledAppActivity(Intent intent) {
        if(intent == null) {
            return null;
        }
        ComponentName comp = intent.getComponent();
        String pkg = comp != null ? comp.getPackageName() : intent.getPackage();
        if(pkg == null || pkg.isEmpty() || apk.manifest.packageName.equals(pkg)) {
            return null;
        }
        InstalledRecord rec = findInstalledRecord(pkg);
        if(rec == null) {
            return null;
        }
        String cls = comp != null && comp.getClassName() != null
            ? comp.getClassName()
            : rec.launcherActivity;
        if(cls == null || cls.isEmpty()) {
            return null;
        }
        ResolveInfo info = new ResolveInfo();
        ActivityInfo ai = new ActivityInfo();
        ai.packageName = pkg;
        ai.name = cls;
        ai.applicationInfo = rec.appInfo;
        ai.nonLocalizedLabel = rec.label;
        ai.exported = true;
        ai.enabled = true;
        info.activityInfo = ai;
        return info;
    }

    private ResolveInfo resolvePickerActivity(Intent intent) {
        if(intent == null) {
            return null;
        }
        Intent target = intent;
        if(Intent.ACTION_CHOOSER.equals(target.getAction())) {
            Intent wrapped = target.getParcelableExtra(Intent.EXTRA_INTENT);
            if(wrapped == null) {
                return null;
            }
            target = wrapped;
        }
        String action = target.getAction();
        boolean isPicker = Intent.ACTION_GET_CONTENT.equals(action)
            || Intent.ACTION_OPEN_DOCUMENT.equals(action)
            || Intent.ACTION_PICK.equals(action)
            || "android.provider.action.PICK_IMAGES".equals(action)
            || "androidx.activity.result.contract.action.PICK_IMAGES".equals(action);
        if(!isPicker) {
            return null;
        }
        ResolveInfo info = new ResolveInfo();
        ActivityInfo ai = new ActivityInfo();
        ai.packageName = "com.android.documentsui";
        ai.name = "com.android.documentsui.picker.PickActivity";
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = ai.packageName;
        ai.applicationInfo = app;
        ai.exported = true;
        ai.enabled = true;
        info.activityInfo = ai;
        return info;
    }

    private PackageInfo buildPackageInfo() {
        PackageInfo info = new PackageInfo();
        info.packageName = apk.manifest.packageName;
        info.versionName = apk.manifest.versionName;
        info.versionCode = apk.manifest.versionCode;
        info.setLongVersionCode(apk.manifest.versionCode);
        info.applicationInfo = appInfo;
        ActivityInfo[] acts = new ActivityInfo[apk.manifest.activities.size()];
        for(int i = 0; i < apk.manifest.activities.size(); i++) {
            acts[i] = buildActivityInfo(apk.manifest.activities.get(i));
        }
        info.activities = acts;
        ServiceInfo[] svcs = new ServiceInfo[apk.manifest.services.size()];
        for(int i = 0; i < apk.manifest.services.size(); i++) {
            svcs[i] = buildServiceInfo(apk.manifest.services.get(i));
        }
        info.services = svcs;
        ProviderInfo[] provs = new ProviderInfo[apk.manifest.providers.size()];
        for(int i = 0; i < apk.manifest.providers.size(); i++) {
            provs[i] = buildProviderInfo(apk.manifest.providers.get(i));
        }
        info.providers = provs;
        info.requestedPermissions = apk.manifest.permissions.toArray(new String[0]);
        info.signatures = resolveApkSignatures();
        info.signingInfo = buildDefaultSigningInfo(info.signatures);
        return info;
    }

    private synchronized Signature[] resolveApkSignatures() {
        if(cachedApkSignatures != null) {
            return cachedApkSignatures;
        }
        cachedApkSignatures = extractApkSignatures(apk.apkFile);
        return cachedApkSignatures;
    }

    private static Signature[] extractApkSignatures(File apkFile) {
        List<Signature> out = new ArrayList<>();
        if(apkFile != null && apkFile.isFile()) {
            try(ZipFile zf = new ZipFile(apkFile)) {
                CertificateFactory cf = CertificateFactory.getInstance("X.509");
                Enumeration<? extends ZipEntry> entries = zf.entries();
                while(entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if(entry.isDirectory()) {
                        continue;
                    }
                    String upper = entry.getName().toUpperCase(Locale.ROOT);
                    if(!upper.startsWith("META-INF/") || !(upper.endsWith(".RSA")
                            || upper.endsWith(".DSA") || upper.endsWith(".EC"))) {
                        continue;
                    }
                    try(InputStream in = zf.getInputStream(entry)) {
                        byte[] raw = in.readAllBytes();
                        Collection<? extends Certificate> certs =
                            cf.generateCertificates(new ByteArrayInputStream(raw));
                        for(Certificate c : certs) {
                            out.add(new Signature(c.getEncoded()));
                        }
                    } catch(Throwable ignored) {
                    }
                }
            } catch(Throwable ignored) {
            }
        }
        if(out.isEmpty()) {
            out.add(FALLBACK_SIGNATURE);
        }
        return out.toArray(new Signature[0]);
    }

    private static SigningInfo buildDefaultSigningInfo(Signature[] sigs) {
        List<Signature> list = (sigs != null && sigs.length > 0)
            ? Arrays.asList(sigs)
            : Collections.singletonList(FALLBACK_SIGNATURE);
        return new SigningInfo(SigningInfo.VERSION_SIGNING_BLOCK_V2, list, Collections.emptyList(), list);
    }

    ProviderInfo buildProviderInfo(String className) {
        ManifestInfo.ProviderInfo mp = apk.manifest.getProviderInfo(className);
        if(mp != null) {
            return buildProviderInfo(mp);
        }
        ProviderInfo info = new ProviderInfo();
        info.packageName = apk.manifest.packageName;
        info.name = className;
        info.applicationInfo = appInfo;
        info.metaData = new Bundle();
        info.enabled = true;
        return info;
    }

    ProviderInfo buildProviderInfo(ManifestInfo.ProviderInfo mp) {
        ProviderInfo info = new ProviderInfo();
        info.packageName = apk.manifest.packageName;
        info.name = mp != null ? mp.name : null;
        info.applicationInfo = appInfo;
        info.enabled = mp != null ? mp.enabled : true;
        info.exported = mp != null && mp.exported;
        info.grantUriPermissions = mp != null && mp.grantUriPermissions;
        info.authority = mp != null ? mp.authorities : null;
        info.initOrder = mp != null ? mp.initOrder : 0;
        info.metaData = new Bundle();
        if(mp != null && !mp.metaData.isEmpty()) {
            for(Map.Entry<String, Object> entry : mp.metaData.entrySet()) {
                Object v = entry.getValue();
                if(v instanceof String s) {
                    info.metaData.putString(entry.getKey(), s);
                } else if(v instanceof Integer n) {
                    info.metaData.putInt(entry.getKey(), n);
                } else if(v instanceof Boolean b) {
                    info.metaData.putBoolean(entry.getKey(), b);
                } else if(v instanceof Float f) {
                    info.metaData.putFloat(entry.getKey(), f);
                }
            }
        }
        return info;
    }

    private ServiceInfo buildServiceInfo(String className) {
        ServiceInfo info = new ServiceInfo();
        info.packageName = apk.manifest.packageName;
        info.name = className;
        info.applicationInfo = appInfo;
        info.exported = true;
        info.enabled = true;
        info.metaData = new Bundle();
        return info;
    }

    ActivityInfo buildActivityInfo(String className) {
        ActivityInfo info = new ActivityInfo();
        info.packageName = apk.manifest.packageName;
        info.name = className;
        info.applicationInfo = appInfo;
        info.metaData = new Bundle();
        ManifestInfo.ActivityInfo mInfo = apk.manifest.getActivityInfo(className);
        if(mInfo != null) {
            info.theme = mInfo.themeResId != 0 ? mInfo.themeResId : apk.manifest.themeResId;
            if(mInfo.label != null) {
                info.nonLocalizedLabel = mInfo.label;
            }
        } else {
            info.theme = apk.manifest.themeResId;
        }
        return info;
    }

    @Override
    public Property getProperty(String propertyName, String packageName) throws NameNotFoundException {
        throw new NameNotFoundException(propertyName);
    }

    @Override
    public Property getProperty(String propertyName, ComponentName component) throws NameNotFoundException {
        throw new NameNotFoundException(propertyName);
    }

    @Override
    public Property getPropertyAsUser(String propertyName, String packageName, String className, int userId)
            throws NameNotFoundException {
        throw new NameNotFoundException(propertyName);
    }

    @Override
    public List<Property> queryApplicationProperty(String propertyName) {
        return Collections.emptyList();
    }

    @Override
    public List<Property> queryActivityProperty(String propertyName) {
        return Collections.emptyList();
    }

    @Override
    public List<Property> queryProviderProperty(String propertyName) {
        return Collections.emptyList();
    }

    @Override
    public List<Property> queryReceiverProperty(String propertyName) {
        return Collections.emptyList();
    }

    @Override
    public List<Property> queryServiceProperty(String propertyName) {
        return Collections.emptyList();
    }
}
