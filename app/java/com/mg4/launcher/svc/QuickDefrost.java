package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.climate.CarAdapterBackend;
import com.mg4.launcher.climate.HvacClient;

/**
 * Phase 5 (upstream 1.3.0 point 5, as MG4 Clima 1.4.10): quick defrost button of the climate screen. Turns on
 * together windscreen defrost, rear window, fan at the maximum, air on the windscreen and A/C; pressing it again
 * (or after {@link #DURATION_MS}) puts back ONLY what it changed, with the values read before starting. Ordinary
 * climate commands: they also work while driving. A piece the car does not have is skipped. If the launcher is
 * restarted or the car is switched off before the end, nothing is put back later (no surprise commands).
 * <p>
 * Unlike upstream (fixed 600 ms pauses) every press waits for the car to show the change, as
 * {@link StartProfile#command}: the SWI69 climate commands are mostly toggles and a read taken too early would
 * press a button twice. Diag key climate.quickDefrost (steps: climate.quickDefrost.step).
 */
public final class QuickDefrost {
    static final long DURATION_MS = 10 * 60_000L;
    private static final String TAG = "climate.quickDefrost";
    /** Air direction "windscreen" (the car's 0..6 code). */
    private static final int AIR_WINDSCREEN = 4;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean active, busy;
    private static volatile long endsAt;
    /** Later than this after the end, the restore belongs to another moment (the head unit slept): it is dropped. */
    private static final long STALE_MS = 60_000L;
    /** Handler delays stop while the head unit sleeps: the end is checked often against the time since power-on. */
    private static final long CHECK_MS = 15_000L;
    private static final DefrostPlan plan = new DefrostPlan();
    /** The driver used the climate power key while commands were still being sent. */
    private static volatile boolean aborted;
    private static volatile long powerAt = -1;
    private static Context app;
    private static final Runnable TIMEOUT = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            long left = endsAt - SystemClock.elapsedRealtime();
            if (expired()) forget("ended while the car was asleep: nothing sent");
            else if (left > 0) MAIN.postDelayed(this, Math.min(CHECK_MS, left));
            else if (busy) MAIN.postDelayed(this, 5000);   // a start/restore is still sending: try again shortly
            else stop("time is up", false);
        }
    };

    private QuickDefrost() {}

    public static boolean active() {
        return active && !expired();
    }

    private static boolean expired() {
        return SystemClock.elapsedRealtime() > endsAt + STALE_MS;
    }

    /** Active, or still sending: fan, air direction, AUTO and power belong to quick defrost. */
    public static boolean engaged() {
        return busy || active();
    }

    /** Ends without sending anything to the car. */
    private static void forget(String why) {
        MAIN.removeCallbacks(TIMEOUT);
        if (!active) return;
        active = false;
        plan.clear();
        Diag.put(TAG, "over: " + why);
    }

    /** The driver switched the climate on or off by hand: from here the climate is theirs, nothing is put back. */
    public static void powerByHand() {
        powerAt = SystemClock.elapsedRealtime();
        if (busy) aborted = true;
        forget("climate switched on or off by hand");
    }

    /** The driver used the climate power key after this moment (elapsedRealtime). */
    static boolean powerByHandSince(long since) {
        return powerAt >= since;
    }

    /**
     * The start profile found a quick defrost: it leaves power, AUTO, fan and air alone, and those settings are applied at
     * the end instead. False if there is none any more (then the profile sends them itself). Worker threads only.
     */
    static boolean adopt(boolean on, int autoLevel, int fan, int air) throws InterruptedException {
        for (int i = 0; i < 80 && busy; i++) Thread.sleep(500);
        if (busy || !active()) return false;
        plan.adopt(on, autoLevel, fan, air);
        Diag.put(TAG, "start profile received: applied at the end (climate " + (on ? "on" : "off") + ")");
        return true;
    }

    public static boolean busy() {
        return busy;
    }

    /** Minutes left (rounded up), 0 if off. */
    public static int minutesLeft() {
        if (!active()) return 0;
        long ms = endsAt - SystemClock.elapsedRealtime();
        return ms <= 0 ? 0 : (int) ((ms + 59_999) / 60_000);
    }

    /** The car has at least the windscreen defrost or the rear window. */
    public static boolean supported(HvacClient.State s) {
        return s != null && s.connected && (s.frontDefrost >= 0 || s.rearDefrost >= 0);
    }

    /** Button: starts, or puts back if already on. False if a start/restore is still running. */
    public static boolean toggle(Context c) {
        if (busy) return false;
        app = c.getApplicationContext();
        if (active && expired()) forget("ended while the car was asleep: nothing sent");
        if (active) stop("button pressed again", true);
        else start();
        return true;
    }

    private interface Steps {
        void run(HvacClient hv, HvacClient.State s, StringBuilder steps) throws Exception;
    }

    /** Opens a light climate client, waits for it (up to 10 s), runs the steps, closes it. */
    private static void withClimate(String what, Steps body) {
        busy = true;
        aborted = false;
        CarAdapterBackend.cancelAcRestore();
        Context c = app;
        new Thread(() -> {
            HvacClient hv = new HvacClient(c);
            try {
                hv.startLight();
                HvacClient.State s = null;
                for (int i = 0; i < 20; i++) {
                    s = hv.readNow();
                    if (s.connected && s.power >= 0) break;
                    Thread.sleep(500);
                }
                if (s == null || !s.connected || s.power < 0) {
                    Diag.put(TAG, what + ": climate service not available");
                    return;
                }
                body.run(hv, s, new StringBuilder());
            } catch (Throwable e) {
                Diag.put(TAG, what + ": error " + e);
            } finally {
                hv.stop();
                busy = false;
            }
        }, "mg4-quick-defrost").start();
    }

    private static void start() {
        withClimate("start", (hv, s0, steps) -> {
            HvacClient.State s = s0;
            plan.begin(s0);
            if (s.power != 1) s = step(hv, s, DefrostPlan.POWER, x -> x.power, HvacClient.SET_POWER_PRESS, 1, steps);
            if (s.power != 1) {
                Diag.put(TAG, "not started: the climate did not switch on · steps [" + steps + "]");
                return;
            }
            if (s0.power != 1) {   // off, the car does not tell its last fan, air and AUTO
                s = StartProfile.stable(hv, s);
                plan.switchedOn(s);
            }
            // on from here: a re-press (or the timeout) puts back whatever was changed, even if a later step fails
            endsAt = SystemClock.elapsedRealtime() + DURATION_MS;
            active = true;
            if (aborted) forget("climate switched on or off by hand");   // the key was used during the power step
            MAIN.removeCallbacks(TIMEOUT);
            MAIN.postDelayed(TIMEOUT, CHECK_MS);
            if (s.frontDefrost == 0) s = step(hv, s, DefrostPlan.WINDSCREEN, x -> x.frontDefrost, HvacClient.FRONT_DEFROST_OPEN, 1, steps);
            if (s.rearDefrost == 0) s = step(hv, s, DefrostPlan.REAR, x -> x.rearDefrost, HvacClient.REAR_DEFROST_OPEN, 1, steps);
            int max = Math.min(11, s.fanMax);
            if (max >= 1 && s.fan != max) s = set(hv, s, DefrostPlan.FAN, x -> x.fan, HvacClient.SET_AIR_VOLUME, max, steps);
            if (s.blowerMode >= 0 && s.blowerMode != AIR_WINDSCREEN)
                s = set(hv, s, DefrostPlan.AIR, x -> x.blowerMode, HvacClient.SET_BLOWER_MODE, AIR_WINDSCREEN, steps);
            if (s.ac == 0) s = step(hv, s, DefrostPlan.AC, x -> x.ac, HvacClient.SET_AC_PRESS, 1, steps);
            Diag.put(TAG, "on · before " + text(s0) + " · after " + text(s) + " · steps [" + steps + "] · restore in "
                    + DURATION_MS / 60_000 + " min");
        });
    }

    /** asked: the button was pressed again (not the timeout). */
    private static void stop(String why, boolean asked) {
        MAIN.removeCallbacks(TIMEOUT);
        if (!active) return;
        active = false;
        if (app == null) return;
        withClimate("restore (" + why + ")", (hv, s0, steps) -> {
            HvacClient.State s = s0;
            try {
                if (s.power != 1) {
                    Diag.put(TAG, "restore (" + why + "): climate already off, nothing put back");
                    return;
                }
                DefrostPlan.Restore r = plan.restore(s0, asked);
                // defrosts first: switching them off the car itself puts back the fan and direction it had
                if (r.windscreen && s.frontDefrost == 1) s = send(hv, s, DefrostPlan.WINDSCREEN, x -> x.frontDefrost, HvacClient.FRONT_DEFROST_CLOSE, 1, 0, steps);
                if (r.rear && s.rearDefrost == 1) s = send(hv, s, DefrostPlan.REAR, x -> x.rearDefrost, HvacClient.REAR_DEFROST_CLOSE, 1, 0, steps);
                if (r.fan >= 0 && s.fan != r.fan) s = send(hv, s, "fan", x -> x.fan, HvacClient.SET_AIR_VOLUME, r.fan, r.fan, steps);
                if (r.ac && s.ac == 1) s = send(hv, s, "A/C", x -> x.ac, HvacClient.SET_AC_PRESS, 1, 0, steps);
                if (r.auto && s.auto == 0) s = send(hv, s, "AUTO", x -> x.auto, HvacClient.SET_AUTO_PRESS, 1, 1, steps);
                if (r.autoLevel >= 0 && s.auto == 1 && s.autoLevel != r.autoLevel)
                    s = send(hv, s, "AUTO intensity", x -> x.autoLevel, HvacClient.SET_AUTO_LEVEL, r.autoLevel, r.autoLevel, steps);
                // last, as the start profile does
                if (r.air >= 0 && s.blowerMode != r.air)
                    s = send(hv, s, "air", x -> x.blowerMode, HvacClient.SET_BLOWER_MODE, r.air, r.air, steps);
                if (r.powerOff && s.power == 1) s = send(hv, s, DefrostPlan.POWER, x -> x.power, HvacClient.SET_POWER_PRESS, 1, 0, steps);
                Diag.put(TAG, "restore (" + why + ")" + (r.byHand ? " · fan or air changed meanwhile: left as they are" : "")
                        + " · steps [" + steps + "] · now " + text(s));
            } finally {
                plan.clear();
            }
        });
    }

    private static HvacClient.State send(HvacClient hv, HvacClient.State s, String name, StartProfile.Field f, int cmd, int arg,
                                         int want, StringBuilder steps) throws Exception {
        if (aborted) throw new IllegalStateException("climate switched on or off by hand");
        return StartProfile.command(TAG, hv, s, name, f, cmd, arg, want, steps);
    }

    /** A press (toggle) that waits for the car; remembered as changed for the restore. */
    private static HvacClient.State step(HvacClient hv, HvacClient.State s, String name, StartProfile.Field f, int cmd, int want,
                                         StringBuilder steps) throws Exception {
        plan.changing(name);
        HvacClient.State r = send(hv, s, name, f, cmd, 1, want, steps);
        plan.applied(name, r);
        return r;
    }

    /** A value that waits for the car; remembered as changed for the restore. */
    private static HvacClient.State set(HvacClient hv, HvacClient.State s, String name, StartProfile.Field f, int cmd, int value,
                                        StringBuilder steps) throws Exception {
        plan.changing(name);
        HvacClient.State r = send(hv, s, name, f, cmd, value, value, steps);
        plan.applied(name, r);
        return r;
    }

    static String text(HvacClient.State s) {
        return "on " + s.power + " · windscreen " + s.frontDefrost + " · rear window " + s.rearDefrost + " · fan " + s.fan
                + " · air " + s.blowerMode + " · A/C " + s.ac + " · AUTO " + s.auto;
    }
}
