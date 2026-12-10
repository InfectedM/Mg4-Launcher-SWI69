package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import com.mg4.launcher.ui.Cam360;
import com.mg4.launcher.ui.Prefs;

/**
 * Upstream 0.4.8/0.4.9: the original camera stays available.
 * <p>
 * SWI69: the original camera apps are com.saicmotor.evs (EVS), com.saicmotor.avm (AVM) and com.saicmotor.hmi.aroundview,
 * depending on the car configuration. All the installed ones are checked: package enabled and no component turned off
 * by hand. Components already disabled in their own manifest do not count.
 * <p>
 * They are turned back on (state DEFAULT, platform signature) only if: no substitute 360 app is installed (the known ones
 * in {@link Cam360#KNOWN}, MG4 360, the app chosen for the 360 key if it is not the original) AND the car configuration
 * says the cameras are there (read, not assumed: many SWI69 have none and the firmware may keep parts off on purpose).
 * With a substitute app only "left alone: &lt;app&gt; installed" is logged. Nothing is ever turned off.
 * <p>
 * Diag key "bar.button360", written only when the state changes.
 */
public final class OrigCamera {
    public static final String[] ORIGINALS = {"com.saicmotor.evs", "com.saicmotor.avm", "com.saicmotor.hmi.aroundview"};

    private static String lastLog = "";

    private OrigCamera() {}

    /** Package of an installed substitute 360 app (MG4 360, the known ones, the app chosen for the 360 key), else null. */
    public static String substitute(Context ctx) {
        Context c = ctx.getApplicationContext();
        String mg4 = Cam360.mg4Package(c);
        if (mg4 != null) return mg4;
        for (String[] k : Cam360.KNOWN) if (Cam360.installed(c, k[0])) return k[0];
        String chosen = chosenApp(c);
        return chosen != null && Cam360.installed(c, chosen) ? chosen : null;
    }

    /** Package of the app chosen for the 360 key ("another app"), if it is not an original camera; otherwise null. */
    private static String chosenApp(Context c) {
        try {
            String v = new Prefs(c).cam360();
            if (v == null || !v.startsWith(Prefs.CAM_APP)) return null;
            String pkg = v.substring(Prefs.CAM_APP.length());
            if (pkg.isEmpty()) return null;
            for (String o : ORIGINALS) if (o.equals(pkg)) return null;
            return pkg;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * True if pkg is a camera: the system ones (RetroReturn.isCamera, the originals), MG4 360, the known substitutes and
     * the app chosen for the 360 key.
     */
    public static boolean isAnyCamera(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (RetroReturn.isCamera(pkg)) return true;
        for (String o : ORIGINALS) if (o.equals(pkg)) return true;
        for (String[] k : Cam360.KNOWN) if (k[0].equals(pkg)) return true;
        if (pkg.equals(Cam360.mg4Package(c))) return true;
        return pkg.equals(chosenApp(c));
    }

    /** True if a change to this package may concern the cameras (originals, MG4 apps, known substitutes). */
    public static boolean concerns(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (pkg.startsWith("com.mg4.")) return true;
        for (String o : ORIGINALS) if (o.equals(pkg)) return true;
        for (String[] k : Cam360.KNOWN) if (k[0].equals(pkg)) return true;
        return false;
    }

    /** State of the original apps: missing, active, or off with the list of what is off. */
    public static final class State {
        public boolean installed;
        /** Package -> components turned off by hand (empty class name = whole app off). */
        public final java.util.Map<String, java.util.List<ComponentName>> off = new java.util.LinkedHashMap<>();

        public boolean active() {
            for (java.util.List<ComponentName> l : off.values()) if (!l.isEmpty()) return false;
            return true;
        }

        /** "missing", "active" or "OFF (com.saicmotor.evs: app off, …)". */
        public String text() {
            if (!installed) return "missing";
            return active() ? "active" : "OFF (" + describe(off) + ")";
        }
    }

    private static boolean off(int s) {
        return s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED || s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                || s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED;
    }

    private static PackageInfo info(PackageManager pm, String pkg) {
        try {
            return pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES | PackageManager.GET_RECEIVERS
                    | PackageManager.GET_PROVIDERS | PackageManager.MATCH_DISABLED_COMPONENTS);
        } catch (Throwable e) {
            return null;
        }
    }

    private static void collect(PackageManager pm, String pkg, ComponentInfo[] list, java.util.List<ComponentName> out) {
        if (list == null) return;
        for (ComponentInfo ci : list) {
            ComponentName cn = new ComponentName(pkg, ci.name);
            try {
                if (off(pm.getComponentEnabledSetting(cn))) out.add(cn);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Components of a package turned off by hand (null = not installed). The package itself, if off, comes first (empty class). */
    private static java.util.List<ComponentName> offParts(PackageManager pm, String pkg) {
        PackageInfo pi = info(pm, pkg);
        if (pi == null) return null;
        java.util.List<ComponentName> out = new java.util.ArrayList<>();
        try {
            if (off(pm.getApplicationEnabledSetting(pkg))) out.add(new ComponentName(pkg, ""));
        } catch (Throwable ignored) {
        }
        collect(pm, pkg, pi.activities, out);
        collect(pm, pkg, pi.services, out);
        collect(pm, pkg, pi.receivers, out);
        collect(pm, pkg, pi.providers, out);
        return out;
    }

    private static String describe(java.util.Map<String, java.util.List<ComponentName>> offs) {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, java.util.List<ComponentName>> e : offs.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append(": ");
            int n = 0;
            for (ComponentName cn : e.getValue()) {
                if (n++ > 0) sb.append(", ");
                String cls = cn.getClassName();
                sb.append(cls.isEmpty() ? "app off" : cls.substring(cls.lastIndexOf('.') + 1));
                if (n >= 6 && e.getValue().size() > 6) {
                    sb.append(" and ").append(e.getValue().size() - 6).append(" more");
                    break;
                }
            }
        }
        return sb.toString();
    }

    /** Reads the state of all the original apps (PackageManager calls: better off the main thread). */
    public static State read(Context c) {
        PackageManager pm = c.getPackageManager();
        State st = new State();
        for (String p : ORIGINALS) {
            java.util.List<ComponentName> o = offParts(pm, p);
            if (o == null) continue;
            st.installed = true;
            st.off.put(p, o);
        }
        return st;
    }

    /** Checks and, if needed and allowed, turns the original back on. why: who asks. Returns the state after. Worker thread. */
    public static State ensure(Context c, String why) {
        return ensure(c, why, true);
    }

    /** fix false: check and log only, nothing is turned on. */
    public static synchronized State ensure(Context ctx, String why, boolean fix) {
        Context c = ctx.getApplicationContext();
        State st = read(c);
        if (!st.installed) {
            log("original camera missing", why);
            return st;
        }
        if (st.active()) {
            log("original camera active", why);
            return st;
        }
        String before = st.text();
        if (!fix) {
            log("original camera " + before, why);
            return st;
        }
        String sub = substitute(c);
        if (sub != null) {   // upstream 0.4.9: a substitute 360 app is installed, it decides: nothing is touched
            log("original camera " + before + " · left alone: " + sub + " installed", why);
            return st;
        }
        VehicleClient v = RetroNet.vehicle();
        Boolean cams = v == null ? null : VehicleClient.cameraPresent(v.last().cameraConfig);
        if (!Boolean.TRUE.equals(cams)) {
            log("original camera " + before + " · left alone: "
                    + (cams == null ? "camera configuration not read yet" : "car without cameras"), why);
            return st;
        }
        PackageManager pm = c.getPackageManager();
        String err = null;
        for (java.util.List<ComponentName> l : st.off.values()) {
            for (ComponentName cn : l) {
                try {
                    if (cn.getClassName().isEmpty()) pm.setApplicationEnabledSetting(cn.getPackageName(), PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0);
                    else pm.setComponentEnabledSetting(cn, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
                } catch (Throwable t) {
                    if (err == null) err = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
                }
            }
        }
        State after = read(c);
        if (err == null && after.active()) log("original camera " + before + " · turned back on by the launcher", why);
        else log("original camera " + before + " · could not be turned back on: " + (err != null ? err : "still " + after.text()), why);
        return after;
    }

    /** One log line only when the state changes (not at every app installed). */
    private static void log(String state, String why) {
        if (state.equals(lastLog)) return;
        lastLog = state;
        Diag.put("bar.button360", state + " · " + why);
    }

    /** Check in the background (start, packages). */
    public static void ensureAsync(Context ctx, String why) {
        Context c = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                ensure(c, why);
            } catch (Throwable t) {
                Diag.error("bar.button360", t.toString());
            }
        }, "mg4-orig-camera").start();
    }
}
