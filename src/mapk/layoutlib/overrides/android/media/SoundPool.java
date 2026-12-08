package android.media;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import java.io.FileDescriptor;
import java.util.concurrent.atomic.AtomicInteger;

public class SoundPool {
    public interface OnLoadCompleteListener {
        void onLoadComplete(SoundPool soundPool, int sampleId, int status);
    }

    public static class Builder {
        private int maxStreams = 1;
        private AudioAttributes audioAttributes;
        private Context context;
        private int audioSessionId;

        public Builder() {
        }

        public Builder setMaxStreams(int maxStreams) {
            if(maxStreams <= 0) {
                throw new IllegalArgumentException("maxStreams must be > 0");
            }
            this.maxStreams = maxStreams;
            return this;
        }

        public Builder setAudioAttributes(AudioAttributes attributes) {
            this.audioAttributes = attributes;
            return this;
        }

        public Builder setContext(Context context) {
            this.context = context;
            return this;
        }

        public Builder setAudioSessionId(int audioSessionId) {
            this.audioSessionId = audioSessionId;
            return this;
        }

        public SoundPool build() {
            return new SoundPool(maxStreams, 3, 0);
        }
    }

    private final AtomicInteger nextSoundId = new AtomicInteger(1);
    private final AtomicInteger nextStreamId = new AtomicInteger(1);
    private volatile OnLoadCompleteListener onLoadCompleteListener;

    public SoundPool(int maxStreams, int streamType, int srcQuality) {
    }

    public int load(Context context, int resId, int priority) {
        return notifyLoaded();
    }

    public int load(String path, int priority) {
        return notifyLoaded();
    }

    public int load(AssetFileDescriptor afd, int priority) {
        return notifyLoaded();
    }

    public int load(FileDescriptor fd, long offset, long length, int priority) {
        return notifyLoaded();
    }

    private int notifyLoaded() {
        int id = nextSoundId.getAndIncrement();
        OnLoadCompleteListener listener = onLoadCompleteListener;
        if(listener != null) {
            listener.onLoadComplete(this, id, 0);
        }
        return id;
    }

    public final boolean unload(int soundID) {
        return true;
    }

    public final int play(int soundID, float leftVolume, float rightVolume, int priority, int loop, float rate) {
        return soundID > 0 ? nextStreamId.getAndIncrement() : 0;
    }

    public final void pause(int streamID) {
    }

    public final void resume(int streamID) {
    }

    public final void autoPause() {
    }

    public final void autoResume() {
    }

    public final void stop(int streamID) {
    }

    public final void setVolume(int streamID, float leftVolume, float rightVolume) {
    }

    public final void setPriority(int streamID, int priority) {
    }

    public final void setLoop(int streamID, int loop) {
    }

    public final void setRate(int streamID, float rate) {
    }

    public void setOnLoadCompleteListener(OnLoadCompleteListener listener) {
        this.onLoadCompleteListener = listener;
    }

    public final void release() {
    }
}
