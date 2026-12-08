package mapk.runtime;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import mapk.apk.ApkPackage;
import mapk.apk.DexTranslator;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.Taskbar;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

public final class AppRuntime implements AndroidHost {
    private final ApkPackage apk;
    private final URLClassLoader appClassLoader;
    private final File dataDir;
    private final boolean headless;
    private final DroidContext appContext;
    private final Deque<Activity> backStack = new ArrayDeque<>();
    private final Map<String, Service> activeServices = new ConcurrentHashMap<>();
    private final Map<String, Notification> activeNotifications = new ConcurrentHashMap<>();
    private AppWindow window;
    private int serviceStartId = 1;

    private AppRuntime(ApkPackage apk, URLClassLoader appClassLoader, File dataDir, boolean headless) {
        this.apk = apk;
        this.appClassLoader = appClassLoader;
        this.dataDir = dataDir;
        this.headless = headless;
        this.appContext = new DroidContext(this);
    }

    public static AppRuntime create(File apkFile, boolean headless) throws IOException {
        ApkPackage apk = ApkPackage.open(apkFile);
        File classesJar = DexTranslator.translateToJar(apk);
        URLClassLoader cl = new URLClassLoader(
            new URL[] {classesJar.toURI().toURL()},
            AppRuntime.class.getClassLoader()
        );
        NativeLibLoader.configure(apk, cl);
        File dataDir = new File(System.getProperty("user.home"), ".mapk/data/" + apk.manifest.packageName);
        if(!dataDir.exists()) {
            dataDir.mkdirs();
        }
        return new AppRuntime(apk, cl, dataDir, headless);
    }

    public void startGui() {
        System.setProperty("apple.awt.application.name", apk.manifest.label);
        boolean bundled = !isHeadless() && MacSystemBridge.isBundledApp();
        AppIconLoader.LoadedIcon loadedIcon = AppIconLoader.loadAppIcon(apk);
        BufferedImage appIcon = loadedIcon != null ? loadedIcon.image : null;
        SwingUtilities.invokeLater(() -> {
            if(appIcon != null && !isHeadless() && !bundled) {
                try {
                    if(Taskbar.isTaskbarSupported()) {
                        Taskbar taskbar = Taskbar.getTaskbar();
                        if(taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) {
                            taskbar.setIconImage(appIcon);
                        }
                    }
                } catch(Exception ignored) {
                    //ignore unsupported taskbar icon
                }
            }
            window = new AppWindow(apk.manifest.label, appIcon, new AppWindow.Callbacks() {
                @Override
                public void onBackRequested() {
                    handleBackPressed();
                }

                @Override
                public void onWindowClosing() {
                    shutdown();
                    System.exit(0);
                }
            });
            window.setResizable(apk.manifest.isLauncherResizable());
            launchLauncherActivity();
            window.show();
        });
    }

    public void runVerify() throws Exception {
        launchLauncherActivity();
        Activity top = backStack.peek();
        if(top == null) {
            throw new IllegalStateException("Launcher activity did not start");
        }
        View root = top.getContentView();
        if(root == null) {
            throw new IllegalStateException("Launcher activity did not call setContentView");
        }
        System.out.println("Verified package: " + apk.manifest.packageName + " (" + apk.manifest.label + ")");
        System.out.println("Launcher activity: " + top.getClass().getName());
        System.out.println("View hierarchy:");
        printViewTree(root, 1);
        shutdown();
        System.out.println("Lifecycle verify passed (onCreate -> onStart -> onResume -> onPause -> onStop -> onDestroy).");
    }

    public void renderScreenshot(File outPng, int width, int height) throws Exception {
        launchLauncherActivity();
        Activity top = backStack.peek();
        if(top == null || top.getContentView() == null) {
            throw new IllegalStateException("Launcher activity did not render a content view");
        }
        JPanel host = new JPanel(new BorderLayout());
        host.setOpaque(true);
        host.setBackground(Color.WHITE);
        host.setSize(width, height);
        host.add(top.getContentView().getSwingComponent(), BorderLayout.CENTER);
        host.addNotify();
        disableDoubleBuffering(host);
        layoutRecursively(host);
        layoutRecursively(host);

        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.setColor(Color.WHITE);
            g2.fillRect(0, 0, width, height);
            host.paint(g2);
        } finally {
            g2.dispose();
        }
        File parent = outPng.getParentFile();
        if(parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        ImageIO.write(img, "PNG", outPng);
        System.out.println("Saved screenshot: " + outPng.getAbsolutePath() + " (" + width + "x" + height + ")");
        shutdown();
    }

    private static void layoutRecursively(Container container) {
        container.doLayout();
        for(Component c : container.getComponents()) {
            if(c instanceof Container) {
                layoutRecursively((Container) c);
            }
        }
    }

    private static void disableDoubleBuffering(Component comp) {
        if(comp instanceof JComponent) {
            ((JComponent) comp).setDoubleBuffered(false);
        }
        if(comp instanceof Container) {
            for(Component c : ((Container) comp).getComponents()) {
                disableDoubleBuffering(c);
            }
        }
    }

    private void launchLauncherActivity() {
        String launcher = apk.manifest.launcherActivity;
        if(launcher == null || launcher.isEmpty()) {
            throw new IllegalStateException("No launcher Activity declared in AndroidManifest.xml");
        }
        Intent launchIntent = new Intent(Intent.ACTION_MAIN);
        launchIntent.setComponent(new ComponentName(apk.manifest.packageName, launcher));
        startActivity(null, launchIntent);
    }

    public void launchLauncher() {
        launchLauncherActivity();
    }

    public Activity getTopActivity() {
        return backStack.peek();
    }

    public boolean hasActiveServices() {
        return !activeServices.isEmpty();
    }

    public Service getActiveService(String className) {
        return className != null ? activeServices.get(className) : null;
    }

    public Notification getActiveNotification(int id) {
        return activeNotifications.get(buildNotificationKey(null, id));
    }

    public void invokePendingIntent(PendingIntent pi) {
        if(pi == null || pi.getIntent() == null) {
            return;
        }
        if(pi.getKind() == PendingIntent.Kind.SERVICE) {
            startService(pi.getIntent());
        } else if(pi.getKind() == PendingIntent.Kind.BROADCAST) {
            appContext.sendBroadcast(pi.getIntent());
        } else {
            startActivity(backStack.peek(), pi.getIntent());
        }
    }

    private void handleBackPressed() {
        Activity top = backStack.peek();
        if(top != null) {
            top.onBackPressed();
        }
    }

    public void shutdown() {
        while(!backStack.isEmpty()) {
            Activity act = backStack.pop();
            try {
                act.performPause();
                act.performStop();
                act.performDestroy();
            } catch(Exception e) {
                e.printStackTrace();
            }
        }
        for(Service svc : activeServices.values()) {
            try {
                svc.onDestroy();
            } catch(Exception e) {
                e.printStackTrace();
            }
        }
        activeServices.clear();
        if(!isHeadless()) {
            for(Map.Entry<String, Notification> entry : activeNotifications.entrySet()) {
                Notification n = entry.getValue();
                if(n.isOngoing() || (n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0) {
                    MacSystemBridge.cancelNotification(entry.getKey());
                }
            }
        }
        activeNotifications.clear();
        if(window != null) {
            window.dispose();
            window = null;
        }
        try {
            appClassLoader.close();
        } catch(IOException e) {
            //ignore
        }
        try {
            apk.close();
        } catch(IOException e) {
            //ignore
        }
    }

    @Override
    public ApkPackage getApkPackage() {
        return apk;
    }

    @Override
    public ClassLoader getAppClassLoader() {
        return appClassLoader;
    }

    @Override
    public File getDataDir() {
        return dataDir;
    }

    @Override
    public float getDensity() {
        return 1.0f;
    }

    @Override
    public boolean isHeadless() {
        return headless || GraphicsEnvironment.isHeadless();
    }

    @Override
    public String getWindowTitle() {
        return window != null ? window.getTitle() : apk.manifest.label;
    }

    @Override
    public void setActivityContentView(Activity activity, View root) {
        if(window != null && backStack.peek() == activity) {
            window.setContentView(root);
            window.setActivityHeader(activity.getTitle().toString(), backStack.size() > 1);
        }
    }

    @Override
    public void setActivityTitle(Activity activity, CharSequence title) {
        if(window != null && backStack.peek() == activity) {
            window.setActivityHeader(title != null ? title.toString() : "", backStack.size() > 1);
        }
    }

    @Override
    public void startActivity(Activity from, Intent intent) {
        if(intent == null) {
            return;
        }
        if(Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            String url = intent.getData().toString();
            if(url.startsWith("http://") || url.startsWith("https://")) {
                openExternalUrl(url);
                return;
            }
        }
        if(handleSettingsIntent(intent.getAction())) {
            return;
        }
        ComponentName comp = intent.getComponent();
        if(comp == null || comp.getClassName() == null || comp.getClassName().isEmpty()) {
            showToast("Unsupported intent: " + intent.getAction(), 2000);
            return;
        }
        String className = comp.getClassName();
        Activity top = backStack.peek();
        if(top != null && top.getClass().getName().equals(className) && from == top) {
            top.setIntent(intent);
            top.performNewIntent(intent);
            return;
        }
        try {
            if(from != null && backStack.peek() == from) {
                from.performPause();
            }
            Class<?> cls = Class.forName(className, true, appClassLoader);
            Activity next = (Activity) cls.getDeclaredConstructor().newInstance();
            next.attachMapkContext(appContext, intent, apk.manifest.getEffectiveLabel(className));
            int actTheme = apk.manifest.getEffectiveThemeResId(className);
            if(actTheme != 0) {
                next.setTheme(actTheme);
            }
            backStack.push(next);

            next.performCreate(null);
            next.performStart();
            next.performResume();

            if(window != null) {
                window.setContentView(next.getContentView());
                window.setActivityHeader(next.getTitle().toString(), backStack.size() > 1);
                window.setResizable(apk.manifest.isActivityResizable(className));
            }
        } catch(Exception e) {
            throw new RuntimeException("Failed to start Activity " + className, e);
        }
    }

    @Override
    public void startActivityForResult(Activity from, Intent intent, int requestCode) {
        if(intent == null || from == null) {
            return;
        }
        String action = intent.getAction();
        if(Intent.ACTION_GET_CONTENT.equals(action)) {
            if(isHeadless()) {
                return;
            }
            FileDialog fd = new FileDialog((Frame) null, "Select Audio File", FileDialog.LOAD);
            fd.setVisible(true);
            String dir = fd.getDirectory();
            String file = fd.getFile();
            if(dir != null && file != null) {
                Intent res = new Intent();
                res.setData(Uri.fromFile(new File(dir, file)));
                from.performActivityResult(requestCode, Activity.RESULT_OK, res);
            }
            return;
        }
        if(Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action)) {
            if(isHeadless()) {
                return;
            }
            JFileChooser chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            chooser.setDialogTitle("Select Music Folder");
            if(chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
                Intent res = new Intent();
                res.setData(Uri.fromFile(chooser.getSelectedFile()));
                from.performActivityResult(requestCode, Activity.RESULT_OK, res);
            }
            return;
        }
        startActivity(from, intent);
    }

    @Override
    public ComponentName startService(Intent intent) {
        if(intent == null || intent.getComponent() == null) {
            return null;
        }
        ComponentName comp = intent.getComponent();
        String clsName = comp.getClassName();
        try {
            Service svc = activeServices.get(clsName);
            if(svc == null) {
                Class<?> cls = Class.forName(clsName, true, appClassLoader);
                svc = (Service) cls.getDeclaredConstructor().newInstance();
                svc.attachMapkContext(appContext);
                activeServices.put(clsName, svc);
                svc.onCreate();
            }
            svc.onStartCommand(intent, 0, serviceStartId++);
            return comp;
        } catch(Exception e) {
            throw new RuntimeException("Failed to start Service " + clsName, e);
        }
    }

    @Override
    public boolean stopService(Intent intent) {
        if(intent == null || intent.getComponent() == null) {
            return false;
        }
        Service svc = activeServices.remove(intent.getComponent().getClassName());
        if(svc != null) {
            svc.onDestroy();
            if(backStack.isEmpty() && activeServices.isEmpty() && window != null && !isHeadless()) {
                SwingUtilities.invokeLater(this::launchLauncherActivity);
            }
            return true;
        }
        return false;
    }

    @Override
    public void stopServiceInstance(Service service) {
        if(service == null) {
            return;
        }
        String key = service.getClass().getName();
        if(activeServices.remove(key, service)) {
            service.onDestroy();
            if(backStack.isEmpty() && activeServices.isEmpty() && window != null && !isHeadless()) {
                SwingUtilities.invokeLater(this::launchLauncherActivity);
            }
        }
    }

    @Override
    public void finishActivity(Activity activity) {
        if(backStack.isEmpty()) {
            return;
        }
        if(backStack.peek() != activity) {
            backStack.remove(activity);
            return;
        }
        backStack.pop();
        activity.performPause();
        activity.performStop();
        activity.performDestroy();

        Activity prev = backStack.peek();
        if(prev != null) {
            if(window != null) {
                window.setContentView(prev.getContentView());
                window.setActivityHeader(prev.getTitle().toString(), backStack.size() > 1);
                window.setResizable(apk.manifest.isActivityResizable(prev.getClass().getName()));
            }
            prev.performResume();
        } else if(!activeServices.isEmpty()) {
            if(window != null) {
                window.showBackgroundServiceView(apk.manifest.label, this::launchLauncherActivity);
                window.setActivityHeader(apk.manifest.label, false);
            }
        } else if(!headless) {
            shutdown();
            System.exit(0);
        }
    }

    @Override
    public int checkSelfPermission(String permission) {
        if(isHeadless()) {
            return PackageManager.PERMISSION_GRANTED;
        }
        return MacSystemBridge.checkPermission(permission);
    }

    @Override
    public boolean shouldShowRequestPermissionRationale(String permission) {
        if(isHeadless()) {
            return false;
        }
        return MacSystemBridge.shouldShowRationale(permission);
    }

    @Override
    public void requestPermissions(Activity activity, String[] permissions, int requestCode) {
        if(activity == null) {
            return;
        }
        if(permissions == null || permissions.length < 1) {
            activity.runOnUiThread(() -> activity.performRequestPermissionsResult(
                requestCode, new String[0], new int[0]
            ));
            return;
        }
        String[] copy = Arrays.copyOf(permissions, permissions.length);
        if(isHeadless() || !MacSystemBridge.isAvailable()) {
            int[] results = new int[copy.length];
            Arrays.fill(results, PackageManager.PERMISSION_GRANTED);
            activity.runOnUiThread(() -> activity.performRequestPermissionsResult(requestCode, copy, results));
            return;
        }
        Thread worker = new Thread(() -> {
            int[] results = new int[copy.length];
            Map<String, Integer> batchResults = new HashMap<>();
            for(int i = 0; i < copy.length; i++) {
                String perm = copy[i];
                String nativeKey = MacSystemBridge.mapAndroidPermission(perm);
                if(nativeKey == null) {
                    results[i] = PackageManager.PERMISSION_GRANTED;
                    continue;
                }
                Integer cached = batchResults.get(nativeKey);
                if(cached != null) {
                    results[i] = cached;
                    continue;
                }
                int res;
                try {
                    res = MacSystemBridge.requestPermission(perm, apk.manifest.label).get();
                } catch(Exception e) {
                    res = checkSelfPermission(perm);
                }
                batchResults.put(nativeKey, res);
                results[i] = res;
            }
            activity.runOnUiThread(() -> activity.performRequestPermissionsResult(requestCode, copy, results));
        }, "mapk-perm-req");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public boolean areNotificationsEnabled() {
        return checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void showNotification(String tag, int id, Notification notification) {
        if(notification == null) {
            return;
        }
        NotificationChannel channel = resolveChannel(notification.getChannelId());
        if(channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
            return;
        }
        String notifKey = buildNotificationKey(tag, id);
        activeNotifications.put(notifKey, notification);

        boolean silent = (channel != null && channel.getImportance() <= NotificationManager.IMPORTANCE_LOW)
            || Notification.CATEGORY_SERVICE.equals(notification.category)
            || (notification.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0;
        String title = resolveNotifText(
            notification.title,
            notification.extras.getCharSequence(Notification.EXTRA_TITLE),
            apk.manifest.label
        );
        String subtitle = resolveNotifText(
            notification.subText,
            notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
            ""
        );
        String body = resolveNotifText(
            notification.text,
            notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            notification.extras.getCharSequence(Notification.EXTRA_TEXT),
            ""
        );

        String[] actionLabels = new String[notification.actions.size()];
        for(int i = 0; i < notification.actions.size(); i++) {
            CharSequence actTitle = notification.actions.get(i).title;
            actionLabels[i] = (actTitle != null && actTitle.length() > 0) ? actTitle.toString() : "Action";
        }

        if(!isHeadless()) {
            MacSystemBridge.showNotification(notifKey, title, subtitle, body, silent, actionLabels,
                new MacSystemBridge.NotificationListener() {
                    @Override
                    public void onAction(int actionIndex) {
                        SwingUtilities.invokeLater(() -> {
                            if(actionIndex < 0) {
                                if(window != null) {
                                    window.toFront();
                                }
                                if(notification.contentIntent != null) {
                                    invokePendingIntent(notification.contentIntent);
                                }
                                if(notification.isAutoCancel()) {
                                    cancelNotification(tag, id);
                                }
                            } else if(actionIndex < notification.actions.size()) {
                                Notification.Action act = notification.actions.get(actionIndex);
                                if(act.actionIntent != null) {
                                    invokePendingIntent(act.actionIntent);
                                }
                            }
                        });
                    }

                    @Override
                    public void onDismissed() {
                        activeNotifications.remove(notifKey);
                        SwingUtilities.invokeLater(() -> {
                            if(window != null && tag == null) {
                                window.clearNotification(id);
                            }
                            if(notification.deleteIntent != null) {
                                invokePendingIntent(notification.deleteIntent);
                            }
                        });
                    }
                });

            boolean showInWindowBar = notification.isOngoing()
                || Notification.CATEGORY_SERVICE.equals(notification.category)
                || (!MacSystemBridge.isBundledApp()
                    && (!notification.actions.isEmpty() || notification.contentIntent != null));
            if(window != null && showInWindowBar) {
                SwingUtilities.invokeLater(() -> window.showNotification(id, notification, this::invokePendingIntent));
            }
            return;
        }

        if(notification.title != null || notification.text != null) {
            System.out.println("[Notification] "
                + (notification.title != null ? notification.title : "")
                + (notification.text != null ? " - " + notification.text : ""));
        }
    }

    @Override
    public void cancelNotification(String tag, int id) {
        String notifKey = buildNotificationKey(tag, id);
        activeNotifications.remove(notifKey);
        if(!isHeadless()) {
            MacSystemBridge.cancelNotification(notifKey);
        }
        if(window != null && !isHeadless() && tag == null) {
            SwingUtilities.invokeLater(() -> window.clearNotification(id));
        }
    }

    @Override
    public void cancelAllNotifications() {
        activeNotifications.clear();
        if(!isHeadless()) {
            MacSystemBridge.cancelAllNotifications();
        }
        if(window != null && !isHeadless()) {
            SwingUtilities.invokeLater(() -> window.clearNotification(-1));
        }
    }

    private NotificationChannel resolveChannel(String channelId) {
        if(channelId == null) {
            return null;
        }
        Object nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE);
        if(nm instanceof NotificationManager) {
            return ((NotificationManager) nm).getNotificationChannel(channelId);
        }
        return null;
    }

    private static String buildNotificationKey(String tag, int id) {
        return tag == null ? ("id:" + id) : ("tag:" + tag + ":" + id);
    }

    private static String resolveNotifText(CharSequence... candidates) {
        for(CharSequence c : candidates) {
            if(c != null && c.length() > 0) {
                return c.toString();
            }
        }
        return "";
    }

    @Override
    public void showToast(CharSequence text, int durationMs) {
        if(window != null && !isHeadless()) {
            SwingUtilities.invokeLater(() -> window.showToast(text, durationMs));
        } else {
            System.out.println("[Toast] " + text);
        }
    }

    private boolean handleSettingsIntent(String action) {
        if(action == null) {
            return false;
        }
        if(Settings.ACTION_APP_NOTIFICATION_SETTINGS.equals(action)) {
            if(!isHeadless() && MacSystemBridge.isBundledApp()
                    && MacSystemBridge.checkNativeStatus("notifications") == MacSystemBridge.STATUS_NOT_DETERMINED) {
                MacSystemBridge.requestPermission("android.permission.POST_NOTIFICATIONS", apk.manifest.label);
                return true;
            }
            openSystemUrl("x-apple.systempreferences:com.apple.Notifications-Settings.extension");
            return true;
        }
        if(Settings.ACTION_APPLICATION_DETAILS_SETTINGS.equals(action)
                || Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION.equals(action)) {
            openSystemUrl("x-apple.systempreferences:com.apple.preference.security?Privacy");
            return true;
        }
        if(Settings.ACTION_LOCATION_SOURCE_SETTINGS.equals(action)) {
            openSystemUrl("x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices");
            return true;
        }
        if(Settings.ACTION_BLUETOOTH_SETTINGS.equals(action)) {
            openSystemUrl("x-apple.systempreferences:com.apple.BluetoothSettings");
            return true;
        }
        return false;
    }

    private void openSystemUrl(String url) {
        if(isHeadless()) {
            System.out.println("[Settings] " + url);
            return;
        }
        openExternalUrl(url);
    }

    private static void openExternalUrl(String url) {
        try {
            new ProcessBuilder("open", url).start();
        } catch(IOException e) {
            System.err.println("Failed to open external URL: " + url);
        }
    }

    private static void printViewTree(View view, int depth) {
        String indent = "  ".repeat(depth);
        StringBuilder info = new StringBuilder();
        info.append(indent).append(view.getClass().getName());
        if(view.getId() != View.NO_ID) {
            info.append(" id=0x").append(Integer.toHexString(view.getId()));
        }
        if(view instanceof TextView) {
            CharSequence t = ((TextView) view).getText();
            if(t != null && t.length() > 0) {
                info.append(" text=\"").append(t).append("\"");
            }
        }
        System.out.println(info);
        if(view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for(int i = 0; i < vg.getChildCount(); i++) {
                printViewTree(vg.getChildAt(i), depth + 1);
            }
        }
    }
}
