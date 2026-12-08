package mapk.layoutlib;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentSender;
import android.content.pm.IPackageInstaller;
import android.content.pm.IPackageInstallerCallback;
import android.content.pm.IPackageInstallerSession;
import android.content.pm.PackageInstaller;
import android.content.pm.ParceledListSlice;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import mapk.apk.ApkPackage;
import mapk.runtime.AppIconLoader;
import mapk.runtime.AppInstaller;
import mapk.runtime.MacSystemBridge;

final class DroidPackageInstaller {
    private static final class SessionState {
        final int sessionId;
        final String installerPackageName;
        final PackageInstaller.SessionParams params;
        final File stageDir;
        final Map<String, File> writtenFiles = Collections.synchronizedMap(new LinkedHashMap<>());
        final long createdMillis = System.currentTimeMillis();
        volatile long updatedMillis = createdMillis;
        volatile float progress;
        volatile boolean sealed;
        volatile boolean preapproved;
        volatile boolean preapprovalRequested;
        volatile boolean abandoned;
        volatile String appLabel;
        volatile String appPackageName;
        volatile Bitmap appIcon;

        SessionState(int sessionId, String installerPackageName,
                PackageInstaller.SessionParams params, File stageDir) {
            this.sessionId = sessionId;
            this.installerPackageName = installerPackageName;
            this.params = params;
            this.stageDir = stageDir;
            if(params != null) {
                this.appPackageName = params.appPackageName;
                this.appLabel = params.appLabel;
                this.appIcon = params.appIcon;
            }
        }
    }

    private static final class SessionParcelFileDescriptor extends ParcelFileDescriptor {
        private final RandomAccessFile raf;
        private final File backingFile;
        private final FileDescriptor fd;

        SessionParcelFileDescriptor(RandomAccessFile raf, File backingFile) throws IOException {
            //pass null wrapper to bypass ART-only FileDescriptor.getOwnerId$
            super((ParcelFileDescriptor) null);
            this.raf = raf;
            this.backingFile = backingFile;
            this.fd = raf.getFD();
            PosixParcelFileDescriptor.registerFile(this.fd, backingFile);
        }

        @Override
        public FileDescriptor getFileDescriptor() {
            return fd;
        }

        @Override
        public long getStatSize() {
            return backingFile.isFile() ? backingFile.length() : -1L;
        }

        @Override
        public boolean canDetectErrors() {
            return false;
        }

        @Override
        public void checkError() {
        }

        @Override
        public void close() throws IOException {
            raf.close();
        }
    }

    private final LayoutlibRuntime runtime;
    private final ApkPackage hostApk;
    private final File stagingRoot;
    private final AtomicInteger nextSessionId = new AtomicInteger(1);
    private final ConcurrentHashMap<Integer, SessionState> sessions = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<IPackageInstallerCallback> callbacks = new CopyOnWriteArrayList<>();
    private final ExecutorService installExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mapk-pkg-installer");
        t.setDaemon(true);
        return t;
    });

    DroidPackageInstaller(LayoutlibRuntime runtime, ApkPackage hostApk) {
        this.runtime = runtime;
        this.hostApk = hostApk;
        this.stagingRoot = new File(System.getProperty("user.home"), ".mapk/cache/installer-sessions");
    }

    PackageInstaller createPackageInstaller(String installerPackage) {
        try {
            Object proxy = ActivityBootstrap.createDefaultProxy(IPackageInstaller.class, (method, args) -> {
                String m = method.getName();
                if("createSession".equals(m)) {
                    PackageInstaller.SessionParams params = args != null && args.length > 0
                        && args[0] instanceof PackageInstaller.SessionParams sp ? sp : null;
                    String instPkg = args != null && args.length > 1 && args[1] instanceof String s
                        ? s : installerPackage;
                    return createSession(params, instPkg);
                }
                if("openSession".equals(m)) {
                    int id = args != null && args.length > 0 && args[0] instanceof Integer n ? n : -1;
                    return openSession(id);
                }
                if("getSessionInfo".equals(m)) {
                    int id = args != null && args.length > 0 && args[0] instanceof Integer n ? n : -1;
                    SessionState st = sessions.get(id);
                    return st != null ? toSessionInfo(st) : null;
                }
                if("getAllSessions".equals(m)) {
                    return new ParceledListSlice<>(collectSessionInfos(null));
                }
                if("getMySessions".equals(m)) {
                    String pkg = args != null && args.length > 0 && args[0] instanceof String s ? s : null;
                    return new ParceledListSlice<>(collectSessionInfos(pkg));
                }
                if("getStagedSessions".equals(m)) {
                    return ParceledListSlice.emptyList();
                }
                if("updateSessionAppIcon".equals(m)) {
                    int id = args != null && args.length > 0 && args[0] instanceof Integer n ? n : -1;
                    Bitmap icon = args != null && args.length > 1 && args[1] instanceof Bitmap b ? b : null;
                    SessionState st = sessions.get(id);
                    if(st != null) {
                        st.appIcon = icon;
                        st.updatedMillis = System.currentTimeMillis();
                        notifyBadgingChanged(id);
                    }
                    return null;
                }
                if("updateSessionAppLabel".equals(m)) {
                    int id = args != null && args.length > 0 && args[0] instanceof Integer n ? n : -1;
                    String lbl = args != null && args.length > 1 && args[1] instanceof String s ? s : null;
                    SessionState st = sessions.get(id);
                    if(st != null) {
                        st.appLabel = lbl;
                        st.updatedMillis = System.currentTimeMillis();
                        notifyBadgingChanged(id);
                    }
                    return null;
                }
                if("abandonSession".equals(m)) {
                    int id = args != null && args.length > 0 && args[0] instanceof Integer n ? n : -1;
                    abandonSession(id);
                    return null;
                }
                if("registerCallback".equals(m)) {
                    if(args != null && args.length > 0 && args[0] instanceof IPackageInstallerCallback cb) {
                        callbacks.addIfAbsent(cb);
                    }
                    return null;
                }
                if("unregisterCallback".equals(m)) {
                    if(args != null && args.length > 0 && args[0] instanceof IPackageInstallerCallback cb) {
                        callbacks.remove(cb);
                    }
                    return null;
                }
                return null;
            });
            Constructor<PackageInstaller> ctor = PackageInstaller.class.getDeclaredConstructor(
                IPackageInstaller.class, String.class, String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(proxy, installerPackage, null, 0);
        } catch(Throwable t) {
            throw new RuntimeException("Failed creating PackageInstaller", t);
        }
    }

    private int createSession(PackageInstaller.SessionParams params, String installerPackage) {
        int id = nextSessionId.getAndIncrement();
        File stageDir = new File(stagingRoot, "session-" + id + "-" + System.currentTimeMillis());
        if(!stageDir.exists() && !stageDir.mkdirs()) {
            throw new IllegalStateException("Failed creating session staging dir: " + stageDir);
        }
        String pkg = (installerPackage != null && !installerPackage.isEmpty())
            ? installerPackage
            : hostApk.manifest.packageName;
        SessionState st = new SessionState(id, pkg, params, stageDir);
        sessions.put(id, st);
        notifySessionCreated(id);
        return id;
    }

    private IPackageInstallerSession openSession(int sessionId) {
        SessionState st = sessions.get(sessionId);
        if(st == null || st.abandoned) {
            throw new SecurityException("Invalid install session " + sessionId);
        }
        return createSessionProxy(st);
    }

    private IPackageInstallerSession createSessionProxy(SessionState state) {
        return (IPackageInstallerSession) ActivityBootstrap.createDefaultProxy(
            IPackageInstallerSession.class, (method, args) -> {
                String m = method.getName();
                if("setClientProgress".equals(m)) {
                    float p = args != null && args.length > 0 && args[0] instanceof Float f ? f : 0.0f;
                    state.progress = clampProgress(p);
                    state.updatedMillis = System.currentTimeMillis();
                    notifyProgressChanged(state.sessionId, state.progress);
                    return null;
                }
                if("addClientProgress".equals(m)) {
                    float delta = args != null && args.length > 0 && args[0] instanceof Float f ? f : 0.0f;
                    state.progress = clampProgress(state.progress + delta);
                    state.updatedMillis = System.currentTimeMillis();
                    notifyProgressChanged(state.sessionId, state.progress);
                    return null;
                }
                if("openWrite".equals(m)) {
                    String name = args != null && args.length > 0 && args[0] instanceof String s ? s : "base.apk";
                    long offset = args != null && args.length > 1 && args[1] instanceof Long l ? l : 0L;
                    return openSessionWrite(state, name, offset);
                }
                if("openRead".equals(m)) {
                    String name = args != null && args.length > 0 && args[0] instanceof String s ? s : "base.apk";
                    return openSessionRead(state, name);
                }
                if("write".equals(m)) {
                    String name = args != null && args.length > 0 && args[0] instanceof String s ? s : "base.apk";
                    long offset = args != null && args.length > 1 && args[1] instanceof Long l ? l : 0L;
                    long length = args != null && args.length > 2 && args[2] instanceof Long l ? l : -1L;
                    ParcelFileDescriptor pfd = args != null && args.length > 3 && args[3] instanceof ParcelFileDescriptor p
                        ? p : null;
                    writeFromPfd(state, name, offset, length, pfd);
                    return null;
                }
                if("getNames".equals(m)) {
                    synchronized(state.writtenFiles) {
                        return state.writtenFiles.keySet().toArray(new String[0]);
                    }
                }
                if("removeSplit".equals(m)) {
                    String name = sanitizeEntryName(args != null && args.length > 0 && args[0] instanceof String s ? s : "");
                    File removed = state.writtenFiles.remove(name);
                    if(removed != null && removed.exists()) {
                        removed.delete();
                    }
                    return null;
                }
                if("requestUserPreapproval".equals(m)) {
                    PackageInstaller.PreapprovalDetails details = args != null && args.length > 0
                        && args[0] instanceof PackageInstaller.PreapprovalDetails d ? d : null;
                    IntentSender receiver = args != null && args.length > 1 && args[1] instanceof IntentSender is
                        ? is : null;
                    handlePreapproval(state, details, receiver);
                    return null;
                }
                if("commit".equals(m)) {
                    IntentSender receiver = args != null && args.length > 0 && args[0] instanceof IntentSender is
                        ? is : null;
                    commitSession(state, receiver);
                    return null;
                }
                if("abandon".equals(m)) {
                    abandonSession(state.sessionId);
                    return null;
                }
                if("seal".equals(m)) {
                    state.sealed = true;
                    state.updatedMillis = System.currentTimeMillis();
                    return null;
                }
                if("close".equals(m)) {
                    return null;
                }
                if("isMultiPackage".equals(m)) {
                    return state.params != null && state.params.isMultiPackage;
                }
                if("isStaged".equals(m)) {
                    return state.params != null && state.params.isStaged;
                }
                if("getParentSessionId".equals(m)) {
                    return PackageInstaller.SessionInfo.INVALID_ID;
                }
                if("getChildSessionIds".equals(m)) {
                    return new int[0];
                }
                return null;
            });
    }

    private ParcelFileDescriptor openSessionWrite(SessionState state, String rawName, long offsetBytes) {
        String name = sanitizeEntryName(rawName);
        if(!state.stageDir.exists()) {
            state.stageDir.mkdirs();
        }
        File target = new File(state.stageDir, name);
        state.writtenFiles.put(name, target);
        try {
            RandomAccessFile raf = new RandomAccessFile(target, "rw");
            if(offsetBytes <= 0L) {
                raf.setLength(0L);
            } else {
                raf.seek(offsetBytes);
            }
            return new SessionParcelFileDescriptor(raf, target);
        } catch(IOException e) {
            throw new IllegalStateException("Failed opening session write for " + name + ": " + e.getMessage(), e);
        }
    }

    private ParcelFileDescriptor openSessionRead(SessionState state, String rawName) {
        String name = sanitizeEntryName(rawName);
        File target = state.writtenFiles.get(name);
        if(target == null || !target.isFile()) {
            throw new SecurityException("Missing session file: " + name);
        }
        try {
            RandomAccessFile raf = new RandomAccessFile(target, "r");
            return new SessionParcelFileDescriptor(raf, target);
        } catch(IOException e) {
            throw new IllegalStateException("Failed opening session read for " + name + ": " + e.getMessage(), e);
        }
    }

    private void writeFromPfd(SessionState state, String rawName, long offsetBytes, long lengthBytes,
            ParcelFileDescriptor srcPfd) {
        if(srcPfd == null) {
            return;
        }
        String name = sanitizeEntryName(rawName);
        if(!state.stageDir.exists()) {
            state.stageDir.mkdirs();
        }
        File target = new File(state.stageDir, name);
        state.writtenFiles.put(name, target);
        try(InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(srcPfd);
                RandomAccessFile raf = new RandomAccessFile(target, "rw")) {
            if(offsetBytes <= 0L) {
                raf.setLength(0L);
            } else {
                raf.seek(offsetBytes);
            }
            byte[] buf = new byte[64 * 1024];
            long remaining = lengthBytes > 0L ? lengthBytes : Long.MAX_VALUE;
            while(remaining > 0L) {
                int toRead = (int) Math.min(buf.length, remaining);
                int read = in.read(buf, 0, toRead);
                if(read < 0) {
                    break;
                }
                raf.write(buf, 0, read);
                if(lengthBytes > 0L) {
                    remaining -= read;
                }
            }
        } catch(IOException e) {
            throw new IllegalStateException("Failed writing session data: " + e.getMessage(), e);
        }
    }

    private void handlePreapproval(SessionState state, PackageInstaller.PreapprovalDetails details,
            IntentSender statusReceiver) {
        state.preapprovalRequested = true;
        state.updatedMillis = System.currentTimeMillis();
        String pkg = details != null && details.getPackageName() != null
            ? details.getPackageName()
            : state.appPackageName;
        String label = details != null && details.getLabel() != null
            ? details.getLabel().toString()
            : state.appLabel;
        Bitmap icon = details != null && details.getIcon() != null ? details.getIcon() : state.appIcon;
        if(pkg != null && !pkg.isEmpty()) {
            state.appPackageName = pkg;
        }
        if(label != null && !label.isEmpty()) {
            state.appLabel = label;
        }
        if(icon != null) {
            state.appIcon = icon;
        }

        String displayName = (label != null && !label.isEmpty())
            ? label
            : (pkg != null && !pkg.isEmpty() ? pkg : "this app");
        boolean isUpdate = isPackageInstalled(pkg);
        String storeName = getStoreDisplayName();
        String targetDesc = resolveInstallTargetLabel();
        String title = (isUpdate ? "Update \"" : "Install \"") + displayName + "\"?";
        String pkgLine = (pkg != null && !pkg.isEmpty()) ? (" (" + pkg + ")") : "";
        String message = storeName + " wants to " + (isUpdate ? "update " : "install ")
            + displayName + pkgLine + " into " + targetDesc + ".";
        byte[] iconPng = bitmapToPngBytes(icon);

        MacSystemBridge.showConfirmDialog(
            title,
            message,
            isUpdate ? "Update" : "Install",
            "Cancel",
            iconPng
        ).thenAccept(approved -> {
            Intent fillIn = new Intent();
            fillIn.putExtra(PackageInstaller.EXTRA_SESSION_ID, state.sessionId);
            if(pkg != null) {
                fillIn.putExtra(PackageInstaller.EXTRA_PACKAGE_NAME, pkg);
            }
            fillIn.putExtra(PackageInstaller.EXTRA_PRE_APPROVAL, true);
            if(Boolean.TRUE.equals(approved)) {
                state.preapproved = true;
                fillIn.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS);
                fillIn.putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "Pre-approved");
            } else {
                fillIn.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED);
                fillIn.putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, "User cancelled installation");
            }
            deliverStatusIntent(statusReceiver, fillIn);
        });
    }

    private void commitSession(SessionState state, IntentSender statusReceiver) {
        state.sealed = true;
        state.updatedMillis = System.currentTimeMillis();
        installExecutor.execute(() -> {
            try {
                List<File> apkFiles = new ArrayList<>();
                synchronized(state.writtenFiles) {
                    for(File f : state.writtenFiles.values()) {
                        if(f != null && f.isFile() && f.length() > 0L) {
                            apkFiles.add(f);
                        }
                    }
                }
                if(apkFiles.size() < 1) {
                    sendStatus(statusReceiver, state.sessionId, state.appPackageName,
                        PackageInstaller.STATUS_FAILURE_INVALID, "No APK data written to session");
                    notifySessionFinished(state.sessionId, false);
                    return;
                }
                if(apkFiles.size() > 1) {
                    sendStatus(statusReceiver, state.sessionId, state.appPackageName,
                        PackageInstaller.STATUS_FAILURE_INVALID, "Split APK installs are not yet supported by mAPK");
                    notifySessionFinished(state.sessionId, false);
                    return;
                }
                executeInstall(
                    apkFiles.get(0),
                    state.preapproved,
                    state.appLabel,
                    state.appIcon,
                    statusReceiver,
                    state.sessionId,
                    null,
                    -1
                );
            } finally {
                sessions.remove(state.sessionId);
                deleteRecursively(state.stageDir);
            }
        });
    }

    void installFromIntent(Activity caller, Intent intent, int requestCode) {
        Uri data = intent != null ? intent.getData() : null;
        if(data == null) {
            deliverCancelResult(caller, requestCode);
            return;
        }
        installExecutor.execute(() -> {
            File tempDir = new File(stagingRoot, "intent-" + System.nanoTime());
            if(!tempDir.exists() && !tempDir.mkdirs()) {
                deliverCancelResult(caller, requestCode);
                return;
            }
            try {
                File stagedApk = stageApkFromUri(data, tempDir);
                if(stagedApk == null || !stagedApk.isFile() || stagedApk.length() < 1L) {
                    deliverCancelResult(caller, requestCode);
                    return;
                }
                executeInstall(stagedApk, false, null, null, null, -1, caller, requestCode);
            } catch(Throwable t) {
                System.err.println("[PackageInstaller] Failed staging intent APK " + data + ": " + t.getMessage());
                deliverCancelResult(caller, requestCode);
            } finally {
                deleteRecursively(tempDir);
            }
        });
    }

    private File stageApkFromUri(Uri uri, File tempDir) throws IOException {
        File out = new File(tempDir, "app.apk");
        if("file".equalsIgnoreCase(uri.getScheme())) {
            String path = uri.getPath();
            if(path == null || path.isEmpty()) {
                throw new FileNotFoundException("Empty file URI: " + uri);
            }
            File src = new File(path);
            if(!src.isFile()) {
                throw new FileNotFoundException("APK file not found: " + src);
            }
            Files.copy(src.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return out;
        }
        DroidBridgeContext ctx = runtime.getAppContext();
        if(ctx == null) {
            throw new IOException("Runtime context unavailable");
        }
        try(InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if(in == null) {
                throw new FileNotFoundException("Unable to open APK stream: " + uri);
            }
            Files.copy(in, out.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return out;
        }
    }

    private void executeInstall(File apkFile, boolean alreadyApproved, String fallbackLabel, Bitmap fallbackIcon,
            IntentSender statusReceiver, int sessionId, Activity resultCaller, int requestCode) {
        String pkgName = null;
        try {
            String displayName = fallbackLabel;
            String versionName = null;
            byte[] iconPng = null;
            try(ApkPackage parsed = ApkPackage.open(apkFile)) {
                pkgName = parsed.manifest.packageName;
                if(parsed.manifest.label != null && !parsed.manifest.label.isEmpty()) {
                    displayName = parsed.manifest.label;
                }
                versionName = parsed.manifest.versionName;
                AppIconLoader.LoadedIcon loaded = AppIconLoader.loadAppIcon(parsed);
                if(loaded != null && loaded.image != null) {
                    iconPng = bufferedImageToPngBytes(loaded.image);
                }
            }
            if(displayName == null || displayName.isEmpty()) {
                displayName = pkgName != null && !pkgName.isEmpty() ? pkgName : "App";
            }
            if(iconPng == null && fallbackIcon != null) {
                iconPng = bitmapToPngBytes(fallbackIcon);
            }

            boolean isUpdate = isPackageInstalled(pkgName);
            if(!alreadyApproved) {
                String storeName = getStoreDisplayName();
                String targetDesc = resolveInstallTargetLabel();
                String title = (isUpdate ? "Update \"" : "Install \"") + displayName + "\"?";
                String verPart = (versionName != null && !versionName.isEmpty()) ? (" v" + versionName) : "";
                String pkgPart = (pkgName != null && !pkgName.isEmpty()) ? (" (" + pkgName + ")") : "";
                String message = storeName + " wants to " + (isUpdate ? "update " : "install ")
                    + displayName + verPart + pkgPart + " into " + targetDesc + ".";

                Boolean approved = MacSystemBridge.showConfirmDialog(
                    title,
                    message,
                    isUpdate ? "Update" : "Install",
                    "Cancel",
                    iconPng
                ).join();
                if(!Boolean.TRUE.equals(approved)) {
                    sendStatus(statusReceiver, sessionId, pkgName,
                        PackageInstaller.STATUS_FAILURE_ABORTED, "User cancelled installation");
                    if(sessionId >= 0) {
                        notifySessionFinished(sessionId, false);
                    }
                    deliverCancelResult(resultCaller, requestCode);
                    return;
                }
            }

            File targetRoot = resolveInstallTargetDir();
            AppInstaller.install(apkFile, LayoutlibMain.resolveProjectRoot(), targetRoot);
            invalidateInstalledCache();

            sendStatus(statusReceiver, sessionId, pkgName, PackageInstaller.STATUS_SUCCESS, "Installed");
            if(sessionId >= 0) {
                notifySessionFinished(sessionId, true);
            }
            deliverOkResult(resultCaller, requestCode);

            if(pkgName != null && !pkgName.isEmpty()) {
                Intent added = new Intent(Intent.ACTION_PACKAGE_ADDED, Uri.fromParts("package", pkgName, null));
                added.putExtra(Intent.EXTRA_REPLACING, isUpdate);
                runtime.sendBroadcast(added);
                if(isUpdate) {
                    Intent replaced = new Intent(Intent.ACTION_PACKAGE_REPLACED,
                        Uri.fromParts("package", pkgName, null));
                    runtime.sendBroadcast(replaced);
                }
            }
        } catch(Throwable t) {
            t.printStackTrace(System.err);
            String msg = t.getMessage() != null && !t.getMessage().isEmpty()
                ? t.getMessage()
                : t.getClass().getSimpleName();
            sendStatus(statusReceiver, sessionId, pkgName, PackageInstaller.STATUS_FAILURE, msg);
            if(sessionId >= 0) {
                notifySessionFinished(sessionId, false);
            }
            deliverCancelResult(resultCaller, requestCode);
        }
    }

    private void abandonSession(int sessionId) {
        SessionState st = sessions.remove(sessionId);
        if(st != null) {
            st.abandoned = true;
            deleteRecursively(st.stageDir);
            notifySessionFinished(sessionId, false);
        }
    }

    private void sendStatus(IntentSender receiver, int sessionId, String pkgName, int status, String message) {
        if(receiver == null) {
            return;
        }
        Intent fillIn = new Intent();
        if(sessionId >= 0) {
            fillIn.putExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId);
        }
        if(pkgName != null && !pkgName.isEmpty()) {
            fillIn.putExtra(PackageInstaller.EXTRA_PACKAGE_NAME, pkgName);
        }
        fillIn.putExtra(PackageInstaller.EXTRA_STATUS, status);
        if(message != null) {
            fillIn.putExtra(PackageInstaller.EXTRA_STATUS_MESSAGE, message);
        }
        deliverStatusIntent(receiver, fillIn);
    }

    private void deliverStatusIntent(IntentSender receiver, Intent fillIn) {
        if(receiver == null) {
            return;
        }
        runtime.dispatchIntentSender(receiver, fillIn);
    }

    private void deliverOkResult(Activity caller, int requestCode) {
        if(caller == null || requestCode < 0) {
            return;
        }
        runtime.postToSession(() -> ActivityBootstrap.deliverActivityResult(
            caller, requestCode, Activity.RESULT_OK, null));
    }

    private void deliverCancelResult(Activity caller, int requestCode) {
        if(caller == null || requestCode < 0) {
            return;
        }
        runtime.postToSession(() -> ActivityBootstrap.deliverActivityResult(
            caller, requestCode, Activity.RESULT_CANCELED, null));
    }

    private boolean isPackageInstalled(String pkg) {
        if(pkg == null || pkg.isEmpty()) {
            return false;
        }
        DroidBridgeContext ctx = runtime.getAppContext();
        return ctx != null && ctx.getDroidPackageManager().isInstalledPackage(pkg);
    }

    private void invalidateInstalledCache() {
        DroidBridgeContext ctx = runtime.getAppContext();
        if(ctx != null) {
            ctx.getDroidPackageManager().invalidateInstalledCache();
        }
    }

    private String getStoreDisplayName() {
        if(hostApk.manifest.label != null && !hostApk.manifest.label.isEmpty()) {
            return hostApk.manifest.label;
        }
        return hostApk.manifest.packageName;
    }

    private static File resolveInstallTargetDir() {
        String overrideDir = System.getProperty("mapk.install.dir");
        if(overrideDir != null && !overrideDir.isEmpty()) {
            return new File(overrideDir);
        }
        return AppInstaller.resolveApplicationsDir();
    }

    private static String resolveInstallTargetLabel() {
        File target = resolveInstallTargetDir();
        String path = target.getAbsolutePath();
        if("/Applications".equals(path)) {
            return "Applications";
        }
        return target.getName();
    }

    private List<PackageInstaller.SessionInfo> collectSessionInfos(String installerFilter) {
        List<PackageInstaller.SessionInfo> list = new ArrayList<>();
        for(SessionState st : sessions.values()) {
            if(st.abandoned) {
                continue;
            }
            if(installerFilter != null && !installerFilter.equals(st.installerPackageName)) {
                continue;
            }
            list.add(toSessionInfo(st));
        }
        return list;
    }

    private static PackageInstaller.SessionInfo toSessionInfo(SessionState st) {
        PackageInstaller.SessionInfo info = new PackageInstaller.SessionInfo();
        info.sessionId = st.sessionId;
        info.userId = 0;
        info.installerPackageName = st.installerPackageName;
        info.appPackageName = st.appPackageName;
        info.appLabel = st.appLabel;
        info.appIcon = st.appIcon;
        info.progress = st.progress;
        info.sealed = st.sealed;
        info.active = !st.sealed;
        info.mode = st.params != null ? st.params.mode : PackageInstaller.SessionParams.MODE_FULL_INSTALL;
        info.sizeBytes = st.params != null ? st.params.sizeBytes : -1L;
        info.createdMillis = st.createdMillis;
        info.updatedMillis = st.updatedMillis;
        info.isPreapprovalRequested = st.preapprovalRequested;
        return info;
    }

    private void notifySessionCreated(int sessionId) {
        for(IPackageInstallerCallback cb : callbacks) {
            try {
                cb.onSessionCreated(sessionId);
            } catch(Throwable ignored) {
            }
        }
    }

    private void notifyBadgingChanged(int sessionId) {
        for(IPackageInstallerCallback cb : callbacks) {
            try {
                cb.onSessionBadgingChanged(sessionId);
            } catch(Throwable ignored) {
            }
        }
    }

    private void notifyProgressChanged(int sessionId, float progress) {
        for(IPackageInstallerCallback cb : callbacks) {
            try {
                cb.onSessionProgressChanged(sessionId, progress);
            } catch(Throwable ignored) {
            }
        }
    }

    private void notifySessionFinished(int sessionId, boolean success) {
        for(IPackageInstallerCallback cb : callbacks) {
            try {
                cb.onSessionFinished(sessionId, success);
            } catch(Throwable ignored) {
            }
        }
    }

    private static float clampProgress(float value) {
        if(Float.isNaN(value) || value < 0.0f) {
            return 0.0f;
        }
        if(value > 1.0f) {
            return 1.0f;
        }
        return value;
    }

    private static String sanitizeEntryName(String raw) {
        if(raw == null) {
            return "base.apk";
        }
        String cleaned = raw.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        if(slash >= 0) {
            cleaned = cleaned.substring(slash + 1);
        }
        cleaned = cleaned.trim();
        if(cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            return "base.apk";
        }
        return cleaned;
    }

    private static byte[] bitmapToPngBytes(Bitmap bitmap) {
        if(bitmap == null) {
            return null;
        }
        try {
            int w = bitmap.getWidth();
            int h = bitmap.getHeight();
            if(w < 1 || h < 1) {
                return null;
            }
            int[] pixels = new int[w * h];
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            img.setRGB(0, 0, w, h, pixels, 0, w);
            return bufferedImageToPngBytes(img);
        } catch(Throwable ignored) {
            return null;
        }
    }

    private static byte[] bufferedImageToPngBytes(BufferedImage img) {
        if(img == null) {
            return null;
        }
        try(ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            ImageIO.write(img, "PNG", baos);
            return baos.toByteArray();
        } catch(IOException ignored) {
            return null;
        }
    }

    private static void deleteRecursively(File target) {
        if(target == null || !target.exists()) {
            return;
        }
        File[] children = target.listFiles();
        if(children != null) {
            for(File child : children) {
                deleteRecursively(child);
            }
        }
        target.delete();
    }
}
