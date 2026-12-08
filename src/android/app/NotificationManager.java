package android.app;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class NotificationManager {
    public static final int IMPORTANCE_UNSPECIFIED = -1000;
    public static final int IMPORTANCE_NONE = 0;
    public static final int IMPORTANCE_MIN = 1;
    public static final int IMPORTANCE_LOW = 2;
    public static final int IMPORTANCE_DEFAULT = 3;
    public static final int IMPORTANCE_HIGH = 4;
    public static final int IMPORTANCE_MAX = 5;

    private final Context context;
    private final Map<String, NotificationChannel> channels = new ConcurrentHashMap<>();

    public NotificationManager(Context context) {
        this.context = context;
    }

    public void createNotificationChannel(NotificationChannel channel) {
        if(channel != null && channel.getId() != null) {
            channels.put(channel.getId(), channel);
        }
    }

    public void createNotificationChannels(List<NotificationChannel> channelList) {
        if(channelList == null) {
            return;
        }
        for(NotificationChannel ch : channelList) {
            createNotificationChannel(ch);
        }
    }

    public NotificationChannel getNotificationChannel(String channelId) {
        return channelId != null ? channels.get(channelId) : null;
    }

    public List<NotificationChannel> getNotificationChannels() {
        return new ArrayList<>(channels.values());
    }

    public void deleteNotificationChannel(String channelId) {
        if(channelId != null) {
            channels.remove(channelId);
        }
    }

    public boolean areNotificationsEnabled() {
        if(context != null && context.getMapkHost() != null) {
            return context.getMapkHost().areNotificationsEnabled();
        }
        return true;
    }

    public void notify(int id, Notification notification) {
        notify(null, id, notification);
    }

    public void notify(String tag, int id, Notification notification) {
        if(notification != null && context != null && context.getMapkHost() != null) {
            context.getMapkHost().showNotification(tag, id, notification);
        }
    }

    public void cancel(int id) {
        cancel(null, id);
    }

    public void cancel(String tag, int id) {
        if(context != null && context.getMapkHost() != null) {
            context.getMapkHost().cancelNotification(tag, id);
        }
    }

    public void cancelAll() {
        if(context != null && context.getMapkHost() != null) {
            context.getMapkHost().cancelAllNotifications();
        }
    }
}
