package mapk.layoutlib;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Instrumentation;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ProviderInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.UserHandle;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import com.android.ide.common.rendering.api.RenderParams;
import com.android.ide.common.rendering.api.RenderResources;
import com.android.ide.common.rendering.api.RenderSession;
import com.android.ide.common.rendering.api.Result;
import com.android.ide.common.rendering.api.ViewInfo;
import com.android.layoutlib.bridge.android.BridgeContext;
import com.android.layoutlib.bridge.impl.RenderAction;
import mapk.apk.ApkPackage;
import mapk.apk.DexTranslator;
import mapk.apk.ManifestInfo;
import mapk.runtime.AppIconLoader;
import mapk.runtime.AppInstaller;
import mapk.runtime.MacSystemBridge;
import mapk.runtime.NativeLibLoader;
import java.awt.GraphicsEnvironment;
import java.awt.Taskbar;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

public final class LayoutlibRuntime {
    private static final class ActivityRecord {
        final Activity activity;
        final DroidWindow window;
        final Intent intent;
        final String className;
        final String title;

        ActivityRecord(Activity activity, DroidWindow window, Intent intent, String className, String title) {
            this.activity = activity;
            this.window = window;
            this.intent = intent;
            this.className = className;
            this.title = title;
        }
    }

    private static final class RegisteredReceiver {
        final BroadcastReceiver receiver;
        final IntentFilter filter;

        RegisteredReceiver(BroadcastReceiver receiver, IntentFilter filter) {
            this.receiver = receiver;
            this.filter = filter;
        }
    }

    private final ApkPackage apk;
    private final URLClassLoader appClassLoader;
    private final ZipFile frameworkZip;
    private final ZipFile apkZip;
    private final File dataDir;
    private final RenderSession session;
    private final FrameLayout sessionRoot;
    private final ExecutorService sessionExecutor;
    private final ToastOverlay toastOverlay = new ToastOverlay(this::postToSession);
    private final Instrumentation instrumentation = new DroidInstrumentation();
    private final Deque<ActivityRecord> backStack = new ArrayDeque<>();
    private final Map<String, Service> activeServices = new LinkedHashMap<>();
    private final List<RegisteredReceiver> broadcastReceivers = new CopyOnWriteArrayList<>();
    private final Map<String, ContentProvider> contentProviders = new ConcurrentHashMap<>();
    private final long bootNanos = MessageQueueBridge.getBootNanos();
    private long syntheticTimeNanos = 1_000_000_000L;
    private long secondaryTouchDownMs;
    private boolean hadSecondaryWindows;
    private int serviceStartId = 1;

    private DroidBridgeContext appContext;
    private DroidPackageManager sharedPackageManager;
    private DroidPackageInstaller packageInstaller;
    private Application application;
    private WindowManager windowManager;
    private int widthPx;
    private int heightPx;
    private final float density;
    private volatile boolean darkMode;
    private volatile int hostTitlebarHeightPx = 0;
    private static volatile int activeStatusBarInsetPx = 0;
    private Object defaultContentInsetsListener;
    private boolean capturedDefaultContentInsetsListener;
    private BufferedImage latestFrame;
    private Consumer<BufferedImage> onFrameUpdated;
    private Consumer<String> onTitleUpdated;
    private volatile String lastReportedTitle;
    private Consumer<Boolean> onBackEnabledUpdated;
    private volatile boolean lastReportedBackEnabled;
    private Consumer<Boolean> onEdgeToEdgeUpdated;
    private boolean lastReportedEdgeToEdge;
    private Consumer<Boolean> onResizableUpdated;
    private boolean lastReportedResizable;
    private final AtomicBoolean videoRenderPending = new AtomicBoolean(false);
    private final AtomicBoolean tickPending = new AtomicBoolean(false);
    private volatile long lastVideoRenderMs = 0L;
    private volatile PerfStats.Sink perfSink;
    private boolean trackingInput;
    private int currentInputRenderCount;
    private long currentInputRenderNs;
    private final BufferedImage[] frameBuffers = new BufferedImage[3];
    private int frameBufferIdx;

    private final Object pendingDragLock = new Object();
    private boolean hasPendingDrag;
    private boolean dragTaskQueued;
    private int pendingDragX;
    private int pendingDragY;
    private long pendingDragEnqueueNs;

    private final Object pendingScrollLock = new Object();
    private boolean hasPendingScroll;
    private boolean scrollTaskQueued;
    private int pendingScrollX;
    private int pendingScrollY;
    private double pendingScrollDelta;
    private long pendingScrollEnqueueNs;

    private static List<?> cachedWmgViews;
    private static Method cachedGetVriMethod;
    private static Field cachedVriAttachInfoField;
    private static Field cachedVriWinFrameField;
    private static Field cachedVriWinAttrsField;
    private static Method cachedVriEnsureTouchModeMethod;
    private static Field cachedAttachRendererField;
    private static Field cachedAttachHwAccelField;
    private static Field cachedAttachWinLeftField;
    private static Field cachedAttachWinTopField;
    private static Field cachedAttachHasFocusField;
    private static Field cachedAttachTreeObserverField;
    private static Field cachedVtoFrameCommitListField;
    private static Method cachedVtoCaptureFrameCommitMethod;
    private static Method cachedRendererInvalidateRootMethod;
    private static boolean wmgInitAttempted;

    private LayoutlibRuntime(ApkPackage apk, URLClassLoader appClassLoader,
            ZipFile frameworkZip, ZipFile apkZip, File dataDir,
            RenderSession session, FrameLayout sessionRoot,
            ExecutorService sessionExecutor, int widthPx, int heightPx, float density, boolean darkMode) {
        this.apk = apk;
        this.appClassLoader = appClassLoader;
        this.frameworkZip = frameworkZip;
        this.apkZip = apkZip;
        this.dataDir = dataDir;
        this.session = session;
        this.sessionRoot = sessionRoot;
        this.sessionExecutor = sessionExecutor;
        this.widthPx = widthPx;
        this.heightPx = heightPx;
        this.density = density;
        this.darkMode = darkMode;
        this.lastReportedResizable = apk.manifest.isLauncherResizable();
    }

    private static int[] resolveInitialSize(ApkPackage apk, int widthPx, int heightPx) {
        boolean launcherResizable = apk.manifest.isLauncherResizable();
        int defaultW = apk.manifest.isTvApp ? 960 : (launcherResizable ? 960 : 412);
        int defaultH = apk.manifest.isTvApp ? 540 : (launcherResizable ? 680 : 840);
        int resolvedW = widthPx > 0 ? widthPx : defaultW;
        int resolvedH = heightPx > 0 ? heightPx : defaultH;
        return new int[] {resolvedW, resolvedH};
    }

    public static LayoutlibRuntime create(File apkFile, File runtimeDir, File androidJar,
            int widthPx, int heightPx, float density) throws IOException {
        ApkPackage apk = ApkPackage.open(apkFile);
        int[] wh = resolveInitialSize(apk, widthPx, heightPx);
        boolean initialDark = MacSystemBridge.isDarkMode();
        return createFromOpenApk(apk, apkFile, runtimeDir, androidJar, wh[0], wh[1], density, initialDark);
    }

    private static LayoutlibRuntime createFromOpenApk(ApkPackage apk, File apkFile, File runtimeDir,
            File androidJar, int resolvedW, int resolvedH, float density, boolean initialDark) throws IOException {
        ExecutorService executor = null;
        ZipFile fwZip = null;
        ZipFile apkZip = null;
        try {
            File classesJar = DexTranslator.translateToJar(apk);
            URLClassLoader cl = new ApkClassLoader(
                new URL[] {classesJar.toURI().toURL(), apkFile.toURI().toURL()},
                LayoutlibRuntime.class.getClassLoader()
            );
            try {
                NativeLibLoader.configure(apk, cl);
            } catch(Throwable ignored) {
                //native bridge is optional for pure-Java APKs
            }
            fwZip = new ZipFile(androidJar);
            apkZip = new ZipFile(apkFile);
            File dataDir = new File(System.getProperty("user.home"), ".mapk/data/" + apk.manifest.packageName);
            if(!dataDir.exists()) {
                dataDir.mkdirs();
            }
            executor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "layoutlib-ui");
                t.setDaemon(true);
                return t;
            });
            final ZipFile fwZipRef = fwZip;
            final ZipFile apkZipRef = apkZip;
            RenderSession session = runOnExecutor(executor, () ->
                LayoutlibEngine.openSession(
                    runtimeDir, androidJar, apk, fwZipRef, apkZipRef,
                    apk.manifest.themeResId, resolvedW, resolvedH, density, initialDark, cl));
            Result initResult = session.getResult();
            if(initResult == null || !initResult.isSuccess()) {
                Throwable ex = initResult != null ? initResult.getException() : null;
                String msg = initResult != null ? initResult.getErrorMessage() : "null result";
                throw new IOException("Failed to create layoutlib RenderSession: " + msg, ex);
            }
            FrameLayout root = findSessionRoot(session);
            if(root == null) {
                throw new IOException("layoutlib RenderSession did not expose a root ViewGroup");
            }
            LayoutlibRuntime runtime = new LayoutlibRuntime(
                apk, cl, fwZip, apkZip, dataDir, session, root, executor,
                resolvedW, resolvedH, density, initialDark);
            VideoSurfaceRegistry.setOnFrameAvailableListener(runtime::onVideoFrameAvailable);
            runtime.initApplication();
            return runtime;
        } catch(Exception e) {
            if(executor != null) {
                executor.shutdownNow();
            }
            if(fwZip != null) {
                try {
                    fwZip.close();
                } catch(IOException ignored) {
                }
            }
            if(apkZip != null) {
                try {
                    apkZip.close();
                } catch(IOException ignored) {
                }
            }
            apk.close();
            if(e instanceof IOException) {
                throw (IOException) e;
            }
            throw new IOException("Failed to initialize LayoutlibRuntime", e);
        }
    }

    private void initApplication() throws Exception {
        ActivityBootstrap.setActivePackageName(apk.manifest.packageName);
        ActivityBootstrap.installSystemProxies();
        ActivityBootstrap.setStartActivityHook((intent, reqCode) -> {
            Activity caller = backStack.isEmpty() ? null : backStack.peek().activity;
            enqueueStartActivity(caller, intent, reqCode);
        });
        ActivityBootstrap.setFinishActivityHook(this::enqueueFinishActivity);
        ActivityBootstrap.setToastHook(new ActivityBootstrap.ToastHook() {
            @Override
            public void onEnqueue(IBinder token, CharSequence text, int duration,
                    android.app.ITransientNotificationCallback callback) {
                toastOverlay.enqueue(token, text, duration, callback);
            }

            @Override
            public void onCancel(IBinder token) {
                toastOverlay.cancel(token);
            }
        });
        runOnSessionThread(() -> {
            session.execute(() -> {
                BridgeContext baseCtx = RenderAction.getCurrentContext();
                this.windowManager = (WindowManager) baseCtx.getSystemService("window");
                this.appContext = new DroidBridgeContext(baseCtx, this, apk, dataDir, appClassLoader);
                this.appContext.getSystemService(Context.STORAGE_SERVICE);
                this.appContext.getSystemService(Context.AUDIO_SERVICE);
                this.appContext.getSystemService(Context.UI_MODE_SERVICE);
                Application app = instantiateApplication();
                this.appContext.setApplication(app);
                ActivityBootstrap.attachApplication(app, this.appContext);
                this.application = app;
                installContentProviders();
                app.onCreate();
            });
            return null;
        });
    }

    private void installContentProviders() {
        if(apk.manifest.providers.isEmpty()) {
            return;
        }
        List<ManifestInfo.ProviderInfo> ordered = new ArrayList<>(apk.manifest.providers);
        ordered.sort((a, b) -> Integer.compare(b.initOrder, a.initOrder));
        DroidPackageManager pm = this.appContext.getDroidPackageManager();
        for(ManifestInfo.ProviderInfo mp : ordered) {
            if(!mp.enabled || mp.name == null || mp.name.isEmpty()) {
                continue;
            }
            try {
                Class<?> cls = appClassLoader.loadClass(mp.name);
                if(!ContentProvider.class.isAssignableFrom(cls)) {
                    continue;
                }
                Constructor<?> ctor = cls.getDeclaredConstructor();
                ctor.setAccessible(true);
                ContentProvider provider = (ContentProvider) ctor.newInstance();
                ProviderInfo pInfo = pm.buildProviderInfo(mp);
                Context providerCtx = this.application != null ? this.application : this.appContext;
                provider.attachInfo(providerCtx, pInfo);
                if(mp.authorities != null && !mp.authorities.isEmpty()) {
                    String[] auths = mp.authorities.split(";");
                    for(String rawAuth : auths) {
                        String auth = rawAuth.trim();
                        if(!auth.isEmpty()) {
                            contentProviders.put(auth, provider);
                        }
                    }
                }
            } catch(Throwable t) {
                Throwable root = t.getCause() != null ? t.getCause() : t;
                System.err.println("[layoutlib] Provider init skipped " + mp.name + ": " + root);
            }
        }
    }

    private Application instantiateApplication() {
        String appClass = apk.manifest.applicationName;
        if(appClass != null && !appClass.isEmpty()) {
            try {
                Class<?> cls = appClassLoader.loadClass(appClass);
                Object instance = cls.getDeclaredConstructor().newInstance();
                if(instance instanceof Application) {
                    return (Application) instance;
                }
            } catch(Exception e) {
                throw new RuntimeException("Failed to instantiate Application " + appClass, e);
            }
        }
        return new Application();
    }

    ApkPackage getApk() {
        return apk;
    }

    DroidBridgeContext getAppContext() {
        return appContext;
    }

    synchronized DroidPackageManager getOrCreatePackageManager(DroidBridgeContext owner, ApkPackage targetApk,
            ApplicationInfo appInfo) {
        if(sharedPackageManager == null) {
            sharedPackageManager = new DroidPackageManager(owner, this, targetApk, appInfo);
        }
        return sharedPackageManager;
    }

    synchronized DroidPackageInstaller getPackageInstaller() {
        if(packageInstaller == null) {
            packageInstaller = new DroidPackageInstaller(this, apk);
        }
        return packageInstaller;
    }

    ContentProvider getContentProvider(String authority) {
        return authority != null ? contentProviders.get(authority) : null;
    }

    void registerBroadcastReceiver(BroadcastReceiver receiver, IntentFilter filter) {
        if(receiver == null) {
            return;
        }
        for(RegisteredReceiver reg : broadcastReceivers) {
            if(reg.receiver == receiver) {
                return;
            }
        }
        broadcastReceivers.add(new RegisteredReceiver(receiver, filter));
    }

    void unregisterBroadcastReceiver(BroadcastReceiver receiver) {
        if(receiver == null) {
            return;
        }
        broadcastReceivers.removeIf(reg -> reg.receiver == receiver);
    }

    void sendBroadcast(Intent intent) {
        if(intent == null || sessionExecutor.isShutdown()) {
            return;
        }
        Intent copy = new Intent(intent);
        postToSession(() -> dispatchBroadcastOnSessionThread(copy));
    }

    private void dispatchBroadcastOnSessionThread(Intent intent) {
        if(appContext == null) {
            return;
        }
        String targetPkg = intent.getPackage();
        if(targetPkg != null && !targetPkg.isEmpty() && !apk.manifest.packageName.equals(targetPkg)) {
            return;
        }
        ComponentName comp = intent.getComponent();
        if(comp != null && apk.manifest.packageName.equals(comp.getPackageName())
                && comp.getClassName() != null && !comp.getClassName().isEmpty()) {
            try {
                Class<?> cls = appClassLoader.loadClass(comp.getClassName());
                if(BroadcastReceiver.class.isAssignableFrom(cls)) {
                    BroadcastReceiver br = (BroadcastReceiver) cls.getDeclaredConstructor().newInstance();
                    br.onReceive(appContext, intent);
                }
            } catch(Throwable t) {
                System.err.println("[layoutlib] BroadcastReceiver component failed "
                    + comp.getClassName() + ": " + t.getMessage());
            }
        }
        for(RegisteredReceiver reg : broadcastReceivers) {
            if(!matchesIntentFilter(reg.filter, intent)) {
                continue;
            }
            try {
                reg.receiver.onReceive(appContext, intent);
            } catch(Throwable t) {
                System.err.println("[layoutlib] BroadcastReceiver failed "
                    + reg.receiver.getClass().getName() + ": " + t.getMessage());
            }
        }
    }

    private boolean matchesIntentFilter(IntentFilter filter, Intent intent) {
        if(filter == null) {
            return true;
        }
        if(filter.match(appContext.getContentResolver(), intent, false, "mapk") >= 0) {
            return true;
        }
        if(filter.countDataSchemes() < 1 && intent.getAction() != null && filter.hasAction(intent.getAction())) {
            return true;
        }
        return false;
    }

    void dispatchIntentSender(IntentSender sender, Intent fillIn) {
        ActivityBootstrap.IntentSenderTarget target = ActivityBootstrap.resolveIntentSender(sender);
        if(target == null) {
            System.out.println("[layoutlib] Unresolved IntentSender ignored: " + sender);
            return;
        }
        Intent merged = new Intent(target.intent);
        if(fillIn != null) {
            merged.putExtras(fillIn);
            if(merged.getAction() == null && fillIn.getAction() != null) {
                merged.setAction(fillIn.getAction());
            }
            if(merged.getData() == null && fillIn.getData() != null) {
                merged.setData(fillIn.getData());
            }
        }
        switch(target.type) {
            case ActivityManager.INTENT_SENDER_ACTIVITY:
                enqueueStartActivity(null, merged);
                break;
            case ActivityManager.INTENT_SENDER_SERVICE:
            case ActivityManager.INTENT_SENDER_FOREGROUND_SERVICE:
                startService(merged);
                break;
            case ActivityManager.INTENT_SENDER_BROADCAST:
            default:
                sendBroadcast(merged);
                break;
        }
    }

    public void setFrameListener(Consumer<BufferedImage> listener) {
        this.onFrameUpdated = listener;
        if(listener != null && latestFrame != null) {
            listener.accept(latestFrame);
        }
    }

    void setPerfSink(PerfStats.Sink sink) {
        this.perfSink = sink;
    }

    int getWidthPx() {
        return widthPx;
    }

    int getHeightPx() {
        return heightPx;
    }

    String getPackageName() {
        return apk.manifest.packageName;
    }

    String getAppLabel() {
        return apk.manifest.label;
    }

    boolean isLauncherResizable() {
        return apk.manifest.isLauncherResizable();
    }

    public void setTitleListener(Consumer<String> listener) {
        this.onTitleUpdated = listener;
        String title = lastReportedTitle;
        if(listener != null && title != null) {
            listener.accept(title);
        }
    }

    public void setBackEnabledListener(Consumer<Boolean> listener) {
        this.onBackEnabledUpdated = listener;
        if(listener != null) {
            listener.accept(lastReportedBackEnabled);
        }
    }

    void setEdgeToEdgeListener(Consumer<Boolean> listener) {
        this.onEdgeToEdgeUpdated = listener;
        if(listener != null) {
            listener.accept(lastReportedEdgeToEdge);
        }
    }

    ToastOverlay getToastOverlay() {
        return toastOverlay;
    }

    boolean isDarkMode() {
        return darkMode;
    }

    boolean isTvApp() {
        return apk.manifest.isTvApp;
    }

    public void setDarkMode(boolean dark) {
        if(dark == this.darkMode || sessionExecutor.isShutdown()) {
            return;
        }
        this.darkMode = dark;
        executeOnSessionThread(() -> {
            session.execute(() -> applyDarkModeState(dark));
            advanceClockAndExecuteCallbacks();
            renderFrame();
            advanceClockAndExecuteCallbacks();
            renderFrame();
        });
    }

    public boolean isCurrentActivityResizable() {
        ActivityRecord top = backStack.peek();
        return apk.manifest.isActivityResizable(top != null ? top.className : apk.manifest.launcherActivity);
    }

    public void setResizableListener(Consumer<Boolean> listener) {
        this.onResizableUpdated = listener;
        if(listener != null) {
            listener.accept(lastReportedResizable);
        }
    }

    void setHostTitlebarHeight(int heightPx) {
        if(heightPx < 0 || heightPx == hostTitlebarHeightPx) {
            return;
        }
        hostTitlebarHeightPx = heightPx;
        if(sessionExecutor.isShutdown()) {
            return;
        }
        executeOnSessionThread(() -> {
            ActivityRecord top = backStack.peek();
            if(top != null && top.window.isEdgeToEdge()) {
                session.execute(() -> applyStatusBarInsets(true));
                advanceClockAndExecuteCallbacks();
                renderFrame();
            }
        });
    }

    public BufferedImage getLatestFrame() {
        return latestFrame;
    }

    private static AppIconLoader.LoadedIcon loadAppIconSafe(ApkPackage apk) {
        try {
            return AppIconLoader.loadAppIcon(apk);
        } catch(Throwable ignored) {
            return null;
        }
    }

    private static void applyTaskbarIcon(AppIconLoader.LoadedIcon loadedIcon) {
        BufferedImage appIcon = loadedIcon != null ? loadedIcon.image : null;
        boolean bundled = !GraphicsEnvironment.isHeadless() && MacSystemBridge.isBundledApp();
        if(appIcon != null && !GraphicsEnvironment.isHeadless() && !bundled) {
            try {
                if(Taskbar.isTaskbarSupported()) {
                    Taskbar taskbar = Taskbar.getTaskbar();
                    if(taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                        taskbar.setIconImage(appIcon);
                    }
                }
            } catch(Exception ignored) {
            }
        }
    }

    public static void runWithSplash(File apkFile, File runtimeDir, File androidJar,
            int widthPx, int heightPx, float density) throws Exception {
        ApkPackage apk = ApkPackage.open(apkFile);
        int[] wh = resolveInitialSize(apk, widthPx, heightPx);
        boolean launcherResizable = apk.manifest.isLauncherResizable();
        boolean initialDark = MacSystemBridge.isDarkMode();
        System.setProperty("apple.awt.application.name", apk.manifest.label);
        AppIconLoader.LoadedIcon loadedIcon = loadAppIconSafe(apk);
        applyTaskbarIcon(loadedIcon);

        final LayoutlibWindow[] winRef = new LayoutlibWindow[1];
        SwingUtilities.invokeAndWait(() -> {
            LayoutlibWindow win = new LayoutlibWindow(
                apk.manifest.label, loadedIcon, wh[0], wh[1], initialDark, launcherResizable);
            win.show();
            winRef[0] = win;
        });
        LayoutlibWindow win = winRef[0];

        LayoutlibRuntime runtime;
        try {
            runtime = createFromOpenApk(
                apk, apkFile, runtimeDir, androidJar, wh[0], wh[1], density, initialDark);
        } catch(Exception e) {
            SwingUtilities.invokeLater(win::disposeOnFailure);
            throw e;
        }

        if(!GraphicsEnvironment.isHeadless()) {
            MacSystemBridge.setAppearanceListener(runtime::setDarkMode);
        }
        win.bindRuntimeForBoot(runtime);

        try {
            runtime.launchLauncherActivity();
        } catch(Exception e) {
            SwingUtilities.invokeLater(win::dismissSplash);
            throw e;
        }

        SwingUtilities.invokeAndWait(() -> win.activateRuntime(runtime));
    }

    public void startGui() {
        System.setProperty("apple.awt.application.name", apk.manifest.label);
        if(!GraphicsEnvironment.isHeadless()) {
            MacSystemBridge.setAppearanceListener(this::setDarkMode);
        }
        AppIconLoader.LoadedIcon loadedIcon = loadAppIconSafe(apk);
        applyTaskbarIcon(loadedIcon);
        SwingUtilities.invokeLater(() -> {
            LayoutlibWindow win = new LayoutlibWindow(
                apk.manifest.label, loadedIcon, widthPx, heightPx, darkMode, isCurrentActivityResizable());
            win.bindRuntimeForBoot(this);
            win.show();
            Thread launcherThread = new Thread(() -> {
                try {
                    launchLauncherActivity();
                    SwingUtilities.invokeLater(() -> win.activateRuntime(this));
                } catch(Exception e) {
                    e.printStackTrace(System.err);
                    SwingUtilities.invokeLater(win::dismissSplash);
                }
            }, "mapk-launcher");
            launcherThread.setDaemon(true);
            launcherThread.start();
        });
    }

    public void runVerify() throws Exception {
        launchLauncherActivity();
        ActivityRecord top = runOnSessionThread(() -> backStack.peek());
        if(top == null) {
            throw new IllegalStateException("Launcher activity did not start");
        }
        View decor = top.window.getDecorView();
        if(decor == null) {
            throw new IllegalStateException("Launcher activity did not attach DecorView");
        }
        System.out.println("Verified package: " + apk.manifest.packageName + " (" + apk.manifest.label + ")");
        System.out.println("Launcher activity: " + top.className);
        System.out.println("View hierarchy:");
        printViewTree(decor, 1);
        shutdown();
        System.out.println("Lifecycle verify passed (onCreate -> onStart -> onResume -> onPause -> onStop -> onDestroy).");
    }

    public void renderScreenshot(File outPng, int width, int height) throws Exception {
        renderScreenshot(outPng, width, height, 0L);
    }

    public void renderScreenshot(File outPng, int width, int height, long waitMs) throws Exception {
        if(width != widthPx || height != heightPx) {
            resize(width, height);
        }
        launchLauncherActivity();
        if(waitMs > 0) {
            long deadline = System.currentTimeMillis() + waitMs;
            while(System.currentTimeMillis() < deadline) {
                Thread.sleep(33L);
                runOnSessionThread(() -> {
                    advanceClockAndExecuteCallbacks();
                    renderFrame();
                    return null;
                });
            }
        } else {
            runOnSessionThread(() -> {
                renderFrame();
                return null;
            });
        }
        BufferedImage img = latestFrame;
        if(img == null) {
            throw new IllegalStateException("No frame rendered by layoutlib");
        }
        File parent = outPng.getParentFile();
        if(parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        BufferedImage outImg = toastOverlay.compositeOnto(img, darkMode);
        ImageIO.write(outImg, "PNG", outPng);
        System.out.println("Saved layoutlib screenshot: " + outPng.getAbsolutePath()
            + " (" + outImg.getWidth() + "x" + outImg.getHeight() + ")");
        shutdown();
    }

    public void runInteractions(String stepsRaw) throws Exception {
        launchLauncherActivity();
        pumpFrames(250L);
        runScriptedSteps(stepsRaw);
        shutdown();
    }

    void runScriptedSteps(String stepsRaw) throws Exception {
        if(stepsRaw == null || stepsRaw.trim().isEmpty()) {
            return;
        }
        javax.swing.JPanel keySource = new javax.swing.JPanel();
        String[] steps = stepsRaw.split(";");
        for(String rawStep : steps) {
            String step = rawStep.trim();
            if(step.isEmpty()) {
                continue;
            }
            int colon = step.indexOf(':');
            String op = colon >= 0 ? step.substring(0, colon).trim() : step;
            String arg = colon >= 0 ? step.substring(colon + 1).trim() : "";
            switch(op) {
                case "wait": {
                    long ms = Long.parseLong(arg);
                    pumpFrames(ms);
                    break;
                }
                case "tap": {
                    String[] xy = arg.split(",");
                    int x = Integer.parseInt(xy[0].trim());
                    int y = Integer.parseInt(xy[1].trim());
                    dispatchTouch(RenderSession.TouchEventType.PRESS, x, y);
                    Thread.sleep(40L);
                    dispatchTouch(RenderSession.TouchEventType.RELEASE, x, y);
                    pumpFrames(750L);
                    break;
                }
                case "drag": {
                    String[] pts = arg.split(",");
                    int x1 = Integer.parseInt(pts[0].trim());
                    int y1 = Integer.parseInt(pts[1].trim());
                    int x2 = Integer.parseInt(pts[2].trim());
                    int y2 = Integer.parseInt(pts[3].trim());
                    dispatchTouch(RenderSession.TouchEventType.PRESS, x1, y1);
                    for(int i = 1; i <= 5; i++) {
                        Thread.sleep(16L);
                        int ix = x1 + (x2 - x1) * i / 5;
                        int iy = y1 + (y2 - y1) * i / 5;
                        dispatchTouch(RenderSession.TouchEventType.DRAG, ix, iy);
                    }
                    Thread.sleep(16L);
                    dispatchTouch(RenderSession.TouchEventType.RELEASE, x2, y2);
                    pumpFrames(350L);
                    break;
                }
                case "scroll": {
                    String[] parts = arg.split(",");
                    int x = Integer.parseInt(parts[0].trim());
                    int y = Integer.parseInt(parts[1].trim());
                    double wheel = Double.parseDouble(parts[2].trim());
                    dispatchScroll(x, y, wheel);
                    pumpFrames(300L);
                    break;
                }
                case "type": {
                    for(int i = 0; i < arg.length(); i++) {
                        char ch = arg.charAt(i);
                        int vk = KeyEvent.getExtendedKeyCodeForChar(ch);
                        int mods = Character.isUpperCase(ch) ? java.awt.event.InputEvent.SHIFT_DOWN_MASK : 0;
                        long now = System.currentTimeMillis();
                        dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_PRESSED, now, mods, vk, ch));
                        dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_TYPED, now, mods, KeyEvent.VK_UNDEFINED, ch));
                        dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_RELEASED, now, mods, vk, ch));
                        Thread.sleep(20L);
                    }
                    pumpFrames(300L);
                    break;
                }
                case "key": {
                    String vkName = "VK_" + arg.toUpperCase();
                    int vk = KeyEvent.class.getField(vkName).getInt(null);
                    char ch = KeyEvent.CHAR_UNDEFINED;
                    if(vk == KeyEvent.VK_ENTER) {
                        ch = '\n';
                    } else if(vk == KeyEvent.VK_BACK_SPACE) {
                        ch = '\b';
                    }
                    long now = System.currentTimeMillis();
                    dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_PRESSED, now, 0, vk, ch));
                    if(ch != KeyEvent.CHAR_UNDEFINED) {
                        dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_TYPED, now, 0, KeyEvent.VK_UNDEFINED, ch));
                    }
                    dispatchKey(new KeyEvent(keySource, KeyEvent.KEY_RELEASED, now, 0, vk, ch));
                    pumpFrames(300L);
                    break;
                }
                case "back": {
                    handleBackPressed();
                    pumpFrames(750L);
                    break;
                }
                case "resize": {
                    String[] parts = arg.toLowerCase().split("x");
                    int rw = Integer.parseInt(parts[0].trim());
                    int rh = Integer.parseInt(parts[1].trim());
                    resize(rw, rh);
                    pumpFrames(450L);
                    break;
                }
                case "theme": {
                    setDarkMode("dark".equalsIgnoreCase(arg));
                    pumpFrames(400L);
                    break;
                }
                case "snap": {
                    runOnSessionThread(() -> {
                        renderFrame();
                        return null;
                    });
                    BufferedImage img = latestFrame;
                    if(img == null) {
                        throw new IllegalStateException("No frame rendered for snap: " + arg);
                    }
                    File outPng = new File(arg);
                    File parent = outPng.getParentFile();
                    if(parent != null && !parent.exists()) {
                        parent.mkdirs();
                    }
                    BufferedImage outImg = toastOverlay.compositeOnto(img, darkMode);
                    ImageIO.write(outImg, "PNG", outPng);
                    System.out.println("Saved interaction snap: " + outPng.getAbsolutePath()
                        + " (" + outImg.getWidth() + "x" + outImg.getHeight() + ")");
                    break;
                }
                default:
                    throw new IllegalArgumentException("Unknown interact step: " + step);
            }
        }
    }

    void waitForSessionIdle() {
        runOnSessionThread(() -> null);
    }

    void pumpFrames(long waitMs) throws InterruptedException {
        if(waitMs <= 0) {
            runOnSessionThread(() -> {
                advanceClockAndExecuteCallbacks();
                renderFrame();
                return null;
            });
            return;
        }
        long deadline = System.currentTimeMillis() + waitMs;
        while(System.currentTimeMillis() < deadline) {
            Thread.sleep(16L);
            runOnSessionThread(() -> {
                advanceClockAndExecuteCallbacks();
                renderFrame();
                return null;
            });
        }
    }

    public void launchLauncherActivity() {
        String launcher = apk.manifest.launcherActivity;
        if(launcher == null || launcher.isEmpty()) {
            throw new IllegalStateException("No launcher Activity declared in AndroidManifest.xml");
        }
        Intent launchIntent = new Intent(Intent.ACTION_MAIN);
        launchIntent.setComponent(new ComponentName(apk.manifest.packageName, launcher));
        startActivity(null, launchIntent);
    }

    public void enqueueStartActivity(Activity caller, Intent intent) {
        enqueueStartActivity(caller, intent, -1);
    }

    public void enqueueStartActivity(Activity caller, Intent intent, int requestCode) {
        if(sessionExecutor.isShutdown()) {
            return;
        }
        //always queue asynchronously so caller background threads cannot deadlock with layoutlib-ui
        executeOnSessionThread(() -> startActivity(caller, intent, requestCode));
    }

    public void postToSession(Runnable action) {
        if(action == null || sessionExecutor.isShutdown()) {
            return;
        }
        executeOnSessionThread(() -> {
            session.execute(action);
            advanceClockAndExecuteCallbacks();
            renderFrame();
        });
    }

    public void startActivity(Activity caller, Intent intent) {
        startActivity(caller, intent, -1);
    }

    public void startActivity(Activity caller, Intent intent, int requestCode) {
        if(intent == null) {
            return;
        }
        ComponentName comp = intent.getComponent();
        String className = comp != null ? comp.getClassName() : null;
        String intentPkg = intent.getPackage();
        if(className == null && Intent.ACTION_MAIN.equals(intent.getAction())
                && (intentPkg == null || apk.manifest.packageName.equals(intentPkg))) {
            className = apk.manifest.launcherActivity;
            comp = new ComponentName(apk.manifest.packageName, className);
        }
        if(maybeHandlePickerIntent(caller, intent, requestCode)) {
            return;
        }
        if(maybeHandleInstallIntent(caller, intent, requestCode)) {
            return;
        }
        if(maybeLaunchInstalledApp(intent)) {
            return;
        }
        if(className == null || className.isEmpty()) {
            System.out.println("[layoutlib] External/implicit intent ignored: " + intent);
            if(caller != null && requestCode >= 0) {
                cancelActivityResult(caller, requestCode);
            }
            return;
        }
        if(comp != null && !apk.manifest.packageName.equals(comp.getPackageName())) {
            System.out.println("[layoutlib] External component ignored: " + comp);
            if(caller != null && requestCode >= 0) {
                cancelActivityResult(caller, requestCode);
            }
            return;
        }
        final String targetClass = className;
        final ComponentName targetComp = comp != null
            ? comp
            : new ComponentName(apk.manifest.packageName, targetClass);

        runOnSessionThread(() -> {
            final ActivityRecord[] created = new ActivityRecord[1];
            session.execute(() -> {
                ActivityRecord prev = backStack.peek();
                if(prev != null) {
                    ActivityBootstrap.performPause(instrumentation, prev.activity);
                }
                ActivityRecord rec = createAndMountActivity(targetClass, targetComp, intent, null, null);
                backStack.push(rec);
                created[0] = rec;
            });

            if(created[0] != null) {
                notifyActivityMetadata(created[0]);
            }
            advanceClockAndExecuteCallbacks();
            renderFrame();
            if(apk.manifest.isTvApp) {
                session.execute(() -> ensureWindowFocusAndMode(sessionRoot, true));
                advanceClockAndExecuteCallbacks();
                renderFrame();
            }
            return null;
        });
    }

    private ActivityRecord createAndMountActivity(String targetClass, ComponentName targetComp,
            Intent intent, Bundle savedState, Object nonConfig) {
        Class<?> cls;
        try {
            cls = appClassLoader.loadClass(targetClass);
        } catch(ClassNotFoundException e) {
            throw new RuntimeException("Activity class not found: " + targetClass, e);
        }
        Activity act;
        try {
            act = (Activity) cls.getDeclaredConstructor().newInstance();
        } catch(Exception e) {
            throw new RuntimeException("Failed to instantiate Activity " + targetClass, e);
        }

        ActivityInfo actInfo = appContext.getDroidPackageManager().buildActivityInfo(targetClass);
        int actTheme = actInfo.theme != 0 ? actInfo.theme : apk.manifest.themeResId;
        String title = actInfo.nonLocalizedLabel != null ? actInfo.nonLocalizedLabel.toString() : apk.manifest.label;

        DroidBridgeContext actBase = new DroidBridgeContext(
            RenderAction.getCurrentContext(), this, apk, dataDir, appClassLoader);
        actBase.setApplication(application);
        ActivityBootstrap.attachBase(act, actBase);
        final DroidWindow[] windowRef = new DroidWindow[1];
        DroidWindow window = new DroidWindow(
            act,
            apk.manifest.targetSdkVersion,
            this::notifyTitleChanged,
            edge -> onWindowEdgeToEdgeChanged(windowRef[0], edge),
            () -> onWindowBackCallbacksChanged(windowRef[0])
        );
        windowRef[0] = window;
        ActivityBootstrap.attachActivity(
            act, actBase, application, window, windowManager,
            intent, targetComp, actInfo, title, instrumentation, actTheme);
        if(nonConfig != null) {
            ActivityBootstrap.setLastNonConfigurationInstances(act, nonConfig);
        }

        ActivityBootstrap.performCreate(instrumentation, act, savedState);
        mountDecorView(window.getDecorView());
        ensureWindowFocusAndMode(sessionRoot, apk.manifest.isTvApp);
        applyStatusBarInsets(window.isEdgeToEdge());
        ActivityBootstrap.performStart(instrumentation, act);
        ActivityBootstrap.performPostCreate(instrumentation, act, savedState);
        ActivityBootstrap.performResume(instrumentation, act);
        applyStatusBarInsets(window.isEdgeToEdge());

        return new ActivityRecord(act, window, intent, targetClass, title);
    }

    private void notifyActivityMetadata(ActivityRecord rec) {
        if(rec == null) {
            return;
        }
        notifyTitleChanged(rec.title);
        notifyBackChanged();
        notifyEdgeToEdgeChanged(rec.window.isEdgeToEdge());
        notifyResizableChanged(apk.manifest.isActivityResizable(rec.className));
    }

    private void cancelActivityResult(Activity caller, int requestCode) {
        runOnSessionThread(() -> {
            session.execute(() -> ActivityBootstrap.deliverActivityResult(
                caller, requestCode, Activity.RESULT_CANCELED, null));
            advanceClockAndExecuteCallbacks();
            renderFrame();
            return null;
        });
    }

    private boolean maybeHandleInstallIntent(Activity caller, Intent intent, int requestCode) {
        if(intent == null) {
            return false;
        }
        String action = intent.getAction();
        boolean isInstall = Intent.ACTION_INSTALL_PACKAGE.equals(action);
        if(!isInstall && Intent.ACTION_VIEW.equals(action)) {
            String type = intent.getType();
            Uri data = intent.getData();
            if("application/vnd.android.package-archive".equalsIgnoreCase(type)) {
                isInstall = true;
            } else if(data != null && data.toString().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                isInstall = true;
            }
        }
        if(!isInstall) {
            return false;
        }
        getPackageInstaller().installFromIntent(caller, intent, requestCode);
        return true;
    }

    private boolean maybeLaunchInstalledApp(Intent intent) {
        if(intent == null || appContext == null) {
            return false;
        }
        ComponentName comp = intent.getComponent();
        String targetPkg = comp != null ? comp.getPackageName() : intent.getPackage();
        if(targetPkg == null || targetPkg.isEmpty() || apk.manifest.packageName.equals(targetPkg)) {
            return false;
        }
        DroidPackageManager.InstalledRecord rec = appContext.getDroidPackageManager().findInstalledRecord(targetPkg);
        if(rec == null) {
            return false;
        }
        if(!GraphicsEnvironment.isHeadless()) {
            try {
                File bundle = AppInstaller.resolveInstalledBundle(targetPkg, rec.label);
                if(bundle != null && bundle.isDirectory()) {
                    new ProcessBuilder("open", bundle.getAbsolutePath()).start();
                } else if(rec.apkFile != null && rec.apkFile.isFile()) {
                    File mapkBin = new File(LayoutlibMain.resolveProjectRoot(), "mapk");
                    new ProcessBuilder(mapkBin.getAbsolutePath(), "run", rec.apkFile.getAbsolutePath()).start();
                }
            } catch(IOException e) {
                System.err.println("[layoutlib] Failed launching installed app " + targetPkg + ": " + e.getMessage());
            }
        }
        System.out.println("[layoutlib] Launched installed app: " + rec.label + " (" + targetPkg + ")");
        return true;
    }

    private boolean maybeHandlePickerIntent(Activity caller, Intent intent, int requestCode) {
        if(intent == null) {
            return false;
        }
        Intent target = intent;
        if(Intent.ACTION_CHOOSER.equals(target.getAction())) {
            Intent wrapped = target.getParcelableExtra(Intent.EXTRA_INTENT);
            if(wrapped == null) {
                return false;
            }
            target = wrapped;
        }
        String action = target.getAction();
        boolean isPickImages = "android.provider.action.PICK_IMAGES".equals(action)
            || "androidx.activity.result.contract.action.PICK_IMAGES".equals(action);
        boolean isPickerAction = isPickImages
            || Intent.ACTION_GET_CONTENT.equals(action)
            || Intent.ACTION_OPEN_DOCUMENT.equals(action)
            || Intent.ACTION_PICK.equals(action);
        if(!isPickerAction) {
            return false;
        }
        if(caller == null || requestCode < 0) {
            return true;
        }

        List<String> mimeList = new ArrayList<>();
        String[] extraMimes = target.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
        if(extraMimes != null && extraMimes.length > 0) {
            for(String m : extraMimes) {
                if(m != null && !m.trim().isEmpty()) {
                    mimeList.add(m.trim());
                }
            }
        } else {
            String type = target.getType();
            if(type != null && !type.trim().isEmpty()) {
                mimeList.add(type.trim());
            }
        }
        if(Intent.ACTION_PICK.equals(action) && mimeList.isEmpty() && target.getData() != null) {
            String dataStr = target.getData().toString().toLowerCase(java.util.Locale.ROOT);
            if(dataStr.contains("/images/") || dataStr.contains("images/media")) {
                mimeList.add("image/*");
            } else if(dataStr.contains("/video/") || dataStr.contains("video/media")) {
                mimeList.add("video/*");
            }
        }

        boolean allMedia = !mimeList.isEmpty();
        boolean hasMedia = false;
        for(String m : mimeList) {
            String lower = m.toLowerCase(java.util.Locale.ROOT);
            if(lower.startsWith("image/") || lower.startsWith("video/")) {
                hasMedia = true;
            } else {
                allMedia = false;
            }
        }

        String mode;
        if(isPickImages) {
            mode = "photos";
        } else if(Intent.ACTION_PICK.equals(action) && hasMedia) {
            mode = "photos";
        } else if((Intent.ACTION_GET_CONTENT.equals(action) || Intent.ACTION_OPEN_DOCUMENT.equals(action)) && allMedia) {
            mode = "photos";
        } else {
            mode = "files";
        }

        boolean allowMultiple = target.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
        int maxCount = target.getIntExtra("android.provider.extra.PICK_IMAGES_MAX", 0);
        if(maxCount == Integer.MAX_VALUE) {
            maxCount = 0;
        }
        if(maxCount > 1) {
            allowMultiple = true;
        } else if(isPickImages && maxCount == 0 && target.hasExtra("android.provider.extra.PICK_IMAGES_MAX")) {
            allowMultiple = true;
        }

        String[] mimeArr = mimeList.toArray(new String[0]);
        MacSystemBridge.pickFiles(mode, mimeArr, allowMultiple, maxCount).thenAccept(paths -> {
            if(paths == null || paths.length < 1) {
                cancelActivityResult(caller, requestCode);
                return;
            }
            deliverPickedFilesResult(caller, requestCode, paths);
        });
        return true;
    }

    private void deliverPickedFilesResult(Activity caller, int requestCode, String[] paths) {
        List<Uri> uris = new ArrayList<>(paths.length);
        for(String p : paths) {
            if(p == null || p.isEmpty()) {
                continue;
            }
            File f = new File(p);
            Uri uri = DroidContentResolver.registerPickedFile(f);
            if(uri != null) {
                uris.add(uri);
            }
        }
        if(uris.isEmpty()) {
            cancelActivityResult(caller, requestCode);
            return;
        }
        Intent data = new Intent();
        data.setData(uris.get(0));
        data.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(uris.size() > 1) {
            ClipData clip = ClipData.newRawUri("picked", uris.get(0));
            for(int i = 1; i < uris.size(); i++) {
                clip.addItem(new ClipData.Item(uris.get(i)));
            }
            data.setClipData(clip);
        }
        runOnSessionThread(() -> {
            session.execute(() -> ActivityBootstrap.deliverActivityResult(
                caller, requestCode, Activity.RESULT_OK, data));
            advanceClockAndExecuteCallbacks();
            renderFrame();
            return null;
        });
    }

    public void handleBackPressed() {
        runOnSessionThread(() -> {
            ActivityRecord top = backStack.peek();
            if(top == null) {
                return null;
            }
            session.execute(() -> {
                try {
                    if(!top.window.dispatchBackInvoked()) {
                        top.activity.onBackPressed();
                    }
                    popFinishingTopActivity();
                } catch(Throwable t) {
                    t.printStackTrace(System.err);
                }
            });
            advanceClockAndExecuteCallbacks();
            session.execute(this::popFinishingTopActivity);
            notifyActivityMetadata(backStack.peek());
            advanceClockAndExecuteCallbacks();
            renderFrame();
            if(apk.manifest.isTvApp) {
                session.execute(() -> ensureWindowFocusAndMode(sessionRoot, true));
                advanceClockAndExecuteCallbacks();
                renderFrame();
            }
            return null;
        });
    }

    private boolean popFinishingTopActivity() {
        ActivityRecord top = backStack.peek();
        if(top == null || !top.activity.isFinishing() || backStack.size() < 2) {
            return false;
        }
        backStack.pop();
        ActivityBootstrap.performPause(instrumentation, top.activity);
        ActivityBootstrap.performStop(instrumentation, top.activity);
        ActivityBootstrap.performDestroy(instrumentation, top.activity);
        ActivityRecord restored = backStack.peek();
        if(restored != null) {
            mountDecorView(restored.window.getDecorView());
            applyStatusBarInsets(restored.window.isEdgeToEdge());
            ActivityBootstrap.performStart(instrumentation, restored.activity);
            ActivityBootstrap.performResume(instrumentation, restored.activity);
            applyStatusBarInsets(restored.window.isEdgeToEdge());
        }
        return true;
    }

    private void enqueueFinishActivity(IBinder token) {
        if(sessionExecutor.isShutdown()) {
            return;
        }
        executeOnSessionThread(() -> {
            boolean[] popped = {false};
            session.execute(() -> popped[0] = popFinishingTopActivity());
            if(!popped[0]) {
                return;
            }
            notifyActivityMetadata(backStack.peek());
            advanceClockAndExecuteCallbacks();
            renderFrame();
            if(apk.manifest.isTvApp) {
                session.execute(() -> ensureWindowFocusAndMode(sessionRoot, true));
                advanceClockAndExecuteCallbacks();
                renderFrame();
            }
        });
    }

    private Service getOrCreateService(ComponentName comp) throws Exception {
        String clsName = comp.getClassName();
        Service existing = activeServices.get(clsName);
        if(existing != null) {
            return existing;
        }
        Class<?> cls = appClassLoader.loadClass(clsName);
        Service svc = (Service) cls.getDeclaredConstructor().newInstance();
        ActivityBootstrap.attachService(svc, appContext, application, clsName);
        activeServices.put(clsName, svc);
        svc.onCreate();
        return svc;
    }

    public ComponentName startService(Intent service) {
        if(service == null || service.getComponent() == null) {
            return null;
        }
        ComponentName comp = service.getComponent();
        if(sessionExecutor.isShutdown()) {
            return comp;
        }
        int startId = serviceStartId++;
        executeOnSessionThread(() -> session.execute(() -> {
            try {
                Service svc = getOrCreateService(comp);
                svc.onStartCommand(service, 0, startId);
            } catch(Throwable t) {
                System.err.println("[layoutlib] Failed starting service " + comp.getClassName() + ": " + t.getMessage());
                t.printStackTrace(System.err);
            }
        }));
        return comp;
    }

    public boolean stopService(Intent name) {
        if(name == null || name.getComponent() == null) {
            return false;
        }
        String clsName = name.getComponent().getClassName();
        boolean existed = activeServices.containsKey(clsName);
        if(!sessionExecutor.isShutdown()) {
            executeOnSessionThread(() -> session.execute(() -> {
                Service svc = activeServices.remove(clsName);
                if(svc != null) {
                    try {
                        svc.onDestroy();
                    } catch(Throwable ignored) {
                    }
                }
            }));
        }
        return existed;
    }

    public boolean bindService(Intent service, ServiceConnection conn, int flags) {
        if(service == null || service.getComponent() == null) {
            return false;
        }
        ComponentName comp = service.getComponent();
        try {
            Service svc = getOrCreateService(comp);
            IBinder binder = svc.onBind(service);
            if(conn != null) {
                conn.onServiceConnected(comp, binder);
            }
            return true;
        } catch(Throwable t) {
            System.err.println("[layoutlib] Failed binding service " + comp.getClassName() + ": " + t.getMessage());
            t.printStackTrace(System.err);
            return false;
        }
    }

    public void unbindService(ServiceConnection conn) {
    }

    public void dispatchTouch(RenderSession.TouchEventType type, int x, int y) {
        final long enqueueNs = System.nanoTime();
        if(type == RenderSession.TouchEventType.DRAG) {
            synchronized(pendingDragLock) {
                pendingDragX = x;
                pendingDragY = y;
                pendingDragEnqueueNs = enqueueNs;
                hasPendingDrag = true;
                if(dragTaskQueued) {
                    return;
                }
                dragTaskQueued = true;
            }
            executeOnSessionThread(() -> {
                int dx;
                int dy;
                long dEnqueueNs;
                synchronized(pendingDragLock) {
                    dragTaskQueued = false;
                    if(!hasPendingDrag) {
                        return;
                    }
                    dx = pendingDragX;
                    dy = pendingDragY;
                    dEnqueueNs = pendingDragEnqueueNs;
                    hasPendingDrag = false;
                }
                PerfStats.Sink sink = perfSink;
                long startNs = sink != null ? System.nanoTime() : 0L;
                beginInputTracking(sink != null);
                advanceClockTo(dEnqueueNs);
                dispatchTouchSingle(RenderSession.TouchEventType.DRAG, dx, dy);
                long afterDispatchNs = sink != null ? System.nanoTime() : 0L;
                session.executeCallbacks(syntheticTimeNanos);
                long afterCbNs = sink != null ? System.nanoTime() : 0L;
                renderFrame(afterCbNs - afterDispatchNs);
                finishInputTracking(sink, "touch_drag",
                    dEnqueueNs, startNs, afterDispatchNs - startNs, afterCbNs - afterDispatchNs);
            });
            return;
        }
        if(type == RenderSession.TouchEventType.PRESS) {
            synchronized(pendingDragLock) {
                hasPendingDrag = false;
            }
        }
        executeOnSessionThread(() -> {
            PerfStats.Sink sink = perfSink;
            long startNs = sink != null ? System.nanoTime() : 0L;
            beginInputTracking(sink != null);
            advanceClockTo(enqueueNs);
            if(type == RenderSession.TouchEventType.RELEASE) {
                int pendingX = x;
                int pendingY = y;
                boolean flushDrag = false;
                synchronized(pendingDragLock) {
                    if(hasPendingDrag) {
                        pendingX = pendingDragX;
                        pendingY = pendingDragY;
                        hasPendingDrag = false;
                        flushDrag = pendingX != x || pendingY != y;
                    }
                }
                if(flushDrag) {
                    dispatchTouchSingle(RenderSession.TouchEventType.DRAG, pendingX, pendingY);
                    advanceClock();
                }
            }
            dispatchTouchSingle(type, x, y);
            long afterDispatchNs = sink != null ? System.nanoTime() : 0L;
            session.executeCallbacks(syntheticTimeNanos);
            long afterCbNs = sink != null ? System.nanoTime() : 0L;
            renderFrame(afterCbNs - afterDispatchNs);
            finishInputTracking(sink, "touch_" + type.name().toLowerCase(java.util.Locale.ROOT),
                enqueueNs, startNs, afterDispatchNs - startNs, afterCbNs - afterDispatchNs);
        });
    }

    public void dispatchScroll(int x, int y, double wheelRotation) {
        if(Math.abs(wheelRotation) < 0.01) {
            return;
        }
        final long enqueueNs = System.nanoTime();
        synchronized(pendingScrollLock) {
            pendingScrollDelta += wheelRotation;
            pendingScrollX = x;
            pendingScrollY = y;
            pendingScrollEnqueueNs = enqueueNs;
            hasPendingScroll = true;
            if(scrollTaskQueued) {
                return;
            }
            scrollTaskQueued = true;
        }
        executeOnSessionThread(() -> {
            int sx;
            int sy;
            double delta;
            long sEnqueueNs;
            synchronized(pendingScrollLock) {
                scrollTaskQueued = false;
                if(!hasPendingScroll) {
                    return;
                }
                sx = pendingScrollX;
                sy = pendingScrollY;
                delta = pendingScrollDelta;
                sEnqueueNs = pendingScrollEnqueueNs;
                hasPendingScroll = false;
                pendingScrollDelta = 0.0;
            }
            if(Math.abs(delta) < 0.01) {
                return;
            }
            PerfStats.Sink sink = perfSink;
            long startNs = sink != null ? System.nanoTime() : 0L;
            beginInputTracking(sink != null);
            advanceClock();
            session.execute(() -> {
                if(!dispatchWheelScroll(sx, sy, (float) -delta)) {
                    dispatchScrollDragFallback(sx, sy, delta);
                }
            });
            long afterDispatchNs = sink != null ? System.nanoTime() : 0L;
            advanceClockAndExecuteCallbacks();
            long afterCbNs = sink != null ? System.nanoTime() : 0L;
            renderFrame(afterCbNs - afterDispatchNs);
            finishInputTracking(sink, "scroll",
                sEnqueueNs, startNs, afterDispatchNs - startNs, afterCbNs - afterDispatchNs);
        });
    }

    private boolean dispatchWheelScroll(int x, int y, float vscroll) {
        try {
            View target = findTopVisibleWindowView();
            if(target == null) {
                target = sessionRoot;
            }
            if(target == null) {
                return false;
            }
            float localX = x;
            float localY = y;
            if(target != sessionRoot) {
                Rect winFrame = getWindowFrame(target);
                if(winFrame != null) {
                    localX -= winFrame.left;
                    localY -= winFrame.top;
                }
            }
            long nowMs = syntheticTimeNanos / 1_000_000L;
            MotionEvent.PointerProperties pp = new MotionEvent.PointerProperties();
            pp.id = 0;
            pp.toolType = MotionEvent.TOOL_TYPE_MOUSE;
            MotionEvent.PointerCoords pc = new MotionEvent.PointerCoords();
            pc.x = localX;
            pc.y = localY;
            pc.setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll);
            MotionEvent ev = MotionEvent.obtain(
                nowMs, nowMs, MotionEvent.ACTION_SCROLL, 1,
                new MotionEvent.PointerProperties[] {pp},
                new MotionEvent.PointerCoords[] {pc},
                0, 0, 1.0f, 1.0f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
            boolean res = target.dispatchGenericMotionEvent(ev);
            ev.recycle();
            return res;
        } catch(Throwable ignored) {
            return false;
        }
    }

    private void dispatchScrollDragFallback(int x, int y, double delta) {
        int dy = (int) Math.round(-delta * 48.0);
        int touchSlop = Math.max(8, Math.round(8f * density));
        if(Math.abs(dy) <= touchSlop) {
            return;
        }
        try {
            View target = findTopVisibleWindowView();
            if(target == null) {
                target = sessionRoot;
            }
            if(target == null) {
                return;
            }
            float localX = x;
            float localY = y;
            if(target != sessionRoot) {
                Rect winFrame = getWindowFrame(target);
                if(winFrame != null) {
                    localX -= winFrame.left;
                    localY -= winFrame.top;
                }
            }
            int dir = delta > 0.0 ? 1 : -1;
            if(!hasVerticallyScrollableViewAt(target, localX, localY, dir)) {
                return;
            }
            long downMs = syntheticTimeNanos / 1_000_000L;
            MotionEvent down = MotionEvent.obtain(downMs, downMs, MotionEvent.ACTION_DOWN, localX, localY, 0);
            down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            target.dispatchTouchEvent(down);
            down.recycle();

            MotionEvent move1 = MotionEvent.obtain(
                downMs, downMs + 8L, MotionEvent.ACTION_MOVE, localX, localY + dy / 2f, 0);
            move1.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            target.dispatchTouchEvent(move1);
            move1.recycle();

            MotionEvent move2 = MotionEvent.obtain(
                downMs, downMs + 16L, MotionEvent.ACTION_MOVE, localX, localY + dy, 0);
            move2.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            target.dispatchTouchEvent(move2);
            move2.recycle();

            //end synthetic drag with ACTION_CANCEL so child views never fire OnClickListener on release
            MotionEvent cancel = MotionEvent.obtain(
                downMs, downMs + 16L, MotionEvent.ACTION_CANCEL, localX, localY + dy, 0);
            cancel.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            target.dispatchTouchEvent(cancel);
            cancel.recycle();
        } catch(Throwable ignored) {
        }
    }

    private static boolean hasVerticallyScrollableViewAt(View v, float x, float y, int dir) {
        if(v == null || v.getVisibility() != View.VISIBLE) {
            return false;
        }
        if(x < 0f || y < 0f || x >= v.getWidth() || y >= v.getHeight()) {
            return false;
        }
        if(v.canScrollVertically(dir)) {
            return true;
        }
        if(v instanceof ViewGroup vg) {
            int sx = v.getScrollX();
            int sy = v.getScrollY();
            for(int i = vg.getChildCount() - 1; i >= 0; i--) {
                View child = vg.getChildAt(i);
                float cx = x + sx - child.getLeft() - child.getTranslationX();
                float cy = y + sy - child.getTop() - child.getTranslationY();
                if(hasVerticallyScrollableViewAt(child, cx, cy, dir)) {
                    return true;
                }
            }
        }
        return false;
    }

    private View findTopVisibleWindowView() {
        List<?> views = getWindowManagerViews();
        if(views == null) {
            return null;
        }
        for(int i = views.size() - 1; i >= 0; i--) {
            Object rawView = views.get(i);
            if(rawView instanceof View v && v.getVisibility() == View.VISIBLE
                    && !v.getClass().getName().contains("SoftKeyboardBar")) {
                return v;
            }
        }
        return null;
    }

    private static Rect getWindowFrame(View v) {
        try {
            Object vri = getViewRootImpl(v);
            if(vri == null) {
                return null;
            }
            ensureVriFields(vri);
            if(cachedVriWinFrameField == null) {
                return null;
            }
            Object raw = cachedVriWinFrameField.get(vri);
            return raw instanceof Rect ? (Rect) raw : null;
        } catch(Throwable ignored) {
            return null;
        }
    }

    private void dispatchTouchSingle(RenderSession.TouchEventType type, int x, int y) {
        if(!hasSecondaryWindows()) {
            session.triggerTouchEvent(type, x, y);
            return;
        }
        boolean[] handled = {false};
        session.execute(() -> {
            handled[0] = dispatchTouchToSecondaryWindow(type, x, y);
        });
        if(!handled[0]) {
            session.triggerTouchEvent(type, x, y);
        }
    }

    private boolean dispatchTouchToSecondaryWindow(RenderSession.TouchEventType type, int x, int y) {
        try {
            List<?> views = getWindowManagerViews();
            if(views == null || views.size() < 2) {
                return false;
            }
            for(int i = views.size() - 1; i >= 1; i--) {
                Object rawView = views.get(i);
                if(!(rawView instanceof View)) {
                    continue;
                }
                View v = (View) rawView;
                if(v.getVisibility() != View.VISIBLE || v.getClass().getName().contains("SoftKeyboardBar")) {
                    continue;
                }
                Object vri = getViewRootImpl(v);
                if(vri == null) {
                    continue;
                }
                ensureVriFields(vri);
                Object rawFrame = cachedVriWinFrameField != null ? cachedVriWinFrameField.get(vri) : null;
                if(!(rawFrame instanceof Rect)) {
                    continue;
                }
                Rect winFrame = (Rect) rawFrame;
                Object rawAttrs = cachedVriWinAttrsField != null ? cachedVriWinAttrsField.get(vri) : null;
                WindowManager.LayoutParams lp = rawAttrs instanceof WindowManager.LayoutParams
                    ? (WindowManager.LayoutParams) rawAttrs : null;
                if(lp != null && (lp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
                    continue;
                }
                boolean inside = x >= winFrame.left && x < winFrame.right
                    && y >= winFrame.top && y < winFrame.bottom;
                boolean notTouchModal = lp != null
                    && (lp.flags & (WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)) != 0;
                if(!inside && notTouchModal) {
                    if(type == RenderSession.TouchEventType.PRESS
                            && (lp.flags & WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) != 0) {
                        long nowMs = syntheticTimeNanos / 1_000_000L;
                        MotionEvent outsideEv = MotionEvent.obtain(nowMs, nowMs, MotionEvent.ACTION_OUTSIDE,
                            x - winFrame.left, y - winFrame.top, 0);
                        outsideEv.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                        v.dispatchTouchEvent(outsideEv);
                        outsideEv.recycle();
                    }
                    continue;
                }
                float localX = x - winFrame.left;
                float localY = y - winFrame.top;
                long nowMs = syntheticTimeNanos / 1_000_000L;
                int action;
                if(type == RenderSession.TouchEventType.PRESS) {
                    action = MotionEvent.ACTION_DOWN;
                    secondaryTouchDownMs = nowMs;
                } else if(type == RenderSession.TouchEventType.DRAG) {
                    action = MotionEvent.ACTION_MOVE;
                } else {
                    action = MotionEvent.ACTION_UP;
                }
                MotionEvent ev = MotionEvent.obtain(secondaryTouchDownMs, nowMs, action, localX, localY, 0);
                ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                v.dispatchTouchEvent(ev);
                ev.recycle();
                return true;
            }
        } catch(Throwable ignored) {
        }
        return false;
    }

    public void dispatchKey(KeyEvent e) {
        if(e.getID() == KeyEvent.KEY_TYPED && e.getKeyCode() == KeyEvent.VK_UNDEFINED) {
            return;
        }
        if(apk.manifest.isTvApp && e.getID() == KeyEvent.KEY_PRESSED && e.getKeyCode() == KeyEvent.VK_ESCAPE) {
            handleBackPressed();
            return;
        }
        final long enqueueNs = System.nanoTime();
        executeOnSessionThread(() -> {
            PerfStats.Sink sink = perfSink;
            long startNs = sink != null ? System.nanoTime() : 0L;
            beginInputTracking(sink != null);
            advanceClock();
            boolean exitTouch = apk.manifest.isTvApp || isDirectionalOrConfirmKey(e.getKeyCode());
            if(exitTouch || hasSecondaryWindows() || sessionRoot == null || sessionRoot.findFocus() == null) {
                session.execute(() -> {
                    View target = findTopVisibleWindowView();
                    if(target == null) {
                        target = sessionRoot;
                    }
                    if(target != null) {
                        ensureWindowFocusAndMode(target, exitTouch);
                    }
                });
            }
            session.triggerKeyEvent(e);
            long afterDispatchNs = sink != null ? System.nanoTime() : 0L;
            advanceClockAndExecuteCallbacks();
            long afterCbNs = sink != null ? System.nanoTime() : 0L;
            renderFrame(afterCbNs - afterDispatchNs);
            finishInputTracking(sink, "key",
                enqueueNs, startNs, afterDispatchNs - startNs, afterCbNs - afterDispatchNs);
        });
    }

    private static boolean isDirectionalOrConfirmKey(int keyCode) {
        return keyCode == KeyEvent.VK_UP
            || keyCode == KeyEvent.VK_DOWN
            || keyCode == KeyEvent.VK_LEFT
            || keyCode == KeyEvent.VK_RIGHT
            || keyCode == KeyEvent.VK_TAB
            || keyCode == KeyEvent.VK_ENTER
            || keyCode == KeyEvent.VK_SPACE;
    }

    private void ensureWindowFocusAndMode(View root, boolean exitTouchMode) {
        if(root == null) {
            return;
        }
        try {
            Object vri = getViewRootImpl(root);
            if(vri == null) {
                return;
            }
            ensureVriFields(vri);
            Object attach = cachedVriAttachInfoField != null ? cachedVriAttachInfoField.get(vri) : null;
            if(attach != null) {
                ensureAttachFields(attach);
                if(cachedAttachHasFocusField != null && !cachedAttachHasFocusField.getBoolean(attach)) {
                    cachedAttachHasFocusField.setBoolean(attach, true);
                    root.dispatchWindowFocusChanged(true);
                }
            }
            if(exitTouchMode && cachedVriEnsureTouchModeMethod != null) {
                cachedVriEnsureTouchModeMethod.invoke(vri, false);
            }
            if(root.findFocus() == null) {
                focusFirstFocusable(root);
            }
        } catch(Throwable ignored) {
            //ignore focus fallback if AttachInfo differs
        }
    }

    private static boolean focusFirstFocusable(View root) {
        return focusMatchingView(root, true) || focusMatchingView(root, false);
    }

    private static boolean focusMatchingView(View v, boolean composeOnly) {
        if(v == null || v.getVisibility() != View.VISIBLE) {
            return false;
        }
        boolean matches = composeOnly
            ? v.getClass().getName().contains("AndroidComposeView")
            : v != v.getRootView();
        if(matches && v.isFocusable() && v.requestFocus()) {
            return true;
        }
        if(v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for(int i = 0; i < vg.getChildCount(); i++) {
                if(focusMatchingView(vg.getChildAt(i), composeOnly)) {
                    return true;
                }
            }
        }
        return false;
    }

    public void resize(int newW, int newH) {
        if(!isCurrentActivityResizable()) {
            return;
        }
        if(newW < 1 || newH < 1 || (newW == widthPx && newH == heightPx)) {
            return;
        }
        final long enqueueNs = System.nanoTime();
        runOnSessionThread(() -> {
            PerfStats.Sink sink = perfSink;
            long startNs = sink != null ? System.nanoTime() : 0L;
            beginInputTracking(sink != null);
            int oldW = widthPx;
            int oldH = heightPx;
            widthPx = newW;
            heightPx = newH;
            session.updateHardwareConfiguration(LayoutlibEngine.buildHardwareConfig(newW, newH, density));
            session.execute(() -> applyResizeState(oldW, oldH, newW, newH));
            long afterDispatchNs = sink != null ? System.nanoTime() : 0L;
            //render before Choreographer traversal so RenderSessionImpl.measureLayout forces layout while ViewRootImpl is scheduled
            renderFrame(0L);
            if(hasOrphanedLayoutRequest()) {
                session.execute(this::ensureLayoutRequestChain);
            }
            long beforeCbNs = sink != null ? System.nanoTime() : 0L;
            advanceClockAndExecuteCallbacks();
            long afterCbNs = sink != null ? System.nanoTime() : 0L;
            renderFrame(afterCbNs - beforeCbNs);
            long totalCbNs = afterCbNs - beforeCbNs;
            if(apk.manifest.isTvApp) {
                session.execute(() -> ensureWindowFocusAndMode(sessionRoot, true));
                long b3 = sink != null ? System.nanoTime() : 0L;
                advanceClockAndExecuteCallbacks();
                long a3 = sink != null ? System.nanoTime() : 0L;
                totalCbNs += (a3 - b3);
                renderFrame(a3 - b3);
            }
            finishInputTracking(sink, "resize",
                enqueueNs, startNs, afterDispatchNs - startNs, totalCbNs);
            return null;
        });
    }

    private void applyResizeState(int oldW, int oldH, int newW, int newH) {
        try {
            //BridgeRenderSession.updateHardwareConfiguration skips buffer and measure reset in layoutlib 17.0.4
            Field sessionImplField = session.getClass().getDeclaredField("mSession");
            sessionImplField.setAccessible(true);
            Object sessionImpl = sessionImplField.get(session);
            if(sessionImpl != null) {
                Field mwField = sessionImpl.getClass().getDeclaredField("mMeasuredScreenWidth");
                mwField.setAccessible(true);
                mwField.setInt(sessionImpl, -1);
                Field mhField = sessionImpl.getClass().getDeclaredField("mMeasuredScreenHeight");
                mhField.setAccessible(true);
                mhField.setInt(sessionImpl, -1);
                sessionImpl.getClass().getMethod("invalidateRenderingSize").invoke(sessionImpl);
            }
        } catch(Throwable ignored) {
        }

        int dpi = Math.max(120, Math.round(density * 160f));
        float effectiveDensity = dpi / 160f;
        int oldWDp = Math.max(1, Math.round(oldW / effectiveDensity));
        int oldHDp = Math.max(1, Math.round(oldH / effectiveDensity));
        int wDp = Math.max(1, Math.round(newW / effectiveDensity));
        int hDp = Math.max(1, Math.round(newH / effectiveDensity));
        int swDp = Math.min(wDp, hDp);
        int orient = wDp > hDp ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        int scrSize = swDp >= 720
            ? Configuration.SCREENLAYOUT_SIZE_XLARGE
            : (swDp >= 600 ? Configuration.SCREENLAYOUT_SIZE_LARGE : Configuration.SCREENLAYOUT_SIZE_NORMAL);

        BridgeContext baseCtx = RenderAction.getCurrentContext();
        Configuration cfg = null;
        if(baseCtx != null) {
            ApkRenderResources arr = resolveApkRenderResources(baseCtx);
            if(arr != null) {
                arr.reloadForDisplayConfig(wDp, hDp, apk.manifest.isTvApp);
            } else {
                apk.resources.setDisplayConfig(wDp, hDp, apk.manifest.isTvApp);
            }
            android.util.DisplayMetrics resDm = baseCtx.getResources().getDisplayMetrics();
            resDm.widthPixels = newW;
            resDm.heightPixels = newH;
            try {
                Field mMetricsField = BridgeContext.class.getDeclaredField("mMetrics");
                mMetricsField.setAccessible(true);
                Object rawMetrics = mMetricsField.get(baseCtx);
                if(rawMetrics instanceof android.util.DisplayMetrics dm) {
                    dm.widthPixels = newW;
                    dm.heightPixels = newH;
                }
            } catch(Throwable ignored) {
            }
            try {
                Field diField = BridgeContext.class.getDeclaredField("mDisplayInfo");
                diField.setAccessible(true);
                Object di = diField.get(baseCtx);
                if(di != null) {
                    setIntField(di, "logicalWidth", newW);
                    setIntField(di, "logicalHeight", newH);
                    setIntField(di, "appWidth", newW);
                    setIntField(di, "appHeight", newH);
                }
            } catch(Throwable ignored) {
            }
            Configuration baseCfg = baseCtx.getConfiguration();
            applyDisplayConfigToConfiguration(baseCfg, newW, newH, wDp, hDp, swDp, orient, scrSize);
            cfg = baseCtx.getResources().getConfiguration();
            if(cfg != null) {
                applyDisplayConfigToConfiguration(cfg, newW, newH, wDp, hDp, swDp, orient, scrSize);
                baseCtx.getResources().updateConfiguration(cfg, resDm);
            }
        }

        try {
            Class<?> wmgCls = Class.forName("android.view.WindowManagerGlobal");
            Object wmg = wmgCls.getMethod("getInstance").invoke(null);
            Field viewsField = wmgCls.getDeclaredField("mViews");
            viewsField.setAccessible(true);
            Object rawViews = viewsField.get(wmg);
            if(rawViews instanceof List<?> views && !views.isEmpty() && views.get(0) instanceof View win0) {
                Rect winFrame = getWindowFrame(win0);
                if(winFrame != null) {
                    winFrame.set(0, 0, newW, newH);
                }
                win0.requestLayout();
            }
        } catch(Throwable ignored) {
        }

        ActivityRecord top = backStack.peek();
        boolean needsRecreate = top != null
            && (apk.manifest.getActivityConfigChanges(top.className) & 0x0400) == 0
            && apk.resources.hasLayoutChange(oldWDp, oldHDp, wDp, hDp, apk.manifest.isTvApp);

        if(cfg != null) {
            try {
                if(application != null) {
                    application.onConfigurationChanged(cfg);
                }
            } catch(Throwable ignored) {
            }
        }

        if(needsRecreate && recreateTopActivity(top)) {
            ensureLayoutRequestChain();
            return;
        }

        if(cfg != null) {
            if(top != null) {
                try {
                    android.util.DisplayMetrics actDm = top.activity.getResources().getDisplayMetrics();
                    actDm.widthPixels = newW;
                    actDm.heightPixels = newH;
                    Configuration actCfg = top.activity.getResources().getConfiguration();
                    applyDisplayConfigToConfiguration(actCfg, newW, newH, wDp, hDp, swDp, orient, scrSize);
                    top.activity.getResources().updateConfiguration(actCfg != null ? actCfg : cfg, actDm);
                    top.activity.onConfigurationChanged(cfg);
                } catch(Throwable ignored) {
                }
            }
            if(sessionRoot != null) {
                sessionRoot.dispatchConfigurationChanged(cfg);
            }
        }

        boolean edge = top != null && top.window.isEdgeToEdge();
        applyStatusBarInsets(edge);
        if(sessionRoot != null) {
            sessionRoot.forceLayout();
            sessionRoot.requestLayout();
        }
        ensureLayoutRequestChain();
    }

    private boolean hasOrphanedLayoutRequest() {
        View cur = sessionRoot;
        while(cur != null && cur.getParent() instanceof View parent) {
            if(cur.isLayoutRequested() && !parent.isLayoutRequested()) {
                return true;
            }
            cur = parent;
        }
        return false;
    }

    private void ensureLayoutRequestChain() {
        View cur = sessionRoot;
        while(cur != null && cur.getParent() instanceof View parent) {
            //propagate upward if an intermediate container like mContentRoot had PFLAG_FORCE_LAYOUT set alone
            if(cur.isLayoutRequested() && !parent.isLayoutRequested()) {
                parent.requestLayout();
                return;
            }
            cur = parent;
        }
    }

    private static void applyDisplayConfigToConfiguration(Configuration cfg, int widthPx, int heightPx,
            int wDp, int hDp, int swDp, int orient, int scrSize) {
        if(cfg == null) {
            return;
        }
        cfg.screenWidthDp = wDp;
        cfg.screenHeightDp = hDp;
        cfg.smallestScreenWidthDp = swDp;
        cfg.orientation = orient;
        cfg.screenLayout = (cfg.screenLayout & ~Configuration.SCREENLAYOUT_SIZE_MASK) | scrSize;
        if(cfg.windowConfiguration != null) {
            Rect bounds = new Rect(0, 0, widthPx, heightPx);
            cfg.windowConfiguration.setBounds(bounds);
            cfg.windowConfiguration.setMaxBounds(bounds);
            cfg.windowConfiguration.setAppBounds(bounds);
        }
    }

    private boolean recreateTopActivity(ActivityRecord oldRec) {
        if(oldRec == null) {
            return false;
        }
        try {
            Bundle savedState = new Bundle();
            ActivityBootstrap.performSaveInstanceState(instrumentation, oldRec.activity, savedState);
            //strip deprecated platform FragmentManager state since attachHost(null) cannot reinstantiate it
            savedState.remove("android:fragments");
            Object nci = ActivityBootstrap.retainNonConfigurationInstances(oldRec.activity);
            ActivityBootstrap.performPause(instrumentation, oldRec.activity);
            ActivityBootstrap.performStop(instrumentation, oldRec.activity);
            ActivityBootstrap.performDestroy(instrumentation, oldRec.activity);

            ComponentName comp = oldRec.intent != null && oldRec.intent.getComponent() != null
                ? oldRec.intent.getComponent()
                : new ComponentName(apk.manifest.packageName, oldRec.className);
            Intent relaunchIntent = oldRec.intent != null ? oldRec.intent : new Intent(Intent.ACTION_MAIN);
            ActivityRecord recreated = createAndMountActivity(oldRec.className, comp, relaunchIntent, savedState, nci);
            backStack.pop();
            backStack.push(recreated);
            notifyActivityMetadata(recreated);
            return true;
        } catch(Throwable t) {
            System.err.println("[layoutlib] Activity recreate on resize failed for "
                + oldRec.className + ": " + t.getMessage());
            t.printStackTrace(System.err);
            return false;
        }
    }

    private void applyDarkModeState(boolean dark) {
        int newUiMode = LayoutlibEngine.buildUiMode(apk.manifest.isTvApp, dark);
        try {
            Field sessionImplField = session.getClass().getDeclaredField("mSession");
            sessionImplField.setAccessible(true);
            Object sessionImpl = sessionImplField.get(session);
            if(sessionImpl != null) {
                Field paramsField = RenderAction.class.getDeclaredField("mParams");
                paramsField.setAccessible(true);
                Object rawParams = paramsField.get(sessionImpl);
                if(rawParams instanceof RenderParams rp) {
                    rp.setUiMode(newUiMode);
                }
            }
        } catch(Throwable ignored) {
        }

        try {
            android.app.UiModeManager.invalidateNightModeCache();
        } catch(Throwable ignored) {
        }

        BridgeContext baseCtx = RenderAction.getCurrentContext();
        Configuration cfg = null;
        if(baseCtx != null) {
            ApkRenderResources arr = resolveApkRenderResources(baseCtx);
            if(arr != null) {
                arr.reloadForNightMode(dark);
            } else {
                apk.resources.setNightMode(dark);
            }
            Configuration baseCfg = baseCtx.getConfiguration();
            if(baseCfg != null) {
                baseCfg.uiMode = newUiMode;
            }
            cfg = baseCtx.getResources().getConfiguration();
            if(cfg != null) {
                cfg.uiMode = newUiMode;
                baseCtx.getResources().updateConfiguration(cfg, baseCtx.getResources().getDisplayMetrics());
            }
        }

        ActivityRecord top = backStack.peek();
        if(cfg != null) {
            try {
                if(application != null) {
                    application.onConfigurationChanged(cfg);
                }
            } catch(Throwable ignored) {
            }
            if(top != null) {
                try {
                    Configuration actCfg = top.activity.getResources().getConfiguration();
                    if(actCfg != null) {
                        actCfg.uiMode = newUiMode;
                        top.activity.getResources().updateConfiguration(
                            actCfg, top.activity.getResources().getDisplayMetrics());
                    }
                    top.activity.onConfigurationChanged(cfg);
                    top.window.applyThemeWindowBackground();
                } catch(Throwable ignored) {
                }
            }
            if(sessionRoot != null) {
                sessionRoot.dispatchConfigurationChanged(cfg);
                sessionRoot.invalidate();
            }
        }
    }

    private static ApkRenderResources resolveApkRenderResources(BridgeContext ctx) {
        if(ctx == null) {
            return null;
        }
        RenderResources rr = ctx.getRenderResources();
        for(int depth = 0; depth < 4 && rr != null; depth++) {
            if(rr instanceof ApkRenderResources arr) {
                return arr;
            }
            try {
                Field baseField = rr.getClass().getDeclaredField("mBaseResources");
                baseField.setAccessible(true);
                Object base = baseField.get(rr);
                rr = base instanceof RenderResources next ? next : null;
            } catch(Throwable ignored) {
                break;
            }
        }
        return null;
    }

    private static void setIntField(Object target, String fieldName, int value) {
        try {
            Field f = target.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            f.setInt(target, value);
        } catch(Throwable ignored) {
        }
    }

    public void tickCallbacks() {
        if(sessionExecutor.isShutdown() || !tickPending.compareAndSet(false, true)) {
            return;
        }
        executeOnSessionThread(() -> {
            tickPending.set(false);
            PerfStats.Sink sink = perfSink;
            advanceClock();
            long t0 = sink != null ? System.nanoTime() : 0L;
            boolean ran = executeCallbacksTrackWork();
            long cbNs = sink != null ? System.nanoTime() - t0 : 0L;
            boolean rendered = ran || VideoSurfaceRegistry.hasDirty();
            if(rendered) {
                lastVideoRenderMs = System.currentTimeMillis();
                renderFrame(cbNs);
            }
            if(sink != null) {
                sink.onTick(cbNs, ran, rendered);
            }
        });
    }

    void runBenchFrame(boolean forceRender) {
        runOnSessionThread(() -> {
            PerfStats.Sink sink = perfSink;
            advanceClock();
            long t0 = sink != null ? System.nanoTime() : 0L;
            boolean ran = executeCallbacksTrackWork();
            long cbNs = sink != null ? System.nanoTime() - t0 : 0L;
            boolean rendered = forceRender || ran || VideoSurfaceRegistry.hasDirty();
            if(rendered) {
                lastVideoRenderMs = System.currentTimeMillis();
                renderFrame(cbNs);
            }
            if(sink != null) {
                sink.onTick(cbNs, ran, rendered);
            }
            return null;
        });
    }

    private boolean executeCallbacksTrackWork() {
        long hBefore = android.os.Handler_Delegate.getExecutionCount();
        long cBefore = MessageQueueBridge.getChoreographerCallbackCount();
        boolean ret = session.executeCallbacks(syntheticTimeNanos);
        return ret
            || android.os.Handler_Delegate.getExecutionCount() != hBefore
            || MessageQueueBridge.getChoreographerCallbackCount() != cBefore;
    }

    private void beginInputTracking(boolean enabled) {
        trackingInput = enabled;
        currentInputRenderCount = 0;
        currentInputRenderNs = 0L;
    }

    private void finishInputTracking(PerfStats.Sink sink, String kind,
            long enqueueNs, long startNs, long dispatchNs, long cbNs) {
        int rCount = currentInputRenderCount;
        long rNs = currentInputRenderNs;
        trackingInput = false;
        if(sink != null) {
            long totalNs = System.nanoTime() - enqueueNs;
            long queueWaitNs = Math.max(0L, startNs - enqueueNs);
            sink.onInput(kind, queueWaitNs, dispatchNs, cbNs, rNs, totalNs, rCount, latestFrame);
        }
    }

    private void onVideoFrameAvailable() {
        long now = System.currentTimeMillis();
        if(now - lastVideoRenderMs < 16L) {
            return;
        }
        if(sessionExecutor.isShutdown() || !videoRenderPending.compareAndSet(false, true)) {
            return;
        }
        executeOnSessionThread(() -> {
            videoRenderPending.set(false);
            if(VideoSurfaceRegistry.hasDirty()) {
                lastVideoRenderMs = System.currentTimeMillis();
                advanceClock();
                session.executeCallbacks(syntheticTimeNanos);
                renderFrame();
            }
        });
    }

    public void shutdown() {
        //clear app crash handlers before tearing down session threads and resources
        activeStatusBarInsetPx = 0;
        Thread.setDefaultUncaughtExceptionHandler(null);
        ActivityBootstrap.setStartActivityHook(null);
        ActivityBootstrap.setFinishActivityHook(null);
        ActivityBootstrap.setToastHook(null);
        toastOverlay.clear();
        MacSystemBridge.setAppearanceListener(null);
        try {
            runOnSessionThread(() -> {
                session.execute(() -> {
                    for(Service svc : activeServices.values()) {
                        try {
                            svc.onDestroy();
                        } catch(Throwable ignored) {
                        }
                    }
                    activeServices.clear();
                    while(!backStack.isEmpty()) {
                        ActivityRecord rec = backStack.pop();
                        try {
                            ActivityBootstrap.performPause(instrumentation, rec.activity);
                            ActivityBootstrap.performStop(instrumentation, rec.activity);
                            ActivityBootstrap.performDestroy(instrumentation, rec.activity);
                        } catch(Exception ignored) {
                        }
                    }
                });
                session.dispose();
                return null;
            });
        } catch(Exception ignored) {
        } finally {
            VideoSurfaceRegistry.setOnFrameAvailableListener(null);
            VideoSurfaceRegistry.releaseAll();
            RenderEffectCache.releaseAll();
            AudioTrackBridge.releaseAll();
            MediaCodecBridge.releaseAll();
            MediaMetadataBridge.releaseAll();
            sessionExecutor.shutdownNow();
            try {
                frameworkZip.close();
            } catch(IOException ignored) {
            }
            try {
                apkZip.close();
            } catch(IOException ignored) {
            }
            try {
                apk.close();
            } catch(IOException ignored) {
            }
            //leave appClassLoader open during teardown so background threads do not hit NoClassDefFoundError before exit
        }
    }

    private void mountDecorView(View decorView) {
        sessionRoot.removeAllViews();
        if(decorView.getParent() instanceof ViewGroup) {
            ((ViewGroup) decorView.getParent()).removeView(decorView);
        }
        sessionRoot.addView(decorView, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void advanceClock() {
        advanceClockTo(System.nanoTime());
    }

    private void advanceClockTo(long nowNanos) {
        long targetNanos = 1_000_000_000L + Math.max(0L, nowNanos - bootNanos);
        syntheticTimeNanos = Math.max(syntheticTimeNanos, targetNanos);
        session.setSystemTimeNanos(syntheticTimeNanos);
        session.setSystemBootTimeNanos(1_000_000_000L);
        session.setElapsedFrameTimeNanos(16_000_000L);
    }

    private void advanceClockAndExecuteCallbacks() {
        for(int i = 0; i < 4; i++) {
            advanceClock();
            if(!session.executeCallbacks(syntheticTimeNanos)) {
                break;
            }
        }
    }

    private void renderFrame() {
        renderFrame(0L);
    }

    private void renderFrame(long callbacksNs) {
        PerfStats.Sink sink = perfSink;
        boolean measure = sink != null || trackingInput;
        long t0 = measure ? System.nanoTime() : 0L;
        boolean checkSecondary = hasSecondaryWindows();
        boolean secondaryDismissed = !checkSecondary && hadSecondaryWindows;
        hadSecondaryWindows = checkSecondary;
        boolean needPre = checkSecondary || secondaryDismissed || VideoSurfaceRegistry.hasDirty();
        boolean[] attachedSecondary = {false};
        if(needPre) {
            session.execute(() -> {
                if(checkSecondary) {
                    attachedSecondary[0] = enableHardwareAccelOnSecondaryWindows();
                } else if(secondaryDismissed) {
                    try {
                        invalidateWin0RootRenderer(getWin0Renderer(getWindowManagerViews()));
                    } catch(Throwable ignored) {
                    }
                }
                VideoSurfaceRegistry.invalidateIfDirty();
            });
        }
        long t1 = sink != null ? System.nanoTime() : 0L;
        long t2 = 0L;
        long t3 = 0L;
        Result res;
        try {
            res = session.render();
            if(sink != null) {
                t2 = System.nanoTime();
            }
        } finally {
            if(sink != null && t2 == 0L) {
                t2 = System.nanoTime();
            }
            if(attachedSecondary[0] || hasSecondaryWindows()) {
                session.execute(this::detachSecondaryRenderers);
            }
            if(sink != null) {
                t3 = System.nanoTime();
            }
        }
        if(res != null && !res.isSuccess() && res.getException() != null) {
            res.getException().printStackTrace(System.err);
        }
        BufferedImage frame = LayoutlibEngine.extractImageInto(session, frameBuffers[frameBufferIdx]);
        long t4 = measure ? System.nanoTime() : 0L;
        if(frame != null) {
            frameBuffers[frameBufferIdx] = frame;
            frameBufferIdx = (frameBufferIdx + 1) % frameBuffers.length;
            latestFrame = frame;
            Consumer<BufferedImage> cb = onFrameUpdated;
            if(cb != null) {
                cb.accept(frame);
            }
        }
        dispatchFrameCommitCallbacks();
        long t5 = measure ? System.nanoTime() : 0L;
        if(measure) {
            long totalNs = t5 - t0;
            if(trackingInput) {
                currentInputRenderCount++;
                currentInputRenderNs += totalNs;
            }
            if(sink != null) {
                sink.onFrame(callbacksNs, t1 - t0, t2 - t1, t3 - t2, t4 - t3, totalNs, frame);
            }
        }
    }

    private void detachSecondaryRenderers() {
        try {
            List<?> views = getWindowManagerViews();
            if(views == null || views.size() < 2) {
                return;
            }
            for(int i = 1; i < views.size(); i++) {
                Object winObj = views.get(i);
                if(!(winObj instanceof View)) {
                    continue;
                }
                Object vri = getViewRootImpl((View) winObj);
                if(vri == null) {
                    continue;
                }
                ensureVriFields(vri);
                Object attach = cachedVriAttachInfoField != null ? cachedVriAttachInfoField.get(vri) : null;
                if(attach == null) {
                    continue;
                }
                ensureAttachFields(attach);
                if(cachedAttachRendererField != null) {
                    cachedAttachRendererField.set(attach, null);
                }
            }
        } catch(Throwable ignored) {
            //ignore secondary window detach fallback
        }
    }

    private boolean enableHardwareAccelOnSecondaryWindows() {
        boolean anyAttached = false;
        try {
            List<?> views = getWindowManagerViews();
            if(views == null || views.size() < 2) {
                return false;
            }
            Object win0Renderer = getWin0Renderer(views);
            if(win0Renderer == null) {
                return false;
            }
            for(int i = 1; i < views.size(); i++) {
                Object winObj = views.get(i);
                if(!(winObj instanceof View)) {
                    continue;
                }
                View winView = (View) winObj;
                if(winView.getVisibility() != View.VISIBLE || winView.getClass().getName().contains("SoftKeyboardBar")) {
                    continue;
                }
                Object vri = getViewRootImpl(winView);
                if(vri == null) {
                    continue;
                }
                Object attach = cachedVriAttachInfoField.get(vri);
                if(attach == null) {
                    continue;
                }
                boolean hw = cachedAttachHwAccelField.getBoolean(attach);
                Object tr = cachedAttachRendererField.get(attach);
                if(!hw || tr == null) {
                    cachedAttachHwAccelField.setBoolean(attach, true);
                    cachedAttachRendererField.set(attach, win0Renderer);
                    winView.invalidate();
                }
                anyAttached = true;
                centerResizedWindowFrame(vri, attach, winView);
            }
            if(anyAttached) {
                invalidateWin0RootRenderer(win0Renderer);
            }
        } catch(Throwable ignored) {
            //ignore secondary window reflection fallback
        }
        return anyAttached;
    }

    private static Object getWin0Renderer(List<?> views) throws Exception {
        if(views == null || views.isEmpty() || !(views.get(0) instanceof View)) {
            return null;
        }
        Object vri0 = getViewRootImpl((View) views.get(0));
        if(vri0 == null) {
            return null;
        }
        ensureVriFields(vri0);
        Object attach0 = cachedVriAttachInfoField != null ? cachedVriAttachInfoField.get(vri0) : null;
        if(attach0 == null) {
            return null;
        }
        ensureAttachFields(attach0);
        return cachedAttachRendererField != null ? cachedAttachRendererField.get(attach0) : null;
    }

    private static void invalidateWin0RootRenderer(Object win0Renderer) {
        if(win0Renderer == null) {
            return;
        }
        try {
            if(cachedRendererInvalidateRootMethod == null) {
                cachedRendererInvalidateRootMethod = win0Renderer.getClass().getDeclaredMethod("invalidateRoot");
                cachedRendererInvalidateRootMethod.setAccessible(true);
            }
            cachedRendererInvalidateRootMethod.invoke(win0Renderer);
        } catch(Throwable ignored) {
        }
    }

    private void centerResizedWindowFrame(Object vri, Object attach, View winView) {
        try {
            int w = winView.getWidth();
            int h = winView.getHeight();
            if(w < 1 || h < 1 || (w >= widthPx && h >= heightPx)) {
                return;
            }
            ensureVriFields(vri);
            Object rawFrame = cachedVriWinFrameField != null ? cachedVriWinFrameField.get(vri) : null;
            if(!(rawFrame instanceof Rect)) {
                return;
            }
            Rect winFrame = (Rect) rawFrame;
            if(winFrame.left != 0 || winFrame.top != 0) {
                return;
            }
            Object rawAttrs = cachedVriWinAttrsField != null ? cachedVriWinAttrsField.get(vri) : null;
            WindowManager.LayoutParams lp = rawAttrs instanceof WindowManager.LayoutParams
                ? (WindowManager.LayoutParams) rawAttrs : null;
            int gravity = (lp != null && lp.gravity != 0) ? lp.gravity : (Gravity.TOP | Gravity.START);
            int lx = lp != null ? lp.x : 0;
            int ly = lp != null ? lp.y : 0;
            Gravity.apply(gravity, w, h, new Rect(0, 0, widthPx, heightPx), lx, ly, winFrame);
            ensureAttachFields(attach);
            if(cachedAttachWinLeftField != null) {
                cachedAttachWinLeftField.setInt(attach, winFrame.left);
            }
            if(cachedAttachWinTopField != null) {
                cachedAttachWinTopField.setInt(attach, winFrame.top);
            }
        } catch(Throwable ignored) {
        }
    }

    private static List<?> getWindowManagerViews() {
        if(!wmgInitAttempted) {
            wmgInitAttempted = true;
            try {
                Class<?> wmgCls = Class.forName("android.view.WindowManagerGlobal");
                Object wmg = wmgCls.getMethod("getInstance").invoke(null);
                Field viewsField = wmgCls.getDeclaredField("mViews");
                viewsField.setAccessible(true);
                Object rawViews = viewsField.get(wmg);
                if(rawViews instanceof List<?>) {
                    cachedWmgViews = (List<?>) rawViews;
                }
                cachedGetVriMethod = View.class.getMethod("getViewRootImpl");
            } catch(Throwable ignored) {
            }
        }
        return cachedWmgViews;
    }

    private static boolean hasSecondaryWindows() {
        List<?> views = getWindowManagerViews();
        return views != null && views.size() >= 2;
    }

    private static Object getViewRootImpl(View v) throws Exception {
        if(cachedGetVriMethod == null) {
            cachedGetVriMethod = View.class.getMethod("getViewRootImpl");
        }
        return cachedGetVriMethod.invoke(v);
    }

    private static void ensureVriFields(Object vri) {
        if(cachedVriAttachInfoField != null || vri == null) {
            return;
        }
        try {
            Class<?> cls = vri.getClass();
            cachedVriAttachInfoField = cls.getDeclaredField("mAttachInfo");
            cachedVriAttachInfoField.setAccessible(true);
            cachedVriWinFrameField = cls.getDeclaredField("mWinFrame");
            cachedVriWinFrameField.setAccessible(true);
            cachedVriWinAttrsField = cls.getDeclaredField("mWindowAttributes");
            cachedVriWinAttrsField.setAccessible(true);
            cachedVriEnsureTouchModeMethod = cls.getDeclaredMethod("ensureTouchModeLocally", boolean.class);
            cachedVriEnsureTouchModeMethod.setAccessible(true);
        } catch(Throwable ignored) {
        }
    }

    private static void ensureAttachFields(Object attach) {
        if(cachedAttachRendererField != null || attach == null) {
            return;
        }
        try {
            Class<?> cls = attach.getClass();
            cachedAttachRendererField = cls.getDeclaredField("mThreadedRenderer");
            cachedAttachRendererField.setAccessible(true);
            cachedAttachHwAccelField = cls.getDeclaredField("mHardwareAccelerated");
            cachedAttachHwAccelField.setAccessible(true);
            cachedAttachHasFocusField = cls.getDeclaredField("mHasWindowFocus");
            cachedAttachHasFocusField.setAccessible(true);
            cachedAttachWinLeftField = cls.getDeclaredField("mWindowLeft");
            cachedAttachWinLeftField.setAccessible(true);
            cachedAttachWinTopField = cls.getDeclaredField("mWindowTop");
            cachedAttachWinTopField.setAccessible(true);
            cachedAttachTreeObserverField = cls.getDeclaredField("mTreeObserver");
            cachedAttachTreeObserverField.setAccessible(true);
        } catch(Throwable ignored) {
        }
    }

    private static void ensureVtoFields() {
        if(cachedVtoFrameCommitListField != null) {
            return;
        }
        try {
            Class<?> vtoCls = android.view.ViewTreeObserver.class;
            cachedVtoFrameCommitListField = vtoCls.getDeclaredField("mOnFrameCommitListeners");
            cachedVtoFrameCommitListField.setAccessible(true);
            cachedVtoCaptureFrameCommitMethod = vtoCls.getDeclaredMethod("captureFrameCommitCallbacks");
            cachedVtoCaptureFrameCommitMethod.setAccessible(true);
        } catch(Throwable ignored) {
        }
    }

    private android.view.ViewTreeObserver getTreeObserverIfPending(View v) {
        if(v == null) {
            return null;
        }
        try {
            Object vri = getViewRootImpl(v);
            if(vri == null) {
                return null;
            }
            ensureVriFields(vri);
            Object attach = cachedVriAttachInfoField != null ? cachedVriAttachInfoField.get(vri) : null;
            if(attach == null) {
                return null;
            }
            ensureAttachFields(attach);
            if(cachedAttachTreeObserverField == null) {
                return null;
            }
            Object rawVto = cachedAttachTreeObserverField.get(attach);
            if(!(rawVto instanceof android.view.ViewTreeObserver vto)) {
                return null;
            }
            ensureVtoFields();
            if(cachedVtoFrameCommitListField == null) {
                return null;
            }
            Object rawList = cachedVtoFrameCommitListField.get(vto);
            if(rawList instanceof List<?> list && !list.isEmpty()) {
                return vto;
            }
        } catch(Throwable ignored) {
        }
        return null;
    }

    private boolean hasPendingFrameCommitCallbacks() {
        if(getTreeObserverIfPending(sessionRoot) != null) {
            return true;
        }
        List<?> views = getWindowManagerViews();
        if(views != null) {
            for(int i = 0; i < views.size(); i++) {
                if(views.get(i) instanceof View v && v != sessionRoot && v.getVisibility() == View.VISIBLE) {
                    if(getTreeObserverIfPending(v) != null) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void dispatchFrameCommitCallbacks() {
        if(!hasPendingFrameCommitCallbacks()) {
            return;
        }
        session.execute(() -> {
            List<android.view.ViewTreeObserver> observers = new ArrayList<>();
            android.view.ViewTreeObserver rootVto = getTreeObserverIfPending(sessionRoot);
            if(rootVto != null) {
                observers.add(rootVto);
            }
            List<?> views = getWindowManagerViews();
            if(views != null) {
                for(int i = 0; i < views.size(); i++) {
                    if(views.get(i) instanceof View v && v.getVisibility() == View.VISIBLE) {
                        android.view.ViewTreeObserver vto = getTreeObserverIfPending(v);
                        if(vto != null && !observers.contains(vto)) {
                            observers.add(vto);
                        }
                    }
                }
            }
            for(android.view.ViewTreeObserver vto : observers) {
                try {
                    if(cachedVtoCaptureFrameCommitMethod == null) {
                        continue;
                    }
                    Object rawCaptured = cachedVtoCaptureFrameCommitMethod.invoke(vto);
                    if(rawCaptured instanceof List<?> callbacks) {
                        for(Object cb : callbacks) {
                            if(cb instanceof Runnable r) {
                                try {
                                    r.run();
                                } catch(Throwable t) {
                                    t.printStackTrace(System.err);
                                }
                            }
                        }
                    }
                } catch(Throwable ignored) {
                }
            }
        });
    }

    private void notifyTitleChanged(String title) {
        if(title != null) {
            lastReportedTitle = title;
        }
        Consumer<String> cb = onTitleUpdated;
        if(cb != null && title != null) {
            SwingUtilities.invokeLater(() -> cb.accept(title));
        }
    }

    private void notifyBackChanged() {
        ActivityRecord top = backStack.peek();
        boolean canGoBack = backStack.size() > 1 || (top != null && top.window.hasBackCallbacks());
        lastReportedBackEnabled = canGoBack;
        Consumer<Boolean> cb = onBackEnabledUpdated;
        if(cb != null) {
            SwingUtilities.invokeLater(() -> cb.accept(canGoBack));
        }
    }

    private void notifyEdgeToEdgeChanged(boolean edgeToEdge) {
        lastReportedEdgeToEdge = edgeToEdge;
        Consumer<Boolean> cb = onEdgeToEdgeUpdated;
        if(cb != null) {
            SwingUtilities.invokeLater(() -> cb.accept(edgeToEdge));
        }
    }

    private void notifyResizableChanged(boolean resizable) {
        lastReportedResizable = resizable;
        Consumer<Boolean> cb = onResizableUpdated;
        if(cb != null) {
            SwingUtilities.invokeLater(() -> cb.accept(resizable));
        }
    }

    private void onWindowEdgeToEdgeChanged(DroidWindow win, boolean edge) {
        ActivityRecord top = backStack.peek();
        if(top == null || top.window != win) {
            return;
        }
        applyStatusBarInsets(edge);
        notifyEdgeToEdgeChanged(edge);
    }

    private void onWindowBackCallbacksChanged(DroidWindow win) {
        ActivityRecord top = backStack.peek();
        if(top != null && top.window == win) {
            notifyBackChanged();
        }
    }

    public static void populateHostInsets(android.util.DisplayMetrics dm, android.view.WindowRelayoutResult result) {
        if(dm == null || result == null || result.insetsState == null || dm.widthPixels < 1 || dm.heightPixels < 1) {
            return;
        }
        try {
            Rect frame = new Rect(0, 0, dm.widthPixels, dm.heightPixels);
            result.insetsState.setDisplayFrame(frame);
            int topInset = activeStatusBarInsetPx;
            if(topInset > 0) {
                int statusType = android.view.WindowInsets.Type.statusBars();
                int srcId = android.view.InsetsSource.createId(null, 0, statusType);
                android.view.InsetsSource src = result.insetsState.getOrCreateSource(srcId, statusType);
                src.setFrame(0, 0, dm.widthPixels, topInset);
                src.setVisible(true);
                src.updateSideHint(frame);
            }
        } catch(Throwable ignored) {
        }
    }

    private void applyStatusBarInsets(boolean edgeToEdge) {
        int topInset = (edgeToEdge && hostTitlebarHeightPx > 0) ? hostTitlebarHeightPx : 0;
        activeStatusBarInsetPx = topInset;
        if(sessionRoot == null) {
            return;
        }
        try {
            View vriRoot = sessionRoot.getRootView();
            if(vriRoot == null) {
                vriRoot = sessionRoot;
            }
            try {
                Field winField = vriRoot.getClass().getDeclaredField("mWindow");
                winField.setAccessible(true);
                Object hostWin = winField.get(vriRoot);
                if(hostWin != null) {
                    hostWin.getClass().getMethod("setDecorFitsSystemWindows", boolean.class)
                        .invoke(hostWin, !edgeToEdge);
                }
            } catch(Throwable ignored) {
            }

            Method getVri = View.class.getMethod("getViewRootImpl");
            Object vri = getVri.invoke(vriRoot);
            if(vri == null) {
                return;
            }
            if(!capturedDefaultContentInsetsListener) {
                try {
                    ensureVriFields(vri);
                    Object attach = cachedVriAttachInfoField != null ? cachedVriAttachInfoField.get(vri) : null;
                    if(attach != null) {
                        Field listenerField = attach.getClass().getDeclaredField("mContentOnApplyWindowInsetsListener");
                        listenerField.setAccessible(true);
                        defaultContentInsetsListener = listenerField.get(attach);
                        capturedDefaultContentInsetsListener = true;
                    }
                } catch(Throwable ignored) {
                }
            }
            try {
                Class<?> listenerCls = Class.forName("android.view.Window$OnContentApplyWindowInsetsListener");
                Object targetListener = edgeToEdge ? null : defaultContentInsetsListener;
                vri.getClass().getMethod("setOnContentApplyWindowInsetsListener", listenerCls)
                    .invoke(vri, targetListener);
            } catch(Throwable ignored) {
            }

            Field icField = vri.getClass().getDeclaredField("mInsetsController");
            icField.setAccessible(true);
            Object ic = icField.get(vri);
            if(ic == null) {
                return;
            }
            Rect frame = new Rect(0, 0, widthPx, heightPx);
            ic.getClass().getMethod("onFrameChanged", Rect.class).invoke(ic, frame);
            ic.getClass().getMethod("onBoundsChanged", Rect.class).invoke(ic, frame);

            Class<?> stateCls = Class.forName("android.view.InsetsState");
            Object state = stateCls.getConstructor().newInstance();
            stateCls.getMethod("setDisplayFrame", Rect.class).invoke(state, frame);

            if(topInset > 0) {
                Class<?> typeCls = Class.forName("android.view.WindowInsets$Type");
                int statusType = (int) typeCls.getMethod("statusBars").invoke(null);
                Class<?> srcCls = Class.forName("android.view.InsetsSource");
                int srcId = (int) srcCls.getMethod("createId", Object.class, int.class, int.class)
                    .invoke(null, null, 0, statusType);
                Object src = stateCls.getMethod("getOrCreateSource", int.class, int.class)
                    .invoke(state, srcId, statusType);
                srcCls.getMethod("setFrame", int.class, int.class, int.class, int.class)
                    .invoke(src, 0, 0, widthPx, topInset);
                srcCls.getMethod("setVisible", boolean.class).invoke(src, true);
                srcCls.getMethod("updateSideHint", Rect.class).invoke(src, frame);
            }

            ic.getClass().getMethod("onStateChanged", stateCls).invoke(ic, state);
            vri.getClass().getMethod("dispatchApplyInsets", View.class).invoke(vri, vriRoot);
            vriRoot.requestLayout();
            sessionRoot.requestLayout();
        } catch(Throwable t) {
            if(Boolean.getBoolean("mapk.layoutlib.verbose")) {
                t.printStackTrace(System.err);
            }
        }
    }

    private void executeOnSessionThread(Runnable task) {
        if(task == null || sessionExecutor.isShutdown()) {
            return;
        }
        sessionExecutor.execute(() -> {
            try {
                task.run();
            } catch(Throwable t) {
                t.printStackTrace(System.err);
            }
        });
    }

    private <T> T runOnSessionThread(Callable<T> task) {
        return runOnExecutor(sessionExecutor, task);
    }

    private static <T> T runOnExecutor(ExecutorService executor, Callable<T> task) {
        if(Thread.currentThread().getName().equals("layoutlib-ui")) {
            try {
                return task.call();
            } catch(RuntimeException e) {
                throw e;
            } catch(Exception e) {
                throw new RuntimeException(e);
            }
        }
        try {
            return executor.submit(task).get();
        } catch(InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch(ExecutionException e) {
            Throwable cause = e.getCause();
            if(cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            throw new RuntimeException(cause != null ? cause : e);
        }
    }

    private static FrameLayout findSessionRoot(RenderSession session) {
        List<ViewInfo> views = session.getRootViews();
        if(views == null || views.isEmpty()) {
            return null;
        }
        Object obj = views.get(0).getViewObject();
        return obj instanceof FrameLayout ? (FrameLayout) obj : null;
    }

    private static void printViewTree(View view, int indent) {
        StringBuilder pad = new StringBuilder();
        for(int i = 0; i < indent; i++) {
            pad.append("  ");
        }
        StringBuilder line = new StringBuilder();
        line.append(pad).append(view.getClass().getName());
        if(view.getId() != View.NO_ID && view.getId() != 0) {
            line.append(" id=0x").append(Integer.toHexString(view.getId()));
        }
        if(view instanceof TextView) {
            CharSequence txt = ((TextView) view).getText();
            if(txt != null && txt.length() > 0) {
                line.append(" text=\"").append(txt.toString().replace("\n", "\\n")).append("\"");
            }
        }
        System.out.println(line.toString());
        if(view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for(int i = 0; i < vg.getChildCount(); i++) {
                printViewTree(vg.getChildAt(i), indent + 1);
            }
        }
    }

    private final class DroidInstrumentation extends Instrumentation {
        @Override
        public ActivityResult execStartActivity(Context who, IBinder contextThread, IBinder token,
                Activity target, Intent intent, int requestCode, Bundle options) {
            enqueueStartActivity(target, intent, requestCode);
            return null;
        }

        @Override
        public ActivityResult execStartActivity(Context who, IBinder contextThread, IBinder token,
                String target, Intent intent, int requestCode, Bundle options) {
            enqueueStartActivity(who instanceof Activity ? (Activity) who : null, intent, requestCode);
            return null;
        }

        @Override
        public ActivityResult execStartActivity(Context who, IBinder contextThread, IBinder token,
                String target, Intent intent, int requestCode, Bundle options, UserHandle user) {
            enqueueStartActivity(who instanceof Activity ? (Activity) who : null, intent, requestCode);
            return null;
        }

        @Override
        public ActivityResult execStartActivityAsCaller(Context who, IBinder contextThread, IBinder token,
                Activity target, Intent intent, int requestCode, Bundle options,
                boolean ignoreTargetSecurity, int userId) {
            enqueueStartActivity(target, intent, requestCode);
            return null;
        }

        @Override
        public void execStartActivities(Context who, IBinder contextThread, IBinder token,
                Activity target, Intent[] intents, Bundle options) {
            if(intents != null && intents.length > 0) {
                enqueueStartActivity(target, intents[intents.length - 1], -1);
            }
        }
    }

    private static final class ApkClassLoader extends URLClassLoader {
        private static final String[] PARENT_FIRST_PREFIXES = {
            "java.", "javax.", "jdk.", "sun.", "com.sun.",
            "org.w3c.", "org.xml.", "org.xmlpull.", "org.kxml2.", "org.json.",
            "android.", "com.android.", "libcore.", "dalvik.", "mapk."
        };

        ApkClassLoader(URL[] urls, ClassLoader parent) {
            super(urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized(getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                if(c == null) {
                    if(!isParentFirst(name)) {
                        try {
                            c = findClass(name);
                        } catch(ClassNotFoundException ignored) {
                        }
                    }
                    if(c == null) {
                        c = super.loadClass(name, false);
                    }
                }
                if(resolve) {
                    resolveClass(c);
                }
                return c;
            }
        }

        private static boolean isParentFirst(String name) {
            for(String prefix : PARENT_FIRST_PREFIXES) {
                if(name.startsWith(prefix)) {
                    return true;
                }
            }
            return false;
        }
    }
}
