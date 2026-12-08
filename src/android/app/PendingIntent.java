package android.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public final class PendingIntent {
    public enum Kind {
        SERVICE,
        ACTIVITY,
        BROADCAST
    }

    public static final int FLAG_MUTABLE = 1 << 25;
    public static final int FLAG_IMMUTABLE = 1 << 26;
    public static final int FLAG_UPDATE_CURRENT = 1 << 27;
    public static final int FLAG_CANCEL_CURRENT = 1 << 28;
    public static final int FLAG_NO_CREATE = 1 << 29;
    public static final int FLAG_ONE_SHOT = 1 << 30;

    private final Intent intent;
    private final Kind kind;

    private PendingIntent(Intent intent, Kind kind) {
        this.intent = intent;
        this.kind = kind;
    }

    public static PendingIntent getService(Context context, int requestCode, Intent intent, int flags) {
        return new PendingIntent(intent, Kind.SERVICE);
    }

    public static PendingIntent getForegroundService(Context context, int requestCode, Intent intent, int flags) {
        return new PendingIntent(intent, Kind.SERVICE);
    }

    public static PendingIntent getActivity(Context context, int requestCode, Intent intent, int flags) {
        return new PendingIntent(intent, Kind.ACTIVITY);
    }

    public static PendingIntent getActivity(Context context, int requestCode, Intent intent, int flags, Bundle options) {
        return new PendingIntent(intent, Kind.ACTIVITY);
    }

    public static PendingIntent getBroadcast(Context context, int requestCode, Intent intent, int flags) {
        return new PendingIntent(intent, Kind.BROADCAST);
    }

    public Intent getIntent() {
        return intent;
    }

    public Kind getKind() {
        return kind;
    }

    public boolean isActivity() {
        return kind == Kind.ACTIVITY;
    }

    public boolean isBroadcast() {
        return kind == Kind.BROADCAST;
    }

    public boolean isService() {
        return kind == Kind.SERVICE;
    }
}
