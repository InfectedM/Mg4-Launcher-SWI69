package com.mg4.launcher.energy;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;

import com.mg4.launcher.svc.Diag;

/**
 * The separate MG4 Energia app (com.mg4.energia) is no longer needed: its screen is built into the launcher. If it is
 * still installed it would replace the original Energy app at the same time as the launcher, so it is uninstalled
 * silently (DELETE_PACKAGES, platform signature). Its settings are not carried over: the verified Energy app versions
 * and the profile of the car are measured again by the self-check. Its charging log stays in its own data and is lost.
 */
public final class OldEnergyApp {
    public static final String PKG = "com.mg4.energia";
    private static final String ACTION = "com.mg4.launcher.energy.OLD_APP_REMOVED";
    private static volatile boolean tried;

    private OldEnergyApp() {
    }

    static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Uninstalls MG4 Energia if it is installed (once per launcher process). Any thread. */
    public static void removeIfInstalled(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (tried || !installed(app)) {
            if (!tried) Diag.put("energy.oldApp", "not installed");
            return;
        }
        tried = true;
        try {
            app.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    try {
                        app.unregisterReceiver(this);
                    } catch (Exception ignored) {
                    }
                    int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                    String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    String line = st == PackageInstaller.STATUS_SUCCESS ? "MG4 Energia uninstalled (built into the launcher)"
                            : "MG4 Energia not uninstalled (" + (msg == null ? "code " + st : msg) + ")";
                    Diag.put("energy.oldApp", line);
                    EnergyStore.event(app, line);
                }
            }, new IntentFilter(ACTION));
            PendingIntent pi = PendingIntent.getBroadcast(app, 0, new Intent(ACTION).setPackage(app.getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            app.getPackageManager().getPackageInstaller().uninstall(PKG, pi.getIntentSender());
            Diag.put("energy.oldApp", "MG4 Energia installed: uninstalling");
        } catch (Throwable e) {
            Diag.put("energy.oldApp", "MG4 Energia installed, uninstall failed: " + e);
        }
    }
}
