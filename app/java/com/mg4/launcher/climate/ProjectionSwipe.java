package com.mg4.launcher.climate;

/** One deliberate downward stroke starting inside the narrow top window. Distances are in pixels. */
final class ProjectionSwipe {
    private final float threshold;
    private float startX, startY;
    private long started;
    private boolean tracking;

    ProjectionSwipe(float threshold) {
        this.threshold = threshold;
    }

    void begin(float x, float y, long time) {
        startX = x;
        startY = y;
        started = time;
        tracking = true;
    }

    void cancel() {
        tracking = false;
    }

    boolean advance(float x, float y, long time) {
        if (!tracking) return false;
        float dx = Math.abs(x - startX), dy = y - startY;
        if (time - started > 900 || dy < -threshold / 3 || (dx > threshold / 2 && dx > dy)) {
            cancel();
            return false;
        }
        if (dy < threshold || dy < 1.5f * dx) return false;
        cancel();
        return true;
    }
}
