package com.mg4.launcher.climate;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * One manual A/C choice across the home bar, climate screen and projection panel.
 * The SWI69 only has a toggle. Read the actual state before changing the setpoint
 * and once more after the last tap. Never retry a toggle on a slow reply.
 */
final class AcRestore {
    private static final long DELAY_MS = 700;
    private static final long EXPIRY_MS = 2000;  // never replay after sleep or a stalled service

    interface Queue {
        void after(long delayMs, Runnable task);
    }

    interface Write {
        boolean send() throws Exception;  // false if superseded before the write
    }

    private final LongSupplier elapsed;
    private final Queue queue;
    private final AtomicLong overrides = new AtomicLong();
    private Pending pending;

    AcRestore(LongSupplier elapsed, Queue queue) {
        this.elapsed = elapsed;
        this.queue = queue;
    }

    /** A manual choice can cancel even while a worker is blocked in a Binder read. */
    void cancel() {
        overrides.incrementAndGet();
    }

    static int manualAc(int power, int auto, int frontDefrost, int ac) {
        return power == 1 && auto == 0 && frontDefrost == 0 && (ac == 0 || ac == 1) ? ac : -1;
    }

    private final class Pending {
        final Object service;
        final long revision;
        final long expires = elapsed.getAsLong() + EXPIRY_MS;

        Pending(Object service, long revision) {
            this.service = service;
            this.revision = revision;
        }

        boolean current() {
            return overrides.get() == revision && elapsed.getAsLong() < expires;
        }
    }

    // Only the background command and verification threads take this lock.
    synchronized void adjust(Object service, IntSupplier readManualAc, Write write, Runnable turnOff) throws Exception {
        long revision = overrides.get();
        int ac = readManualAc.getAsInt();
        // A first tap may already have turned A/C on by the time the next tap arrives.
        boolean restore = ac == 0 || (ac == 1 && pending != null && pending.service == service && pending.current());
        try {
            if (!write.send()) return;
        } catch (Exception e) {
            pending = null; // the failed service can no longer confirm the previous tap either
            throw e;
        }
        pending = null;
        if (!restore || overrides.get() != revision) return;
        Pending request = new Pending(service, revision);
        pending = request;
        queue.after(DELAY_MS, () -> verify(request, readManualAc, turnOff));
    }

    private synchronized void verify(Pending request, IntSupplier readManualAc, Runnable turnOff) {
        if (pending != request) return;
        pending = null;
        if (request.current() && readManualAc.getAsInt() == 1 && request.current()) turnOff.run();
    }
}
