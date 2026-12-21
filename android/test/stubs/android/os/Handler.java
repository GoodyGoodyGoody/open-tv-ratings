package android.os;

import java.util.HashMap;
import java.util.Map;

/** Test stand-in: a message queue that runs when the test's time passes. */
public class Handler {
    private static final Map<Runnable, Long> QUEUE = new HashMap<Runnable, Long>();
    /** True: the thread is gone, so nothing runs any more. */
    public static boolean dead = false;

    public Handler(Looper looper) {}
    public final boolean postDelayed(Runnable task, long ms) { QUEUE.put(task, ms); return true; }
    public final void removeCallbacks(Runnable task) { QUEUE.remove(task); }

    public static void runDue(long passed) {
        for (Map.Entry<Runnable, Long> entry : new HashMap<Runnable, Long>(QUEUE).entrySet()) {
            long left = entry.getValue() - passed;
            QUEUE.put(entry.getKey(), left);
            if (left > 0) continue;
            QUEUE.remove(entry.getKey());
            if (!dead) entry.getKey().run();
        }
    }
}
