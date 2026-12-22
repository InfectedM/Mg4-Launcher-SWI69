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
        boolean start = due(elapsed, wall, previousReadyWall);
        seenReady = true;
        offSince = NO_EXIT;
        return start;
    }

    /** Would a READY reading now count as a new trip? Never consume the transition here. */
    boolean due(long elapsed, long wall, long previousReadyWall) {
        return !seenReady
                ? previousReadyWall == 0 || wall - previousReadyWall >= NEW_START_MS
                : offSince != NO_EXIT && elapsed - offSince >= NEW_START_MS;
    }

    /** One short watch per parked OFF period. Normal polls must not keep extending it
     * while charging. A long gap can reopen the watch, but cannot create a trip. */
    static final class ReadyWatch {
        static final long INTERVAL_MS = 250, DURATION_MS = 30_000;
        private long lastOff = -1, until = -1;

        boolean arm(int ready, int gear, long now) {
            if (ready != 0 || gear != CAR_STATE_P) return false;
            boolean first = lastOff < 0 || now - lastOff >= NEW_START_MS;
            lastOff = now;
            if (!first) return false;
            until = now + DURATION_MS;
            return true;
        }

        boolean waiting(long now) {
            return now < until;
        }

        void ready() {
            lastOff = until = -1;
        }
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

    /** Only the first stop in P belongs to the start. Returning to P after a manoeuvre
     * must not re-arm a queued drive change. Missing readings still block each write
     * in block(), but allow the services to finish connecting. */
    static final class StartDrive {
        private final Attempt window;
        private volatile boolean departed;
        private boolean attempted;
        private int mode, regen;

        StartDrive(Attempt window) {
            this.window = window;
        }

        void observe(int gear, float speed) {
            if ((gear > CAR_STATE_P && gear <= 11) || (Float.isFinite(speed) && speed >= 1f)) departed = true;
        }

        String blocked(long now) {
            if (departed) return "left P or moved since READY";
            return window.fresh(now) ? null : "start expired";
        }

        // A failed call may still have set the mode before regeneration was blocked.
        // Read both back before spending the single retry. Only used on the start worker.
        void attempted(int mode, int regen) {
            this.mode = mode;
            this.regen = regen;
            attempted = true;
        }

        boolean needsReadback(int mode, int regen) {
            return attempted && this.mode == mode && this.regen == regen;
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
        if (carStateGear < 0 || carStateGear > 11) return "CarState gear unavailable";
        if (carStateGear == 0) return "CarState between gears";
        if (carStateGear != CAR_STATE_P) return "CarState not in P (gear " + carStateGear + ")";
        if (vehicleGear != Integer.MIN_VALUE && vehicleGear != VEHICLE_GEAR_P)
            return "gear conflict (CarState P, VehicleGear " + vehicleGear + ")";
        return null;
    }
}
