package android.os;

public final class Looper {
    private static final Looper MAIN = new Looper();
    private static volatile Thread mainThread = Thread.currentThread();

    private Looper() {
    }

    public static void setMainThread(Thread thread) {
        if(thread != null) {
            mainThread = thread;
        }
    }

    public static Looper getMainLooper() {
        return MAIN;
    }

    public static Looper myLooper() {
        return MAIN;
    }

    public Thread getThread() {
        return mainThread;
    }

    public boolean isCurrentThread() {
        return Thread.currentThread() == mainThread;
    }
}
