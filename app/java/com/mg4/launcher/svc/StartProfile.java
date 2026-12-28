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
import java.util.List;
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
    /** Recheck driving once the car has set its defaults. Other items keep their original delay. */
    private static final long DELAY_MS = 4000;

    // keys of the settings (Prefs.startInt)
    public static final String MODE = "startMode", REGEN = "startRegen", POWER = "startPower", TEMP = "startTemp",
            AUTO = "startAuto", FAN = "startFan", ECO = "startEco", RECIRC = "startRecirc",
            AIR = "startAir";
    /** startAuto values: AUTO with intensity (car values 2 low, 1 medium, 0 high) or manual fan. */
    public static final int AUTO_MANUAL = 9;

    private static long lastSaved;
    private static boolean busy;
    private static DrivePolicy.StartDrive activeDrive;
    private static HandlerThread thread;
    private static Handler h;

    private StartProfile() {}

    /** Both reads run on the vehicle thread. Only full polls service pending ACC requests.
     * Return true while OFF if a fresh trip is due, so shutdown does not start a watch. */
    static synchronized boolean onVehicle(Context c, VehicleClient v, VehicleClient.State s, boolean quick) {
        if (!DriveProfiles.currentClient(v)) return false;
        if (activeDrive != null) activeDrive.observe(s.gear, s.speedKmh);
        long wall = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime();
        Prefs p = new Prefs(c);
        long previous = p.lastReadyAt();
        boolean newStart = starts.observe(s.ready, elapsed, wall, previous);
        if (s.ready == 1 && (lastSaved == 0 || elapsed - lastSaved > 30_000 || newStart)) {
            lastSaved = elapsed;
            p.setLastReadyAt(wall);
        }
        if (!newStart) {
            if (starts.leftReady()) DriveProfiles.cancelStartAcc();
            else if (!quick) DriveProfiles.checkStartAcc(c, v, s);
            return s.ready == 0 && p.startEnabled() && starts.due(elapsed, wall, previous);
        }
        DriveProfiles.newStart();
        if (!p.startEnabled()) {
            Diag.put(TAG, "new start · off in the settings");
            return false;
        }
        Diag.put("start.ready", (quick ? "quick check" : "vehicle poll") + " · gear " + VehicleClient.gearName(s.gear)
                + " · speed " + (Float.isFinite(s.speedKmh) ? s.speedKmh + " km/h" : "unavailable"));
        schedule(c, v, s);
        return false;
    }

    /** Applies now (also from the "Apply now" button). */
    public static void apply(Context c, VehicleClient v, boolean applyNow) {
        schedule(c, v, applyNow ? null : v.last());
    }

    /** The first READY sample can be newer than the last full cockpit snapshot. */
    private static void schedule(Context c, VehicleClient v, VehicleClient.State firstReady) {
        boolean applyNow = firstReady == null;
        String why = applyNow ? "button in the settings" : "car start";
        // Handler delays use uptime. A head unit sleep must not revive an old request.
        DrivePolicy.Attempt pending = new DrivePolicy.Attempt(SystemClock.elapsedRealtime(), DELAY_MS + 5000);
        DrivePolicy.StartDrive drive = applyNow ? null : new DrivePolicy.StartDrive(pending);
        synchronized (StartProfile.class) {
            if (busy) return;
            busy = true;
            activeDrive = drive;
            if (drive != null) drive.observe(firstReady.gear, firstReady.speedKmh);
            if (thread == null) {
                thread = new HandlerThread("mg4-start");
                thread.start();
                h = new Handler(thread.getLooper());
            }
        }
        Context app = c.getApplicationContext();
        Diag.put(TAG, why + " · scheduled");
        Request request = new Request(v, applyNow, drive);
        long accRevision = VehicleClient.ACC.revision();
        if (drive != null) h.post(() -> {
            try {
                if (drive.blocked(SystemClock.elapsedRealtime()) == null && request.current())
                    beginDriving(app, request);
            } catch (Exception e) {
                Diag.error("start.drive", "first attempt failed: " + e.getClass().getSimpleName());
            }
        });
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
                    activeDrive = null;
                    busy = false;
                }
            }
        }, DELAY_MS);
    }

    /** A named profile overrides the two individual settings independently. */
    static final class Target {
        final int mode, regen;

        Target(int mode, int regen, DriveProfiles.Profile profile) {
            this.mode = profile != null && profile.mode != Prefs.KEEP ? profile.mode : mode;
            this.regen = profile != null && profile.regen != Prefs.KEEP ? profile.regen : regen;
        }

        boolean enabled() {
            return mode != Prefs.KEEP || regen != Prefs.KEEP;
        }

        /** Until Bluetooth settles, only send settings that cannot be overridden by a phone. */
        static Target early(int mode, int regen, int index, List<DriveProfiles.Profile> list) {
            Target start = new Target(mode, regen, index >= 0 && index < list.size() ? list.get(index) : null);
            for (DriveProfiles.Profile profile : list) {
                if (profile.phone.isEmpty()) continue;
                Target phone = new Target(mode, regen, profile);
                if (phone.mode != start.mode || phone.regen != start.regen) return null;
            }
            return start;
        }
    }

    private static Target earlyTarget(Context c) {
        Prefs p = new Prefs(c);
        return Target.early(p.startInt(MODE), p.startInt(REGEN), DriveProfiles.startIndex(c), DriveProfiles.load(c));
    }

    static boolean hasEarlyTarget(Context c) {
        Target target = earlyTarget(c);
        return target != null && target.enabled();
    }

    /** Send while the car is still in its first P, without blocking the vehicle poll.
     * Leave selection to the normal Bluetooth path if a linked profile could take precedence. */
    private static void beginDriving(Context c, Request request) {
        Target target = earlyTarget(c);
        if (target == null) {
            Diag.put("start.drive", "waiting for phone profile selection");
            return;
        }
        if (!target.enabled() || DriveProfiles.outranked(DriveProfiles.WHY_START)) return;
        request.startDrive.attempted(target.mode, target.regen);
        String failure = request.client.writeProfileSync(target.mode, target.regen, request);
        Diag.put("start.drive", "mode " + target.mode + " · regeneration " + target.regen
                + (failure == null ? " · sent in P" : " · " + failure));
    }

    private static void run(Context c, Request request, StringBuilder log, long accRevision) throws Exception {
        VehicleClient v = request.client;
        Prefs p = new Prefs(c);
        // A connected phone takes precedence over the selected start profile.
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
        List<DriveProfiles.Profile> list = DriveProfiles.load(c);
        if (prf >= list.size()) prf = -1;
        // a profile chosen by hand (or the phone's) already applied in this start wins: its drive mode / regeneration
        // are not overwritten here (applySync would skip the profile's other items anyway)
        if (!request.current()) {
            add(log, "cancelled: profile changed");
            return;
        }
        boolean skipDriving = DriveProfiles.outranked(why);
        if (skipDriving) {
            add(log, "driving skipped: higher priority profile");
            if (!request.explicit) return;
            // "Apply now" still controls the cabin independently of driving precedence.
            prf = -1;
        }
        Target target = new Target(p.startInt(MODE), p.startInt(REGEN), prf >= 0 ? list.get(prf) : null);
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
        }
        if (!skipDriving && target.enabled()) driving(request, target.mode, target.regen, log);
        if (prf >= 0) DriveProfiles.applySync(c, prf, why, true, log, request);
        int power = p.startInt(POWER);
        if (power != Prefs.KEEP) climate(c, p, power == 1, log, request);
    }

    /**
     * Read the early write back first, even if the driver has left P. All writes, including the
     * single retry, require fresh permission. Wait 2 s after a new write. Also used by
     * {@link DriveProfiles}. True if the car reads back what was wanted.
     */
    static boolean driving(Request request, int mode, int regen, StringBuilder log) throws InterruptedException {
        VehicleClient v = request.client;
        boolean readFirst = request.startDrive != null && request.startDrive.needsReadback(mode, regen);
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt != 0 || !readFirst) {
                String failure = v.writeProfileSync(mode, regen, request);
                if (failure != null) {
                    add(log, "drive settings: " + failure);
                    return false;
                }
                Thread.sleep(2000); // profile worker only, not the vehicle thread
            }
            int[] r = v.readDrivingSync();
            if (readFirst && attempt == 0)
                Diag.put("start.drive", "readback · mode " + r[0] + " · regeneration " + r[1]);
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
        long begun = SystemClock.elapsedRealtime();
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
            int auto = p.startInt(AUTO), air = p.startInt(AIR);
            int fan = p.startInt(FAN), f = Math.max(Math.max(1, s.fanMin), Math.min(Math.min(11, s.fanMax), fan == Prefs.KEEP ? 4 : fan));
            // a quick defrost asked for by the driver goes first: it takes these settings and applies them at the end
            Defrost defrost = () -> QuickDefrost.adopt(wantOn, auto == AUTO_MANUAL ? Prefs.KEEP : auto,
                    auto == AUTO_MANUAL ? f : Prefs.KEEP, air);
            boolean yielded = false;
            if (QuickDefrost.engaged()) {
                yielded = defrost.takes();
                s = fresh(hv);   // it may have waited: never press a toggle on an old reading
            }
            if (yielded) {
                steps.append("power, AUTO, fan and air left to quick defrost");
                if (!wantOn) {
                    add(log, "climate off when quick defrost ends");
                    return;
                }
            }
            if (!yielded && QuickDefrost.powerByHandSince(begun)) {
                add(log, "climate switched on or off by hand meanwhile: left alone");
                return;
            }
            if (!yielded && (s.power == 1) != wantOn) s = press(request, hv, s, "power", x -> x.power, HvacClient.SET_POWER_PRESS, wantOn ? 1 : 0, steps);
            if (!wantOn) {
                add(log, "climate off" + (s.power == 0 ? "" : " (car reads " + s.power + ")") + stepsText(steps));
                return;
            }
            if (s.power != 1) {
                add(log, "climate: did not turn on" + stepsText(steps));
                return;
            }
            s = stable(hv, s);   // after power on the car restores its last state: wait for it before comparing
            if (!yielded && QuickDefrost.engaged()) {
                yielded = defrost.takes();
                s = fresh(hv);
            }
            if (s.power == 0) {
                add(log, "climate switched off meanwhile: the rest was left alone" + stepsText(steps));
                return;
            }
            if (yielded) {
                Diag.put(TAG + ".step", "AUTO, fan and air left to quick defrost");
            } else if (auto == AUTO_MANUAL) {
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
                if (!yielded && QuickDefrost.engaged()) {
                    yielded = defrost.takes();
                    s = fresh(hv);
                }
                if (s.power == 0) {
                    add(log, "climate switched off meanwhile: the rest was left alone" + stepsText(steps));
                    return;
                }
                // air direction, the car's 0..6 code (0 face, 1 face+feet, 2 feet, 3 feet+windscreen, 4 windscreen,
                // 5 all, 6 face+windscreen)
                if (!yielded && air != Prefs.KEEP && s.blowerMode >= 0 && s.blowerMode != air) {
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

    /** A valid reading taken now. */
    private static HvacClient.State fresh(HvacClient hv) throws InterruptedException {
        for (int i = 0; i < 6; i++) {
            HvacClient.State s = hv.readNow();
            if (s.connected && s.power >= 0) return s;
            Thread.sleep(500);
        }
        throw new IllegalStateException("climate stopped answering");
    }

    private interface Defrost {
        boolean takes() throws InterruptedException;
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
    static HvacClient.State stable(HvacClient hv, HvacClient.State s) throws InterruptedException {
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
