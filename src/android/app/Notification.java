package android.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.widget.RemoteViews;
import java.util.ArrayList;
import java.util.List;

public class Notification {
    public static final String CATEGORY_SERVICE = "service";
    public static final String EXTRA_TITLE = "android.title";
    public static final String EXTRA_TEXT = "android.text";
    public static final String EXTRA_SUB_TEXT = "android.subText";
    public static final String EXTRA_BIG_TEXT = "android.bigText";
    public static final int FLAG_ONGOING_EVENT = 0x00000002;
    public static final int FLAG_AUTO_CANCEL = 0x00000010;
    public static final int FLAG_FOREGROUND_SERVICE = 0x00000040;
    public static final int DEFAULT_ALL = -1;
    public static final int DEFAULT_SOUND = 1;

    public static class Action {
        public final int icon;
        public final CharSequence title;
        public final PendingIntent actionIntent;

        public Action(int icon, CharSequence title, PendingIntent actionIntent) {
            this.icon = icon;
            this.title = title;
            this.actionIntent = actionIntent;
        }

        public static final class Builder {
            private final int icon;
            private final CharSequence title;
            private final PendingIntent intent;

            public Builder(int icon, CharSequence title, PendingIntent intent) {
                this.icon = icon;
                this.title = title;
                this.intent = intent;
            }

            public Builder(Action action) {
                this(action != null ? action.icon : 0,
                    action != null ? action.title : null,
                    action != null ? action.actionIntent : null);
            }

            public Action build() {
                return new Action(icon, title, intent);
            }
        }
    }

    public RemoteViews contentView;
    public int icon;
    public int audioStreamType;
    public Uri sound;
    public PendingIntent contentIntent;
    public PendingIntent deleteIntent;
    public long[] vibrate;
    public CharSequence title;
    public CharSequence text;
    public CharSequence subText;
    public String category;
    public int flags;
    public int priority;
    public int defaults;
    public boolean onlyAlertOnce;
    public Bundle extras = new Bundle();
    private String channelId;
    public final List<Action> actions = new ArrayList<>();

    public String getChannelId() {
        return channelId;
    }

    public boolean isOngoing() {
        return (flags & FLAG_ONGOING_EVENT) != 0;
    }

    public boolean isAutoCancel() {
        return (flags & FLAG_AUTO_CANCEL) != 0;
    }

    public static class Builder {
        private final Notification notif = new Notification();

        public Builder(Context context) {
        }

        public Builder(Context context, String channelId) {
            notif.channelId = channelId;
        }

        public Builder setChannelId(String channelId) {
            notif.channelId = channelId;
            return this;
        }

        public Builder setCategory(String category) {
            notif.category = category;
            return this;
        }

        public Builder setSmallIcon(int icon) {
            notif.icon = icon;
            return this;
        }

        public Builder setLargeIcon(Bitmap icon) {
            return this;
        }

        public Builder setContentTitle(CharSequence title) {
            notif.title = title;
            if(title != null) {
                notif.extras.putCharSequence(EXTRA_TITLE, title);
            }
            return this;
        }

        public Builder setContentText(CharSequence text) {
            notif.text = text;
            if(text != null) {
                notif.extras.putCharSequence(EXTRA_TEXT, text);
            }
            return this;
        }

        public Builder setSubText(CharSequence text) {
            notif.subText = text;
            if(text != null) {
                notif.extras.putCharSequence(EXTRA_SUB_TEXT, text);
            }
            return this;
        }

        public Builder setSound(Uri sound) {
            notif.sound = sound;
            return this;
        }

        public Builder setVibrate(long[] pattern) {
            notif.vibrate = pattern;
            return this;
        }

        public Builder setContentIntent(PendingIntent intent) {
            notif.contentIntent = intent;
            return this;
        }

        public Builder setDeleteIntent(PendingIntent intent) {
            notif.deleteIntent = intent;
            return this;
        }

        public Builder setOngoing(boolean ongoing) {
            if(ongoing) {
                notif.flags |= FLAG_ONGOING_EVENT;
            } else {
                notif.flags &= ~FLAG_ONGOING_EVENT;
            }
            return this;
        }

        public Builder setAutoCancel(boolean autoCancel) {
            if(autoCancel) {
                notif.flags |= FLAG_AUTO_CANCEL;
            } else {
                notif.flags &= ~FLAG_AUTO_CANCEL;
            }
            return this;
        }

        public Builder setPriority(int pri) {
            notif.priority = pri;
            return this;
        }

        public Builder setOnlyAlertOnce(boolean onlyAlertOnce) {
            notif.onlyAlertOnce = onlyAlertOnce;
            return this;
        }

        public Builder setDefaults(int defaults) {
            notif.defaults = defaults;
            return this;
        }

        public Builder addAction(int icon, CharSequence title, PendingIntent intent) {
            notif.actions.add(new Action(icon, title, intent));
            return this;
        }

        public Builder addAction(Action action) {
            if(action != null) {
                notif.actions.add(action);
            }
            return this;
        }

        public Builder setExtras(Bundle extras) {
            notif.extras = extras != null ? new Bundle(extras) : new Bundle();
            return this;
        }

        public Builder addExtras(Bundle extras) {
            if(extras != null) {
                notif.extras.putAll(extras);
            }
            return this;
        }

        public Notification getNotification() {
            return notif;
        }

        public Notification build() {
            return notif;
        }
    }
}
