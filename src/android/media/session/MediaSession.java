package android.media.session;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

public class MediaSession {
    public static final int FLAG_HANDLES_MEDIA_BUTTONS = 1;
    public static final int FLAG_HANDLES_TRANSPORT_CONTROLS = 2;

    public static abstract class Callback {
        public void onPlay() {
        }

        public void onPause() {
        }

        public void onStop() {
        }

        public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
            return false;
        }
    }

    public MediaSession(Context context, String tag) {
    }

    public void setCallback(Callback callback) {
    }

    public void setFlags(int flags) {
    }

    public void setActive(boolean active) {
    }

    public void setPlaybackState(PlaybackState state) {
    }

    public void setMediaButtonReceiver(PendingIntent mbr) {
    }

    public void release() {
    }
}
