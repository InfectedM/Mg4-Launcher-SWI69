package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;

/**
 * Phase 5 (upstream 0.7.0, from SWI68 1.3.9): "ADB debugging" settings item. The launcher never touches the car's
 * properties itself: it asks the separate MG4 ADB app (com.mg4.adb, system user) through its service: action
 * com.mg4.adb.CONTROLLO, signature permission com.mg4.adb.permission.CONTROLLO, descriptor com.mg4.adb.IControllo,
 * codes FIRST_CALL_TRANSACTION + 0…2 (state, usb, wifi). The service, its permission and the Bundle keys belong to
 * MG4 ADB and keep their names. Calls that change something wait for the re-read (6-8 s): always from a worker thread.
 * <p>
 * Fork rules: the item is off by default and shown only if MG4 ADB is installed; the launcher only reads the state on
 * its own and changes it ONLY after the user flips a switch and confirms the warning. Never the IP in the logs.
 */
public final class AdbClient {
    public static final String PKG = "com.mg4.adb", ACTION = "com.mg4.adb.CONTROLLO", DESC = "com.mg4.adb.IControllo";
    static final int STATE = IBinder.FIRST_CALL_TRANSACTION, USB = IBinder.FIRST_CALL_TRANSACTION + 1, WIFI = IBinder.FIRST_CALL_TRANSACTION + 2;

    /** MG4 ADB Bundle keys (its API, not ours). */
    public static final String K_USB = "usb", K_WIFI = "wifi", K_IP = "ip", K_PORT = "porta", K_VERSION = "versione",
            K_USB_AVAILABLE = "usbDisponibile", K_WIFI_AVAILABLE = "wifiDisponibile", K_BUSY = "occupato",
            K_OUTCOME = "esito", K_REASON = "motivo", K_MESSAGE = "messaggio";

    public interface Cb {
        /** On the main thread: Bundle read back (null if the call failed) and the error reason. */
        void done(Bundle b, String err);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile IBinder binder;
    private static volatile boolean bound, busy;
    private static ServiceConnection conn;
    private static final java.util.List<Runnable> waiting = new java.util.ArrayList<>();

    private AdbClient() {}

    /**
     * Installed AND trusted: the real MG4 ADB runs as the system user, so it is signed with the same platform key as
     * the launcher (or is a system app). Any other app using the same package name is ignored, never bound.
     */
    public static boolean installed(Context c) {
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(PKG, 0);
            boolean sameKey = pm.checkSignatures(c.getPackageName(), PKG) == android.content.pm.PackageManager.SIGNATURE_MATCH;
            boolean system = (ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!sameKey && !system) Diag.put("adb.client", PKG + " installed but not signed with the platform key: ignored");
            return sameKey || system;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Preference of the settings item (off by default): only shows the switches, never changes ADB by itself. */
    private static final String K_ITEM = "debugAdbItem";

    public static boolean itemOn(Context c) {
        return com.mg4.launcher.ui.Prefs.sp(c).getBoolean(K_ITEM, false);
    }

    public static void setItemOn(Context c, boolean on) {
        com.mg4.launcher.ui.Prefs.sp(c).edit().putBoolean(K_ITEM, on).apply();
        Diag.put("adb.item", on ? "shown (switches visible, nothing changed)" : "hidden (ADB state left as it is)");
        if (!on) release(c);
    }

    public static boolean openApp(Context c) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(PKG);
            if (i == null) return false;
            c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Connection to the service (once, kept while the settings are open). */
    private static synchronized void ensure(Context c, Runnable then) {
        IBinder b = binder;
        if (b != null && b.isBinderAlive()) {
            then.run();
            return;
        }
        waiting.add(then);
        if (bound) {   // bound but not (or no longer) connected: whoever waits is released after 4 s
            MAIN.postDelayed(AdbClient::releaseWaiting, 4000);
            return;
        }
        conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName n, IBinder s) {
                java.util.List<Runnable> w;
                synchronized (AdbClient.class) {
                    binder = s;
                    w = new java.util.ArrayList<>(waiting);
                    waiting.clear();
                }
                for (Runnable r : w) r.run();
            }

            @Override
            public void onServiceDisconnected(ComponentName n) {
                binder = null;
            }
        };
        try {
            bound = installed(c) && c.getApplicationContext().bindService(new Intent(ACTION).setPackage(PKG), conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable e) {
            bound = false;
        }
        if (!bound) {
            java.util.List<Runnable> w = new java.util.ArrayList<>(waiting);
            waiting.clear();
            conn = null;
            for (Runnable r : w) r.run();   // binder stays null: the caller sees the error
            return;
        }
        // no answer within 4 s: whoever waits is released
        MAIN.postDelayed(AdbClient::releaseWaiting, 4000);
    }

    private static void releaseWaiting() {
        java.util.List<Runnable> w;
        synchronized (AdbClient.class) {
            w = new java.util.ArrayList<>(waiting);
            waiting.clear();
        }
        for (Runnable r : w) r.run();
    }

    /** Disconnection (settings closed). */
    public static synchronized void release(Context c) {
        if (bound && conn != null) {
            try {
                c.getApplicationContext().unbindService(conn);
            } catch (Throwable ignored) {
            }
        }
        bound = false;
        conn = null;
        binder = null;
        waiting.clear();
    }

    public static void state(Context c, Cb cb) {
        call(c, STATE, false, cb);
    }

    /** Only after the user's switch and confirmation (settings). */
    public static void usb(Context c, boolean on, Cb cb) {
        call(c, USB, on, cb);
    }

    /** Only after the user's switch and confirmation (settings); port 0 = the one chosen in MG4 ADB. */
    public static void wifi(Context c, boolean on, Cb cb) {
        call(c, WIFI, on, cb);
    }

    public static boolean busy() {
        return busy;
    }

    private static void call(Context c, int code, boolean on, Cb cb) {
        if (code != STATE) busy = true;
        ensure(c, () -> new Thread(() -> {
            IBinder b = binder;
            Bundle out = null;
            String err = null;
            if (b == null) err = bound ? "MG4 ADB service not responding" : "MG4 ADB not reachable (missing or permission denied)";
            else {
                Parcel d = Parcel.obtain(), r = Parcel.obtain();
                try {
                    d.writeInterfaceToken(DESC);
                    if (code == USB) d.writeInt(on ? 1 : 0);
                    if (code == WIFI) {
                        d.writeInt(on ? 1 : 0);
                        d.writeInt(0);
                    }
                    b.transact(code, d, r, 0);
                    r.readException();
                    out = r.readInt() != 0 ? Bundle.CREATOR.createFromParcel(r) : null;
                    if (out == null) err = "empty answer";
                } catch (SecurityException e) {
                    err = "permission denied (signature different from MG4 ADB?)";
                } catch (Throwable e) {
                    err = e.getClass().getSimpleName();
                } finally {
                    d.recycle();
                    r.recycle();
                }
            }
            if (code != STATE) {
                busy = false;
                String what = code == USB ? "usb" : "wifi";
                String outcome = out == null ? "error" : out.getString(K_OUTCOME, "?");
                String reason = out == null ? err : out.getString(K_REASON, "");
                // never the IP in the log
                Diag.put("adb.launcher", what + " " + (on ? "on" : "off") + " requested by the user · outcome " + outcome
                        + (reason == null || reason.isEmpty() ? "" : " · " + reason));
            }
            final Bundle fb = out;
            final String fe = err;
            MAIN.post(() -> cb.done(fb, fe));
        }, "mg4-adb").start());
    }

    /** "ip:port" text for the screen (null if the IP is missing or Wi-Fi ADB is off). Never logged. */
    public static String address(Bundle b) {
        if (b == null || !b.getBoolean(K_WIFI)) return null;
        String ip = b.getString(K_IP, "");
        return ip == null || ip.isEmpty() ? null : ip + ":" + b.getInt(K_PORT);
    }

    /** The settings page uses the connection (the function check does not close it). */
    private static volatile boolean uiOpen;

    public static void markUi(boolean open) {
        uiOpen = open;
    }

    /**
     * Function check selfcheck.debugAdb, from a worker thread (waits at most 6 s): [ok (null = absent/off), text].
     * Read only: calls state(), never usb/wifi. The IP is not written.
     */
    public static Object[] check(Context c, boolean itemOn) {
        if (!installed(c)) return new Object[]{null, "MG4 ADB not installed: the \"ADB debugging\" item is hidden"};
        if (!itemOn) return new Object[]{null, "MG4 ADB installed · \"ADB debugging\" item off in the settings (default): state not read"};
        final Bundle[] res = new Bundle[1];
        final String[] er = new String[1];
        java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        MAIN.post(() -> state(c, (b, err) -> {
            res[0] = b;
            er[0] = err;
            l.countDown();
        }));
        boolean done;
        try {
            done = l.await(6, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            done = false;
        }
        if (!uiOpen) MAIN.post(() -> release(c));
        Bundle b = res[0];
        if (!done) return new Object[]{false, "MG4 ADB installed but the service did not answer within 6 s"};
        if (b == null) return new Object[]{false, "MG4 ADB installed but the state cannot be read (" + er[0] + ")"};
        return new Object[]{true, "MG4 ADB " + b.getString(K_VERSION, "?") + " answers · ADB over USB "
                + (b.getBoolean(K_USB_AVAILABLE, true) ? (b.getBoolean(K_USB) ? "on" : "off") : "not available") + " · ADB over Wi-Fi "
                + (b.getBoolean(K_WIFI_AVAILABLE, true) ? (b.getBoolean(K_WIFI) ? "on (port " + b.getInt(K_PORT) + ")" : "off") : "not available")
                + " · state read back from MG4 ADB (the launcher changes nothing by itself)"};
    }
}
