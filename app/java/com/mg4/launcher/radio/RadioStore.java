package com.mg4.launcher.radio;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * Settings of the built-in radio screen (device-protected storage: readable before unlock, like the climate screen)
 * and its events, appended to the launcher log ("Save log"). No personal data in the events: only package names,
 * bands, frequencies and station names.
 */
public final class RadioStore {
    private static final String TAG = "MG4Radio";

    private RadioStore() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().createDeviceProtectedStorageContext()
                .getSharedPreferences("mg4radio", Context.MODE_PRIVATE);
    }

    // ---- replacement of the original radio app ------------------------------------------------------------------

    /** Open the radio screen instead of the original radio app when the system opens it (after the check). On by default. */
    public static boolean replace(Context c) {
        return sp(c).getBoolean("replace", true);
    }

    static void setReplace(Context c, boolean on) {
        sp(c).edit().putBoolean("replace", on).apply();
    }

    /** Versions of the original radio app checked on this car (check passed). */
    static boolean isVerified(Context c, String version) {
        return version != null && ("|" + sp(c).getString("verifiedVersions", "") + "|").contains("|" + version.replace('|', '/') + "|");
    }

    static void addVerified(Context c, String version) {
        if (version == null || version.isEmpty() || isVerified(c, version)) return;
        String k = version.replace('|', '/');
        String old = sp(c).getString("verifiedVersions", "");
        sp(c).edit().putString("verifiedVersions", old.isEmpty() ? k : old + "|" + k).apply();
    }

    /** Last check result (text for the settings and the log). */
    static String verifyResult(Context c) {
        return sp(c).getString("verifyResult", "");
    }

    static void setVerifyResult(Context c, String s) {
        sp(c).edit().putString("verifyResult", s == null ? "" : s).putLong("verifyAt", System.currentTimeMillis()).apply();
    }

    /** Failed automatic checks for this version (at most 3, then only by hand). */
    static int verifyTries(Context c, String version) {
        return sp(c).getInt("verifyTries:" + version, 0);
    }

    static void setVerifyTries(Context c, String version, int n) {
        sp(c).edit().putInt("verifyTries:" + version, n).apply();
    }

    /** For a while the original app is not covered (opened on purpose). */
    static void bypass(Context c, long ms) {
        sp(c).edit().putLong("bypassUntil", System.currentTimeMillis() + ms).apply();
    }

    static boolean bypassed(Context c) {
        return System.currentTimeMillis() < sp(c).getLong("bypassUntil", 0);
    }

    // ---- screen ---------------------------------------------------------------------------------------------------

    /** Filter of the list on the right: 0 favourites, 1 FM, 2 DAB. */
    static int listFilter(Context c) {
        return sp(c).getInt("listFilter", 0);
    }

    static void setListFilter(Context c, int f) {
        sp(c).edit().putInt("listFilter", f).apply();
    }

    // ---- events -----------------------------------------------------------------------------------------------------

    private static final ArrayDeque<String> EVENTS = new ArrayDeque<>();

    public static void event(Context c, String what) {
        synchronized (RadioStore.class) {
            EVENTS.addLast(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + what);
            while (EVENTS.size() > 300) EVENTS.removeFirst();
        }
        Log.i(TAG, what);
    }

    /** Section of the launcher log: state, checks and recent events of the radio screen. */
    public static String text(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("original radio app: ").append(RadioGuard.originalLine(c)).append('\n');
        sb.append("replacement: ").append(replace(c) ? "on" : "off").append(bypassed(c) ? " (paused: original opened on purpose)" : "")
                .append(" · accessibility (shared with the climate screen): ")
                .append(com.mg4.launcher.climate.ClimateGuard.enabledState(c)).append('\n');
        sb.append("check: ").append(verifyResult(c).isEmpty() ? "never done" : verifyResult(c)).append('\n');
        sb.append("closing: ").append(RadioReturn.last()).append('\n');
        sb.append("old MG4 Radio app: ").append(OldRadioApp.state()).append('\n');
        sb.append("\n-- checks --\n").append(RadioGuard.checks(c));
        synchronized (RadioStore.class) {
            sb.append("\n-- events --\n");
            for (String e : EVENTS) sb.append(e).append('\n');
        }
        return sb.toString();
    }
}
