package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * Upstream 0.6.9/0.7.0: reverse gear safety net. Rule: in reverse a camera must ALWAYS appear. If 1.5 s after R no
 * camera app is in front (original, MG4 360/Vista, the known 360 apps, the app chosen for the 360 key), the launcher
 * opens the original camera screen directly, without touching the receivers of other apps. Never over a camera already
 * open, one opening per reverse. If the system already announced its camera (broadcast com.saicmotor.360camera.show,
 * arriving with the R) it is awaited up to 4.5 s from the R before opening ours: in upstream 0.6.9 logs EVS came on its
 * own after 2.2-3.4 s and a fixed 3 s net opened it twice.
 * <p>
 * Fork: nothing is opened if the car configuration says there are no cameras. The original to open follows the
 * configuration like the 360 key (3 = AVM, 5 = cluster AVM, others = EVS), then the first one installed.
 * <p>
 * The gear is read here every 1 s on its own thread (car state service, read only), so it works with the launcher in
 * the background (the launcher's own 2 s read stops when it is not visible).
 * Diag keys "reverse.safetyNet" (opening, reason, result) and "reverse.responder" (who answers the R).
 */
public final class RetroNet {
    static final long WAIT_MS = 1500, AFTER_MS = 2500, GEAR_POLL_MS = 1000;
    static final long ANNOUNCED_MAX_MS = 4500, POLL_MS = 250, ANNOUNCE_BEFORE_MS = 2500;
    static final int REVERSE = 2;

    private static volatile Context app;
    private static volatile VehicleClient vehicle;
    private static volatile Handler h;
    private static volatile boolean reversing, opened, gearOk, configChecked;
    private static volatile int lastGear = Integer.MIN_VALUE;
    private static volatile long reverseAt;
    private static volatile String responder = "", lastResponderLogged = "", lastResult = "";
    private static volatile int reverses, nets;
    /** System camera announced (broadcast), when. */
    private static volatile boolean announced;
    private static volatile long announcedAt = -1, netOpenedAt = -1, waitedMs;

    private RetroNet() {}

    /** Once per process (MainActivity); a later call only updates the vehicle client. */
    public static synchronized void start(Context c, VehicleClient v) {
        vehicle = v;
        if (h != null) return;
        app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("mg4-reverse-net");
        t.start();
        h = new Handler(t.getLooper());
        h.postDelayed(GEAR_POLL, 6000);
    }

    /** The vehicle client of the launcher (also for OrigCamera: camera configuration). */
    static VehicleClient vehicle() {
        return vehicle;
    }

    private static final Runnable GEAR_POLL = new Runnable() {
        @Override
        public void run() {
            Handler hh = h;
            if (hh == null) return;
            VehicleClient v = vehicle;
            if (v != null) {
                int g = v.gearState();
                if (g != Integer.MIN_VALUE && g >= 0 && g <= 11) {
                    gearOk = true;
                    if (g != lastGear) {
                        lastGear = g;
                        gear(g);
                    }
                }
                // the original camera check at start may run before the configuration is read: once more when known
                if (!configChecked && app != null && VehicleClient.cameraPresent(v.last().cameraConfig) != null) {
                    configChecked = true;
                    OrigCamera.ensureAsync(app, "camera configuration read");
                }
            }
            hh.postDelayed(this, GEAR_POLL_MS);
        }
    };

    /** Camera apps: originals and system rear cameras, MG4 360/Vista, the known 360 apps and the chosen one. */
    static boolean isCamera(Context c, String pkg) {
        return OrigCamera.isAnyCamera(c, pkg);
    }

    /** Screen of the original camera to open (SWI69), null if none. */
    static Intent originalIntent(Context c) {
        VehicleClient v = vehicle;
        int cfg = v != null ? v.last().cameraConfig : Integer.MIN_VALUE;
        java.util.List<String> order = new java.util.ArrayList<>();
        if (cfg == 3) order.add("com.saicmotor.avm");
        else if (cfg == 5) order.add("com.saicmotor.hmi.aroundview");
        for (String o : OrigCamera.ORIGINALS) if (!order.contains(o)) order.add(o);
        for (String o : order) {
            try {
                Intent i = c.getPackageManager().getLaunchIntentForPackage(o);
                if (i != null) return i;
                if ("com.saicmotor.evs".equals(o)) {   // EVS has no launcher entry on some firmwares: its screen directly
                    Intent e = new Intent().setComponent(new ComponentName(o, "com.saicmotor.evs.view.EvsActivity"));
                    if (e.resolveActivity(c.getPackageManager()) != null) return e;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** SAIC camera broadcasts (from RetroReturn): show = the system rear camera is coming. */
    public static void onCameraAnnounced(boolean show) {
        announced = show;
        if (show) announcedAt = SystemClock.uptimeMillis();
    }

    /** The system camera was announced for this reverse (also shortly before the gear is read). */
    static boolean announcedForThisReverse() {
        return announced && announcedAt >= 0 && announcedAt >= reverseAt - ANNOUNCE_BEFORE_MS;
    }

    /** True if in this reverse (or the one just ended) the camera was opened by the safety net. */
    public static boolean openedByNet() {
        return opened && netOpenedAt >= 0 && netOpenedAt >= reverseAt;
    }

    /** Reverse read now (for the return: the camera is not removed while the gear is in R). */
    public static boolean inReverse() {
        return reversing;
    }

    /** Worker only. The first periodic gear check is delayed at startup, and an overlay can open sooner. */
    public static boolean reverseNow() {
        VehicleClient v = vehicle;
        return reversing || (v != null && v.gearState() == REVERSE)
                || VehicleClient.gear() == VehicleClient.GEAR_REVERSE;
    }

    static void gear(int g) {
        Context c = app;
        Handler hh = h;
        if (c == null || hh == null) return;
        if (g == REVERSE && !reversing) {
            reversing = true;
            opened = false;
            responder = "";
            waitedMs = 0;
            netOpenedAt = -1;
            reverseAt = SystemClock.uptimeMillis();
            reverses++;
            hh.removeCallbacks(CHECK);
            hh.postDelayed(CHECK, WAIT_MS);
        } else if (g != REVERSE && reversing) {
            reversing = false;
            hh.removeCallbacks(CHECK);
            if (openedByNet()) RetroReturn.onGearLeftReverse(c);
        }
    }

    /** From the accessibility service: app in front changed (who answers the R). */
    public static void onForeground(String pkg) {
        Context c = app;
        if (c == null || !reversing || pkg == null || !responder.isEmpty()) return;
        if (!isCamera(c, pkg)) return;
        responder = pkg;
        long ms = SystemClock.uptimeMillis() - reverseAt;
        lastResult = "+ " + pkg + " answered after " + ms + " ms" + (opened ? " (after the safety net opening: no second opening)" : "");
        if (!pkg.equals(lastResponderLogged)) {
            lastResponderLogged = pkg;
            Diag.put("reverse.responder", "the R is answered by " + pkg + " (after " + ms + " ms)"
                    + (opened ? " · after the safety net opening" : "") + " · " + receivers(c));
        }
    }

    static final Runnable CHECK = new Runnable() {
        @Override
        public void run() {
            runCheck(this);
        }
    };

    private static void runCheck(Runnable self) {
        Context c = app;
        Handler hh = h;
        if (c == null || hh == null || !reversing || opened) return;
        String top = StartGuard.topPackage(c);
        if (isCamera(c, top)) {
            onForeground(top);
            return;
        }
        long ms = SystemClock.uptimeMillis() - reverseAt;
        // system camera announced and not in front yet: wait for it (at most up to 4.5 s)
        if (announcedForThisReverse() && ms < ANNOUNCED_MAX_MS) {
            waitedMs = ms;
            hh.postDelayed(self, Math.min(POLL_MS, ANNOUNCED_MAX_MS - ms));
            return;
        }
        VehicleClient v = vehicle;
        if (v != null && Boolean.FALSE.equals(VehicleClient.cameraPresent(v.last().cameraConfig))) {
            lastResult = "+ no camera answered the R: car without cameras (configuration), nothing opened";
            Diag.put("reverse.safetyNet", "R for " + ms + " ms · in front " + top + " · car without cameras: nothing opened");
            return;
        }
        Intent orig = originalIntent(c);
        if (orig == null) {
            lastResult = "- no app answered the R and there is no original camera";
            Diag.put("reverse.safetyNet", "R for " + ms + " ms · in front " + top + " · no camera and no original camera to open · "
                    + receivers(c));
            return;
        }
        opened = true;
        netOpenedAt = SystemClock.uptimeMillis();
        nets++;
        Intent i = new Intent(orig).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        final String origName = i.getComponent() != null ? i.getComponent().flattenToShortString() : String.valueOf(i.getPackage());
        String err = null;
        try {
            c.startActivity(i);
        } catch (Throwable e) {
            err = e.getClass().getSimpleName();
        }
        final String why = "after " + ms + " ms in R no camera in front (in front " + top + ")"
                + (waitedMs > 0 ? " · system camera announced but not arrived within " + ANNOUNCED_MAX_MS + " ms" : "");
        if (err != null) {
            lastResult = "- no app answered the R; opening the original failed (" + err + ")";
            Diag.put("reverse.safetyNet", why + " · opening " + origName + " failed (" + err + ") · " + receivers(c));
            return;
        }
        hh.postDelayed(() -> {
            String now = StartGuard.topPackage(c);
            boolean seen = isCamera(c, now);
            long at = SystemClock.uptimeMillis() - reverseAt;
            lastResult = "- no app answered the R on its own: original camera opened by the safety net" + (seen ? "" : " (not in front yet)");
            Diag.put("reverse.safetyNet", why + " · original camera opened (" + origName + ") · in front after "
                    + at + " ms: " + (seen ? "yes (" + now + ")" : "NO (" + now + ")") + " · " + receivers(c));
        }, AFTER_MS);
    }

    /** State of the original camera and installed 360 apps (who may have turned it off). */
    static String receivers(Context c) {
        String state;
        try {
            state = OrigCamera.read(c).text();
        } catch (Throwable e) {
            state = "not read";
        }
        StringBuilder subs = new StringBuilder();
        for (String[] k : com.mg4.launcher.ui.Cam360.KNOWN)
            if (com.mg4.launcher.ui.Cam360.installed(c, k[0])) subs.append(subs.length() == 0 ? "" : ", ").append(k[0]);
        return "original camera " + state + " · 360 apps installed: " + (subs.length() == 0 ? "none" : subs)
                + (state.startsWith("OFF") ? " (Android does not say who turned it off: the launcher does not turn it on here)" : "");
    }

    /** Feature check: [ok, text]. Read only. */
    public static Object[] check(Context c) {
        if (h == null) return new Object[]{false, "not active: launcher not started yet"};
        String rec = receivers(c);
        String gear = gearOk ? "gear read every 1 s (car state service)" : "gear not read yet (car state service)";
        if (lastResult.isEmpty()) return new Object[]{true, "no reverse seen since start · safety net ready (" + gear + ") · " + rec};
        return new Object[]{lastResult.startsWith("+"), lastResult.substring(2) + " · reverses " + reverses + ", safety net openings "
                + nets + " · " + rec};
    }
}
