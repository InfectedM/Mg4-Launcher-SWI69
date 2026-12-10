package com.mg4.launcher.radio;

import android.content.Context;
import android.provider.Settings;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.OldApps;

/**
 * The separate MG4 Radio app (com.mg4.radio) is no longer needed: its screen is built into the launcher. If it were
 * still installed it would cover the original radio app at the same time as the launcher, so it is uninstalled silently
 * ({@link OldApps}), as for MG4 Clima and MG4 Energia. Its favourites and DAB list in the shared MG4 folder are
 * imported once by the launcher; its verified radio versions are checked again by {@link RadioCheck}. Its
 * "mg4_radio_attiva" key is set to "0" (original) first.
 */
public final class OldRadioApp {
    public static final String PKG = "com.mg4.radio";
    /** Settings.Global key written by MG4 Radio ("1" = it replaces the original radio): its name belongs to MG4 Radio. */
    private static final String KEY = "mg4_radio_attiva";
    private static final String ACTION = "com.mg4.launcher.radio.OLD_APP_REMOVED";
    private static volatile boolean tried;
    private static volatile String state = "not checked yet";

    private OldRadioApp() {
    }

    static String state() {
        return state;
    }

    private static boolean installed(Context c) {
        return OldApps.installed(c, PKG);
    }

    private static void note(Context c, String line) {
        state = line;
        Diag.put("radio.oldApp", line);
        RadioStore.event(c, line);
    }

    /** Uninstalls MG4 Radio if it is installed (once per launcher process). Any thread. */
    public static void removeIfInstalled(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (tried || !installed(app)) {
            if (!tried) {
                state = "not installed";
                Diag.put("radio.oldApp", state);
            }
            return;
        }
        tried = true;
        try {
            Settings.Global.putString(app.getContentResolver(), KEY, "0");
        } catch (Throwable ignored) {
        }
        OldApps.uninstall(app, PKG, "MG4 Radio", ACTION, OldRadioApp::note);
    }
}
