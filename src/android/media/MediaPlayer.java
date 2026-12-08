package android.media;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public class MediaPlayer {
    public interface OnCompletionListener {
        void onCompletion(MediaPlayer mp);
    }

    private File sourceFile;
    private boolean prepared;
    private boolean looping;
    private boolean playing;
    private boolean paused;
    private Process afplayProcess;
    private OnCompletionListener completionListener;

    public void setDataSource(Context context, Uri uri) throws IOException {
        if(uri == null) {
            throw new IOException("Null audio URI");
        }
        String scheme = uri.getScheme();
        if(scheme == null || "file".equals(scheme)) {
            this.sourceFile = new File(uri.getPath());
            return;
        }
        if("content".equals(scheme) && context != null) {
            File tmp = Files.createTempFile("mapk-audio-", ".tmp").toFile();
            tmp.deleteOnExit();
            try(InputStream in = context.getContentResolver().openInputStream(uri)) {
                Files.copy(in, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            this.sourceFile = tmp;
            return;
        }
        throw new IOException("Unsupported audio URI scheme: " + scheme);
    }

    public void setAudioStreamType(int streamtype) {
    }

    public void setAudioAttributes(AudioAttributes attributes) {
    }

    public void setLooping(boolean looping) {
        this.looping = looping;
    }

    public boolean isLooping() {
        return looping;
    }

    public boolean isPlaying() {
        return playing && !paused;
    }

    public void setOnCompletionListener(OnCompletionListener listener) {
        this.completionListener = listener;
    }

    public void prepare() throws IOException {
        if(sourceFile == null || !sourceFile.isFile()) {
            throw new IOException("Audio file not found: " + sourceFile);
        }
        prepared = true;
    }

    public synchronized void start() {
        if(!prepared || sourceFile == null) {
            throw new IllegalStateException("MediaPlayer not prepared");
        }
        if(paused && afplayProcess != null && afplayProcess.isAlive()) {
            sendSignal("CONT", afplayProcess.pid());
            paused = false;
            playing = true;
            return;
        }
        if(playing && afplayProcess != null && afplayProcess.isAlive()) {
            return;
        }
        launchAfplay();
    }

    public synchronized void pause() {
        if(playing && !paused && afplayProcess != null && afplayProcess.isAlive()) {
            sendSignal("STOP", afplayProcess.pid());
            paused = true;
        }
    }

    public synchronized void stop() {
        boolean wasPaused = paused;
        playing = false;
        paused = false;
        if(afplayProcess != null) {
            if(wasPaused) {
                sendSignal("CONT", afplayProcess.pid());
            }
            afplayProcess.destroyForcibly();
            afplayProcess = null;
        }
    }

    public void reset() {
        stop();
        prepared = false;
        sourceFile = null;
    }

    public void release() {
        reset();
    }

    private void launchAfplay() {
        try {
            Process proc = new ProcessBuilder("/usr/bin/afplay", sourceFile.getAbsolutePath()).start();
            this.afplayProcess = proc;
            this.playing = true;
            this.paused = false;
            Thread waiter = new Thread(() -> {
                try {
                    int code = proc.waitFor();
                    boolean shouldLoop;
                    OnCompletionListener listener;
                    synchronized(MediaPlayer.this) {
                        if(afplayProcess != proc) {
                            return;
                        }
                        shouldLoop = looping && playing;
                        if(!shouldLoop) {
                            playing = false;
                            paused = false;
                            afplayProcess = null;
                        }
                        listener = completionListener;
                    }
                    if(shouldLoop && code == 0) {
                        launchAfplay();
                    } else if(listener != null && code == 0) {
                        listener.onCompletion(MediaPlayer.this);
                    }
                } catch(InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }, "mapk-afplay");
            waiter.setDaemon(true);
            waiter.start();
        } catch(IOException e) {
            playing = false;
            throw new RuntimeException("Failed to start afplay", e);
        }
    }

    private static void sendSignal(String sig, long pid) {
        try {
            new ProcessBuilder("/bin/kill", "-" + sig, Long.toString(pid)).start().waitFor();
        } catch(Exception e) {
            //ignore signal failure
        }
    }
}
