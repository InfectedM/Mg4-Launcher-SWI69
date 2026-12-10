package com.mg4.launcher.climate;

import android.content.Context;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.OldApps;

/**
 * The separate MG4 Clima app (com.mg4.clima) is no longer needed: its screen is built into the launcher. If it is still
 * installed it would replace the original climate app at the same time as the launcher, so it is uninstalled silently
 * ({@link OldApps}). Its settings are not carried over: the verified climate app versions and the measured temperature
 * range are measured again by the check.
 */
public final class OldClimateApp {
    public static final String PKG = "com.mg4.clima";
    private static final String ACTION = "com.mg4.launcher.climate.OLD_APP_REMOVED";
    private static volatile boolean tried;

    private OldClimateApp() {
    }

    static boolean installed(Context c) {
        return OldApps.installed(c, PKG);
    }

    /** Uninstalls MG4 Clima if it is installed (once per launcher process). Any thread. */
    public static void removeIfInstalled(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (tried || !installed(app)) {
            if (!tried) Diag.put("climate.oldApp", "not installed");
            return;
        }
        tried = true;
        OldApps.uninstall(app, PKG, "MG4 Clima", ACTION, (c, line) -> {
            Diag.put("climate.oldApp", line);
            ClimateStore.event(c, line);
        });
    }
}
