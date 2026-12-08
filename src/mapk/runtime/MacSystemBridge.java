package mapk.runtime;

import android.content.pm.PackageManager;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class MacSystemBridge {
    public interface NotificationListener {
        void onAction(int actionIndex);
        void onDismissed();
    }

    public static final class AppleMusicTrack {
        public final long persistentId;
        public final String path;
        public final String title;
        public final String artist;
        public final String album;
        public final String albumArtist;
        public final long albumId;
        public final long artistId;
        public final String genre;
        public final String composer;
        public final long durationMs;
        public final int trackNumber;
        public final int discNumber;
        public final int year;
        public final long fileSize;
        public final long dateAddedSec;
        public final long dateModifiedSec;
        public final int mediaKind;
        public final boolean hasArtwork;

        AppleMusicTrack(long persistentId, String path, String title, String artist,
                String album, String albumArtist, long albumId, long artistId,
                String genre, String composer, long durationMs, int trackNumber,
                int discNumber, int year, long fileSize, long dateAddedSec,
                long dateModifiedSec, int mediaKind, boolean hasArtwork) {
            this.persistentId = persistentId;
            this.path = path;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.albumArtist = albumArtist;
            this.albumId = albumId;
            this.artistId = artistId;
            this.genre = genre;
            this.composer = composer;
            this.durationMs = durationMs;
            this.trackNumber = trackNumber;
            this.discNumber = discNumber;
            this.year = year;
            this.fileSize = fileSize;
            this.dateAddedSec = dateAddedSec;
            this.dateModifiedSec = dateModifiedSec;
            this.mediaKind = mediaKind;
            this.hasArtwork = hasArtwork;
        }
    }

    public static final int STATUS_GRANTED = 0;
    public static final int STATUS_NOT_DETERMINED = 1;
    public static final int STATUS_DENIED = 2;
    public static final int STATUS_UNAVAILABLE = 3;

    private static final boolean NATIVE_LOADED;
    private static final AtomicLong NEXT_REQ_ID = new AtomicLong(1);
    private static final Map<Long, CompletableFuture<Boolean>> PERM_REQUESTS = new ConcurrentHashMap<>();
    private static final Map<Long, CompletableFuture<Boolean>> CONFIRM_REQUESTS = new ConcurrentHashMap<>();
    private static final Map<Long, CompletableFuture<String[]>> PICKER_REQUESTS = new ConcurrentHashMap<>();
    private static final Map<String, NotificationListener> NOTIF_LISTENERS = new ConcurrentHashMap<>();
    private static final Map<String, String> LAST_NOTIF_PAYLOAD = new ConcurrentHashMap<>();
    private static final Map<String, ScheduledFuture<?>> PENDING_NOTIFS = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService NOTIF_SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "mapk-notif-debounce");
        t.setDaemon(true);
        return t;
    });
    private static volatile Consumer<Boolean> appearanceListener;

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("macbridge");
            loaded = true;
        } catch(UnsatisfiedLinkError e) {
            //allow headless/non-native fallback
        }
        NATIVE_LOADED = loaded;
        if(isBundledApp()) {
            nativeInitNotifications();
        }
    }

    private MacSystemBridge() {
    }

    public static boolean isNativeLoaded() {
        return NATIVE_LOADED;
    }

    public static boolean isAvailable() {
        return NATIVE_LOADED && !GraphicsEnvironment.isHeadless();
    }

    public static boolean isBundledApp() {
        return isAvailable() && nativeIsBundledApp();
    }

    public static boolean isFollowingSystemTheme() {
        String configured = System.getProperty("mapk.theme");
        if(configured == null || configured.isEmpty()) {
            return true;
        }
        String lower = configured.trim().toLowerCase();
        return "system".equals(lower) || "auto".equals(lower);
    }

    public static boolean isSystemDarkMode() {
        if(!NATIVE_LOADED) {
            return false;
        }
        try {
            return nativeIsDarkMode();
        } catch(Throwable ignored) {
            return false;
        }
    }

    public static boolean isDarkMode() {
        String configured = System.getProperty("mapk.theme");
        if(configured != null && !configured.isEmpty()) {
            String lower = configured.trim().toLowerCase();
            if("dark".equals(lower)) {
                return true;
            }
            if("light".equals(lower)) {
                return false;
            }
        }
        return isSystemDarkMode();
    }

    public static void setAppearanceListener(Consumer<Boolean> listener) {
        appearanceListener = listener;
        if(listener != null && isAvailable()) {
            nativeStartAppearanceObserver();
        }
    }

    public static void onAppearanceChanged(boolean dark) {
        Consumer<Boolean> listener = appearanceListener;
        if(listener != null && isFollowingSystemTheme()) {
            listener.accept(dark);
        }
    }

    public static List<AppleMusicTrack> queryAppleMusicTracks() {
        if(!NATIVE_LOADED) {
            return Collections.emptyList();
        }
        try {
            String[][] raw = nativeQueryAppleMusicTracks();
            if(raw == null || raw.length < 1) {
                return Collections.emptyList();
            }
            List<AppleMusicTrack> out = new ArrayList<>(raw.length);
            for(String[] row : raw) {
                if(row == null || row.length < 19 || row[1] == null || row[1].isEmpty()) {
                    continue;
                }
                out.add(new AppleMusicTrack(
                    parseLong(row[0], 0L),
                    row[1],
                    safeString(row[2]),
                    safeString(row[3]),
                    safeString(row[4]),
                    safeString(row[5]),
                    parseLong(row[6], 0L),
                    parseLong(row[7], 0L),
                    safeString(row[8]),
                    safeString(row[9]),
                    parseLong(row[10], 0L),
                    parseInt(row[11], 0),
                    parseInt(row[12], 0),
                    parseInt(row[13], 0),
                    parseLong(row[14], 0L),
                    parseLong(row[15], 0L),
                    parseLong(row[16], 0L),
                    parseInt(row[17], 1),
                    "1".equals(row[18])
                ));
            }
            return out;
        } catch(Throwable ignored) {
            return Collections.emptyList();
        }
    }

    public static byte[] readAppleMusicArtwork(long persistentId) {
        if(!NATIVE_LOADED || persistentId == 0L) {
            return null;
        }
        try {
            return nativeReadAppleMusicArtwork(persistentId);
        } catch(Throwable ignored) {
            return null;
        }
    }

    public static boolean cloneFile(String srcPath, String dstPath) {
        if(!NATIVE_LOADED || srcPath == null || dstPath == null) {
            return false;
        }
        try {
            return nativeCloneFile(srcPath, dstPath);
        } catch(Throwable ignored) {
            return false;
        }
    }

    private static String safeString(String s) {
        return s != null ? s : "";
    }

    private static long parseLong(String s, long fallback) {
        if(s == null || s.isEmpty()) {
            return fallback;
        }
        try {
            return Long.parseLong(s);
        } catch(NumberFormatException ignored) {
            return fallback;
        }
    }

    private static int parseInt(String s, int fallback) {
        if(s == null || s.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(s);
        } catch(NumberFormatException ignored) {
            return fallback;
        }
    }

    public static String mapAndroidPermission(String permission) {
        if(permission == null) {
            return null;
        }
        switch(permission) {
            case "android.permission.POST_NOTIFICATIONS":
                return "notifications";
            case "android.permission.CAMERA":
                return "camera";
            case "android.permission.RECORD_AUDIO":
                return "microphone";
            case "android.permission.ACCESS_FINE_LOCATION":
            case "android.permission.ACCESS_COARSE_LOCATION":
            case "android.permission.ACCESS_BACKGROUND_LOCATION":
                return "location";
            case "android.permission.READ_CONTACTS":
            case "android.permission.WRITE_CONTACTS":
                return "contacts";
            case "android.permission.READ_CALENDAR":
            case "android.permission.WRITE_CALENDAR":
                return "calendar";
            case "android.permission.READ_MEDIA_IMAGES":
            case "android.permission.READ_MEDIA_VIDEO":
            case "android.permission.READ_MEDIA_VISUAL_USER_SELECTED":
                return "photos";
            case "android.permission.BLUETOOTH_SCAN":
            case "android.permission.BLUETOOTH_CONNECT":
            case "android.permission.BLUETOOTH_ADVERTISE":
                return "bluetooth";
            default:
                return null;
        }
    }

    public static int checkNativeStatus(String nativeKey) {
        if(nativeKey == null || !isAvailable()) {
            return STATUS_GRANTED;
        }
        return nativeCheckPermission(nativeKey);
    }

    public static int checkPermission(String androidPermission) {
        String key = mapAndroidPermission(androidPermission);
        if(key == null) {
            return PackageManager.PERMISSION_GRANTED;
        }
        return checkNativeStatus(key) == STATUS_GRANTED
            ? PackageManager.PERMISSION_GRANTED
            : PackageManager.PERMISSION_DENIED;
    }

    public static boolean shouldShowRationale(String androidPermission) {
        String key = mapAndroidPermission(androidPermission);
        if(key == null) {
            return false;
        }
        return checkNativeStatus(key) == STATUS_DENIED;
    }

    public static CompletableFuture<Integer> requestPermission(String androidPermission, String appName) {
        String key = mapAndroidPermission(androidPermission);
        if(key == null || !isAvailable()) {
            return CompletableFuture.completedFuture(PackageManager.PERMISSION_GRANTED);
        }
        long reqId = NEXT_REQ_ID.getAndIncrement();
        CompletableFuture<Boolean> raw = new CompletableFuture<>();
        PERM_REQUESTS.put(reqId, raw);
        nativeRequestPermission(reqId, key, appName != null ? appName : "");
        return raw.thenApply(granted -> Boolean.TRUE.equals(granted)
            ? PackageManager.PERMISSION_GRANTED
            : PackageManager.PERMISSION_DENIED);
    }

    public static void onPermissionResult(long reqId, boolean granted) {
        CompletableFuture<Boolean> fut = PERM_REQUESTS.remove(reqId);
        if(fut != null) {
            fut.complete(granted);
        }
    }

    public static CompletableFuture<Boolean> showConfirmDialog(String title, String message,
            String confirmLabel, String cancelLabel, byte[] iconPng) {
        if(!isAvailable()) {
            return CompletableFuture.completedFuture(Boolean.getBoolean("mapk.autoApproveInstalls"));
        }
        long reqId = NEXT_REQ_ID.getAndIncrement();
        CompletableFuture<Boolean> fut = new CompletableFuture<>();
        CONFIRM_REQUESTS.put(reqId, fut);
        nativeShowConfirmDialog(
            reqId,
            safeString(title),
            safeString(message),
            confirmLabel != null && !confirmLabel.isEmpty() ? confirmLabel : "Install",
            cancelLabel != null && !cancelLabel.isEmpty() ? cancelLabel : "Cancel",
            iconPng
        );
        return fut;
    }

    public static void onConfirmResult(long reqId, boolean confirmed) {
        CompletableFuture<Boolean> fut = CONFIRM_REQUESTS.remove(reqId);
        if(fut != null) {
            fut.complete(confirmed);
        }
    }

    public static CompletableFuture<String[]> pickFiles(String mode, String[] mimeTypes,
            boolean allowMultiple, int maxCount) {
        if(!isAvailable()) {
            return CompletableFuture.completedFuture(new String[0]);
        }
        long reqId = NEXT_REQ_ID.getAndIncrement();
        CompletableFuture<String[]> fut = new CompletableFuture<>();
        PICKER_REQUESTS.put(reqId, fut);
        String stagingDir = new File(System.getProperty("user.home"), ".mapk/cache/picked").getAbsolutePath();
        nativePickFiles(
            reqId,
            mode != null ? mode : "files",
            mimeTypes != null ? mimeTypes : new String[0],
            allowMultiple,
            maxCount,
            stagingDir
        );
        return fut;
    }

    public static void onPickerResult(long reqId, String[] paths) {
        CompletableFuture<String[]> fut = PICKER_REQUESTS.remove(reqId);
        if(fut != null) {
            fut.complete(paths != null ? paths : new String[0]);
        }
    }

    public static void showNotification(String notifKey, String title, String subtitle, String body,
            boolean silent, String[] actionLabels, NotificationListener listener) {
        if(notifKey == null) {
            return;
        }
        if(listener != null) {
            NOTIF_LISTENERS.put(notifKey, listener);
        } else {
            NOTIF_LISTENERS.remove(notifKey);
        }
        if(!isAvailable()) {
            return;
        }
        String safeTitle = title != null ? title : "";
        String safeSubtitle = subtitle != null ? subtitle : "";
        String safeBody = body != null ? body : "";
        String[] safeActions = actionLabels != null ? actionLabels : new String[0];
        String payload = buildNotifPayload(safeTitle, safeSubtitle, safeBody, silent, safeActions);
        String prev = LAST_NOTIF_PAYLOAD.put(notifKey, payload);
        if(payload.equals(prev)) {
            return;
        }

        ScheduledFuture<?> prevTask = PENDING_NOTIFS.remove(notifKey);
        if(prevTask != null) {
            prevTask.cancel(false);
        }
        ScheduledFuture<?> task = NOTIF_SCHEDULER.schedule(() -> {
            PENDING_NOTIFS.remove(notifKey);
            if(isBundledApp()) {
                nativeShowNotification(notifKey, safeTitle, safeSubtitle, safeBody, silent, safeActions);
            } else if(!GraphicsEnvironment.isHeadless()) {
                runOsascriptNotification(safeTitle, safeBody, safeSubtitle, silent);
            }
        }, 150, TimeUnit.MILLISECONDS);
        PENDING_NOTIFS.put(notifKey, task);
    }

    public static void cancelNotification(String notifKey) {
        if(notifKey == null) {
            return;
        }
        ScheduledFuture<?> pending = PENDING_NOTIFS.remove(notifKey);
        if(pending != null) {
            pending.cancel(false);
        }
        NOTIF_LISTENERS.remove(notifKey);
        LAST_NOTIF_PAYLOAD.remove(notifKey);
        if(isBundledApp()) {
            nativeCancelNotification(notifKey);
        }
    }

    public static void cancelAllNotifications() {
        for(ScheduledFuture<?> pending : PENDING_NOTIFS.values()) {
            pending.cancel(false);
        }
        PENDING_NOTIFS.clear();
        NOTIF_LISTENERS.clear();
        LAST_NOTIF_PAYLOAD.clear();
        if(isBundledApp()) {
            nativeCancelAllNotifications();
        }
    }

    public static void onNotificationAction(String notifKey, int actionIndex) {
        NotificationListener listener = notifKey != null ? NOTIF_LISTENERS.get(notifKey) : null;
        if(listener != null) {
            listener.onAction(actionIndex);
        }
    }

    public static void onNotificationDismissed(String notifKey) {
        NotificationListener listener = notifKey != null ? NOTIF_LISTENERS.remove(notifKey) : null;
        LAST_NOTIF_PAYLOAD.remove(notifKey);
        if(listener != null) {
            listener.onDismissed();
        }
    }

    private static String buildNotifPayload(String title, String subtitle, String body,
            boolean silent, String[] actions) {
        StringBuilder sb = new StringBuilder();
        sb.append(title).append('\0')
            .append(subtitle).append('\0')
            .append(body).append('\0')
            .append(silent);
        for(String act : actions) {
            sb.append('\0').append(act != null ? act : "");
        }
        return sb.toString();
    }

    private static void runOsascriptNotification(String title, String body, String subtitle, boolean silent) {
        String soundClause = silent ? "" : " sound name \"default\"";
        String script = "on run argv\n"
            + "set t to item 1 of argv\n"
            + "set b to item 2 of argv\n"
            + "set s to item 3 of argv\n"
            + "if s is not \"\" then\n"
            + "display notification b with title t subtitle s" + soundClause + "\n"
            + "else\n"
            + "display notification b with title t" + soundClause + "\n"
            + "end if\n"
            + "end run";
        Thread t = new Thread(() -> {
            try {
                new ProcessBuilder("osascript", "-e", script, title, body, subtitle)
                    .redirectErrorStream(true)
                    .start();
            } catch(Exception ignored) {
                //ignore osascript failure
            }
        }, "mapk-osascript-notif");
        t.setDaemon(true);
        t.start();
    }

    public static int openPosixFd(String path, int pfdMode) {
        if(!NATIVE_LOADED || path == null || path.isEmpty()) {
            return -1;
        }
        return nativeOpenFd(path, pfdMode);
    }

    public static int dupPosixFd(int fd) {
        if(!NATIVE_LOADED || fd < 0) {
            return -1;
        }
        return nativeDupFd(fd);
    }

    public static void closePosixFd(int fd) {
        if(!NATIVE_LOADED || fd < 0) {
            return;
        }
        nativeCloseFd(fd);
    }

    public static double[] getLastLocation() {
        String configured = System.getProperty("mapk.location");
        if(configured != null && !configured.isEmpty()) {
            String[] parts = configured.split(",");
            if(parts.length >= 2) {
                try {
                    double lat = Double.parseDouble(parts[0].trim());
                    double lon = Double.parseDouble(parts[1].trim());
                    double alt = parts.length >= 3 ? Double.parseDouble(parts[2].trim()) : 0.0;
                    return new double[] {lat, lon, alt, 10.0, 0.0, System.currentTimeMillis()};
                } catch(NumberFormatException ignored) {
                    //fall through to native CoreLocation
                }
            }
        }
        if(NATIVE_LOADED && !GraphicsEnvironment.isHeadless()) {
            return nativeGetLastLocation();
        }
        return null;
    }

    public static void setLocationUpdatesEnabled(boolean enabled) {
        if(isAvailable()) {
            nativeSetLocationUpdatesEnabled(enabled);
        }
    }

    private static native boolean nativeIsBundledApp();
    private static native void nativeInitNotifications();
    private static native int nativeCheckPermission(String key);
    private static native void nativeRequestPermission(long reqId, String key, String appName);
    private static native void nativeShowNotification(String id, String title, String subtitle,
        String body, boolean silent, String[] actionLabels);
    private static native void nativeCancelNotification(String id);
    private static native void nativeCancelAllNotifications();
    private static native String[][] nativeQueryAppleMusicTracks();
    private static native byte[] nativeReadAppleMusicArtwork(long persistentId);
    private static native boolean nativeCloneFile(String srcPath, String dstPath);
    private static native int nativeOpenFd(String path, int pfdMode);
    private static native int nativeDupFd(int fd);
    private static native void nativeCloseFd(int fd);
    private static native boolean nativeIsDarkMode();
    private static native void nativeStartAppearanceObserver();
    private static native void nativePickFiles(long reqId, String mode, String[] mimeTypes,
        boolean allowMultiple, int maxCount, String stagingDir);
    private static native void nativeShowConfirmDialog(long reqId, String title, String message,
        String confirmLabel, String cancelLabel, byte[] iconPng);
    private static native double[] nativeGetLastLocation();
    private static native void nativeSetLocationUpdatesEnabled(boolean enabled);
}
