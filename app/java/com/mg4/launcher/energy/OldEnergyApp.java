package com.mg4.launcher.energy;

import android.content.Context;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.OldApps;

/**
 * The separate MG4 Energia app (com.mg4.energia) is no longer needed: its screen is built into the launcher. If it is
 * still installed it would replace the original Energy app at the same time as the launcher, so it is uninstalled
 * silently ({@link OldApps}). Its settings are not carried over: the verified Energy app versions and the profile of
 * the car are measured again by the self-check. Its charging log stays in its own data and is lost.
 */
public final class OldEnergyApp {
    public static final String PKG = "com.mg4.energia";
    private static final String ACTION = "com.mg4.launcher.energy.OLD_APP_REMOVED";
    private static volatile boolean tried;

    private OldEnergyApp() {
    }

    static boolean installed(Context c) {
        return OldApps.installed(c, PKG);
    }

    /** Uninstalls MG4 Energia if it is installed (once per launcher process). Any thread. */
    public static void removeIfInstalled(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (tried || !installed(app)) {
            if (!tried) Diag.put("energy.oldApp", "not installed");
            return;
        }
        tried = true;
        OldApps.uninstall(app, PKG, "MG4 Energia", ACTION, (c, line) -> {
            Diag.put("energy.oldApp", line);
            EnergyStore.event(c, line);
        });
    }
}
