package com.mg4.launcher.svc;

import android.os.Handler;
import java.util.function.LongSupplier;

/**
 * One periodic job on a serial queue. Each restart replaces the runnable itself, so a
 * read already in flight cannot rearm the old timer after a pause or refresh.
 * One-off reads triggered by events do not need to touch this timer.
 */
public final class PollLoop {
    interface Queue {
        void post(Runnable task, long delayMs);
        void remove(Runnable task);
    }

    private final Queue queue;
    private final LongSupplier readAndDelay;
    private Runnable active;

    PollLoop(Queue queue, LongSupplier readAndDelay) {
        this.queue = queue;
        this.readAndDelay = readAndDelay;
    }

    public PollLoop(Handler handler, LongSupplier readAndDelay) {
        this(new Queue() {
            public void post(Runnable task, long delayMs) { handler.postDelayed(task, delayMs); }
            public void remove(Runnable task) { handler.removeCallbacks(task); }
        }, readAndDelay);
    }

    public PollLoop(Handler handler, Runnable read, long periodMs) {
        this(handler, () -> {
            read.run();
            return periodMs;
        });
    }

    public synchronized void restart(long delayMs) {
        stop();
        active = new Runnable() {
            @Override
            public void run() {
                synchronized (PollLoop.this) {
                    if (active != this) return;
                }
                // Do not block lifecycle events on binder or disk I/O.
                long next = readAndDelay.getAsLong();
                synchronized (PollLoop.this) {
                    if (active == this) queue.post(this, next);
                }
            }
        };
        queue.post(active, delayMs);
    }

    public synchronized void stop() {
        if (active != null) queue.remove(active);
        active = null;
    }
}
