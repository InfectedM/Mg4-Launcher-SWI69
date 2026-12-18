package com.mg4.launcher.ui;

/** Signed traction power samples arrive twice a second. Only the animation is interpolated. */
final class RegenFlow {
    private static final long TIMEOUT_MS = 1500;
    private static final float MAX_KW = 50f;
    private float from, target;
    private long changed, sampled;

    static boolean eligible(boolean connected, int ready, int gear, float speedKmh, boolean cable) {
        return connected && ready == 1 && gear >= 4 && gear <= 11
                && Math.abs(speedKmh) >= 1 && !cable;
    }

    void reset() {
        from = target = 0;
    }

    void sample(float kw, long now) {
        float next = kw < -0.5f && !Float.isInfinite(kw) ? Math.min(1, -kw / MAX_KW) : 0;
        float current = level(now);
        sampled = now;
        if (next == target) return;
        from = current;
        target = next;
        changed = now;
    }

    float level(long now) {
        if (target > 0 && now - sampled > TIMEOUT_MS) {
            from = target;
            target = 0;
            changed = sampled + TIMEOUT_MS;
        }
        float t = Math.min(1, (now - changed) / (target > from ? 300f : 440f));
        return t >= 1 ? target : from + (target - from) * t * t * (3 - 2 * t);
    }
}
