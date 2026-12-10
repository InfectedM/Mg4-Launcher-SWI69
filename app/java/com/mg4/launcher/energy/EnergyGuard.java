package com.mg4.launcher.energy;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import com.mg4.launcher.apps.MgApps;
import com.mg4.launcher.svc.StartGuard;

import java.util.ArrayDeque;

/**
 * Replacement of the original SWI69 Energy app (com.saicmotor.saicev / MainActivity, which also opens by itself on a
 * BMS signal) by the built-in energy screen (from MG4 Energia, Guardiano). There is no accessibility service of its
 * own: the climate screen's service ({@link com.mg4.launcher.climate.ClimateGuard}) passes every window change here,
 * so the launcher keeps a single accessibility service for both original apps. Only window changes, no screen content.
 * <p>
 * Safeguards: only with the version of the original verified on this car (read-only self-check passed), switch in the
 * energy settings, pause when the original is opened on purpose, anti-loop (more than 3 in 30 s → 2-minute pause).
 * If the built-in screen fails, the original stays usable.
 */
public final class EnergyGuard {
    static final String ORIG_PKG = MgApps.ENERGY_PKG, ORIG_CLS = MgApps.ENERGY_CLS;
    /** Versions studied (firmware APKs): information for the logs only, the replacement needs the check on the car. */
    private static final String[] STUDIED = {"1.0.0_EH32_SOP_2502201112", "0.9.0_EH32_MCE24_SOP_20240227_2502201115"};

    private static final long LOOP_WINDOW_MS = 30_000, LOOP_PAUSE_MS = 2 * 60_000L, DUP_MS = 1500, GAP_MS = 4000;
    private static final int LOOP_MAX = 3;
    private static final ArrayDeque<Long> seen = new ArrayDeque<>();
    private static long lastReplaceAt = -60_000, pausedUntil = -1;

    private EnergyGuard() {
    }

    static boolean hasOriginal(Context c) {
        try {
            c.getPackageManager().getActivityInfo(new ComponentName(ORIG_PKG, ORIG_CLS), 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    static String originalVersion(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(ORIG_PKG, 0).versionName;
            return v == null || v.isEmpty() ? "no name" : v;
        } catch (Exception e) {
            return "absent";
        }
    }

    public static boolean verified(Context c) {
        return EnergyStore.isVerified(c, originalVersion(c));
    }

    public static String originalLine(Context c) {
        String v = originalVersion(c);
        boolean studied = false;
        for (String s : STUDIED) if (s.equals(v)) studied = true;
        return ORIG_PKG + " " + v + (hasOriginal(c) ? "" : " (screen missing)") + (studied ? " · studied" : " · not studied")
                + (verified(c) ? " · verified on this car" : " · not verified: no replacement");
    }

    /** Opens the original Energy app and does not cover it for 2 minutes. */
    static boolean openOriginal(Context c) {
        try {
            EnergyStore.bypass(c, 2 * 60_000L);
            c.startActivity(new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(ORIG_PKG, ORIG_CLS))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            EnergyStore.event(c, "original Energy app opened from the settings");
            return true;
        } catch (Throwable e) {
            EnergyStore.event(c, "original Energy app not opened: " + e);
            return false;
        }
    }

    /**
     * The accessibility service connected: the reading starts in the background (charging log and consumption
     * history also with the screen closed), only once the Android user is unlocked (private files).
     */
    public static void onServiceConnected(Context c) {
        try {
            EnergyStore.event(c, "accessibility service connected · original " + originalLine(c));
            if (StartGuard.unlocked(c)) EnergyReader.get(c).start();
        } catch (Throwable e) {
            EnergyStore.event(c, "background reading not started: " + e);
        }
    }

    /** Window change seen by the accessibility service (main thread). */
    public static void onWindow(Context svc, CharSequence pkg, CharSequence cls) {
        try {
            handle(svc, pkg, cls);
        } catch (Throwable t) {
            EnergyStore.event(svc, "replacement failed: " + t);
        }
    }

    private static void handle(Context svc, CharSequence pkg, CharSequence cls) {
        if (pkg == null || !ORIG_PKG.contentEquals(pkg)) return;
        if (cls == null || !ORIG_CLS.contentEquals(cls)) return;   // only the Energy screen
        // before the Android user is unlocked the launcher settings cannot be read: the original is left alone
        if (!StartGuard.unlocked(svc)) {
            EnergyStore.event(svc, "original Energy app left (user not unlocked yet)");
            return;
        }
        if (!EnergyStore.replace(svc)) {
            EnergyStore.event(svc, "original Energy app left (replacement off)");
            return;
        }
        if (EnergyStore.bypassed(svc)) {
            EnergyStore.event(svc, "original Energy app left (opened on purpose)");
            return;
        }
        if (!verified(svc)) {
            EnergyStore.event(svc, "original Energy app " + originalVersion(svc) + " not verified: no replacement");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (pausedUntil > now) {
            EnergyStore.event(svc, "original Energy app left (anti-loop pause)");
            return;
        }
        if (now - lastReplaceAt < DUP_MS) return;   // same event received twice
        if (now - lastReplaceAt < GAP_MS) {
            EnergyStore.event(svc, "original Energy app opened again right after the replacement: left");
            return;
        }
        seen.addLast(now);
        while (!seen.isEmpty() && now - seen.peekFirst() > LOOP_WINDOW_MS) seen.removeFirst();
        if (seen.size() > LOOP_MAX) {
            pausedUntil = now + LOOP_PAUSE_MS;
            seen.clear();
            EnergyStore.event(svc, "replacement paused for 2 minutes (the original Energy app opened again too many times)");
            return;
        }
        lastReplaceAt = now;
        svc.startActivity(new Intent(svc, EnergyActivity.class)
                .putExtra(EnergyActivity.EXTRA_FROM_ORIGINAL, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        EnergyStore.event(svc, "original Energy app replaced");
    }
}
