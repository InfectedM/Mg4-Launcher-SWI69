package com.mg4.launcher.ui;

/** One camera request, owned by the UI thread. Its identity distinguishes even two requests for the same side. */
final class IndicatorPreview {
    private static final long ATTACH_TIMEOUT_MS = 6000;
    private static final long FIRST_FRAME_MS = 2500;
    private static final long STALE_FRAME_MS = 1500;

    enum Result { WAIT, SHOW, KEEP, HIDE }

    final int side;
    final long sentAt;
    private final Object texture;
    private long attachedAt = -1;
    private long lastFrame = -1, lastConfirmed = -1;

    IndicatorPreview(int side, Object texture, long now) {
        this.side = side;
        this.texture = texture;
        sentAt = now;
    }

    /** Do not interpret an unknown or transitional gear as leaving reverse (SAIC gear codes). */
    static boolean reverse(boolean previous, int gear) {
        return gear >= 1 && gear <= 11 ? gear == 2 : previous;
    }

    boolean current(IndicatorPreview active, int wanted, Object target, boolean reverse) {
        return !reverse && active == this && wanted == side && target != null && target == texture;
    }

    boolean attached() {
        return attachedAt >= 0;
    }

    boolean shown() {
        return lastConfirmed >= 0;
    }

    void attached(long now) {
        attachedAt = now;
    }

    void frame(Object source, long now) {
        if (attached() && source == texture) lastFrame = now;
    }

    /** The watchdog must also work if the service never answers the next status query. */
    boolean expired(long now) {
        if (!attached()) return now - sentAt >= ATTACH_TIMEOUT_MS;
        if (!shown()) return now - attachedAt >= FIRST_FRAME_MS;
        return now - lastFrame >= STALE_FRAME_MS || now - lastConfirmed >= STALE_FRAME_MS;
    }

    Result status(long now, boolean ready, long ageMs) {
        if (expired(now)) return Result.HIDE;
        boolean fresh = ready && ageMs >= 0 && ageMs < STALE_FRAME_MS
                && lastFrame >= 0 && now - lastFrame < STALE_FRAME_MS;
        if (!fresh) return shown() ? Result.HIDE : Result.WAIT;
        Result result = shown() ? Result.KEEP : Result.SHOW;
        lastConfirmed = now;
        return result;
    }
}
