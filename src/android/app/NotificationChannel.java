package android.app;

import android.media.AudioAttributes;
import android.net.Uri;

public class NotificationChannel {
    private final String id;
    private final CharSequence name;
    private final int importance;
    private String description;
    private Uri sound;

    public NotificationChannel(String id, CharSequence name, int importance) {
        this.id = id;
        this.name = name;
        this.importance = importance;
    }

    public String getId() {
        return id;
    }

    public CharSequence getName() {
        return name;
    }

    public int getImportance() {
        return importance;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getDescription() {
        return description;
    }

    public void setSound(Uri sound, AudioAttributes audioAttributes) {
        this.sound = sound;
    }

    public Uri getSound() {
        return sound;
    }

    public void setVibrationPattern(long[] vibrationPattern) {
    }
}
