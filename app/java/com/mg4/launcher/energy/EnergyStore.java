package com.mg4.launcher.energy;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Settings of the built-in energy screen (device-protected storage: readable before unlock) and its diagnostics
 * (state read from the car and events), appended to the launcher log ("Save log", section ENERGY SCREEN). Nothing is
 * uploaded anywhere. No personal data in the events: no VIN, position, addresses or contacts.
 */
public final class EnergyStore {
    private static final String TAG = "MG4Energy";

    private EnergyStore() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().createDeviceProtectedStorageContext()
                .getSharedPreferences("mg4energy", Context.MODE_PRIVATE);
    }

    static String appVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** Software of the infotainment (e.g. "SWI69-…-R45"), for the logs. */
    static String software() {
        try {
            Object v = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "ro.build.mt2712.version");
            return v == null ? "" : v.toString();
        } catch (Throwable e) {
            return "";
        }
    }

    // ---- replacement of the original Energy app ------------------------------------------------------------------

    /** Open the built-in screen instead of the original Energy app when the system opens it (after the check). */
    public static boolean replace(Context c) {
        return sp(c).getBoolean("replace", true);
    }

    static void setReplace(Context c, boolean on) {
        sp(c).edit().putBoolean("replace", on).apply();
    }

    /** Versions of the original Energy app verified on this car (read-only check passed). */
    static boolean isVerified(Context c, String v) {
        return ("|" + sp(c).getString("verified", "") + "|").contains("|" + v + "|");
    }

    static void addVerified(Context c, String v) {
        if (v == null || v.isEmpty() || isVerified(c, v)) return;
        String old = sp(c).getString("verified", "");
        sp(c).edit().putString("verified", old.isEmpty() ? v : old + "|" + v).apply();
    }

    /** Last check result: text for the settings and the logs. */
    static String verifyResult(Context c) {
        return sp(c).getString("verifyResult", "");
    }

    static void setVerifyResult(Context c, String s) {
        sp(c).edit().putString("verifyResult", s == null ? "" : s).apply();
    }

    /** For a while the original app is not covered (opened on purpose from the settings). */
    static void bypass(Context c, long ms) {
        sp(c).edit().putLong("bypassUntil", System.currentTimeMillis() + ms).apply();
    }

    static boolean bypassed(Context c) {
        return System.currentTimeMillis() < sp(c).getLong("bypassUntil", 0);
    }

    // ---- consumption saved by us (the original app keeps it in its own database) --------------------------------

    /** Last consumption values (kWh/100 km), separated by ';' (at most 50, as the original). */
    static String history(Context c) {
        return sp(c).getString("consumption", "");
    }

    static void setHistory(Context c, String v) {
        sp(c).edit().putString("consumption", v).apply();
    }

    // ---- self-check and command test --------------------------------------------------------------------------------

    /** Automatic command test after each update (on by default, as in MG4 Energia). */
    static boolean autoTest(Context c) {
        return sp(c).getBoolean("autoTest", true);
    }

    static void setAutoTest(Context c, boolean v) {
        sp(c).edit().putBoolean("autoTest", v).apply();
    }

    /** Installation for which the automatic test is done (or cancelled): "versionCode|install time". */
    static String autoTestDone(Context c) {
        return sp(c).getString("autoTestDone", "");
    }

    static void setAutoTestDone(Context c, String key) {
        sp(c).edit().putString("autoTestDone", key).apply();
    }

    /** Installation for which the first self-check is done ("versionCode|install time"). */
    static String diagDone(Context c) {
        return sp(c).getString("diagDone", "");
    }

    static void setDiagDone(Context c, String key) {
        sp(c).edit().putString("diagDone", key).apply();
    }

    /** Time of the last self-check (ms). */
    static long diagAt(Context c) {
        return sp(c).getLong("diagAt", 0);
    }

    static void setDiagAt(Context c, long ms) {
        sp(c).edit().putLong("diagAt", ms).apply();
    }

    /** What the self-check found (see {@link EnergyProfile}): "key=value;…". */
    static String profile(Context c) {
        return sp(c).getString("profile", "");
    }

    static void setProfile(Context c, String v) {
        sp(c).edit().putString("profile", v).apply();
    }

    // ---- diagnostics ---------------------------------------------------------------------------------------------

    private static final ArrayDeque<String> EVENTS = new ArrayDeque<>();
    private static String lastState = "";

    public static synchronized void event(Context c, String what) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + what;
        Log.i(TAG, what);
        EVENTS.addLast(line);
        while (EVENTS.size() > 300) EVENTS.removeFirst();
    }

    /** State read from the car (kept for the log). */
    static synchronized void diag(String state) {
        lastState = state;
    }

    /** Section of the launcher log (Diag.buildLog). */
    public static synchronized String text(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("built-in energy screen · launcher ").append(appVersion(c)).append(" · software ")
                .append(software().isEmpty() ? "?" : software()).append('\n');
        EnergyReader r = EnergyReader.peek();
        sb.append("data: ").append(r == null ? "reader not started" : r.backendName()).append('\n');
        sb.append("original Energy app: ").append(EnergyGuard.originalLine(c)).append('\n');
        sb.append("replacement: ").append(replace(c) ? "on" : "off").append(bypassed(c) ? " (paused: original opened on purpose)" : "")
                .append(" · accessibility (shared with the climate screen): ")
                .append(com.mg4.launcher.climate.ClimateGuard.enabledState(c)).append('\n');
        sb.append("check: ").append(verifyResult(c).isEmpty() ? "never run" : verifyResult(c)).append('\n');
        sb.append(EnergyCheck.checksLine(c)).append('\n');
        sb.append("self-check: ").append(diagAt(c) == 0 ? "never run"
                : new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(new Date(diagAt(c)))).append('\n');
        sb.append("profile: ").append(EnergyProfile.line(c)).append('\n');
        sb.append("state read: ").append(lastState.isEmpty() ? "-" : lastState).append('\n');
        sb.append("events:\n");
        for (String e : EVENTS) sb.append(e).append('\n');
        return sb.toString();
    }
}
