package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import com.mg4.launcher.climate.HvacClient;
import com.mg4.launcher.svc.DriveProfiles.Request;
import com.mg4.launcher.ui.Prefs;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 0.4.14: settings applied once when the car starts (idea from MG4Control, by SliDeeN, rewritten here).
 * <p>
 * READY transitions are tracked across activities by {@link DrivePolicy}.
 * <p>
 * Each item can be left as it is ({@link Prefs#KEEP}). Order: drive mode, regeneration, then the climate (power,
 * AUTO / fan, temperature, then air direction, recirculation and ECO). The profile never targets A/C.
 * Temperature changes follow the same manual A/C preference as the climate screen.
 */
public final class StartProfile {
    private static final String TAG = "start.profile";
    private static final DrivePolicy starts = new DrivePolicy();
    /** Wait after READY before writing: the car sets its own defaults while it gets ready. */
    private static final long DELAY_MS = 4000;

    // keys of the settings (Prefs.startInt)
    public static final String MODE = "startMode", REGEN = "startRegen", POWER = "startPower", TEMP = "startTemp",
            AUTO = "startAuto", FAN = "startFan", ECO = "startEco", RECIRC = "startRecirc",
            AIR = "startAir";
    /** startAuto values: AUTO with intensity (car values 2 low, 1 medium, 0 high) or manual fan. */
    public static final int AUTO_MANUAL = 9;

    private static long lastSaved;
    private static boolean busy;
    private static HandlerThread thread;
    private static Handler h;

    private StartProfile() {}

    /** From VehicleClient after every reading (vehicle thread). */
    static synchronized void onVehicle(Context c, VehicleClient v, VehicleClient.State s) {
        if (!DriveProfiles.currentClient(v)) return;
        long wall = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime();
        Prefs p = new Prefs(c);
        boolean newStart = starts.observe(s.ready, elapsed, wall, p.lastReadyAt());
        if (s.ready == 1 && (lastSaved == 0 || elapsed - lastSaved > 30_000 || newStart)) {
            lastSaved = elapsed;
            p.setLastReadyAt(wall);
        }
        if (!newStart) {
            if (starts.leftReady()) DriveProfiles.cancelStartAcc();
            else DriveProfiles.checkStartAcc(c, v, s);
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
        Request request = new Request(v, applyNow, false, null);
        // Handler delays use uptime. A head unit sleep must not revive an old request.
        DrivePolicy.Attempt pending = new DrivePolicy.Attempt(SystemClock.elapsedRealtime(), DELAY_MS + 5000);
        long accRevision = VehicleClient.ACC.revision();
        h.postDelayed(() -> {
            StringBuilder log = new StringBuilder();
            try {
                if (pending.fresh(SystemClock.elapsedRealtime()) && request.current())
                    run(app, request, log, accRevision);
                else log.append("cancelled: expired or trip/profile changed");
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

    private static void run(Context c, Request request, StringBuilder log, long accRevision) throws Exception {
        VehicleClient v = request.client;
        Prefs p = new Prefs(c);
        int mode = p.startInt(MODE), regen = p.startInt(REGEN);
        // phase 5: drive profile at the start (the one linked to the phone connected now, otherwise the chosen one).
        // Its drive mode / regeneration win over the ones above where they are set; they still go through the
        // confirmed path below, then the profile's other items (Custom, pedal, LKA, ACC/TJA).
        PhoneSessions.Link link = DriveProfiles.phoneLink();
        int prf = DriveProfiles.phoneProfile(c, link);
        int why = DriveProfiles.WHY_PHONE;
        // if the Bluetooth path already took the phone profile it applies it itself (8 s after the connection)
        boolean phoneSelected = prf >= 0;
        Request phoneRequest = phoneSelected ? request.forPhone(link) : null;
        if (phoneSelected && !phoneRequest.current()) {
            add(log, "cancelled: phone or profile changed");
            return;
        }
        if (!phoneSelected || !DriveProfiles.claimPhone(phoneRequest)) {
            prf = DriveProfiles.startIndex(c);
            why = DriveProfiles.WHY_START;
        } else {
            request = phoneRequest;
        }
        java.util.List<DriveProfiles.Profile> list = DriveProfiles.load(c);
        if (prf >= list.size()) prf = -1;
        // a profile chosen by hand (or the phone's) already applied in this start wins: its drive mode / regeneration
        // are not overwritten here (applySync would skip the profile's other items anyway)
        if (!request.current()) {
            add(log, "cancelled: profile changed");
            return;
        }
        if (DriveProfiles.outranked(why)) {
            add(log, "driving skipped: higher priority profile");
            if (!request.explicit) return;
            // "Apply now" still controls the cabin independently of driving precedence.
            mode = regen = Prefs.KEEP;
            prf = -1;
        }
        if (prf >= 0) {
            DriveProfiles.Profile dp = list.get(prf);
            if (!phoneSelected && dp.acc != Prefs.KEEP) {
                if (request.explicit) {
                    String result = DriveProfiles.applyAccSync(v, dp.acc, AccControl.Source.APPLY_NOW, accRevision);
                    log.append(result.isEmpty() ? "ACC/TJA confirmed in P · " : "ACC/TJA not confirmed · ");
                } else if (p.startEnabled() && VehicleClient.ACC.defer(accRevision, prf, dp.acc)) {
                    log.append("ACC/TJA pending READY in P · ");
                }
            }
            if (dp.mode != Prefs.KEEP) mode = dp.mode;
            if (dp.regen != Prefs.KEEP) regen = dp.regen;
        }
        if (mode != Prefs.KEEP || regen != Prefs.KEEP) driving(request, mode, regen, log);
        if (prf >= 0) DriveProfiles.applySync(c, prf, why, true, log, request);
        int power = p.startInt(POWER);
        if (power != Prefs.KEEP) climate(c, p, power == 1, log, request);
    }

    /**
     * Drive mode and regeneration on the vehicle thread, then checked once after 2 s (one retry). Also used by
     * {@link DriveProfiles}. True if the car reads back what was wanted.
     */
    static boolean driving(Request request, int mode, int regen, StringBuilder log) throws InterruptedException {
        VehicleClient v = request.client;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (!v.writeProfileSync(mode, regen, request)) {
                add(log, "drive settings cancelled or not confirmed");
                return false;
            }
            Thread.sleep(2000); // profile worker only, not the vehicle thread
            int[] r = v.readDrivingSync();
            boolean okMode = mode == Prefs.KEEP || (r[0] == mode);
            boolean okRegen = regen == Prefs.KEEP || (r[1] == regen || (regen == VehicleClient.REGEN_ONE_PEDAL && v.last().opd == 1));
            if (okMode && okRegen || attempt == 1) {
                if (mode != Prefs.KEEP) log.append("mode ").append(VehicleClient.driveModeName(mode))
                        .append(okMode ? "" : " (car reads " + r[0] + ")");
                if (regen != Prefs.KEEP) log.append(log.length() > 0 ? " · " : "").append("regeneration ").append(VehicleClient.regenName(regen))
                        .append(okRegen ? "" : " (car reads " + r[1] + ")");
                return okMode && okRegen;
            }
        }
        return false;
    }

    private static void climate(Context c, Prefs p, boolean wantOn, StringBuilder log, Request request) throws Exception {
        if (!request.allowed()) {
            add(log, "climate skipped: start conditions not met");
            return;
        }
        HvacClient hv = new HvacClient(c, request::allowed);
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
            if ((s.power == 1) != wantOn) s = press(request, hv, s, "power", x -> x.power, HvacClient.SET_POWER_PRESS, wantOn ? 1 : 0, steps);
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
                if (s.fan != f) s = set(request, hv, s, "fan", x -> x.fan, HvacClient.SET_AIR_VOLUME, f, steps);
            } else if (auto != Prefs.KEEP) {
                if (s.auto != 1) s = press(request, hv, s, "AUTO", x -> x.auto, HvacClient.SET_AUTO_PRESS, 1, steps);
                if (s.autoLevel != auto) s = set(request, hv, s, "AUTO intensity", x -> x.autoLevel, HvacClient.SET_AUTO_LEVEL, auto, steps);
            }
            int temp = p.startInt(TEMP);
            int t = temp == Prefs.KEEP ? Prefs.KEEP : Math.max(s.setMin(), Math.min(s.setMax(), temp));
            if (t != Prefs.KEEP && s.temp != t) s = set(request, hv, s, "temperature", x -> x.temp, HvacClient.SET_DRV_TEMP, t, steps);
            // Recheck air direction, recirculation and ECO after 3 s. Earlier readings can still
            // show the old value, especially for recirculation.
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
                    s = set(request, hv, s, "air", x -> x.blowerMode, HvacClient.SET_BLOWER_MODE, air, steps);
                    changed = true;
                }
                int rc = p.startInt(RECIRC);
                for (int i = 0; rc != Prefs.KEEP && s.loop >= 0 && s.loop != rc && i < 3; i++) {
                    s = press(request, hv, s, "recirculation", x -> x.loop, HvacClient.SET_LOOP_PRESS, rc, steps);
                    changed = true;
                }
                int eco = p.startInt(ECO);
                if (eco != Prefs.KEEP && s.econ >= 0 && s.econ != eco) {
                    s = press(request, hv, s, "ECO", x -> x.econ, HvacClient.SET_ECON_PRESS, eco, steps);
                    changed = true;
                }
                if (!changed && round > 0) break;
                if (round > 0) steps.append(steps.length() > 0 ? ", " : "").append("corrected again (round ").append(round + 1).append(")");
            }
            add(log, "climate on · " + s.temp + " °C · AUTO " + s.auto + (s.auto == 1 ? " (intensity " + s.autoLevel + ")" : " · fan " + s.fan)
                    + " · air " + s.blowerMode + " · ECO " + s.econ + " · recirculation " + s.loop + stepsText(steps));
        } finally {
            hv.stop();
        }
    }

    interface Field {
        int of(HvacClient.State s);
    }

    /** Presses a toggle button once and waits until the car shows the change. */
    private static HvacClient.State press(Request request, HvacClient hv, HvacClient.State s, String name, Field f, int cmd, int want,
                                          StringBuilder steps) throws Exception {
        if (!request.allowed()) throw new IllegalStateException("start conditions no longer met");
        return command(TAG, hv, s, name, f, cmd, 1, want, steps);
    }

    /** Sends a value and waits until the car shows it. */
    private static HvacClient.State set(Request request, HvacClient hv, HvacClient.State s, String name, Field f, int cmd, int value,
                                        StringBuilder steps) throws Exception {
        if (!request.allowed()) throw new IllegalStateException("start conditions no longer met");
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
