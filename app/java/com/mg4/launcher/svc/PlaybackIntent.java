package com.mg4.launcher.svc;

import java.util.concurrent.atomic.AtomicLong;

/** Monotonic token shared by every deferred media start. Safe to use from UI and worker threads. */
final class PlaybackIntent {
    private final AtomicLong revision = new AtomicLong();

    long change() { return revision.incrementAndGet(); }
    long current() { return revision.get(); }
    boolean isCurrent(long token) { return token == revision.get(); }
}
