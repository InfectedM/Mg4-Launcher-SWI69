package com.mg4.launcher.svc;

import android.content.Context;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Full screen during phone calls. The car's call card (com.saicmotor.btphone) takes the window focus and does not ask for
 * full screen, so Android shows the MG bars over the launcher, Android Auto and CarPlay for the whole call, and nothing
 * the app behind does can hide them. Android 9's Settings.Global "policy_control" asks for full screen on behalf of
 * that app only. The setting belongs to the car and may be shared (MG4Dash, MG4Control): only the phone's entry is added
 * or removed. It is taken out when the launcher is not the home: switch off, workshop, safeguard, uninstall.
 * Idea from MG4Dash (Skittle6938).
 */
public final class CallBars {
    static final String PHONE = "com.saicmotor.btphone";
    private static final String SETTING = "policy_control";
    private static final String FULL = "immersive.full", STATUS = "immersive.status", NAV = "immersive.navigation",
            MESSAGE = "immersive.preconfirms";
    /** Other apps that may want the same entry, and the setting where each one lists what it asked for. */
    private static final String[][] SHARED = {{"app.mg4dash", "mg4dash_immersive"}, {"com.mg4.control", "mg4control_immersive"},
            {"com.mg4.control.offline", "mg4control_offline_immersive"}};

    private CallBars() {}

    /** Puts the setting as it should be now. Quick; never throws (also called while the launcher is crashing). */
    public static synchronized void sync(Context c) {
        try {
            // the safeguard first: it can be read before unlock, the settings cannot
            boolean want = !CrashGuard.tripped(c) && HomeMode.active(c) && com.mg4.launcher.ui.Prefs.callFullscreen(com.mg4.launcher.ui.Prefs.sp(c))
                    && installed(c, PHONE);
            String before = Settings.Global.getString(c.getContentResolver(), SETTING);
            String after = want ? add(before) : claimedByOthers(c) ? before : remove(before);
            if (after == null ? before == null || before.isEmpty() : after.equals(before)) {
                Diag.putQuiet("window.callBars", want ? "hidden during calls" : "left to the car");
                return;
            }
            boolean ok = Settings.Global.putString(c.getContentResolver(), SETTING, after);
            Diag.put("window.callBars", (want ? "hidden during calls" : "left to the car") + (ok ? "" : " · NOT written") + " · policy_control "
                    + before + " -> " + after);
        } catch (Throwable e) {
            Diag.put("window.callBars", "not possible: " + e);
        }
    }

    private static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static boolean claimedByOthers(Context c) {
        for (String[] x : SHARED) {
            if (claims(Settings.Global.getString(c.getContentResolver(), x[1]), PHONE) && installed(c, x[0])) return true;
        }
        return false;
    }

    /** "pkg,pkg/status,pkg/navigation" */
    static boolean claims(String list, String pkg) {
        if (list == null) return false;
        for (String x : list.split(",")) {
            String e = x.trim();
            if (e.equals(pkg) || e.startsWith(pkg + "/")) return true;
        }
        return false;
    }

    // ---- the setting: "immersive.full=a,b:immersive.status=c". A later section replaces what "full" said before it ----

    /** The phone in every section in use; missing sections are added only when "full" does not cover them. */
    static String add(String value) {
        if (value == null || value.trim().isEmpty()) return FULL + "=" + PHONE;
        List<String> parts = new ArrayList<>(Arrays.asList(value.split(":")));
        boolean full = false, status = false, nav = false;
        for (int i = 0; i < parts.size(); i++) {
            String n = name(parts.get(i));
            if (n == null) continue;
            List<String> pkgs = packages(parts.get(i));
            if (pkgs.contains("-" + PHONE) || pkgs.contains("-*")) return value;   // left out on purpose
            full |= n.equals(FULL);
            status |= n.equals(STATUS);
            nav |= n.equals(NAV);
            if (pkgs.contains(PHONE) || pkgs.contains("*")) continue;
            pkgs.add(PHONE);
            parts.set(i, n + "=" + String.join(",", pkgs));
        }
        if (!full && !status) parts.add(STATUS + "=" + PHONE);
        if (!full && !nav) parts.add(NAV + "=" + PHONE);
        return String.join(":", parts);
    }

    /** The phone out of every section; null when nothing is left. */
    static String remove(String value) {
        if (value == null || !value.contains(PHONE)) return value == null || value.isEmpty() ? null : value;
        List<String> parts = new ArrayList<>();
        boolean any = false;
        for (String part : value.split(":")) {
            String n = name(part);
            List<String> pkgs = n == null ? null : packages(part);
            if (pkgs != null && pkgs.remove(PHONE)) part = n + "=" + String.join(",", pkgs);
            any |= pkgs == null || !pkgs.isEmpty();
            parts.add(part);   // an emptied section stays: it says "no app", without it "full" would apply
        }
        return any ? String.join(":", parts) : null;
    }

    private static String name(String part) {
        for (String n : new String[]{FULL, STATUS, NAV, MESSAGE}) if (part.startsWith(n + "=")) return n;
        return null;
    }

    private static List<String> packages(String part) {
        List<String> out = new ArrayList<>();
        for (String x : part.substring(part.indexOf('=') + 1).split(",")) if (!x.trim().isEmpty()) out.add(x.trim());
        return out;
    }
}
