package com.mg4.launcher.svc;

import com.mg4.launcher.svc.DrivePolicy.StartDrive;
import com.mg4.launcher.svc.DriveProfiles.Profile;
import com.mg4.launcher.svc.StartProfile.Target;
import com.mg4.launcher.ui.Prefs;

import java.util.Arrays;
import java.util.Collections;

/** CarState and VehicleGear use different numbers for P. All times are elapsed milliseconds. */
public final class StartDriveTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static StartDrive start() {
        return new StartDrive(new DrivePolicy.Attempt(0, 9000));
    }

    private static boolean canWrite(StartDrive start, long now, int gear, int secondary, float speed) {
        start.observe(gear, speed);
        return DrivePolicy.block(true, 1, gear, secondary, speed) == null && start.blocked(now) == null;
    }

    public static void main(String[] args) {
        readyWatch();
        Target user = Target.early(2, 1, -1, Collections.emptyList());
        check(user.enabled() && user.mode == 2 && user.regen == 1, "Eco and medium");
        check(!new Target(Prefs.KEEP, Prefs.KEEP, null).enabled(), "leave both alone");
        check(new Target(Prefs.KEEP, 0, null).enabled(), "low regeneration is not KEEP");
        Profile selected = new Profile();
        selected.mode = 4;
        Profile phone = new Profile();
        phone.phone = "001122334455";
        Target named = Target.early(2, 1, 0, Collections.singletonList(selected));
        check(named.mode == 4 && named.regen == 1, "saved mode, individual regeneration");
        check(Target.early(2, 1, 0, Arrays.asList(selected, phone)) == null, "wait for different phone mode");
        phone.mode = 4;
        check(Target.early(2, 1, 0, Arrays.asList(selected, phone)) != null, "same target regardless of phone");
        phone.regen = 6;
        check(Target.early(2, 1, 0, Arrays.asList(selected, phone)) == null, "wait for different phone regeneration");

        // READY in P, D three seconds later, original four-second delay expired.
        StartDrive fast = start();
        check(canWrite(fast, 0, 1, 4, 0), "initial write in P");
        fast.attempted(user.mode, user.regen);
        check(!canWrite(fast, 3000, 4, 8, 0), "D at zero speed");
        check(fast.needsReadback(2, 1), "confirm early write even after departure");
        check(!canWrite(fast, 4000, 1, 4, 0), "returning to P cannot re-arm a retry");

        StartDrive parked = start();
        check(!parked.needsReadback(2, 1), "no confirmation before first attempt");
        parked.attempted(2, 1);
        check(parked.needsReadback(2, 1) && canWrite(parked, 4000, 1, 4, 0), "read first, retry possible after car reset in P");
        check(!parked.needsReadback(3, 1) && !parked.needsReadback(2, 3), "do not credit another target");
        check(!canWrite(parked, 9000, 1, 4, 0), "expired during queue or sleep");

        StartDrive missed = start();
        check(!canWrite(missed, 0, -1, 4, Float.NaN), "no permission from missing readings");
        check(!canWrite(missed, 100, 1, 2, 0), "secondary gear veto");
        check(canWrite(missed, 4000, 1, 4, 0), "service recovered in P");
        check(!DrivePolicy.block(true, 1, -1, 4, 0).equals(DrivePolicy.block(true, 1, 4, 8, 0)), "distinguish unavailable and D");
        for (int gear : new int[]{2, 3, 4}) {
            StartDrive changed = start();
            changed.observe(gear, 0);
            check(!canWrite(changed, 4000, 1, 4, 0), "no late write after gear " + gear);
        }
        StartDrive moved = start();
        moved.observe(-1, 1);
        check(!canWrite(moved, 4000, 1, 4, 0), "motion between polls cancels automatic retry");
        System.out.println("StartDrive: " + checks + " checks passed");
    }

    private static void readyWatch() {
        DrivePolicy.ReadyWatch watch = new DrivePolicy.ReadyWatch();
        check(!watch.waiting(0), "idle before the first parked reading");
        check(!watch.arm(-1, 1, 0) && !watch.arm(0, -1, 0) && !watch.arm(0, 3, 0),
                "unknown state or neutral does not open a watch");
        check(!watch.arm(1, 1, 0), "already READY belongs to the normal poll");

        // 22:07:12 OFF in P. READY was seen by a different service at :17.
        // Model a short P interval, followed by the normal poll in N at :19.
        DrivePolicy trips = new DrivePolicy();
        trips.observe(0, 0, 0, 0);
        check(trips.due(0, 0, 0), "initial OFF is eligible");
        check(!trips.due(0, 10_000, 9000), "do not watch a recent restart");
        check(watch.arm(0, 1, 0), "OFF in P arms one watch");
        check(!watch.arm(0, 1, 2000), "the next poll cannot postpone the watch");
        long period = DrivePolicy.ReadyWatch.INTERVAL_MS;
        long detected = (5001 / period + 1) * period;
        check(watch.waiting(detected) && detected < 5500, "detect the short first P between polls");
        check(trips.observe(1, detected, detected, 0), "watch observes first READY");
        watch.ready();
        check(!watch.waiting(detected + 1), "stop immediately after READY");
        check(!trips.observe(1, 7000, 7000, detected), "full poll in N cannot schedule a second start");
        check(!trips.due(8000, 8000, detected), "no watch while READY");
        check(watch.arm(0, 1, 8000), "watch can be reused for a new OFF period");
        check(!watch.waiting(8000 + DrivePolicy.ReadyWatch.DURATION_MS), "expires even across sleep");
        check(!watch.arm(0, 1, 40_000) && !watch.waiting(40_001), "no continuous polling while charging");
        check(watch.arm(0, 1, 40_000 + DrivePolicy.NEW_START_MS), "resume after a long OFF gap");
        check(!trips.observe(1, 41_000 + DrivePolicy.NEW_START_MS, 0, 0), "watch alone cannot invent a trip");
        long shutdown = 42_000 + DrivePolicy.NEW_START_MS;
        trips.observe(0, shutdown, 0, 0);
        check(!trips.due(shutdown, 0, 0), "no watch at shutdown");
        check(!trips.due(shutdown + DrivePolicy.NEW_START_MS - 1, 0, 0), "no watch at a short stop");
        check(trips.due(shutdown + DrivePolicy.NEW_START_MS, 0, 0), "eligible after ten minutes OFF");
    }
}
