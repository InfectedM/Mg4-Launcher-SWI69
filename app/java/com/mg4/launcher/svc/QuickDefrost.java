package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.climate.CarAdapterBackend;
import com.mg4.launcher.climate.HvacClient;

import java.util.ArrayList;
import java.util.List;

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
    private static HvacClient.State before;
    private static final List<String> changed = new ArrayList<>();
    private static Context app;
    private static final Runnable TIMEOUT = new Runnable() {
        @Override
        public void run() {
            if (busy) MAIN.postDelayed(this, 5000);   // a start/restore is still sending: try again shortly
            else stop("time is up");
        }
    };

    private QuickDefrost() {}

    public static boolean active() {
        return active;
    }

    public static boolean busy() {
        return busy;
    }

    /** Minutes left (rounded up), 0 if off. */
    public static int minutesLeft() {
        if (!active) return 0;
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
        if (active) stop("button pressed again");
        else start();
        return true;
    }

    private interface Steps {
        void run(HvacClient hv, HvacClient.State s, StringBuilder steps) throws Exception;
    }

    /** Opens a light climate client, waits for it (up to 10 s), runs the steps, closes it. */
    private static void withClimate(String what, Steps body) {
        busy = true;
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
            before = s0;
            synchronized (changed) {
                changed.clear();
            }
            if (s.power != 1) s = step(hv, s, "power", x -> x.power, HvacClient.SET_POWER_PRESS, 1, steps);
            if (s.power != 1) {
                Diag.put(TAG, "not started: the climate did not switch on · steps [" + steps + "]");
                return;
            }
            // on from here: a re-press (or the timeout) puts back whatever was changed, even if a later step fails
            active = true;
            endsAt = SystemClock.elapsedRealtime() + DURATION_MS;
            MAIN.removeCallbacks(TIMEOUT);
            MAIN.postDelayed(TIMEOUT, DURATION_MS);
            if (s.frontDefrost == 0) s = step(hv, s, "windscreen", x -> x.frontDefrost, HvacClient.FRONT_DEFROST_OPEN, 1, steps);
            if (s.rearDefrost == 0) s = step(hv, s, "rear window", x -> x.rearDefrost, HvacClient.REAR_DEFROST_OPEN, 1, steps);
            int max = Math.min(11, s.fanMax);
            if (max >= 1 && s.fan != max) s = set(hv, s, "fan", x -> x.fan, HvacClient.SET_AIR_VOLUME, max, steps);
            if (s.blowerMode >= 0 && s.blowerMode != AIR_WINDSCREEN)
                s = set(hv, s, "air", x -> x.blowerMode, HvacClient.SET_BLOWER_MODE, AIR_WINDSCREEN, steps);
            if (s.ac == 0) s = step(hv, s, "A/C", x -> x.ac, HvacClient.SET_AC_PRESS, 1, steps);
            Diag.put(TAG, "on · before " + text(s0) + " · after " + text(s) + " · steps [" + steps + "] · restore in "
                    + DURATION_MS / 60_000 + " min");
        });
    }

    static void stop(String why) {
        MAIN.removeCallbacks(TIMEOUT);
        if (!active) return;
        active = false;
        HvacClient.State b = before;
        if (b == null || app == null) return;
        withClimate("restore (" + why + ")", (hv, s0, steps) -> {
            HvacClient.State s = s0;
            try {
                if (s.power != 1) {
                    Diag.put(TAG, "restore (" + why + "): climate already off, nothing put back");
                    return;
                }
                // defrosts first: switching them off the car itself puts back the fan and direction it had
                if (was("windscreen") && s.frontDefrost == 1)
                    s = step(hv, s, "windscreen", x -> x.frontDefrost, HvacClient.FRONT_DEFROST_CLOSE, 0, steps);
                if (was("rear window") && s.rearDefrost == 1)
                    s = step(hv, s, "rear window", x -> x.rearDefrost, HvacClient.REAR_DEFROST_CLOSE, 0, steps);
                // a fan or direction set by hand leaves AUTO: with AUTO on before, only AUTO goes back on at the end
                // (the car then picks fan and direction itself); otherwise the values read before are put back
                // climate off before: after the defrosts it is just switched off again
                boolean offAgain = was("power") && b.power == 0;
                boolean autoBack = !offAgain && b.auto == 1 && (was("fan") || was("air"));
                if (!offAgain && !autoBack && was("fan") && b.fan >= 1 && b.fan <= Math.min(11, s.fanMax) && s.fan != b.fan)
                    s = set(hv, s, "fan", x -> x.fan, HvacClient.SET_AIR_VOLUME, b.fan, steps);
                if (!offAgain && !autoBack && was("air") && b.blowerMode >= 0 && s.blowerMode != b.blowerMode)
                    s = set(hv, s, "air", x -> x.blowerMode, HvacClient.SET_BLOWER_MODE, b.blowerMode, steps);
                if (!offAgain && was("A/C") && b.ac == 0 && s.ac == 1) s = step(hv, s, "A/C", x -> x.ac, HvacClient.SET_AC_PRESS, 0, steps);
                if (autoBack && s.auto == 0) s = step(hv, s, "AUTO", x -> x.auto, HvacClient.SET_AUTO_PRESS, 1, steps);
                if (offAgain && s.power == 1)
                    s = step(hv, s, "power", x -> x.power, HvacClient.SET_POWER_PRESS, 0, steps);
                Diag.put(TAG, "restore (" + why + ") · steps [" + steps + "] · now " + text(s));
            } finally {
                synchronized (changed) {
                    changed.clear();
                }
                before = null;
            }
        });
    }

    private static boolean was(String what) {
        synchronized (changed) {
            return changed.contains(what);
        }
    }

    /** A press (toggle) that waits for the car; remembered as changed for the restore. */
    private static HvacClient.State step(HvacClient hv, HvacClient.State s, String name, StartProfile.Field f, int cmd, int want,
                                         StringBuilder steps) throws Exception {
        synchronized (changed) {
            if (!changed.contains(name)) changed.add(name);
        }
        return StartProfile.command(TAG, hv, s, name, f, cmd, 1, want, steps);
    }

    /** A value that waits for the car; remembered as changed for the restore. */
    private static HvacClient.State set(HvacClient hv, HvacClient.State s, String name, StartProfile.Field f, int cmd, int value,
                                        StringBuilder steps) throws Exception {
        synchronized (changed) {
            if (!changed.contains(name)) changed.add(name);
        }
        return StartProfile.command(TAG, hv, s, name, f, cmd, value, value, steps);
    }

    static String text(HvacClient.State s) {
        return "on " + s.power + " · windscreen " + s.frontDefrost + " · rear window " + s.rearDefrost + " · fan " + s.fan
                + " · air " + s.blowerMode + " · A/C " + s.ac + " · AUTO " + s.auto;
    }
}
