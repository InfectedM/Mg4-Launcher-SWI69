package com.mg4.launcher.svc;

/** Run on the JVM with DrivePolicy.java. Times are supplied by the test. */
public final class DrivePolicyTest {
    private static int checks;
    private static final long MINUTE = 60_000L;
    private static final int UNKNOWN = Integer.MIN_VALUE;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static boolean automatic(int ready, int saic, int vhal, float speed) {
        return DrivePolicy.block(true, ready, saic, vhal, speed) == null;
    }

    public static void main(String[] args) {
        DrivePolicy starts = new DrivePolicy();
        long wall = 1_800_000_000_000L;
        check(!starts.observe(-1, 0, wall, 0), "no READY reading at launch");
        check(starts.observe(1, 100, wall, 0), "first start");
        check(!starts.observe(1, 200, wall, wall), "same trip");
        check(!starts.observe(1, 11 * MINUTE, wall + 11 * MINUTE, wall), "AA in front");
        check(!starts.observe(-1, 12 * MINUTE, wall, wall), "service disconnected");
        check(!starts.observe(1, 30 * MINUTE, wall - MINUTE, wall), "clock backwards");
        check(!starts.observe(1, 31 * MINUTE, wall + 100 * MINUTE, wall), "clock forwards");
        check(!starts.observe(0, 32 * MINUTE, wall, wall), "exit READY");
        check(starts.leftReady(), "first OFF invalidates trip");
        check(!starts.observe(0, 33 * MINUTE, wall, wall) && !starts.leftReady(), "repeated OFF keeps manual request");
        check(!starts.observe(-1, 34 * MINUTE, wall, wall) && !starts.leftReady(), "no exit on missing reading");
        check(!starts.observe(1, 42 * MINUTE - 1, wall + 12 * MINUTE, wall), "short stop");
        check(!starts.observe(0, 45 * MINUTE, wall, wall), "new exit");
        check(!starts.observe(0, 50 * MINUTE, wall, wall), "second off reading");
        check(starts.observe(1, 56 * MINUTE, wall - MINUTE, wall), "11 minutes off including sleep");
        check(!starts.observe(1, 57 * MINUTE, wall, wall), "one application only");
        check(!new DrivePolicy().observe(1, 1, wall, wall - MINUTE), "process restart same trip");
        check(!new DrivePolicy().observe(1, 1, wall, wall + MINUTE), "restart after clock setback");
        check(new DrivePolicy().observe(1, 1, wall, wall - 10 * MINUTE), "cold start after a long stop");

        for (float v : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -1, 3f, 70f}) {
            check(!DrivePolicy.stopped(v), "pedal/custom invalid or moving " + v);
            check(!automatic(1, 1, 4, v), "automatic invalid or moving " + v);
            check(DrivePolicy.block(false, 1, 1, 4, v) != null, "manual invalid or moving " + v);
        }
        check(DrivePolicy.stopped(0), "pedal at rest");
        check(automatic(1, 1, 4, 0), "both gear readings P");
        check(automatic(1, 1, UNKNOWN, .9f), "CarState P, optional VHAL unavailable");
        check(!automatic(1, 1, 4, 1), "automatic at 1 km/h");
        check(!automatic(1, 4, 4, 0), "SAIC 4 is drive");
        check(!automatic(1, 1, 1, 0), "VehicleGear 1 is neutral");
        check(!automatic(1, UNKNOWN, UNKNOWN, 0), "no gear");
        check(!automatic(1, UNKNOWN, 4, 0), "missing primary gear");
        check(!automatic(0, 1, 4, 0), "READY ended");
        check(!automatic(-1, 1, 4, 0), "unknown READY");
        check(DrivePolicy.block(false, 1, 4, 8, 0) == null, "manual profile at rest");

        DrivePolicy.Attempt tap = new DrivePolicy.Attempt(0, 2000);
        check(tap.fresh(1) && DrivePolicy.stopped(0), "tap at rest");
        check(!(tap.fresh(10) && DrivePolicy.stopped(12)), "moved before writing");
        check(!tap.fresh(2000), "expired at deadline");
        DrivePolicy.Attempt attempt = new DrivePolicy.Attempt(0, 5000);
        check(attempt.fresh(0) && automatic(1, 1, 4, 0), "first write");
        check(!(attempt.fresh(2000) && automatic(1, 4, 8, 30)), "retry after shift to D");
        check(!attempt.fresh(6000), "six seconds in queue");
        DrivePolicy.Attempt retry = new DrivePolicy.Attempt(6000, 5000);
        check(retry.fresh(6100) && !attempt.fresh(6100), "independent attempts");
        retry.cancel();
        check(!retry.fresh(6200), "cancel during read");
        System.out.println("DrivePolicy: " + checks + " checks passed");
    }
}
