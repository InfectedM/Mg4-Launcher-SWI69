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
 * AUTO / fan, A/C, ECO, recirculation, temperature). The climate commands of the SWI69 are mostly "press" toggles, so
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
        if (s.ready != 1) return;
        Prefs p = new Prefs(c);
        long now = System.currentTimeMillis();
        if (lastSeenReady == 0) lastSeenReady = p.lastReadyAt();
        boolean newStart = lastSeenReady == 0 || now - lastSeenReady >= NEW_START_MS || now < lastSeenReady;
        lastSeenReady = now;
        if (now - lastSaved > 30_000 || newStart) {
            lastSaved = now;
            p.setLastReadyAt(now);
        }
        if (!newStart) return;
        if (!p.startEnabled()) {
            Diag.put(TAG, "new start · off in the settings");
            return;
        }
        apply(c, v, "car start");
    }

    /** Applies now (also from the "Apply now" button). */
    public static void apply(Context c, VehicleClient v, String why) {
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
        h.postDelayed(() -> {
            StringBuilder log = new StringBuilder();
            try {
                run(app, v, log);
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

    private static void run(Context c, VehicleClient v, StringBuilder log) throws Exception {
        Prefs p = new Prefs(c);
        int mode = p.startInt(MODE), regen = p.startInt(REGEN);
        if (mode != Prefs.KEEP || regen != Prefs.KEEP) driving(v, mode, regen, log);
        int power = p.startInt(POWER);
        if (power != Prefs.KEEP) climate(c, p, power == 1, log);
    }

    /** Drive mode and regeneration on the vehicle thread, then checked once after 2 s (one retry). */
    private static void driving(VehicleClient v, int mode, int regen, StringBuilder log) throws InterruptedException {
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
                return;
            }
        }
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
            if ((s.power == 1) != wantOn) {
                hv.send(HvacClient.SET_POWER_PRESS, 1);
                s = settle(hv);
            }
            if (!wantOn) {
                add(log, "climate off" + (s.power == 0 ? "" : " (car reads " + s.power + ")"));
                return;
            }
            if (s.power != 1) {
                add(log, "climate: did not turn on");
                return;
            }
            int auto = p.startInt(AUTO);
            if (auto == AUTO_MANUAL) {
                int fan = p.startInt(FAN);
                int f = Math.max(Math.max(1, s.fanMin), Math.min(Math.min(11, s.fanMax), fan == Prefs.KEEP ? 4 : fan));
                if (s.fan != f) {
                    hv.send(HvacClient.SET_AIR_VOLUME, f);
                    s = settle(hv);
                }
            } else if (auto != Prefs.KEEP) {
                if (s.auto != 1) {
                    hv.send(HvacClient.SET_AUTO_PRESS, 1);
                    s = settle(hv);
                }
                if (s.autoLevel != auto) {
                    hv.send(HvacClient.SET_AUTO_LEVEL, auto);
                    s = settle(hv);
                }
            }
            // air direction, the car's 0..6 code (0 face, 1 face+feet, 2 feet, 3 feet+windscreen, 4 windscreen,
            // 5 all, 6 face+windscreen); after AUTO, because a direction chosen by hand is what the car keeps
            int air = p.startInt(AIR);
            if (air != Prefs.KEEP && s.blowerMode != air) {
                hv.send(HvacClient.SET_BLOWER_MODE, air);
                s = settle(hv);
            }
            s = toggle(hv, s, p.startInt(AC), x -> x.ac, HvacClient.SET_AC_PRESS);
            s = toggle(hv, s, p.startInt(ECO), x -> x.econ, HvacClient.SET_ECON_PRESS);
            int rc = p.startInt(RECIRC);
            for (int i = 0; rc != Prefs.KEEP && s.loop != rc && s.loop >= 0 && i < 3; i++) {
                hv.send(HvacClient.SET_LOOP_PRESS, 1);
                s = settle(hv);
            }
            int temp = p.startInt(TEMP);
            if (temp != Prefs.KEEP) {
                int t = Math.max(s.setMin(), Math.min(s.setMax(), temp));
                if (s.temp != t) {
                    hv.send(HvacClient.SET_DRV_TEMP, t);
                    s = settle(hv);
                }
            }
            add(log, "climate on · " + s.temp + " °C · AUTO " + s.auto + (s.auto == 1 ? " (intensity " + s.autoLevel + ")" : " · fan " + s.fan)
                    + " · air " + s.blowerMode + " · A/C " + s.ac + " · ECO " + s.econ + " · recirculation " + s.loop);
        } finally {
            hv.stop();
        }
    }

    private interface Field {
        int of(HvacClient.State s);
    }

    /** Presses a toggle button only if the state read differs from the wanted one (1 on, 0 off). */
    private static HvacClient.State toggle(HvacClient hv, HvacClient.State s, int want, Field f, int cmd) throws Exception {
        if (want == Prefs.KEEP) return s;
        int cur = f.of(s);
        if (cur < 0 || cur == want) return s;
        hv.send(cmd, 1);
        return settle(hv);
    }

    private static HvacClient.State settle(HvacClient hv) throws InterruptedException {
        Thread.sleep(900);
        return hv.readNow();
    }

    private static void add(StringBuilder log, String s) {
        log.append(log.length() > 0 ? " · " : "").append(s);
    }
}
