package com.mg4.launcher.radio;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.apps.MgApps;
import com.mg4.launcher.svc.MediaClient;

import java.util.ArrayDeque;

/**
 * Replacement of the original radio app (com.saicmotor.radio, RadioMainActivity) by the built-in radio screen (from
 * MG4 Radio's Guardiano). It is not a separate accessibility service: the launcher's climate service
 * ({@link com.mg4.launcher.climate.ClimateGuard}) passes every window change here, so a single service replaces both
 * original apps. Only window change events, no screen content.
 * <p>
 * On the SWI69 the radio service lives inside the original radio app: the app is never disabled, only covered.
 * Safeguards: only for a radio app version whose interface is known ("A9_Radio_…") and that passed the check on this
 * car ({@link RadioCheck}); switch in the radio screen settings; 2-minute pause when the original is opened on purpose;
 * anti-loop (more than 3 replacements in 30 s → 2-minute pause); dialogs and popups of the radio app are not touched.
 * If the radio screen crashes, the original stays usable.
 */
public final class RadioGuard {
    static final String ORIG_PKG = MgApps.RADIO_PKG, ORIG_CLS = MgApps.RADIO_CLS;
    /** MG4 Voice: while it is in use no check runs. */
    private static final String VOICE = "com.mg4.voice";

    private static final long LOOP_WINDOW_MS = 30_000, LOOP_PAUSE_MS = 2 * 60_000L, DUP_MS = 1500, GAP_MS = 4000;
    private static final int LOOP_MAX = 3;
    private static final ArrayDeque<Long> seen = new ArrayDeque<>();
    private static long lastReplaceAt = -60_000, pausedUntil = -1;

    /** Last MG4 Voice window seen (uptime ms). */
    static volatile long voiceSeenAt = -600_000;
    /** Last app in front that is neither the radio screen nor the original radio app (to go back there on closing). */
    static volatile String lastOther = "";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile Context service;

    private RadioGuard() {
    }

    // ---- original radio app ---------------------------------------------------------------------------------------

    static String originalVersion(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(ORIG_PKG, 0).versionName;
            return v == null || v.isEmpty() ? "unnamed" : v;
        } catch (Throwable e) {
            return "absent";
        }
    }

    static boolean hasOriginal(Context c) {
        try {
            c.getPackageManager().getActivityInfo(new ComponentName(ORIG_PKG, ORIG_CLS), 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Radio app with the IRadioManager interface the launcher uses (SWI69 R45 family, "A9_Radio_…"). */
    static boolean versionKnown(Context c) {
        return originalVersion(c).startsWith("A9_Radio_");
    }

    /** Check passed on this car for the installed version of the radio app. */
    static boolean verified(Context c) {
        return versionKnown(c) && RadioStore.isVerified(c, originalVersion(c));
    }

    /** The replacement is active now (switch on, check passed, original screen present). */
    static boolean active(Context c) {
        return RadioStore.replace(c) && verified(c) && hasOriginal(c);
    }

    static String originalLine(Context c) {
        return ORIG_PKG + " " + originalVersion(c) + (hasOriginal(c) ? "" : " (screen absent)")
                + (verified(c) ? " · checked on this car" : versionKnown(c) ? " · not checked yet" : " · unknown version: no replacement");
    }

    /** Opens the original radio app and does not cover it for 2 minutes. */
    static boolean openOriginal(Context c) {
        try {
            RadioStore.bypass(c, 2 * 60_000L);
            c.startActivity(new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(ORIG_PKG, ORIG_CLS))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            RadioStore.event(c, "original radio app opened on purpose (2 minutes without replacement)");
            return true;
        } catch (Throwable e) {
            RadioStore.event(c, "original radio app not opened: " + e.getClass().getSimpleName());
            return false;
        }
    }

    // ---- from the accessibility service ------------------------------------------------------------------------------

    /** The service is connected: periodic automatic check (every minute). */
    public static void attach(AccessibilityService svc) {
        service = svc.getApplicationContext();
        main.removeCallbacks(every);
        main.postDelayed(every, 60_000);
        RadioStore.event(svc, "accessibility service connected · " + originalLine(svc));
    }

    public static void detach() {
        main.removeCallbacks(every);
        service = null;
    }

    private static final Runnable every = new Runnable() {
        @Override
        public void run() {
            Context c = service;
            if (c == null) return;
            try {
                RadioCheck.maybeAuto(c);
            } catch (Throwable t) {
                RadioStore.event(c, "automatic check: " + t);
            }
            main.postDelayed(this, 60_000);
        }
    };

    /**
     * Window change (main thread): the app in front is pkg/cls. ownScreen = the window is the radio screen itself.
     * When the main screen of the original radio app comes to the front, the radio screen opens over it.
     */
    public static void onWindow(AccessibilityService svc, String pkg, String cls, boolean ownScreen) {
        if (pkg == null) return;
        if (VOICE.equals(pkg)) {
            voiceSeenAt = SystemClock.uptimeMillis();
            return;
        }
        if (!ownScreen && !ORIG_PKG.equals(pkg)) lastOther = pkg;
        if (!ORIG_PKG.equals(pkg) || !ORIG_CLS.equals(cls)) return;   // only the main screen of the radio app
        // before the user is unlocked the launcher settings (credential storage) cannot be read: the original is left
        if (!com.mg4.launcher.svc.StartGuard.unlocked(svc)) {
            RadioStore.event(svc, "original radio app left (user not unlocked yet)");
            return;
        }
        if (!RadioStore.replace(svc)) {
            RadioStore.event(svc, "original radio app left (replacement off)");
            return;
        }
        if (RadioStore.bypassed(svc)) {
            RadioStore.event(svc, "original radio app left (opened on purpose)");
            return;
        }
        if (!verified(svc)) {
            RadioStore.event(svc, "original radio app left: " + (versionKnown(svc) ? "check not passed yet" : "unknown version")
                    + " (" + originalVersion(svc) + ")");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (pausedUntil > now) {
            RadioStore.event(svc, "original radio app left (anti-loop pause)");
            return;
        }
        if (now - lastReplaceAt < DUP_MS) return;   // the same opening often arrives twice
        if (now - lastReplaceAt < GAP_MS) {
            RadioStore.event(svc, "original radio app opened again " + (now - lastReplaceAt) + " ms after the replacement: left");
            return;
        }
        seen.addLast(now);
        while (!seen.isEmpty() && now - seen.peekFirst() > LOOP_WINDOW_MS) seen.removeFirst();
        if (seen.size() > LOOP_MAX) {
            pausedUntil = now + LOOP_PAUSE_MS;
            seen.clear();
            RadioStore.event(svc, "replacement paused for 2 minutes (the original radio app opened again too many times)");
            return;
        }
        try {
            lastReplaceAt = now;
            svc.startActivity(new Intent(svc, RadioActivity.class)
                    .putExtra(RadioActivity.EXTRA_FROM_ORIGINAL, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            RadioStore.event(svc, "original radio app replaced");
        } catch (Throwable t) {
            RadioStore.event(svc, "replacement failed: " + t.getClass().getSimpleName());
        }
    }

    // ---- checks (function check and log) ------------------------------------------------------------------------------

    static final String YES = "✓", NO = "✗", WAIT = "…";

    /** Short line for the launcher function check (Radio key item). */
    public static String checkLine(Context c) {
        String rep = !hasOriginal(c) ? "original radio screen not found"
                : !versionKnown(c) ? "radio app " + originalVersion(c) + " unknown: the original is not replaced"
                : !RadioStore.replace(c) ? "replacement of the original switched off"
                : verified(c) ? "replaces the original radio app (checked on this car)"
                : "replacement waiting for the check (" + (RadioStore.verifyResult(c).isEmpty() ? "not done yet" : RadioStore.verifyResult(c)) + ")";
        return rep + " · accessibility " + com.mg4.launcher.climate.ClimateGuard.enabledState(c);
    }

    /** Checks of the radio screen (from MG4 Radio's Controlli), read from values already known. */
    static String checks(Context c) {
        StringBuilder sb = new StringBuilder();
        MediaClient m = MediaClient.current();
        sb.append("radio.service: ").append(m == null ? WAIT + " launcher media client not started"
                : m.radioLinked() ? YES + " connected" : WAIT + " not connected yet").append('\n');
        sb.append("radio.version: ").append(versionKnown(c) ? YES + " known " : NO + " unknown ").append(originalVersion(c)).append('\n');
        if (m != null) {
            MediaClient.State s = m.last();
            sb.append("radio.lists: favourites ").append(s.favorites.size()).append('\n');
        }
        boolean active = active(c);
        sb.append("replacement: ").append(!hasOriginal(c) ? NO + " original screen not found"
                : !versionKnown(c) ? NO + " unknown version: the original stays"
                : !RadioStore.replace(c) ? YES + " switched off by hand: the original stays"
                : active ? YES + " active (check passed)" : WAIT + " waiting for the check").append('\n');
        sb.append("accessibility: ").append(com.mg4.launcher.climate.ClimateGuard.enabledState(c)).append('\n');
        sb.append("closing: ").append(RadioReturn.full(c) ? YES + " back to the previous app" : NO + " task permissions missing: plain closing").append('\n');
        sb.append("check.stopped: ").append(RadioCheck.stopLine()).append('\n');
        return sb.toString();
    }
}
