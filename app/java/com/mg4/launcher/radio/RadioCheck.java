package com.mg4.launcher.radio;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Check before the radio screen replaces the original radio app (from MG4 Radio's Verifica): read the station on air,
 * go to the next station, come back to the first one, re-reading after every step that it really happened. Commands go
 * through the launcher's {@link MediaClient} (same calls as the home radio).
 * <p>
 * Conditions: car stopped in P (gear and speed read), radio already on air, never in the first 60 s after start-up
 * (automatic: 3 minutes, out of the launcher's source resume), MG4 Voice not seen in the last minute, one check at a
 * time. Automatic once per radio app version, at most 3 failed tries; then only by hand from the radio screen settings.
 * If the car moves or a condition is lost the check stops without counting the try. Log key radio.check.
 */
final class RadioCheck {
    private static final long BOOT_MS = 180_000, VOICE_MS = 60_000, WAIT_CHANGE_MS = 10_000;
    static final int MAX_AUTO = 3;

    private static volatile boolean running;
    private static volatile String stopLine = "not read yet";

    private RadioCheck() {
    }

    static boolean running() {
        return running;
    }

    /** Last reading of the "car stopped" condition (for the log). */
    static String stopLine() {
        return stopLine;
    }

    /** From the accessibility service, every minute: starts by itself when needed and when the conditions are there. */
    static void maybeAuto(Context c) {
        if (running) return;
        if (!RadioGuard.versionKnown(c) || RadioGuard.verified(c) || !RadioGuard.hasOriginal(c) || !RadioStore.replace(c)) return;
        if (RadioStore.verifyTries(c, RadioGuard.originalVersion(c)) >= MAX_AUTO) return;
        if (SystemClock.elapsedRealtime() < BOOT_MS) return;
        if (SystemClock.uptimeMillis() - RadioGuard.voiceSeenAt < VOICE_MS) return;
        if (MediaClient.current() == null) return;
        start(c, false, null);
    }

    interface Done {
        void done(boolean ok, String text);
    }

    /** Starts the check on its own thread. manual = from the settings (it still counts only with the car stopped). */
    static synchronized void start(Context c, boolean manual, Done done) {
        if (running) return;
        running = true;
        Context ctx = c.getApplicationContext();
        new Thread(() -> {
            String[] res;
            try {
                res = run(ctx, manual);
            } catch (Throwable t) {
                res = new String[]{"postponed", "error " + t.getClass().getSimpleName()};
            }
            running = false;
            boolean ok = "ok".equals(res[0]);
            String text = res[1];
            if (done != null) new Handler(Looper.getMainLooper()).post(() -> done.done(ok, text));
        }, "mg4-radio-check").start();
    }

    private static boolean parked() {
        float v = VehicleClient.speedKmh();
        int g = VehicleClient.gear();
        boolean ok = g == VehicleClient.GEAR_PARK && (Float.isNaN(v) || v < 1f);
        stopLine = "gear " + (g == Integer.MIN_VALUE ? "not read" : g == VehicleClient.GEAR_PARK ? "P" : String.valueOf(g))
                + " · speed " + (Float.isNaN(v) ? "not read" : String.format(java.util.Locale.ROOT, "%.1f km/h", v))
                + " → " + (ok ? "stopped in P" : "not stopped in P");
        return ok;
    }

    private static boolean moving() {
        float v = VehicleClient.speedKmh();
        return !Float.isNaN(v) && v >= 3f;
    }

    /** {"ok" | "failed" | "postponed", text}. */
    private static String[] run(Context c, boolean manual) {
        String version = RadioGuard.originalVersion(c);
        String who = manual ? "by hand" : "automatic";
        if (!RadioGuard.versionKnown(c)) return later(c, who, "unknown radio app version " + version, manual);
        if (!parked()) return later(c, who, "car not stopped in P (" + stopLine + ")", manual);
        if (SystemClock.elapsedRealtime() < 60_000) return later(c, who, "less than 60 s since start-up", manual);
        if (SystemClock.uptimeMillis() - RadioGuard.voiceSeenAt < VOICE_MS) return later(c, who, "MG4 Voice in use", manual);
        MediaClient m = MediaClient.current();
        if (m == null) return later(c, who, "launcher media client not started", manual);
        if (!m.radioLinked()) return later(c, who, "radio service not connected", manual);
        // 1. station on air
        MediaClient.State s = m.radioNow();
        if (s == null || s.radioStation == null) return later(c, who, "no station on air to read", manual);
        if (!s.playing) return later(c, who, "the radio is not the source on air", manual);
        MediaClient.Station start = s.radioStation;
        int listN = start.band == MediaClient.BAND_DAB ? s.dab.size() : s.fm.size();
        RadioStore.event(c, "check " + who + ": station " + Stations.logText(start) + " · list " + listN + " · favourites " + s.favorites.size());
        // 2. next station
        m.radioSkip(true);
        MediaClient.Station other = waitFor(m, st -> st != null && !Stations.same(st, start));
        if (other == MOVING) return later(c, who, "the car moved during the check", manual);
        if (other == null) {
            m.tune(start);
            return fail(c, version, who, "the station did not change within 10 s");
        }
        // 3. back to the first station
        m.tune(start);
        MediaClient.Station back = waitFor(m, st -> st != null && Stations.same(st, start));
        if (back == MOVING) return later(c, who, "the car moved during the check", manual);
        if (back == null) {
            m.tune(start);
            back = waitFor(m, st -> st != null && Stations.same(st, start));
            if (back == null || back == MOVING) return fail(c, version, who, "it did not come back to the first station");
        }
        RadioStore.addVerified(c, version);
        String txt = "passed " + who + " · " + Stations.logText(start) + " → " + Stations.logText(other) + " → back · " + version;
        RadioStore.setVerifyResult(c, txt);
        RadioStore.event(c, "check " + txt);
        Diag.put("radio.check", "✓ " + txt);
        return new String[]{"ok", txt};
    }

    private static final MediaClient.Station MOVING = new MediaClient.Station();

    interface Cond {
        boolean ok(MediaClient.Station s);
    }

    private static MediaClient.Station waitFor(MediaClient m, Cond cond) {
        long until = SystemClock.uptimeMillis() + WAIT_CHANGE_MS;
        while (SystemClock.uptimeMillis() < until) {
            sleep(700);
            if (moving()) return MOVING;
            MediaClient.State s = m.radioNow();
            if (s != null && cond.ok(s.radioStation)) return s.radioStation;
        }
        return null;
    }

    private static String[] later(Context c, String who, String why, boolean manual) {
        String txt = "postponed (" + who + "): " + why;
        // in the diagnostics the reason without changing numbers: one line, not one per minute
        Diag.put("radio.check", "… postponed (" + who + "): " + why.replaceAll(" \\(.*$", "").replaceAll("\\d+ s", "a few s"));
        if (manual) RadioStore.setVerifyResult(c, txt);
        return new String[]{"postponed", txt};
    }

    private static String[] fail(Context c, String version, String who, String why) {
        int n = RadioStore.verifyTries(c, version) + 1;
        RadioStore.setVerifyTries(c, version, n);
        String txt = "failed " + who + " (" + n + "/" + MAX_AUTO + "): " + why + " · the original radio app stays · " + version;
        RadioStore.setVerifyResult(c, txt);
        RadioStore.event(c, "check " + txt);
        Diag.put("radio.check", "✗ " + txt);
        return new String[]{"failed", txt};
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
