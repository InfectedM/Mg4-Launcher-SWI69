package com.mg4.launcher.svc;

import android.os.SystemClock;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Phase 5 (upstream 0.4.6, from SWI68 1.0.6): line boot.timeline with the seconds from power-on of the start-up steps.
 * Power-on = Android start (elapsedRealtime 0) or screen wake-up after a suspend ({@link #powerOn}). Each step is
 * recorded only the first time per power-on; the line is rewritten at every new step. Also gives the function check
 * the instant of the last power-on (to wait for the car services before saying ✗).
 */
public final class BootLog {
    private static final String[][] STEPS = {
            {"launcher", "launcher started"},
            {"allgo", "AllGo services running"},
            {"usbStick", "USB stick seen"},
            {"dongle", "dongle action"}};

    private static long t0 = 0;
    private static String origin = "Android start";
    private static final Map<String, String> marks = new LinkedHashMap<>();

    private BootLog() {}

    /** Instant (elapsedRealtime) of the last power-on: Android start (0) or last screen wake-up. */
    public static synchronized long powerOnAt() {
        return t0;
    }

    /** Screen wake-up after a suspend: new power-on, the timeline starts again from zero. */
    public static synchronized void powerOn(String why) {
        t0 = SystemClock.elapsedRealtime();
        origin = why;
        marks.clear();
        marks.put("launcher", "already running");
        write();
    }

    /** Step reached now (the first time in this power-on). Optional note, without personal data. */
    public static void mark(String step, String note) {
        markAt(step, SystemClock.elapsedRealtime(), note);
    }

    public static synchronized void markAt(String step, long elapsed, String note) {
        if (marks.containsKey(step)) return;
        long ms = Math.max(0, elapsed - t0);
        marks.put(step, String.format(Locale.US, "%.1f s", ms / 1000f) + (note == null || note.isEmpty() ? "" : " (" + note + ")"));
        write();
    }

    private static void write() {
        StringBuilder sb = new StringBuilder("from " + origin);
        for (String[] s : STEPS) {
            String v = marks.get(s[0]);
            sb.append(" · ").append(s[1]).append(' ').append(v == null ? "—" : v);
        }
        Diag.put("boot.timeline", sb.toString());
    }
}
