package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;

/**
 * The separate MG4 apps whose screens are now built into the launcher (MG4 Clima, MG4 Radio, MG4 Energia) are removed
 * at start: each would replace its original SAIC app at the same time as the launcher. One silent uninstall routine
 * (DELETE_PACKAGES, platform signature) shared by {@link com.mg4.launcher.climate.OldClimateApp},
 * {@link com.mg4.launcher.radio.OldRadioApp} and {@link com.mg4.launcher.energy.OldEnergyApp}.
 */
public final class OldApps {
    /** Receives each status line (uninstalling / result / failure), for the diagnostics of each screen. */
    public interface Log {
        void line(Context c, String line);
    }

    private OldApps() {
    }

    /** Removes every separate app that is built in now (once per launcher process each). Any thread. */
    public static void removeAll(Context ctx) {
        com.mg4.launcher.climate.OldClimateApp.removeIfInstalled(ctx);
        com.mg4.launcher.radio.OldRadioApp.removeIfInstalled(ctx);
        com.mg4.launcher.energy.OldEnergyApp.removeIfInstalled(ctx);
    }

    public static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Uninstalls {@code pkg} silently. {@code name} is the app name in the log lines, {@code action} a broadcast action
     * of ours (one per app) that carries the result.
     */
    public static void uninstall(Context ctx, String pkg, String name, String action, Log log) {
        Context app = ctx.getApplicationContext();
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
                    log.line(app, st == PackageInstaller.STATUS_SUCCESS ? name + " uninstalled (built into the launcher)"
                            : name + " not uninstalled (" + (msg == null ? "code " + st : msg) + ")");
                }
            }, new IntentFilter(action));
            PendingIntent pi = PendingIntent.getBroadcast(app, action.hashCode(),
                    new Intent(action).setPackage(app.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
            app.getPackageManager().getPackageInstaller().uninstall(pkg, pi.getIntentSender());
            log.line(app, name + " installed: uninstalling");
        } catch (Throwable e) {
            log.line(app, name + " installed, uninstall failed: " + e);
        }
    }
}
