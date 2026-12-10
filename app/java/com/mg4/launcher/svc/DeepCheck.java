package com.mg4.launcher.svc;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Display;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Phase 5 (upstream 0.4.7, from SWI68 1.0.7): "Full diagnostics" (Settings → System). One button that collects what is
 * needed to understand today's problems, LOCAL ONLY: the report and the full log are saved like "Save log" (USB stick
 * or Download/MG4Launcher). Nothing is ever sent anywhere.
 * <p>
 * Automatic once per version (upstream 0.4.7): after an update, with the car stopped, the same report is written to the
 * launcher's own storage and added to the next saved log. Never written to the USB stick by itself.
 * <p>
 * READ ONLY: no command to the car, no service stopped, no setting changed. No personal data: no VIN, numbers,
 * contacts, position or titles; USB serial numbers become a short fingerprint; of the launcher preferences only
 * yes/no and numbers, never the texts.
 */
public final class DeepCheck {
    public interface Listener {
        /** Step reached (on the main thread). */
        void step(int done, int total, String name);

        /** End (on the main thread): where the report was saved, null if it could not be written. */
        void done(Diag.Saved saved);
    }

    private static volatile boolean running;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String AUTO_FILE = "full-diagnostics-auto.txt";

    private DeepCheck() {}

    public static boolean running() {
        return running;
    }

    private static final String[] STEPS = {"function check", "system", "displays and app in front", "permissions",
            "packages", "running services", "system services", "USB and dongle", "media", "vehicle services",
            "CarService properties", "theme and lights", "system settings", "video (MediaCodec)", "navigator in a window",
            "network", "launcher preferences", "original camera", "previous run (black box)"};

    /** From the settings: report + full log saved to the USB stick / Download/MG4Launcher. */
    public static void run(Context ctx, Listener l) {
        run(ctx, l, "by hand", true);
    }

    /** origin goes at the top of the report; visible = saved like "Save log" (otherwise only in the launcher storage). */
    private static void run(Context ctx, Listener l, String origin, boolean visible) {
        if (running) return;
        running = true;
        Context c = ctx.getApplicationContext();
        Thread th = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            String stamp = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(new Date());
            StringBuilder r = new StringBuilder("start: ").append(origin).append(" · ").append(stamp).append('\n');
            long t0 = SystemClock.uptimeMillis();
            Diag.Saved saved = null;
            try {
                Diag.put("fullDiag.start", origin + " · " + stamp);
                for (int i = 0; i < STEPS.length; i++) {
                    int n = i;
                    MAIN.post(() -> l.step(n, STEPS.length, STEPS[n]));
                    r.append("\n===== ").append(STEPS[i].toUpperCase(Locale.US)).append(" =====\n");
                    try {
                        step(c, i, r);
                    } catch (Throwable e) {
                        r.append("ERROR ").append(e).append('\n');
                    }
                }
                r.append("\nduration ").append((SystemClock.uptimeMillis() - t0) / 1000).append(" s\n");
                Diag.put("fullDiag.result", "done in " + (SystemClock.uptimeMillis() - t0) / 1000 + " s · "
                        + r.length() / 1024 + " kB");
                if (visible) {
                    // the report goes BEFORE the log: the useful part is at the top of the file
                    saved = Diag.saveText(c, "mg4-launcher-diagnostics-", "#################### FULL DIAGNOSTICS ####################\n"
                            + r + "\n\n#################### LOG ####################\n" + Diag.buildLog(c));
                    Diag.put("fullDiag.saved", saved.paths.isEmpty() ? "no writable folder" : saved.paths.get(0));
                } else {
                    saved = writeAuto(c, r.toString());
                }
            } catch (Throwable e) {
                Diag.error("fullDiag", e.toString());
            } finally {
                Diag.Saved fs = saved;
                MAIN.post(() -> {
                    running = false;
                    l.done(fs == null || fs.paths.isEmpty() ? null : fs);
                });
            }
        }, "mg4-fulldiag");
        th.setPriority(Thread.MIN_PRIORITY);
        th.start();
    }

    private static Diag.Saved writeAuto(Context c, String text) {
        Diag.Saved s = new Diag.Saved();
        File f = new File(c.getFilesDir(), AUTO_FILE);
        try (FileOutputStream o = new FileOutputStream(f, false)) {
            o.write(text.getBytes("UTF-8"));
            s.paths.add(f.getAbsolutePath());
        } catch (Throwable e) {
            Diag.error("fullDiag.auto", e.toString());
        }
        return s;
    }

    /** Last automatic report (launcher storage), for the saved log; null if none. */
    static String lastAutoReport(Context c) {
        File f = new File(c.getFilesDir(), AUTO_FILE);
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 600_000)];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            return new String(b, 0, n, "UTF-8");
        } catch (Throwable e) {
            return null;
        }
    }

    // ---- upstream 0.4.7: automatic full diagnostics, once per version -------------------------------------------
    private static final String K_AUTO = "autoFullDiagnostics", K_DONE = "fullDiagDoneFor", K_TRIES = "fullDiagTries",
            K_TRIES_VER = "fullDiagTriesFor";
    private static final int MAX_TRIES = 3;
    private static final long AFTER_START_MS = 3 * 60_000, POLL_MS = 30_000, WINDOW_MS = 10 * 60_000;
    private static Runnable autoTask;
    private static String lastAutoLog = "";

    public static boolean autoEnabled(Context c) {
        return com.mg4.launcher.ui.Prefs.sp(c).getBoolean(K_AUTO, true);
    }

    public static void setAutoEnabled(Context c, boolean on) {
        com.mg4.launcher.ui.Prefs.sp(c).edit().putBoolean(K_AUTO, on).apply();
        autoLog(on ? "option on" : "option off");
        if (on) onPowerOn(c, "option on");
        else cancelAuto();
    }

    private static int versionCode(Context c) {
        try {
            return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        } catch (Exception e) {
            return -1;
        }
    }

    private static void autoLog(String txt) {
        if (txt.equals(lastAutoLog)) return;
        lastAutoLog = txt;
        Diag.put("fullDiag.auto", txt);
    }

    private static synchronized void cancelAuto() {
        if (autoTask != null) MAIN.removeCallbacks(autoTask);
        autoTask = null;
    }

    /**
     * Power-on (launcher start or screen wake-up): if the diagnostics of this version is not done yet, at least 3 minutes
     * after the launcher start it waits for the conditions (car services ready, car stopped, no call, reverse or
     * charging animation) for at most 10 minutes; if they do not come, it tries again at the next power-on. At most 3
     * runs per version.
     */
    public static synchronized void onPowerOn(Context ctx, String why) {
        Context c = ctx.getApplicationContext();
        SharedPreferences sp = com.mg4.launcher.ui.Prefs.sp(c);
        int ver = versionCode(c);
        if (!sp.getBoolean(K_AUTO, true)) {
            autoLog("off in the settings");
            return;
        }
        if (ver <= 0 || sp.getInt(K_DONE, -1) == ver) {
            autoLog("already done for version " + ver);
            return;
        }
        if (sp.getInt(K_TRIES_VER, -1) != ver) sp.edit().putInt(K_TRIES_VER, ver).putInt(K_TRIES, 0).apply();
        int tries = sp.getInt(K_TRIES, 0);
        if (tries >= MAX_TRIES) {
            autoLog("given up after " + MAX_TRIES + " tries for version " + ver + " (until the next version)");
            return;
        }
        cancelAuto();
        long startAt = android.os.Process.getStartElapsedRealtime() + AFTER_START_MS;
        long first = Math.max(5_000, startAt - SystemClock.elapsedRealtime());
        long until = SystemClock.elapsedRealtime() + first + WINDOW_MS;
        autoLog("waiting (" + why + "): conditions checked in " + first / 1000 + " s");
        final Runnable[] task = new Runnable[1];
        task[0] = () -> {
            String no = notReady(c);
            if (no != null) {
                if (SystemClock.elapsedRealtime() + POLL_MS > until) {
                    autoLog("postponed to the next power-on: " + no);
                    synchronized (DeepCheck.class) {
                        autoTask = null;
                    }
                    return;
                }
                autoLog("waiting: " + no);
                MAIN.postDelayed(task[0], POLL_MS);
                return;
            }
            synchronized (DeepCheck.class) {
                autoTask = null;
            }
            if (sp.getInt(K_DONE, -1) == ver) return;   // done meanwhile
            int n = sp.getInt(K_TRIES, 0) + 1;
            sp.edit().putInt(K_TRIES, n).apply();
            autoLog("started (version " + ver + ", try " + n + ")");
            run(c, new Listener() {
                @Override
                public void step(int done, int total, String name) {
                }

                @Override
                public void done(Diag.Saved saved) {
                    if (saved != null) {
                        sp.edit().putInt(K_DONE, ver).apply();
                        autoLog("done (version " + ver + ", try " + n + "): kept in the launcher, added to the next saved log");
                    } else {
                        autoLog("not written (try " + n + " of " + MAX_TRIES + ")");
                    }
                }
            }, "automatic (version " + ver + ", try " + n + ")", false);
        };
        autoTask = task[0];
        MAIN.postDelayed(task[0], first);
    }

    /** null if it can start, otherwise the reason. */
    private static String notReady(Context c) {
        if (running) return "full diagnostics already running";
        if (SelfCheck.running()) return "function check running";
        VehicleClient v = SelfCheck.vehicle();
        VehicleClient.State s = v == null ? null : v.last();
        if (s == null || !s.connected) return "car services not ready";
        if (Float.isNaN(s.speedKmh) || Math.abs(s.speedKmh) >= 1f)
            return "car not stopped (speed " + (Float.isNaN(s.speedKmh) ? "not read" : Math.round(s.speedKmh) + " km/h") + ")";
        if (s.gear == 2) return "reverse";   // car state service gear, 2 = R
        try {
            android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            int m = am.getMode();
            if (m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION
                    || m == android.media.AudioManager.MODE_RINGTONE) return "call in progress";
        } catch (Throwable ignored) {
        }
        String ph = com.mg4.launcher.ui.ChargeAnimView.phaseTxt;
        if (!ph.startsWith("phase idle") && !ph.startsWith("phase ferma")) return "charging animation running";
        return null;
    }

    private static void step(Context c, int i, StringBuilder r) throws Exception {
        switch (i) {
            case 0: selfCheck(c, r); break;
            case 1: system(c, r); break;
            case 2: displays(c, r); break;
            case 3: permissions(c, r); break;
            case 4: packages(c, r); break;
            case 5: runningServices(c, r); break;
            case 6: binderServices(r); break;
            case 7: usb(c, r); break;
            case 8: media(c, r); break;
            case 9: vehicleGetters(r); break;
            case 10: carProps(r); break;
            case 11: themeLights(c, r); break;
            case 12: settings(c, r); break;
            case 13: codecs(r); break;
            case 14: pip(c, r); break;
            case 15: network(c, r); break;
            case 16: prefs(c, r); break;
            case 17: origCamera(c, r); break;
            case 18: r.append(BlackBox.previousSection()); break;
            default:
        }
    }

    // ---- 0. Function check (the usual one, without the key tests) ----------------------------------------------
    private static void selfCheck(Context c, StringBuilder r) throws InterruptedException {
        if (SelfCheck.running()) {
            r.append("check already running: skipped\n");
            return;
        }
        Object lock = new Object();
        final String[] out = {null};
        MAIN.post(() -> SelfCheck.run(c, false, new SelfCheck.Progress() {
            @Override
            public void onItem(SelfCheck.Item it) {
            }

            @Override
            public void onKeysCountdown(int seconds) {
            }

            @Override
            public void onDone(List<SelfCheck.Item> items, int ok, int fail, int absent) {
                StringBuilder sb = new StringBuilder();
                for (SelfCheck.Item it : items) sb.append(it.mark()).append(' ').append(it.key).append(": ").append(it.detail).append('\n');
                sb.append(ok).append(" ok · ").append(fail).append(" errors · ").append(absent).append(" absent\n");
                synchronized (lock) {
                    out[0] = sb.toString();
                    lock.notifyAll();
                }
            }
        }, "from the full diagnostics"));
        long until = SystemClock.uptimeMillis() + 200_000;   // the tests may wait up to 120 s for the services
        synchronized (lock) {
            while (out[0] == null && SystemClock.uptimeMillis() < until) lock.wait(1000);
            r.append(out[0] != null ? out[0] : "check not finished within 200 s\n");
        }
    }

    // ---- 1. System -------------------------------------------------------------------------------------------
    private static void system(Context c, StringBuilder r) {
        r.append("display ").append(Build.DISPLAY).append('\n');
        r.append("fingerprint ").append(Build.FINGERPRINT).append('\n');
        r.append("incremental ").append(Build.VERSION.INCREMENTAL).append(" · patch ").append(Build.VERSION.SECURITY_PATCH).append('\n');
        r.append("hardware ").append(Build.HARDWARE).append(" · board ").append(Build.BOARD).append(" · product ").append(Build.PRODUCT).append('\n');
        int k = Firmware.kind(c);
        r.append("firmware detected ").append(k == Firmware.SWI69 ? "SWI69" : k == Firmware.SWI68 ? "SWI68" : "other").append('\n');
        r.append("on for ").append(SystemClock.elapsedRealtime() / 1000).append(" s · without suspends ").append(SystemClock.uptimeMillis() / 1000)
                .append(" s · launcher started at ").append(android.os.Process.getStartElapsedRealtime() / 1000).append(" s\n");
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        r.append("free RAM ").append(mi.availMem >> 20).append(" / ").append(mi.totalMem >> 20).append(" MB · low ").append(mi.lowMemory)
                .append(" · launcher PSS ").append(android.os.Debug.getPss() >> 10).append(" MB\n");
        android.os.StatFs fs = new android.os.StatFs(c.getFilesDir().getAbsolutePath());
        r.append("free data space ").append(fs.getAvailableBytes() >> 20).append(" MB\n");
        r.append("language ").append(Locale.getDefault()).append('\n');
    }

    // ---- 2. Displays and app in front ---------------------------------------------------------------------------
    private static void displays(Context c, StringBuilder r) {
        DisplayManager dm = (DisplayManager) c.getSystemService(Context.DISPLAY_SERVICE);
        for (Display d : dm.getDisplays()) {
            android.graphics.Point p = new android.graphics.Point();
            d.getRealSize(p);
            r.append("display ").append(d.getDisplayId()).append(" \"").append(d.getName()).append("\" ").append(p.x).append('x').append(p.y)
                    .append(" flags ").append(d.getFlags()).append(" state ").append(d.getState()).append('\n');
        }
        r.append("app in front (main display): ").append(StartGuard.topPackage(c)).append('\n');
        try {
            Object am = ActivityManager.class.getMethod("getService").invoke(null);
            List<?> l = (List<?>) am.getClass().getMethod("getAllStackInfos").invoke(am);
            for (Object si : l) {
                Class<?> k = si.getClass();
                android.content.ComponentName top = (android.content.ComponentName) k.getField("topActivity").get(si);
                r.append("stack ").append(k.getField("stackId").getInt(si)).append(" · display ").append(k.getField("displayId").getInt(si))
                        .append(" · visible ").append(k.getField("visible").getBoolean(si)).append(" · ")
                        .append(top == null ? "—" : top.flattenToShortString()).append('\n');
            }
        } catch (Throwable e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            r.append("stacks not readable: ").append(t.getClass().getSimpleName()).append('\n');
        }
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            @SuppressWarnings("deprecation")
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(12);
            for (ActivityManager.RunningTaskInfo ti : tasks)
                r.append("task ").append(ti.id).append(" · ").append(ti.topActivity == null ? "—" : ti.topActivity.flattenToShortString()).append('\n');
        } catch (Throwable e) {
            r.append("tasks not readable: ").append(e.getClass().getSimpleName()).append('\n');
        }
    }

    // ---- 3. Permissions --------------------------------------------------------------------------------------------
    private static void permissions(Context c, StringBuilder r) throws Exception {
        PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_PERMISSIONS);
        if (pi.requestedPermissions == null) return;
        for (int i = 0; i < pi.requestedPermissions.length; i++) {
            boolean granted = (pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
            r.append(permissionLine(c, pi.requestedPermissions[i], granted)).append('\n');
        }
        r.append("uid ").append(android.os.Process.myUid()).append('\n');
    }

    /**
     * Upstream 0.5.4: no false ✗. Permission of an app that is not there, or not declared by this firmware → "— not
     * needed"; optional permission not granted → "— not granted (only needed for …)"; ✗ only for a permission that is
     * really needed and missing.
     */
    static String permissionLine(Context c, String perm, boolean granted) {
        if (granted) return "✓ " + perm;
        try {
            c.getPackageManager().getPermissionInfo(perm, 0);
        } catch (PackageManager.NameNotFoundException e) {
            boolean ofApp = perm.startsWith("com.allgo.") || perm.startsWith("com.mg4.") || perm.startsWith("com.drivehub.");
            return "— " + perm + (ofApp ? " · app absent (not needed)" : " · does not exist on this firmware (not needed)");
        } catch (Throwable ignored) {
        }
        String why = OPTIONAL.get(perm);
        if (why != null) return "— " + perm + " · not granted (only needed for " + why + ")";
        return "✗ " + perm;
    }

    private static final Map<String, String> OPTIONAL = new TreeMap<>();

    static {
        OPTIONAL.put("android.permission.READ_CONTACTS", "contact names in calls");
        OPTIONAL.put("android.permission.WRITE_EXTERNAL_STORAGE", "saving the log to the USB stick");
        OPTIONAL.put("android.permission.READ_EXTERNAL_STORAGE", "personal radio logos");
        OPTIONAL.put("android.permission.ACCESS_COARSE_LOCATION", "the sun position in the automatic theme and the weather");
        OPTIONAL.put("android.permission.ACCESS_FINE_LOCATION", "the sun position in the automatic theme and the weather");
        OPTIONAL.put("com.allgo.app.androidauto.permission.PROJECTION_TILE", "Android Auto in the panel");
        OPTIONAL.put("android.car.permission.CAR_ENERGY", "the energy properties of the standard CarService");
        OPTIONAL.put("android.permission.PACKAGE_USAGE_STATS", "reading Android's own restart records (black box)");
        OPTIONAL.put("com.mg4.adb.permission.CONTROLLO", "the ADB debugging item with MG4 ADB");
    }

    /** For the function check: permissions that are really needed and missing (empty = none). */
    static String missingRequired(Context c) {
        StringBuilder sb = new StringBuilder();
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), PackageManager.GET_PERMISSIONS);
            if (pi.requestedPermissions != null) for (int i = 0; i < pi.requestedPermissions.length; i++) {
                boolean granted = (pi.requestedPermissionsFlags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0;
                String l = permissionLine(c, pi.requestedPermissions[i], granted);
                if (l.startsWith("✗ ")) sb.append(sb.length() == 0 ? "" : ", ").append(l.substring(2));
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    // ---- 4. Packages -----------------------------------------------------------------------------------------------
    private static final String[] PKG_PREFIXES = {"com.saicmotor.", "com.allgo.", "com.telenav.", "com.mg4.", "com.android.systemui",
            "com.android.car", "android.car", "com.mediatek.", "com.mtk.", "com.nforetek.", "com.yfve.", "com.nng.", "com.google.android.webview",
            "com.android.webview"};   // upstream 0.4.7: the SWI69 EH32 also has YFVE and MTK apps and the NNG navigator

    private static void packages(Context c, StringBuilder r) {
        PackageManager pm = c.getPackageManager();
        Map<String, String> m = new TreeMap<>();
        for (PackageInfo p : pm.getInstalledPackages(0)) {
            for (String pre : PKG_PREFIXES) {
                if (p.packageName.startsWith(pre)) {
                    boolean on = p.applicationInfo == null || p.applicationInfo.enabled;
                    m.put(p.packageName, p.versionName + " (" + p.getLongVersionCode() + ")" + (on ? "" : " DISABLED"));
                    break;
                }
            }
        }
        for (Map.Entry<String, String> e : m.entrySet()) r.append(e.getKey()).append(' ').append(e.getValue()).append('\n');
        r.append(m.size()).append(" system/car packages (apps installed by the user are not listed)\n");
    }

    // ---- 5. Running services (car and system only) ------------------------------------------------------------------
    private static void runningServices(Context c, StringBuilder r) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        @SuppressWarnings("deprecation")
        List<ActivityManager.RunningServiceInfo> l = am.getRunningServices(400);
        int n = 0;
        for (ActivityManager.RunningServiceInfo s : l) {
            if (s.service == null || !ours(s.service.getPackageName())) continue;
            n++;
            r.append(s.service.flattenToShortString()).append(" · process ").append(s.process).append(" · started ").append(s.started)
                    .append(" · foreground ").append(s.foreground).append(" · clients ").append(s.clientCount).append('\n');
        }
        r.append(n).append(" services\n");
        List<ActivityManager.RunningAppProcessInfo> ps = am.getRunningAppProcesses();
        if (ps != null) for (ActivityManager.RunningAppProcessInfo p : ps) {
            if (p.processName != null && ours(p.processName))
                r.append("process ").append(p.processName).append(" · importance ").append(p.importance).append('\n');
        }
    }

    private static boolean ours(String p) {
        for (String pre : PKG_PREFIXES) if (p.startsWith(pre)) return true;
        return false;
    }

    // ---- 6. System services (ServiceManager) ----------------------------------------------------------------------
    private static void binderServices(StringBuilder r) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            String[] names = (String[]) sm.getMethod("listServices").invoke(null);
            java.util.Arrays.sort(names);
            for (String n : names) r.append(n).append('\n');
            r.append(names.length).append(" system services\n");
        } catch (Throwable e) {
            r.append("list not readable: ").append(e.getClass().getSimpleName()).append('\n');
        }
    }

    // ---- 7. USB and dongle -------------------------------------------------------------------------------------------
    private static String shortHash(String s) {
        if (s == null || s.isEmpty()) return "—";
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
            return String.format(Locale.US, "%02x%02x%02x%02x", d[0], d[1], d[2], d[3]);
        } catch (Exception e) {
            return "?";
        }
    }

    private static void usb(Context c, StringBuilder r) {
        UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        for (UsbDevice d : um.getDeviceList().values()) {
            String serial = "";
            try {
                serial = d.getSerialNumber();
            } catch (Throwable ignored) {
            }
            StringBuilder ifs = new StringBuilder();
            for (int i = 0; i < d.getInterfaceCount(); i++) ifs.append(i == 0 ? "" : ",").append(d.getInterface(i).getInterfaceClass());
            r.append(String.format(Locale.US, "%s %04x:%04x class %d interfaces [%s] · %s / %s · serial %s%n", d.getDeviceName(),
                    d.getVendorId(), d.getProductId(), d.getDeviceClass(), ifs, d.getManufacturerName(), d.getProductName(), shortHash(serial)));
        }
        SharedPreferences sp = PrefsMigration.open(c, PrefsMigration.DONGLE);
        for (Map.Entry<String, ?> e : new TreeMap<>(sp.getAll()).entrySet()) {
            Object v = e.getValue();
            if (v instanceof java.util.Set) {
                java.util.Set<?> set = (java.util.Set<?>) v;
                // VID:PID of the learned dongles are not personal; serial numbers are only counted
                if ("dongleIds".equals(e.getKey())) r.append("dongle.").append(e.getKey()).append(" = ").append(set).append('\n');
                else r.append("dongle.").append(e.getKey()).append(" = ").append(set.size()).append(" entries\n");
            } else r.append("dongle.").append(e.getKey()).append(" = ").append(v).append('\n');
        }
        try {
            android.os.storage.StorageManager st = (android.os.storage.StorageManager) c.getSystemService(Context.STORAGE_SERVICE);
            for (android.os.storage.StorageVolume v : st.getStorageVolumes())
                r.append("volume removable ").append(v.isRemovable()).append(" · state ").append(v.getState()).append(" · primary ").append(v.isPrimary()).append('\n');
        } catch (Throwable e) {
            r.append("volumes not readable\n");
        }
    }

    // ---- 8. Media (no titles) -----------------------------------------------------------------------------------------
    private static void media(Context c, StringBuilder r) {
        MediaClient m = SelfCheck.media();
        if (m != null) {
            MediaClient.State s = m.last();
            r.append("active source ").append(s.source).append(" · playing ").append(s.playing).append(" · phone ").append(s.deviceType)
                    .append(" · radio ").append(m.radioLinked()).append(" · media ").append(m.mediaLinked()).append(" · Bluetooth ").append(m.btLinked())
                    .append(" (state ").append(m.btState()).append(") · AllGo ").append(m.projectionLinked()).append('\n');
        } else r.append("launcher media services not started\n");
        try {
            MediaSessionManager msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            for (MediaController mc : msm.getActiveSessions(null)) {
                android.media.session.PlaybackState ps = mc.getPlaybackState();
                r.append("session ").append(mc.getPackageName()).append(" · state ").append(ps == null ? "—" : ps.getState())
                        .append(" · actions ").append(ps == null ? "—" : Long.toHexString(ps.getActions()))
                        .append(" · track data ").append(mc.getMetadata() != null ? "yes" : "no").append('\n');
            }
        } catch (Throwable e) {
            r.append("sessions not readable: ").append(e.getClass().getSimpleName()).append('\n');
        }
        android.media.AudioManager au = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        r.append("music volume ").append(au.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)).append('/')
                .append(au.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)).append(" · music active ").append(au.isMusicActive()).append('\n');
    }

    // ---- 9. Vehicle services: every read without arguments --------------------------------------------------------------
    private static void vehicleGetters(StringBuilder r) {
        VehicleClient v = SelfCheck.vehicle();
        if (v == null) {
            r.append("vehicle service not connected\n");
            return;
        }
        Map<Integer, IBinder> subs = new java.util.HashMap<>();
        int ok = 0, err = 0;
        for (String[] g : GetterTable.ROWS) {
            int svc = Integer.parseInt(g[0]);
            IBinder b = subs.containsKey(svc) ? subs.get(svc) : v.subService(svc);
            subs.put(svc, b);
            String desc = "com.saicmotor.carapi." + g[1];
            String iface = g[1].substring(g[1].indexOf('.') + 1);
            String val;
            if (b == null) val = "service " + g[0] + " absent";
            else {
                try {
                    int code = Integer.parseInt(g[2]);
                    val = "I".equals(g[4]) ? String.valueOf(Rpc.callInt(b, desc, code)) : "F".equals(g[4])
                            ? String.valueOf(Rpc.callFloat(b, desc, code)) : String.valueOf(Rpc.callBool(b, desc, code));
                    ok++;
                } catch (Throwable e) {
                    val = "error " + e.getClass().getSimpleName();
                    err++;
                }
            }
            r.append(iface.replaceFirst("^ICar|^I", "").replaceFirst("Service$", "")).append(' ').append(g[2]).append(' ')
                    .append(g[3]).append(" = ").append(val).append('\n');
        }
        r.append(ok).append(" reads ok · ").append(err).append(" errors\n");
    }

    // ---- 10. CarService properties -------------------------------------------------------------------------------------
    private static void carProps(StringBuilder r) {
        CarProps cp = VehicleClient.carProps();
        r.append(cp == null ? "CarService not connected\n" : cp.dumpAll());
    }

    // ---- 11. Theme and lights ---------------------------------------------------------------------------------------------
    private static void themeLights(Context c, StringBuilder r) {
        DayNight dn = DayNight.get(c);
        double sun = dn.sunElevation();
        r.append("source ").append(dn.source()).append(" · applied ").append(dn.applied()).append(" · sun ")
                .append(Double.isNaN(sun) ? "—" : String.valueOf(Math.round(sun))).append("° · ").append(dn.systemTxt()).append('\n');
        r.append("lights ").append(VehicleClient.lights()).append(" · ").append(VehicleClient.lightsDescription()).append('\n');
        android.app.UiModeManager ui = (android.app.UiModeManager) c.getSystemService(Context.UI_MODE_SERVICE);
        r.append("UiModeManager nightMode ").append(ui.getNightMode()).append(" · night configuration ")
                .append((c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                        == android.content.res.Configuration.UI_MODE_NIGHT_YES).append('\n');
        CarProps cp = VehicleClient.carProps();
        if (cp != null) r.append("NIGHT_MODE ").append(cp.getBoolQuiet(CarProps.NIGHT_MODE)).append(" · HEADLIGHTS_STATE ").append(cp.getIntSafe(CarProps.HEADLIGHTS_STATE))
                .append(" · HEADLIGHTS_SWITCH ").append(cp.getIntSafe(CarProps.HEADLIGHTS_SWITCH)).append(" · position lights ").append(cp.getIntSafe(CarProps.VEH_SIDE_LGHT))
                .append(" · dipped beam ").append(cp.getIntSafe(CarProps.DIPD_BEAM_LGHT)).append(" · stalk ").append(cp.getIntSafe(CarProps.LIGHT_SWITCH_POS_STS))
                .append(" · screen brightness ").append(cp.getIntSafe(CarProps.DISPLAY_BRIGHTNESS)).append('\n');
    }

    // ---- 12. Chosen system settings (no network or device names) ----------------------------------------------------------
    private static void settings(Context c, StringBuilder r) {
        android.content.ContentResolver cr = c.getContentResolver();
        String[][] keys = {{"global", "policy_control"}, {"global", "adb_enabled"}, {"global", "stay_on_while_plugged_in"},
                {"global", "window_animation_scale"}, {"global", "transition_animation_scale"}, {"global", "animator_duration_scale"},
                {"secure", "ui_night_mode"}, {"secure", "enabled_accessibility_services"}, {"secure", "accessibility_enabled"},
                {"secure", "default_input_method"}, {"secure", "immersive_mode_confirmations"}, {"system", "screen_brightness"},
                {"system", "screen_brightness_mode"}, {"system", "screen_off_timeout"}, {"system", "font_scale"}};
        for (String[] k : keys) {
            String v;
            try {
                v = "global".equals(k[0]) ? Settings.Global.getString(cr, k[1]) : "secure".equals(k[0])
                        ? Settings.Secure.getString(cr, k[1]) : Settings.System.getString(cr, k[1]);
            } catch (Throwable e) {
                v = "not readable";
            }
            r.append(k[0]).append('.').append(k[1]).append(" = ").append(v).append('\n');
        }
        r.append("default home: ");
        try {
            android.content.pm.ResolveInfo ri = c.getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            r.append(ri == null || ri.activityInfo == null ? "—" : ri.activityInfo.packageName + "/" + ri.activityInfo.name);
        } catch (Throwable e) {
            r.append("?");
        }
        r.append('\n');
    }

    // ---- 13. Video decoders (charging animation frames) -------------------------------------------------------------------
    private static void codecs(StringBuilder r) {
        for (MediaCodecInfo ci : new MediaCodecList(MediaCodecList.ALL_CODECS).getCodecInfos()) {
            if (ci.isEncoder()) continue;
            for (String type : ci.getSupportedTypes()) {
                if (!type.startsWith("video/")) continue;
                StringBuilder cf = new StringBuilder();
                try {
                    MediaCodecInfo.CodecCapabilities cap = ci.getCapabilitiesForType(type);
                    for (int f : cap.colorFormats) cf.append(cf.length() == 0 ? "" : ",").append(f);
                    MediaCodecInfo.VideoCapabilities vc = cap.getVideoCapabilities();
                    if (vc != null) cf.append(" · max ").append(vc.getSupportedWidths().getUpper()).append('x').append(vc.getSupportedHeights().getUpper());
                } catch (Throwable ignored) {
                }
                r.append(ci.getName()).append(' ').append(type).append(" [").append(cf).append("]\n");
            }
        }
    }

    // ---- 14. Navigator in a window: resizeable apps -----------------------------------------------------------------------
    private static final String[] NAV = {"com.telenav.app.arp", "com.nng.igo.primong", "com.saicmotor.navigation", "com.google.android.apps.maps", "com.waze", "com.sygic.aura",
            "com.here.app.maps", "net.osmand", "net.osmand.plus", "com.iternio.abrpapp", "com.tomtom.gplay.navapp"};

    private static void pip(Context c, StringBuilder r) {
        PackageManager pm = c.getPackageManager();
        for (String p : NAV) {
            Intent i = pm.getLaunchIntentForPackage(p);
            if (i == null) continue;
            String info;
            try {
                ActivityInfo ai = pm.getActivityInfo(i.getComponent(), 0);
                java.lang.reflect.Field f = ActivityInfo.class.getField("resizeMode");
                info = "resizeMode " + f.getInt(ai) + " · resizeable " + EmbedCheck.resizeable(c, p);
            } catch (Throwable e) {
                info = "not readable (" + e.getClass().getSimpleName() + ")";
            }
            r.append(p).append(" · ").append(info).append('\n');
        }
        r.append("multi-window: ").append(pm.hasSystemFeature("android.software.freeform_window_management") ? "freeform yes" : "freeform no")
                .append(" · PiP ").append(pm.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)).append('\n');
    }

    // ---- 15. Network (type only) ------------------------------------------------------------------------------------------
    @SuppressWarnings("deprecation")   // NetworkInfo: on Android 9 still the simple way
    private static void network(Context c, StringBuilder r) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            r.append("active network ").append(ni == null ? "none" : ni.getTypeName() + " · connected " + ni.isConnected()).append('\n');
        } catch (Throwable e) {
            r.append("network not readable\n");
        }
        r.append("logs: local only (this fork never uploads anything)\n");
    }

    // ---- 16. Launcher preferences: only yes/no and numbers ----------------------------------------------------------------
    private static void prefs(Context c, StringBuilder r) {
        SharedPreferences sp = com.mg4.launcher.ui.Prefs.sp(c);
        List<String> textKeys = new ArrayList<>();
        for (Map.Entry<String, ?> e : new TreeMap<>(sp.getAll()).entrySet()) {
            Object v = e.getValue();
            if (v instanceof Boolean || v instanceof Integer || v instanceof Long || v instanceof Float)
                r.append(e.getKey()).append(" = ").append(v).append('\n');
            else textKeys.add(e.getKey());
        }
        // texts may contain names or numbers (and the GitHub token): only a few safe technical values are written
        String[] safe = {"theme", "navApp", "language"};
        for (String k : safe) if (sp.getAll().get(k) instanceof String) r.append(k).append(" = ").append(sp.getString(k, "")).append('\n');
        r.append("other text settings (values not written): ").append(textKeys.size()).append('\n');
    }

    // ---- 17. Original 360 camera (read only) --------------------------------------------------------------------------------
    private static void origCamera(Context c, StringBuilder r) {
        OrigCamera.State st = OrigCamera.ensure(c, "full diagnostics", false);   // read only, nothing re-enabled
        String sub = OrigCamera.substitute(c);
        r.append("original camera ").append(st.text()).append(" · replacement 360 app ").append(sub == null ? "none" : sub).append('\n');
    }
}
