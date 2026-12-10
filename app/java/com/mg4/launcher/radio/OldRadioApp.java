package com.mg4.launcher.radio;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.provider.Settings;

import com.mg4.launcher.svc.Diag;

/**
 * The separate MG4 Radio app (com.mg4.radio) is no longer needed: its screen is built into the launcher. If it were
 * still installed it would cover the original radio app at the same time as the launcher, so it is uninstalled silently
 * (DELETE_PACKAGES, platform signature), as {@link com.mg4.launcher.climate.OldClimateApp} does for MG4 Clima. Its
 * favourites and DAB list in the shared MG4 folder are imported once by the launcher; its verified radio versions are
 * checked again by {@link RadioCheck}. Its "mg4_radio_attiva" key is set to "0" (original) first.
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
        try {
            c.getPackageManager().getPackageInfo(PKG, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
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
                    note(app, st == PackageInstaller.STATUS_SUCCESS ? "MG4 Radio uninstalled (built into the launcher)"
                            : "MG4 Radio not uninstalled (" + (msg == null ? "code " + st : msg) + ")");
                }
            }, new IntentFilter(ACTION));
            PendingIntent pi = PendingIntent.getBroadcast(app, 1, new Intent(ACTION).setPackage(app.getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT);
            app.getPackageManager().getPackageInstaller().uninstall(PKG, pi.getIntentSender());
            note(app, "MG4 Radio installed: uninstalling");
        } catch (Throwable e) {
            note(app, "MG4 Radio installed, uninstall failed: " + e);
        }
    }
}
