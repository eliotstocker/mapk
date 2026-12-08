package mapk.layoutlib;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class MessageQueueBridge {
    private static final long BOOT_NANOS = System.nanoTime();

    private static final class QueueState {
        boolean woken;
    }

    private static final AtomicLong NEXT_PTR = new AtomicLong(1L);
    private static final AtomicLong CHOREOGRAPHER_EXEC_COUNT = new AtomicLong(0L);
    private static final ConcurrentHashMap<Long, QueueState> QUEUES = new ConcurrentHashMap<>();

    private MessageQueueBridge() {
    }

    public static void onChoreographerCallback() {
        CHOREOGRAPHER_EXEC_COUNT.incrementAndGet();
    }

    public static long getChoreographerCallbackCount() {
        return CHOREOGRAPHER_EXEC_COUNT.get();
    }

    public static long getBootNanos() {
        return BOOT_NANOS;
    }

    public static long nanoTime() {
        return 1_000_000_000L + Math.max(0L, System.nanoTime() - BOOT_NANOS);
    }

    public static long nativeInit() {
        long ptr = NEXT_PTR.getAndIncrement();
        QUEUES.put(ptr, new QueueState());
        return ptr;
    }

    public static void nativeDestroy(long ptr) {
        QueueState q = QUEUES.remove(ptr);
        if(q != null) {
            synchronized(q) {
                q.woken = true;
                q.notifyAll();
            }
        }
    }

    public static void nativeWake(long ptr) {
        QueueState q = QUEUES.get(ptr);
        if(q != null) {
            synchronized(q) {
                q.woken = true;
                q.notifyAll();
            }
        }
    }

    public static void nativePollOnce(long ptr, int timeoutMillis) {
        if(timeoutMillis == 0) {
            return;
        }
        QueueState q = QUEUES.get(ptr);
        if(q == null) {
            return;
        }
        synchronized(q) {
            if(q.woken) {
                q.woken = false;
                return;
            }
            try {
                if(timeoutMillis < 0) {
                    q.wait();
                } else {
                    q.wait(timeoutMillis);
                }
            } catch(InterruptedException ignored) {
            }
            q.woken = false;
        }
    }
}
