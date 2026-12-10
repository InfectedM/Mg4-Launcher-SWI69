package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * Upstream 0.6.3: the launcher's Radio key opens MG4 Radio (com.mg4.radio) when it is installed, enabled and has its
 * replacement switched on for this car; otherwise the original radio app, as before.
 * <p>
 * MG4 Radio writes Settings.Global "mg4_radio_attiva" = "1" after a successful check with the replacement on, "0" when it
 * is switched off, fails or before uninstalling (same technique as "mg4_car_color"; the key name belongs to MG4 Radio and
 * must not be renamed). The launcher reads it on every open: missing or not "1" = original. If MG4 Radio cannot be
 * opened the original opens. Log media.radioApp. The home radio keeps using the radio service as before.
 */
public final class RadioApp {
    public static final String PKG = "com.mg4.radio";
    public static final String KEY = "mg4_radio_attiva";
    /** SWI69 R45: original radio app (UI and service in the same app). */
    public static final String ORIG_PKG = com.mg4.launcher.apps.MgApps.RADIO_PKG;
    public static final String ORIG_CLS = com.mg4.launcher.apps.MgApps.RADIO_CLS;

    private RadioApp() {}

    /** MG4 Radio intent to open now, or null; why[0] = reason (for the log). */
    static Intent mg4Radio(Context c, String[] why) {
        PackageManager pm = c.getPackageManager();
        ApplicationInfo ai;
        try {
            ai = pm.getApplicationInfo(PKG, 0);
        } catch (PackageManager.NameNotFoundException e) {
            why[0] = "MG4 Radio not installed";
            return null;
        }
        if (!ai.enabled) {
            why[0] = "MG4 Radio disabled";
            return null;
        }
        String v;
        try {
            v = Settings.Global.getString(c.getContentResolver(), KEY);
        } catch (Throwable e) {
            v = null;
        }
        if (!"1".equals(v)) {
            why[0] = "replacement not active (" + KEY + " = " + (v == null ? "absent" : v) + ")";
            return null;
        }
        Intent i = pm.getLaunchIntentForPackage(PKG);
        if (i == null) {
            why[0] = "MG4 Radio has no launch screen";
            return null;
        }
        why[0] = "active";
        return i;
    }

    /** Is it the original radio app (the one the Radio key opens today)? */
    public static boolean isOriginal(String pkg, String cls) {
        return ORIG_PKG.equals(pkg) && (cls == null || cls.isEmpty() || ORIG_CLS.equals(cls));
    }

    /**
     * Opens MG4 Radio if active, otherwise runs original (which opens the original app as before).
     * @return true if MG4 Radio was opened
     */
    public static boolean open(Context ctx, Runnable original) {
        Context c = ctx.getApplicationContext();
        String[] why = {""};
        Intent i = mg4Radio(c, why);
        if (i != null) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Diag.put("media.radioApp", "MG4 Radio");
                return true;
            } catch (Throwable e) {
                why[0] = "opening MG4 Radio failed (" + e.getClass().getSimpleName() + ")";
            }
        }
        Diag.put("media.radioApp", "original (" + why[0] + ")");
        original.run();
        return false;
    }

    /** Text for the Function check; [0] = 1 active, 0 original by choice, -1 not installed. */
    public static Object[] check(Context c) {
        String[] why = {""};
        Intent i = mg4Radio(c, why);
        if (i != null) return new Object[]{1, "the Radio key opens MG4 Radio (" + KEY + " = 1)"};
        boolean installed = !why[0].startsWith("MG4 Radio not installed");
        return new Object[]{installed ? 0 : -1, "the Radio key opens the original app: " + why[0]};
    }
}
