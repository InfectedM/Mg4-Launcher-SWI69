package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;

/**
 * The launcher's Radio key (home buttons, radio source, app list) opens the built-in radio screen
 * ({@link com.mg4.launcher.radio.RadioActivity}, from MG4 Radio). If it cannot be opened, the original radio app opens
 * as before. The replacement of the original app when the system opens it (hardware key, other entry points) is
 * separate: {@link com.mg4.launcher.radio.RadioGuard}, switch in the radio screen settings. Log media.radioApp.
 */
public final class RadioApp {
    /** SWI69 R45: original radio app (UI and service in the same app). */
    public static final String ORIG_PKG = com.mg4.launcher.apps.MgApps.RADIO_PKG;
    public static final String ORIG_CLS = com.mg4.launcher.apps.MgApps.RADIO_CLS;

    private RadioApp() {}

    /** Is it the original radio app (the one the Radio key used to open)? */
    public static boolean isOriginal(String pkg, String cls) {
        return ORIG_PKG.equals(pkg) && (cls == null || cls.isEmpty() || ORIG_CLS.equals(cls));
    }

    /**
     * Opens the built-in radio screen; if that fails, runs original (which opens the original app as before).
     * @return true if the built-in screen was opened
     */
    public static boolean open(Context ctx, Runnable original) {
        String why;
        if (!StartGuard.unlocked(ctx)) {
            why = "user not unlocked yet";
        } else {
            try {
                ctx.startActivity(new Intent(ctx, com.mg4.launcher.radio.RadioActivity.class)
                        .putExtra(com.mg4.launcher.radio.RadioActivity.EXTRA_FROM_LAUNCHER, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Diag.put("media.radioApp", "built-in radio screen");
                return true;
            } catch (Throwable e) {
                why = "built-in radio screen not opened (" + e.getClass().getSimpleName() + ")";
            }
        }
        Diag.put("media.radioApp", "original (" + why + ")");
        original.run();
        return false;
    }

    /** Text for the Function check; [0] = 1 built-in screen, -1 original radio app absent. */
    public static Object[] check(Context c) {
        boolean orig;
        try {
            c.getPackageManager().getPackageInfo(ORIG_PKG, 0);
            orig = true;
        } catch (Exception e) {
            orig = false;
        }
        String line = "the Radio key opens the built-in radio screen · " + com.mg4.launcher.radio.RadioGuard.checkLine(c);
        return new Object[]{orig ? 1 : -1, orig ? line : "original radio app not installed · " + line};
    }
}
