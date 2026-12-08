package android.app;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.IBinder;

public abstract class Service extends ContextWrapper {
    public static final int START_STICKY = 1;
    public static final int START_NOT_STICKY = 2;
    public static final int STOP_FOREGROUND_REMOVE = 1;
    public static final int STOP_FOREGROUND_DETACH = 2;

    private int foregroundNotificationId = Integer.MIN_VALUE;

    public Service() {
        super(null);
    }

    public final void attachMapkContext(Context base) {
        if(getBaseContext() == null) {
            attachBaseContext(base);
        }
    }

    public void onCreate() {
    }

    public void onStart(Intent intent, int startId) {
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        onStart(intent, startId);
        return START_STICKY;
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
    }

    public final void startForeground(int id, Notification notification) {
        startForeground(id, notification, 0);
    }

    public final void startForeground(int id, Notification notification, int foregroundServiceType) {
        if(notification != null && getMapkHost() != null) {
            notification.flags |= Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE;
            foregroundNotificationId = id;
            getMapkHost().showNotification(null, id, notification);
        }
    }

    public final void stopForeground(boolean removeNotification) {
        stopForeground(removeNotification ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
    }

    public final void stopForeground(int flags) {
        if((flags & STOP_FOREGROUND_REMOVE) != 0 && foregroundNotificationId != Integer.MIN_VALUE) {
            int id = foregroundNotificationId;
            foregroundNotificationId = Integer.MIN_VALUE;
            if(getMapkHost() != null) {
                getMapkHost().cancelNotification(null, id);
            }
        }
    }

    public final void stopSelf() {
        if(getMapkHost() != null) {
            getMapkHost().stopServiceInstance(this);
        }
    }
}
