package com.mg4.launcher.ui;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import com.mg4.launcher.svc.Diag;

/**
 * 1.0.0: what the bar's 360 button opens. Choices: automatic (upstream 0.6.8), original 360 (default), the known 360
 * apps and MG4 360 (only if installed), another installed app, hidden. If the car has no 360 camera the default is
 * "hidden".
 */
public final class Cam360 {
    public static final String ORIG_PKG = "com.saicmotor.evs";
    public static final String ORIG_CLS = null;

    public static final int ORIGINAL = 0, MG4 = 1, APP = 2, HIDDEN = 3;

    /** What to do: kind, package and activity to open (cls null = the package's main activity). */
    public static final class Target {
        public final int kind;
        public final String pkg, cls, label;

        Target(int kind, String pkg, String cls, String label) {
            this.kind = kind;
            this.pkg = pkg;
            this.cls = cls;
            this.label = label;
        }
    }

    private static String lastDiag = "";

    /**
     * Upstream 0.6.8: known substitute 360 apps, in the order they appear in the settings. Proper names (not translated).
     * MG4 Vista is preferred by "Automatic" when more than one is installed.
     */
    public static final String VISTA_PKG = "com.mg4.cam360";
    public static final String[][] KNOWN = {
            {"com.drivehub.kamera", "MG4-360-Camera-App"},
            {VISTA_PKG, "MG4 Vista"},
            {"com.mg4mod.view360", "MG4 Camera Mod"},
    };

    private Cam360() {}

    /**
     * Upstream 0.6.8: known 360 apps installed and openable {package, name}, in the order of {@link #KNOWN}; fork: plus
     * MG4 360 (com.mg4.* with "360") if it is not one of them, so the former "MG4 360" choice stays reachable.
     */
    public static java.util.List<String[]> knownInstalled(Context c) {
        java.util.List<String[]> l = new java.util.ArrayList<>();
        for (String[] k : KNOWN) if (installed(c, k[0]) && launchable(c, k[0])) l.add(k);
        String mg4 = mg4Package(c);
        if (mg4 != null) {
            boolean listed = false;
            for (String[] k : l) if (k[0].equals(mg4)) listed = true;
            if (!listed && launchable(c, mg4)) l.add(new String[]{mg4, label(c, mg4)});
        }
        return l;
    }

    /** Upstream 0.6.8: "Automatic": the installed substitute 360 app (MG4 Vista if more than one), null = none (original). */
    public static String autoPackage(Context c) {
        java.util.List<String[]> l = knownInstalled(c);
        if (l.isEmpty()) return null;
        if (l.size() > 1) for (String[] k : l) if (VISTA_PKG.equals(k[0])) return k[0];
        return l.get(0)[0];
    }

    /** True if the original 360 camera app is present (the car has the camera). */
    public static boolean hasOriginal(Context c) {
        return installed(c, ORIG_PKG);
    }

    /** MG4 360 package if installed (com.mg4.* with "360" in the name or label), otherwise null. */
    public static String mg4Package(Context c) {
        PackageManager pm = c.getPackageManager();
        try {
            Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (!pkg.startsWith("com.mg4.") || pkg.equals(c.getPackageName())) continue;
                String label = String.valueOf(ri.loadLabel(pm));
                if (pkg.contains("360") || label.contains("360")) return pkg;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean launchable(Context c, String pkg) {
        try {
            return c.getPackageManager().getLaunchIntentForPackage(pkg) != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static String label(Context c, String pkg) {
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            return pkg;
        }
    }

    /** Effective choice; if the chosen app is gone, fall back to the default (and record it in the diagnostics). */
    public static Target resolve(Context c, Prefs p) {
        String v = p.cam360();
        boolean orig = hasOriginal(c);
        Target t;
        String note = "";
        if (Prefs.CAM_HIDDEN.equals(v)) {
            t = new Target(HIDDEN, null, null, "");
        } else if (Prefs.CAM_AUTO.equals(v)) {
            String pkg = autoPackage(c);
            if (pkg != null) t = new Target(APP, pkg, null, label(c, pkg));
            else {
                t = def(orig);
                note = " (automatic: no substitute 360 app installed, " + (orig ? "original)" : "original missing: hidden)");
            }
        } else if (Prefs.CAM_MG4.equals(v)) {
            String pkg = mg4Package(c);
            if (pkg != null) t = new Target(MG4, pkg, null, label(c, pkg));
            else {
                t = def(orig);
                note = " (MG4 360 not installed: default)";
            }
        } else if (v.startsWith(Prefs.CAM_APP)) {
            String pkg = v.substring(Prefs.CAM_APP.length());
            // 0.4.3: if the chosen app is gone (or cannot be opened) the default button comes back, without crashing
            if (!pkg.isEmpty() && installed(c, pkg) && launchable(c, pkg)) t = new Target(APP, pkg, null, label(c, pkg));
            else {
                t = def(orig);
                note = " (" + (pkg.isEmpty() ? "empty app" : pkg) + " not installed or cannot be opened: default)";
            }
        } else if (Prefs.CAM_ORIGINAL.equals(v)) {
            t = orig ? new Target(ORIGINAL, ORIG_PKG, ORIG_CLS, "") : def(false);
            if (!orig) note = " (original 360 missing: hidden)";
        } else {
            t = def(orig);
        }
        String kind = t.kind == ORIGINAL ? "original 360" : t.kind == MG4 ? "MG4 360 " + t.pkg
                : t.kind == APP ? "app " + t.pkg : "hidden";
        // upstream 1.0.9: the real state of the original (active / OFF), not only "the package is there"; the
        // PackageManager reads go to a worker thread (resolve runs while the bar is built)
        final String head = "choice " + (v.isEmpty() ? "default" : v) + " → " + kind + note + " · original camera ";
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                String sub = com.mg4.launcher.svc.OrigCamera.substitute(app);
                String d = head + com.mg4.launcher.svc.OrigCamera.read(app).text() + " · substitute 360 app " + (sub == null ? "none" : sub);
                synchronized (Cam360.class) {
                    if (d.equals(lastDiag)) return;
                    lastDiag = d;
                }
                Diag.put("bar.button360", d);
            } catch (Throwable ignored) {
            }
        }, "mg4-cam360-diag").start();
        return t;
    }

    private static Target def(boolean orig) {
        return orig ? new Target(ORIGINAL, ORIG_PKG, ORIG_CLS, "") : new Target(HIDDEN, null, null, "");
    }
}
