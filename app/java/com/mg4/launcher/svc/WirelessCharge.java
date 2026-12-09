package com.mg4.launcher.svc;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

/**
 * Upstream 0.6.9/0.7.0: phone wireless charging icon next to Bluetooth and Wi-Fi in the status pill of the home. No
 * switch: it appears by itself while the pad charges (2) or warns (3-7); a car without the pad never shows it.
 * <p>
 * Read only. State: CarService property 0x2140f445 (CarBMSManager.ID_PHONE_WIRELESS_CHAEGER_WORKING_STATE, the same as
 * the SWI69 R45 SystemUI), read every 10 s while the launcher is visible. Values: 0 reserved/off, 1 waiting, 2 charging,
 * 3 over-voltage, 4 under-voltage, 5 foreign object, 6 over-temperature, 7 other fault, 8 blocked by the key system (PEPS).
 * <p>
 * Pad present: ICarConfigService.getWirelessChargingConfig (57), like the R45 SystemUI: 1, 2, 3 = present; 0 or -1 =
 * absent. Only if the configuration cannot be read: present after the first value other than 0.
 * <p>
 * Diag key "wirelessCharge".
 */
public final class WirelessCharge {
    public static final int HIDDEN = 0, CHARGING = 1, WARNING = 2;
    static final int STATE_PROP = 0x2140f445, CONFIG_CODE = 57;
    static final long POLL_MS = 10_000;
    static final String[] TEXT = {"0 off/reserved", "1 waiting", "2 charging", "3 over-voltage", "4 under-voltage",
            "5 foreign object", "6 over-temperature", "7 fault", "8 blocked by the key system"};

    /** For the home (on the main thread). */
    public interface Listener {
        void onWireless(int value);
    }

    private static volatile int value = Integer.MIN_VALUE, config = Integer.MIN_VALUE;
    /** First value other than 0 seen (fallback if the configuration cannot be read). */
    private static volatile boolean seen;
    private static volatile boolean fodToastDone;
    private static volatile String why = "not read yet";
    private static volatile Listener ui;
    private static volatile VehicleClient vehicle;
    private static Handler bg;
    private static boolean polling;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private WirelessCharge() {}

    /** Once per process (MainActivity). */
    public static synchronized void start(VehicleClient v) {
        vehicle = v;
        if (bg != null) return;
        HandlerThread t = new HandlerThread("mg4-wireless");
        t.start();
        bg = new Handler(t.getLooper());
    }

    /** Launcher visible: read now and every 10 s. */
    public static synchronized void resume() {
        if (bg == null || polling) return;
        polling = true;
        bg.postDelayed(POLL, 2_000);
    }

    /** Launcher in the background: no reads (the icon is only on the home). TODO(phase 3): top panel also shows it. */
    public static synchronized void pause() {
        if (bg == null) return;
        polling = false;
        bg.removeCallbacks(POLL);
    }

    private static final Runnable POLL = new Runnable() {
        @Override
        public void run() {
            read();
            Handler h = bg;
            synchronized (WirelessCharge.class) {
                if (polling && h != null) h.postDelayed(this, POLL_MS);
            }
        }
    };

    static void read() {
        VehicleClient v = vehicle;
        if (config == Integer.MIN_VALUE && v != null) {
            int c = v.configValue(CONFIG_CODE);
            if (c != Integer.MIN_VALUE) {
                config = c;
                Diag.put("wirelessCharge.config", configText());
                setListener(ui);   // presence may have changed what the icon shows
            }
        }
        CarProps cp = VehicleClient.carProps();
        if (cp == null || !cp.ready()) {
            why = "CarService not ready";
            return;
        }
        Boolean av = cp.available(STATE_PROP);
        if (Boolean.FALSE.equals(av)) {
            why = "property absent on this car";
            return;
        }
        if (av == null) {
            why = "car property list not read yet";
            return;
        }
        int w = cp.getIntQuiet(STATE_PROP);
        if (w == Integer.MIN_VALUE) {
            why = "read failed";
            return;
        }
        why = "read every 10 s";
        update(w);
    }

    static synchronized void update(int v) {
        int before = value;
        if (v == before) return;
        value = v;
        if (v != 0) seen = true;
        Diag.put("wirelessCharge", "value " + text(v) + " (before " + (before == Integer.MIN_VALUE ? "not read" : text(before))
                + ") · pad " + configText() + " · icon " + stateText(shownState(v)));
        Listener l = ui;
        if (l != null) MAIN.post(() -> l.onWireless(v));
    }

    public static void setListener(Listener l) {
        ui = l;
        int v = value;
        if (l != null && v != Integer.MIN_VALUE) MAIN.post(() -> l.onWireless(v));
    }

    /** Removes the listener only if it is still this one (a rebuilt home may already have set its own). */
    public static void clearListener(Listener l) {
        if (ui == l) ui = null;
    }

    /** Pad present: from the car configuration (57) or, if it cannot be read, after the first value other than 0. */
    public static boolean present() {
        int c = config;
        if (c != Integer.MIN_VALUE) return c >= 1 && c <= 3;
        return seen;
    }

    /** What the icon shows for a value, with the pad present. */
    static int state(int v) {
        if (v == 2) return CHARGING;
        if (v >= 3 && v <= 7) return WARNING;
        return HIDDEN;   // 0, 1, 8 and unknown values
    }

    /** What the icon really shows: never without the pad. */
    public static int shownState(int v) {
        if (v == Integer.MIN_VALUE || !present()) return HIDDEN;
        return state(v);
    }

    /** The "foreign object" message is shown only once per process. */
    public static synchronized boolean takeFodToast() {
        if (fodToastDone) return false;
        fodToastDone = true;
        return true;
    }

    static String text(int v) {
        return v >= 0 && v < TEXT.length ? TEXT[v] : v + " (unknown)";
    }

    static String stateText(int s) {
        return s == CHARGING ? "charging" : s == WARNING ? "warning" : "hidden";
    }

    static String configText() {
        int c = config;
        if (c == Integer.MIN_VALUE) return seen ? "present (first value other than 0, configuration not read)" : "configuration not read";
        return (c >= 1 && c <= 3 ? "present" : "absent") + " (getWirelessChargingConfig = " + c + ")";
    }

    /** Feature check: {available, text}. */
    public static Object[] check() {
        int v = value;
        if (v == Integer.MIN_VALUE) return new Object[]{false, "not available: " + why + " · pad " + configText()};
        return new Object[]{true, "pad " + configText() + " · icon " + stateText(shownState(v)) + " · value " + text(v) + " · " + why};
    }
}
