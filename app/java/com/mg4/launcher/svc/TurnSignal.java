package com.mg4.launcher.svc;

/**
 * Turn signal lever, read on demand (ported from upstream 1.1.0 / 0.5.3).
 * <p>
 * The car's AVM publishes the lever in the system property {@code arcsoft.avm.mCurCarTurnLamp}: 0 off, 1 left,
 * 2 right, 3 hazard. {@code android.os.SystemProperties} is not in the SDK: read by reflection. On the SWI69 R45 the
 * AVM is not in the stock firmware, so the property may be missing: then the lever comes from CarService
 * (CarAdapterLampManager.getTurnSignal, property 557880102, same values). {@link #source()} says which one, for the log.
 */
public final class TurnSignal {

    public static final int OFF = 0, LEFT = 1, RIGHT = 2, HAZARD = 3;

    private static final String PROP = "arcsoft.avm.mCurCarTurnLamp";
    static final int CAR_TURN_SIGNAL = 557880102;
    private static volatile String source = "";

    private static java.lang.reflect.Method getter;
    private static boolean probed;

    private TurnSignal() {
    }

    /** Current lever state; {@link #OFF} if it cannot be read. */
    public static int read() {
        String value = value(PROP);
        if (!value.isEmpty()) {
            source = "AVM";
            try {
                return clean(Integer.parseInt(value.trim()));
            } catch (Throwable e) {
                return OFF;
            }
        }
        CarProps p = VehicleClient.carProps();
        int n = p == null ? Integer.MIN_VALUE : p.getIntQuiet(CAR_TURN_SIGNAL);
        if (n == Integer.MIN_VALUE) {
            source = "not readable";
            return OFF;
        }
        source = "CarService";
        return clean(n);
    }

    static int clean(int n) {
        return n == LEFT || n == RIGHT || n == HAZARD ? n : OFF;
    }

    /** Where the last lever reading came from (AVM, CarService, not readable). */
    public static String source() {
        return source;
    }

    private static volatile String bootId;

    /** Kernel boot id: changes at every power-on. Empty if it cannot be read. */
    public static String bootId() {
        String b = bootId;
        if (b != null) return b;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream("/proc/sys/kernel/random/boot_id"), "UTF-8"))) {
            String line = r.readLine();
            b = line == null ? "" : line.trim();
        } catch (Throwable e) {
            b = "";
        }
        bootId = b;
        return b;
    }

    private static synchronized String value(String key) {
        try {
            if (!probed) {
                probed = true;
                Class<?> sp = Class.forName("android.os.SystemProperties");
                getter = sp.getMethod("get", String.class, String.class);
            }
            if (getter == null) return "";
            Object v = getter.invoke(null, key, "");
            return v == null ? "" : (String) v;
        } catch (Throwable e) {
            return "";
        }
    }
}
