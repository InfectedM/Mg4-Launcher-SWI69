package com.mg4.launcher.svc;

/** Pure decisions for READY transitions and drive settings. Times in milliseconds. */
final class DrivePolicy {
    static final long NEW_START_MS = 10 * 60_000L;
    static final int CAR_STATE_P = 1, VEHICLE_GEAR_P = 4;
    private static final long NO_EXIT = -1;
    private boolean seenReady;
    private boolean leftReady;

    /** Only the first OFF sample after READY invalidates the trip. */
    boolean leftReady() {
        return leftReady;
    }
    private long offSince = NO_EXIT;

    /**
     * Only the first READY in a process consults the persisted wall clock. After that,
     * a gap in polling (e.g. Android Auto in front) is never evidence of leaving READY.
     * Elapsed time includes sleep and is independent of changes to the clock.
     */
    boolean observe(int ready, long elapsed, long wall, long previousReadyWall) {
        leftReady = ready == 0 && seenReady && offSince == NO_EXIT;
        if (ready == 0) {
            if (offSince == NO_EXIT) offSince = elapsed;
            return false;
        }
        if (ready != 1) return false;
        boolean start = !seenReady
                ? previousReadyWall == 0 || wall - previousReadyWall >= NEW_START_MS
                : offSince != NO_EXIT && elapsed - offSince >= NEW_START_MS;
        seenReady = true;
        offSince = NO_EXIT;
        return start;
    }

    /** A task may already have left the Handler queue when its caller stops waiting. */
    static final class Attempt {
        private final long deadline;
        private volatile boolean cancelled;

        Attempt(long now, long lifetime) {
            deadline = now + lifetime;
        }

        boolean fresh(long now) {
            return !cancelled && now < deadline;
        }

        void cancel() {
            cancelled = true;
        }
    }

    /** The manual pedal and Custom tiles use the original 3 km/h threshold. */
    static boolean stopped(float speed) {
        return speed >= 0f && speed < 3f;
    }

    /** Manual profile items require a stop. Automatic profiles also require READY and P.
     * CarState supplies the gear. An independent VehicleGear reading can veto it. */
    static String block(boolean automatic, int ready, int carStateGear, int vehicleGear, float speed) {
        if (!Float.isFinite(speed) || speed < 0f) return "speed unavailable";
        if (speed >= 1f) return "moving";
        if (!automatic) return null;
        if (ready != 1) return "READY not confirmed";
        if (carStateGear != CAR_STATE_P) return "CarState P not confirmed";
        if (vehicleGear != Integer.MIN_VALUE && vehicleGear != VEHICLE_GEAR_P) return "gear conflict";
        return null;
    }
}
