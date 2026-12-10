package com.mg4.launcher.radio;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;

import java.util.List;

/**
 * Closing the radio screen (X, back key) brings back the app it was opened from, never the original radio app that may
 * be right below it (from MG4 Radio's Ritorno):
 * <ol>
 *   <li>opened from the launcher: the home;</li>
 *   <li>otherwise the task of the app that was in front before (seen by the accessibility service), if it is still there;</li>
 *   <li>otherwise the most recent task that is neither the radio screen nor the original radio app;</li>
 *   <li>if nothing is found: the home.</li>
 * </ol>
 * Needs REAL_GET_TASKS and REORDER_TASKS (platform signature). Only package names in the log.
 */
final class RadioReturn {
    private static volatile String from = "-", via = "-";
    private static volatile String last = "no closing since start-up";

    private RadioReturn() {
    }

    static String last() {
        return last;
    }

    /** On opening (onCreate and onNewIntent): who opened the screen. */
    static void onOpen(Activity a, boolean fromLauncher, boolean fromOriginal) {
        if (fromLauncher) {
            from = a.getPackageName();
            via = "launcher button";
            return;
        }
        String other = RadioGuard.lastOther;
        from = other == null || other.isEmpty() ? "-" : other;
        via = fromOriginal ? "instead of the original" : "app in front before";
    }

    static boolean full(Context c) {
        return c.checkSelfPermission("android.permission.REAL_GET_TASKS") == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission("android.permission.REORDER_TASKS") == PackageManager.PERMISSION_GRANTED;
    }

    /** Closing: brings back the previous app; the activity then calls finish(). Returns the line for the log. */
    static String back(Activity a, String how) {
        String opened = from, openedVia = via;
        String result = null, note = null;
        boolean home = a.getPackageName().equals(opened);
        if (!home && !"-".equals(opened)) {
            int task = taskOf(a, opened);
            if (task >= 0 && toFront(a, task)) result = opened + " in front (task " + task + ")";
            else note = task < 0 ? "task of " + opened + " not found" : "not brought to the front";
        }
        if (result == null && !home) {
            String[] other = new String[1];
            int task = otherTask(a, other);
            if (task >= 0 && toFront(a, task)) result = other[0] + " in front (most recent task, " + task + ")";
        }
        if (result == null) {
            try {
                a.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                result = "home";
            } catch (Throwable e) {
                result = "plain finish (" + e.getClass().getSimpleName() + ")";
            }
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

    /** Task of the given app; not one with the original radio app on top (it would be seen again). */
    private static int taskOf(Activity a, String pkg) {
        List<ActivityManager.RunningTaskInfo> list = tasks(a);
        if (list == null) return -1;
        int mine = a.getTaskId();
        for (ActivityManager.RunningTaskInfo t : list) {
            if (t.id == mine || t.topActivity == null) continue;
            if (RadioGuard.ORIG_PKG.equals(t.topActivity.getPackageName())) continue;
            if (pkg.equals(t.topActivity.getPackageName())
                    || (t.baseActivity != null && pkg.equals(t.baseActivity.getPackageName()))) return t.id;
        }
        return -1;
    }

    /** Most recent task that is neither ours (launcher screens) nor the original radio app. */
    private static int otherTask(Activity a, String[] pkgOut) {
        List<ActivityManager.RunningTaskInfo> list = tasks(a);
        if (list == null) return -1;
        int mine = a.getTaskId();
        for (ActivityManager.RunningTaskInfo t : list) {
            if (t.id == mine || t.topActivity == null) continue;
            String p = t.topActivity.getPackageName();
            String base = t.baseActivity != null ? t.baseActivity.getPackageName() : p;
            if (p.equals(a.getPackageName()) || p.equals(RadioGuard.ORIG_PKG) || base.equals(RadioGuard.ORIG_PKG)) continue;
            pkgOut[0] = p;
            return t.id;
        }
        return -1;
    }
}
