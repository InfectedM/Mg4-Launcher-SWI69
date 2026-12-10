package com.mg4.launcher.energy;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

import java.util.List;

/**
 * Closing of the built-in energy screen (from MG4 Energia, Ritorno): the X and the back key bring back the app it was
 * opened from, usually the launcher home. Never the HOME intent.
 * <ol>
 *   <li>the task of the app that opened the screen (caller or app in front before), if it still exists;</li>
 *   <li>otherwise the most recent task that is neither the energy screen nor the original Energy app (which is right
 *       below when the screen replaced it: it must not show again);</li>
 *   <li>if nothing is found: our task goes to the back (moveTaskToBack).</li>
 * </ol>
 * REAL_GET_TASKS and REORDER_TASKS are needed (platform signature); without them it is a plain close. Only package
 * names in the logs.
 */
final class EnergyReturn {
    private static volatile String from = "-", via = "-";
    private static volatile String last = "no closing since start";

    private EnergyReturn() {
    }

    static String last() {
        return last;
    }

    /** On opening (onCreate and onNewIntent): who opened us. */
    static void onOpen(Activity a, Intent i, boolean fromOriginal) {
        String caller = null;
        try {
            Uri ref = a.getReferrer();
            if (ref != null && "android-app".equals(ref.getScheme())) caller = ref.getHost();
        } catch (Throwable ignored) {
        }
        String orig = EnergyGuard.ORIG_PKG;
        if (caller != null && caller.equals(orig)) caller = null;
        // put in place of the original by ClimateGuard: the referrer is our own package (the service), not the app
        // that was in front, so it must not send the closing back to the launcher home
        if (fromOriginal) caller = null;
        // opened by a launcher button: the launcher is the caller (same package), back to the home task
        if (caller != null) {
            from = caller;
            via = "caller";
            return;
        }
        String[] other = new String[1];
        otherTask(a, orig, other);
        from = other[0] != null ? other[0] : "-";
        via = fromOriginal ? "instead of the original" : "app in front before";
    }

    /** The two permissions needed to go back to the previous app (granted with the platform signature). */
    static boolean full(Context c) {
        return c.checkSelfPermission("android.permission.REAL_GET_TASKS") == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission("android.permission.REORDER_TASKS") == PackageManager.PERMISSION_GRANTED;
    }

    /** Closing: brings back the previous app; the activity calls finish() afterwards. Returns the line for the log. */
    static String back(Activity a, String how) {
        String opened = from, openedVia = via;
        String orig = EnergyGuard.ORIG_PKG;
        String result = null, note = null;
        if (!"-".equals(opened)) {
            int task = taskOf(a, opened, orig);
            if (task >= 0 && toFront(a, task)) result = opened + " in front (task " + task + ")";
            else note = task < 0 ? "task of " + opened + " not found" : "not brought to front";
        }
        if (result == null) {
            String[] other = new String[1];
            int task = otherTask(a, orig, other);
            if (task >= 0 && toFront(a, task)) result = other[0] + " in front (most recent task, " + task + ")";
        }
        if (result == null) {
            boolean moved;
            try {
                moved = a.moveTaskToBack(true);
            } catch (Throwable e) {
                moved = false;
            }
            result = moved ? "previous app (moveTaskToBack + finish)" : "previous app (finish only)";
        }
        String line = "closing: " + how + " · opened from " + opened + " (" + openedVia + ") · back to " + result
                + (note != null ? " · " + note : "");
        last = line;
        from = "-";
        via = "-";
        return line;
    }

    private static boolean toFront(Context c, int task) {
        try {
            ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).moveTaskToFront(task, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static List<ActivityManager.RunningTaskInfo> tasks(Context c) {
        try {
            return ((ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE)).getRunningTasks(30);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Task of the given app; not the one with the original Energy app on top (it would show again). */
    private static int taskOf(Activity a, String pkg, String orig) {
        List<ActivityManager.RunningTaskInfo> list = tasks(a);
        if (list == null) return -1;
        int mine = a.getTaskId();
        for (ActivityManager.RunningTaskInfo t : list) {
            if (t.id == mine || t.topActivity == null) continue;
            if (orig.equals(t.topActivity.getPackageName())) continue;
            if (pkg.equals(t.topActivity.getPackageName())
                    || (t.baseActivity != null && pkg.equals(t.baseActivity.getPackageName()))) return t.id;
        }
        return -1;
    }

    /** Most recent task that is neither ours nor the original Energy app's. */
    private static int otherTask(Activity a, String orig, String[] pkgOut) {
        List<ActivityManager.RunningTaskInfo> list = tasks(a);
        if (list == null) return -1;
        int mine = a.getTaskId();
        for (ActivityManager.RunningTaskInfo t : list) {
            if (t.id == mine || t.topActivity == null) continue;
            String p = t.topActivity.getPackageName();
            String base = t.baseActivity != null ? t.baseActivity.getPackageName() : p;
            if (p.equals(orig) || base.equals(orig)) continue;
            pkgOut[0] = p;
            return t.id;
        }
        return -1;
    }
}
