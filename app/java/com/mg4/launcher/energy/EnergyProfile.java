package com.mg4.launcher.energy;

import android.content.Context;

import com.mg4.launcher.energy.EnergyCar.Cmd;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the self-check found on this car (from MG4 Energia, Profilo), saved in the settings: for each value whether it
 * is readable ("ok", "missing", "absent" = the car does not have it) and for each command the test result ("ok", "no").
 * A missing entry means "not known yet": the function stays available. The screen and {@link EnergyCommands} use it to
 * turn off only what does not work on this car.
 */
final class EnergyProfile {
    static final String OK = "ok", MISSING = "missing", ABSENT = "absent", NO = "no";
    /** Command test failed once: the command stays on (a second failure in a row turns it off). */
    static final String NO_ONCE = "no1";

    // values read
    static final String F_STATUS = "status", F_SOC = "soc", F_LIMIT = "limit", F_CURRENT = "current", F_CTRL = "start",
            F_SCHED = "schedule", F_PILE = "chargers", F_HEAT = "heating", F_V2L = "v2l", F_CONS = "consumption",
            F_HIST = "history", F_OUT = "outside", F_SPEED = "speed", F_GEAR = "gear", F_POWER = "ignition",
            F_KW = "power";   // pack voltage × current

    private EnergyProfile() {
    }

    private static String cachedRaw;
    private static Map<String, String> cached = new LinkedHashMap<>();

    /** Copy of the saved entries (the screen asks at every draw: re-parsed only when it changed). */
    static synchronized Map<String, String> all(Context c) {
        String s = EnergyStore.profile(c);
        if (!s.equals(cachedRaw)) {
            Map<String, String> m = new LinkedHashMap<>();
            if (!s.isEmpty()) for (String p : s.split(";")) {
                int k = p.indexOf('=');
                if (k > 0) m.put(p.substring(0, k), p.substring(k + 1));
            }
            cached = m;
            cachedRaw = s;
        }
        return new LinkedHashMap<>(cached);
    }

    static synchronized void putAll(Context c, Map<String, String> values) {
        Map<String, String> m = all(c);
        m.putAll(values);
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (b.length() > 0) b.append(';');
            b.append(e.getKey()).append('=').append(e.getValue());
        }
        EnergyStore.setProfile(c, b.toString());
    }

    static synchronized String get(Context c, String key) {
        all(c);
        String v = cached.get(key);
        return v == null ? "" : v;
    }

    /** The value cannot be read on this car (or the function is not fitted). */
    static boolean missing(Context c, String key) {
        String v = get(c, key);
        return MISSING.equals(v) || ABSENT.equals(v);
    }

    static String cmdKey(Cmd cmd) {
        return "test." + cmd.name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Result of a test in the profile: passed = "ok"; failed = "no1" the first time (command still on), "no" from the
     * second in a row (command off until a test passes).
     */
    static void testResult(Context c, Map<String, String> prof, Cmd cmd, boolean ok) {
        String k = cmdKey(cmd);
        if (ok) {
            prof.put(k, OK);
            return;
        }
        String before = prof.containsKey(k) ? prof.get(k) : get(c, k);
        prof.put(k, NO.equals(before) || NO_ONCE.equals(before) ? NO : NO_ONCE);
    }

    /** The test of this command failed twice in a row: the command stays off until a test passes. */
    static boolean cmdFailed(Context c, Cmd cmd) {
        return NO.equals(get(c, cmdKey(cmd)));
    }

    /** Value a command depends on. */
    static String featureOf(Cmd cmd) {
        switch (cmd) {
            case LIMIT: return F_LIMIT;
            case CURRENT: return F_CURRENT;
            case CHARGE: return F_CTRL;
            case SCHEDULE:
            case SCHEDULE_WINDOW:
            case SCHEDULE_START:
            case SCHEDULE_STOP: return F_SCHED;
            case HEAT: return F_HEAT;
            case V2L:
            case V2L_LIMIT: return F_V2L;
            default: return "";
        }
    }

    /** Line for the diagnostics. */
    static String line(Context c) {
        String s = EnergyStore.profile(c);
        return s.isEmpty() ? "no self-check yet" : s.replace(";", " · ");
    }
}
