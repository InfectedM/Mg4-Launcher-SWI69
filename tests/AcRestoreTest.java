package com.mg4.launcher.climate;

import java.util.ArrayList;
import java.util.List;

/** Reproduce the SWI69 setpoint side effect with a controllable clock and HVAC service. */
public final class AcRestoreTest {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class Car {
        final List<Runnable> timers = new ArrayList<>();
        long now;
        final AcRestore restore = new AcRestore(() -> now, (delay, task) -> {
            check(delay == 700, "verification delay");
            timers.add(task);
        });
        Object service = new Object();
        int power = 1, auto, defrost, ac;
        int writes, reads, toggles;
        boolean allowed = true, valid = true, turnsOn = true, cancelDuringRead;

        void adjust() throws Exception {
            restore.adjust(service, () -> {
                reads++;
                if (cancelDuringRead) restore.cancel();
                return allowed ? AcRestore.manualAc(power, auto, defrost, ac) : -1;
            }, () -> {
                if (!valid) return false;
                writes++;
                if (turnsOn) ac = 1;
                return true;
            }, () -> {
                toggles++;
                ac = 1 - ac;
            });
        }

        void verify() {
            now += 700;
            for (Runnable task : timers) task.run();
        }
    }

    public static void main(String[] args) throws Exception {
        Car car = new Car();
        car.adjust();
        check(car.ac == 1 && car.toggles == 0, "temperature first, no immediate toggle");
        car.verify();
        car.verify();
        check(car.ac == 0 && car.toggles == 1 && car.reads == 2, "one correction, no retry");

        car = new Car();
        car.turnsOn = false;
        car.adjust();
        car.verify();
        check(car.ac == 0 && car.toggles == 0, "A/C stayed off");

        car = new Car();
        car.adjust();
        car.now += 300;
        car.adjust();
        car.now += 300;
        car.adjust();
        car.timers.get(0).run();
        car.timers.get(1).run();
        check(car.toggles == 0 && car.reads == 3, "old checks do not read or write");
        car.verify();
        check(car.writes == 3 && car.toggles == 1 && car.reads == 4, "keep first OFF across taps");

        // Every switch must be known, including both AUTO and windscreen defrost.
        for (int p = -1; p <= 1; p++) for (int a = -1; a <= 1; a++)
            for (int d = -1; d <= 1; d++) for (int ac = -1; ac <= 2; ac++) {
                if (p == 1 && a == 0 && d == 0 && ac == 0) continue;
                car = new Car();
                car.power = p;
                car.auto = a;
                car.defrost = d;
                car.ac = ac;
                car.adjust();
                check(car.writes == 1 && car.timers.isEmpty(), "ineligible before temperature write");
                if (p == 1 && a == 0 && d == 0 && ac == 1) continue;
                car = new Car();
                car.adjust();
                car.power = p;
                car.auto = a;
                car.defrost = d;
                car.ac = ac;
                car.verify();
                check(car.toggles == 0, "ineligible on delayed read");
            }

        car = new Car();
        car.allowed = false;
        car.adjust();
        check(car.writes == 1 && car.timers.isEmpty(), "disabled or ineligible for A/C restoration");
        car.allowed = true;
        car.ac = 0;
        car.adjust();
        car.allowed = false;
        car.verify();
        check(car.toggles == 0, "disabled or defrost started after adjustment");

        car = new Car();
        car.adjust();
        car.restore.cancel();
        car.adjust();
        car.verify();
        check(car.toggles == 0 && car.ac == 1, "manual A/C takes priority across subsequent changes");
        car.ac = 0;
        car.adjust();
        car.verify();
        check(car.toggles == 1, "manual OFF arms the next adjustment again");

        car = new Car();
        car.adjust();
        car.cancelDuringRead = true;
        car.verify();
        check(car.toggles == 0, "manual input while waiting for readback");
        car.ac = 0;
        car.adjust();
        car.verify();
        check(car.toggles == 0, "override during pre-read");

        car = new Car();
        car.adjust();
        car.service = new Object();
        car.adjust();
        car.verify();
        check(car.toggles == 0, "do not carry the original OFF to a different HVAC service");

        car = new Car();
        car.adjust();
        try {
            car.restore.adjust(car.service, () -> 1, () -> {
                throw new IllegalStateException("service unavailable");
            }, () -> { throw new AssertionError("toggle after failed write"); });
            throw new AssertionError("the caller must see a failed temperature write");
        } catch (IllegalStateException expected) {
            car.verify();
            check(car.toggles == 0, "failed write invalidates the previous correction");
        }

        car = new Car();
        car.valid = false;
        car.adjust();
        check(car.writes == 0 && car.timers.isEmpty(), "superseded command");
        car.valid = true;
        car.adjust();
        car.now += 3000;
        car.verify();
        check(car.toggles == 0 && car.reads == 2, "sleep or stalled service");
        System.out.println("Manual A/C preservation, rapid adjustments, overrides and expiry passed");
    }
}
