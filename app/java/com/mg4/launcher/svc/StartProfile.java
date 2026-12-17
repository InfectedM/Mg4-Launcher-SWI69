package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;

import com.mg4.launcher.climate.HvacClient;
import com.mg4.launcher.ui.Prefs;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 0.4.14: settings applied once when the car starts (idea from MG4Control, by SliDeeN, rewritten here).
 * <p>
 * "Start" = the car goes to READY after at least {@link #NEW_START_MS} without READY (wall clock, saved in the prefs,
 * so it also works across a head unit sleep or a launcher restart). A short stop that leaves READY (e.g. opening a
 * gate) and a launcher update while driving do not apply anything again.
 * <p>
 * Each item can be left as it is ({@link Prefs#KEEP}). Order: drive mode, regeneration, then the climate (power,
 * AUTO / fan, temperature, then air direction, recirculation, ECO and A/C last, checked again after 3 s). The climate commands of the SWI69 are mostly "press" toggles, so
 * the state is read first and a button is pressed only when it differs from the wanted one.
 */
public final class StartProfile {
    private static final String TAG = "start.profile";
    static final long NEW_START_MS = 10 * 60_000L;
    /** Wait after READY before writing: the car sets its own defaults while it gets ready. */
    private static final long DELAY_MS = 4000;

    // keys of the settings (Prefs.startInt)
    public static final String MODE = "startMode", REGEN = "startRegen", POWER = "startPower", TEMP = "startTemp",
            AUTO = "startAuto", FAN = "startFan", AC = "startAc", ECO = "startEco", RECIRC = "startRecirc",
            AIR = "startAir";
    /** startAuto values: AUTO with intensity (car values 2 low, 1 medium, 0 high) or manual fan. */
    public static final int AUTO_MANUAL = 9;

    private static long lastSeenReady;
    private static long lastSaved;
    private static boolean busy;
    private static HandlerThread thread;
    private static Handler h;

    private StartProfile() {}

    /** From VehicleClient after every reading (vehicle thread). */
    static void onVehicle(Context c, VehicleClient v, VehicleClient.State s) {
        if (s.ready != 1) {
            DriveProfiles.checkStartAcc(c, v, s);
            return;
        }
        Prefs p = new Prefs(c);
        long now = System.currentTimeMillis();
        if (lastSeenReady == 0) lastSeenReady = p.lastReadyAt();
        boolean newStart = lastSeenReady == 0 || now - lastSeenReady >= NEW_START_MS || now < lastSeenReady;
        lastSeenReady = now;
        if (now - lastSaved > 30_000 || newStart) {
            lastSaved = now;
            p.setLastReadyAt(now);
        }
        if (!newStart) {
            DriveProfiles.checkStartAcc(c, v, s);
            return;
        }
        DriveProfiles.newStart();
        if (!p.startEnabled()) {
            Diag.put(TAG, "new start · off in the settings");
            return;
        }
        apply(c, v, false);
    }

    /** Applies now (also from the "Apply now" button). */
    public static void apply(Context c, VehicleClient v, boolean applyNow) {
        String why = applyNow ? "button in the settings" : "car start";
        synchronized (StartProfile.class) {
            if (busy) return;
            busy = true;
            if (thread == null) {
                thread = new HandlerThread("mg4-start");
                thread.start();
                h = new Handler(thread.getLooper());
            }
        }
        Context app = c.getApplicationContext();
        Diag.put(TAG, why + " · applying in " + DELAY_MS / 1000 + " s");
        long accRevision = VehicleClient.ACC.revision();
        h.postDelayed(() -> {
            StringBuilder log = new StringBuilder();
            try {
                run(app, v, log, accRevision, applyNow);
            } catch (Throwable e) {
                log.append(log.length() > 0 ? " · " : "").append("error ").append(e);
            } finally {
                String line = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date()) + " (" + why + "): "
                        + (log.length() == 0 ? "nothing to change" : log);
                new Prefs(app).setStartLast(line);
                Diag.put(TAG, line);
                synchronized (StartProfile.class) {
                    busy = false;
                }
            }
        }, DELAY_MS);
    }

    private static void run(Context c, VehicleClient v, StringBuilder log, long accRevision, boolean applyNow) throws Exception {
        Prefs p = new Prefs(c);
        int mode = p.startInt(MODE), regen = p.startInt(REGEN);
        // phase 5: drive profile at the start (the one linked to the phone connected now, otherwise the chosen one).
        // Its drive mode / regeneration win over the ones above where they are set; they still go through the
        // confirmed path below, then the profile's other items (Custom, pedal, LKA, ACC/TJA).
        int prf = DriveProfiles.phoneProfile(c);
        int why = DriveProfiles.WHY_PHONE;
        // if the Bluetooth path already took the phone profile it applies it itself (8 s after the connection)
        boolean phoneSelected = prf >= 0;
        if (prf < 0 || !DriveProfiles.claimPhone()) {
            prf = DriveProfiles.startIndex(c);
            why = DriveProfiles.WHY_START;
        }
        java.util.List<DriveProfiles.Profile> list = DriveProfiles.load(c);
        if (prf >= list.size()) prf = -1;
        // a profile chosen by hand (or the phone's) already applied in this start wins: its drive mode / regeneration
        // are not overwritten here (applySync would skip the profile's other items anyway)
        if (prf >= 0 && DriveProfiles.outranked(why)) {
            log.append(log.length() > 0 ? " · " : "").append("profile ").append(prf + 1)
                    .append(" skipped: a profile of higher precedence was already applied in this start");
            prf = -1;
        }
        if (prf >= 0) {
            DriveProfiles.Profile dp = list.get(prf);
            if (!phoneSelected && dp.acc != Prefs.KEEP) {
                if (applyNow) {
                    String result = DriveProfiles.applyAccSync(v, dp.acc, AccControl.Source.APPLY_NOW, accRevision);
                    log.append(result.isEmpty() ? "ACC/TJA confirmed in P · " : "ACC/TJA not confirmed · ");
                } else if (p.startEnabled() && VehicleClient.ACC.defer(accRevision, prf, dp.acc)) {
                    log.append("ACC/TJA pending READY in P · ");
                }
            }
            if (dp.mode != Prefs.KEEP) mode = dp.mode;
            if (dp.regen != Prefs.KEEP) regen = dp.regen;
        }
        if (mode != Prefs.KEEP || regen != Prefs.KEEP) driving(v, mode, regen, log);
        if (prf >= 0) DriveProfiles.applySync(c, prf, why, true, log);
        int power = p.startInt(POWER);
        if (power != Prefs.KEEP) climate(c, p, power == 1, log);
    }

    /**
     * Drive mode and regeneration on the vehicle thread, then checked once after 2 s (one retry). Also used by
     * {@link DriveProfiles}. True if the car reads back what was wanted.
     */
    static boolean driving(VehicleClient v, int mode, int regen, StringBuilder log) throws InterruptedException {
        final Object lock = new Object();
        final int[][] out = new int[1][];
        Runnable write = () -> {
            if (mode != Prefs.KEEP) v.writeDriveMode(mode);
            if (regen != Prefs.KEEP) v.writeRegen(regen);
        };
        Runnable read = () -> {
            synchronized (lock) {
                out[0] = v.readDrivingNow();
                lock.notifyAll();
            }
        };
        for (int attempt = 0; attempt < 2; attempt++) {
            synchronized (lock) {
                out[0] = null;
                v.post(write, 0);
                v.post(read, 2000);
                long until = System.currentTimeMillis() + 6000;
                while (out[0] == null && System.currentTimeMillis() < until) lock.wait(500);
            }
            int[] r = out[0];
            boolean okMode = mode == Prefs.KEEP || (r != null && r[0] == mode);
            boolean okRegen = regen == Prefs.KEEP || (r != null && (r[1] == regen || (regen == VehicleClient.REGEN_ONE_PEDAL && v.last().opd == 1)));
            if (okMode && okRegen || attempt == 1) {
                if (mode != Prefs.KEEP) log.append("mode ").append(VehicleClient.driveModeName(mode))
                        .append(okMode ? "" : " (car reads " + (r == null ? "?" : r[0]) + ")");
                if (regen != Prefs.KEEP) log.append(log.length() > 0 ? " · " : "").append("regeneration ").append(VehicleClient.regenName(regen))
                        .append(okRegen ? "" : " (car reads " + (r == null ? "?" : r[1]) + ")");
                return okMode && okRegen;
            }
        }
        return false;
    }

    private static void climate(Context c, Prefs p, boolean wantOn, StringBuilder log) throws Exception {
        HvacClient hv = new HvacClient(c);
        hv.startLight();
        try {
            HvacClient.State s = null;
            for (int i = 0; i < 40; i++) {   // up to 20 s for the climate service
                s = hv.readNow();
                if (s.connected && s.power >= 0) break;
                Thread.sleep(500);
            }
            if (s == null || !s.connected || s.power < 0) {
                add(log, "climate: service not available");
                return;
            }
            StringBuilder steps = new StringBuilder();
            if ((s.power == 1) != wantOn) s = press(hv, s, "power", x -> x.power, HvacClient.SET_POWER_PRESS, wantOn ? 1 : 0, steps);
            if (!wantOn) {
                add(log, "climate off" + (s.power == 0 ? "" : " (car reads " + s.power + ")") + stepsText(steps));
                return;
            }
            if (s.power != 1) {
                add(log, "climate: did not turn on" + stepsText(steps));
                return;
            }
            s = stable(hv, s);   // after power on the car restores its last state: wait for it before comparing
            int auto = p.startInt(AUTO);
            if (auto == AUTO_MANUAL) {
                int fan = p.startInt(FAN);
                int f = Math.max(Math.max(1, s.fanMin), Math.min(Math.min(11, s.fanMax), fan == Prefs.KEEP ? 4 : fan));
                if (s.fan != f) s = set(hv, s, "fan", x -> x.fan, HvacClient.SET_AIR_VOLUME, f, steps);
            } else if (auto != Prefs.KEEP) {
                if (s.auto != 1) s = press(hv, s, "AUTO", x -> x.auto, HvacClient.SET_AUTO_PRESS, 1, steps);
                if (s.autoLevel != auto) s = set(hv, s, "AUTO intensity", x -> x.autoLevel, HvacClient.SET_AUTO_LEVEL, auto, steps);
            }
            int temp = p.startInt(TEMP);
            int t = temp == Prefs.KEEP ? Prefs.KEEP : Math.max(s.setMin(), Math.min(s.setMax(), temp));
            if (t != Prefs.KEEP && s.temp != t) s = set(hv, s, "temperature", x -> x.temp, HvacClient.SET_DRV_TEMP, t, steps);
            // 0.4.16: the switches the car may change by itself (direction, recirculation, ECO, A/C) last, A/C at the
            // very end, then checked again after 3 s (the 0.4.15 log: reads 0.9 s after a press were still the old value,
            // so recirculation went round 3 times and the A/C ended up on)
            for (int round = 0; round < 3; round++) {
                if (round > 0) {
                    Thread.sleep(3000);
                    s = hv.readNow();
                }
                boolean changed = false;
                // air direction, the car's 0..6 code (0 face, 1 face+feet, 2 feet, 3 feet+windscreen, 4 windscreen,
                // 5 all, 6 face+windscreen)
                int air = p.startInt(AIR);
                if (air != Prefs.KEEP && s.blowerMode >= 0 && s.blowerMode != air) {
                    s = set(hv, s, "air", x -> x.blowerMode, HvacClient.SET_BLOWER_MODE, air, steps);
                    changed = true;
                }
                int rc = p.startInt(RECIRC);
                for (int i = 0; rc != Prefs.KEEP && s.loop >= 0 && s.loop != rc && i < 3; i++) {
                    s = press(hv, s, "recirculation", x -> x.loop, HvacClient.SET_LOOP_PRESS, rc, steps);
                    changed = true;
                }
                int eco = p.startInt(ECO);
                if (eco != Prefs.KEEP && s.econ >= 0 && s.econ != eco) {
                    s = press(hv, s, "ECO", x -> x.econ, HvacClient.SET_ECON_PRESS, eco, steps);
                    changed = true;
                }
                int ac = p.startInt(AC);
                if (ac != Prefs.KEEP && s.ac >= 0 && s.ac != ac) {
                    s = press(hv, s, "A/C", x -> x.ac, HvacClient.SET_AC_PRESS, ac, steps);
                    changed = true;
                }
                if (!changed && round > 0) break;
                if (round > 0) steps.append(steps.length() > 0 ? ", " : "").append("corrected again (round ").append(round + 1).append(")");
            }
            add(log, "climate on · " + s.temp + " °C · AUTO " + s.auto + (s.auto == 1 ? " (intensity " + s.autoLevel + ")" : " · fan " + s.fan)
                    + " · air " + s.blowerMode + " · A/C " + s.ac + " · ECO " + s.econ + " · recirculation " + s.loop + stepsText(steps));
        } finally {
            hv.stop();
        }
    }

    interface Field {
        int of(HvacClient.State s);
    }

    /** Presses a toggle button once and waits until the car shows the change. */
    private static HvacClient.State press(HvacClient hv, HvacClient.State s, String name, Field f, int cmd, int want,
                                          StringBuilder steps) throws Exception {
        return command(TAG, hv, s, name, f, cmd, 1, want, steps);
    }

    /** Sends a value and waits until the car shows it. */
    private static HvacClient.State set(HvacClient hv, HvacClient.State s, String name, Field f, int cmd, int value,
                                        StringBuilder steps) throws Exception {
        return command(TAG, hv, s, name, f, cmd, value, value, steps);
    }

    /**
     * One command, then the state is read every 300 ms until the field changes (up to 4 s) and once more 600 ms
     * later, so the next decision is never taken on a value the car has not updated yet.
     */
    static HvacClient.State command(String tag, HvacClient hv, HvacClient.State s, String name, Field f, int cmd, int arg,
                                            int want, StringBuilder steps) throws Exception {
        int before = f.of(s);
        hv.send(cmd, arg);
        HvacClient.State r = s;
        long until = System.currentTimeMillis() + 4000;
        while (System.currentTimeMillis() < until) {
            Thread.sleep(300);
            r = hv.readNow();
            if (f.of(r) != before) break;
        }
        Thread.sleep(600);
        r = hv.readNow();
        int after = f.of(r);
        String step = name + " " + before + "→" + after + (after == want ? "" : after == before ? " (no change)" : " (wanted " + want + ")");
        steps.append(steps.length() > 0 ? ", " : "").append(step);
        Diag.put(tag + ".step", step);
        return r;
    }

    /** Reads until two readings 1 s apart are the same (up to 5 s). */
    private static HvacClient.State stable(HvacClient hv, HvacClient.State s) throws InterruptedException {
        HvacClient.State prev = s;
        for (int i = 0; i < 5; i++) {
            Thread.sleep(1000);
            HvacClient.State r = hv.readNow();
            if (r.ac == prev.ac && r.econ == prev.econ && r.loop == prev.loop && r.blowerMode == prev.blowerMode
                    && r.fan == prev.fan && r.auto == prev.auto && r.temp == prev.temp) return r;
            prev = r;
        }
        return prev;
    }

    private static String stepsText(StringBuilder steps) {
        return steps.length() == 0 ? "" : " [" + steps + "]";
    }

    private static void add(StringBuilder log, String s) {
        log.append(log.length() > 0 ? " · " : "").append(s);
    }
}
