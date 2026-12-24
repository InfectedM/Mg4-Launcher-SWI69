package com.mg4.launcher.energy;

import android.content.Context;

import com.mg4.launcher.svc.CarBms;
import com.mg4.launcher.svc.SelfCheck;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Charging data and commands of the built-in energy screen (from MG4 Energia, CarBackend, SWI69 only). It reuses the
 * launcher connections instead of opening new ones:
 * <ul>
 *   <li>the CarService "bms" manager of {@link VehicleClient} ({@link CarBms}): charging, schedule, heating, V2L, and
 *       through the same connection the "advanced_assisted_driving" (consumption) and "info" (V2L and battery
 *       configuration) managers;</li>
 *   <li>{@link VehicleClient}: speed, gear (car state service, 1 = P), car switched on and outside temperature.</li>
 * </ul>
 * Without the launcher's vehicle client (never in practice: the home creates it at start) a CarBms of its own is used
 * and gear and ignition stay unknown, so no command can be sent.
 */
public final class EnergyCar {
    /** Commands (values as the car wants them). */
    public enum Cmd {
        /** Charge limit: code 1..7 = 40..100 %. */
        LIMIT,
        /** AC charging current: 1..4 = 6, 8, 16 A, max. */
        CURRENT,
        /** Charging: 1 start, 2 stop. */
        CHARGE,
        /** Scheduled charging: 1 on, 2 off, 3 on and continues to the limit. */
        SCHEDULE,
        /** Scheduled charging start: hours and minutes. */
        SCHEDULE_START,
        /** Scheduled charging end: hours and minutes. */
        SCHEDULE_STOP,
        /** Start and end in minutes from midnight. Enable only after both read back. */
        SCHEDULE_WINDOW,
        UNLOCK,
        /** Smart battery heating: 1 on, 2 off. */
        HEAT,
        /** V2L discharge: 1 start, 2 stop. */
        V2L,
        /** V2L minimum level: code 1..7 = 20..80 %. */
        V2L_LIMIT
    }

    // CarBMSManager (IDs of the SWI69 R45 firmware)
    static final int CHRG_STS = CarBms.CHRG_STS, PACK_SOC = CarBms.PACK_SOC_DSP, PACK_SOC_V = CarBms.PACK_SOC_INVALID,
            VEH_RNG = 0x2140f41c,
            VEH_RNG_V = 0x2120f427, ESTD_RNG = 0x2140f416, ESTD_RNG_V = 0x2120f425, RMNNG = 0x2140f417,
            RMNNG_V = 0x2120f426, PACK_VOL = 0x2160f406, PACK_VOL_V = 0x2140f433, PACK_CRNT = 0x2160f407,
            PACK_CRNT_V = 0x2120f423, SP_RSN = 0x2140f415, CRNT = 0x2140f40b, TRGT_SOC = 0x2140f40c, CTRL = 0x2140f412,
            LOCK = 0x2140f413, DOOR = 0x2140f43b, RES = 0x2140f40d, RES_ST_H = 0x2140f40e, RES_ST_M = 0x2140f40f,
            RES_SP_H = 0x2140f410, RES_SP_M = 0x2140f411, PILE = 0x2140f42a, HEAT = 0x2140f429, V2X = 0x2140f430,
            V2X_SP_SOC = 0x2140f42f, V2X_RESULT = 0x2140f431, DIS_TIME = 0x2140f42b, DIS_TIME_V = 0x2140f42c,
            DIS_RNG = 0x2140f42d, DIS_RNG_V = 0x2140f42e, PER_KM = 0x2160f41d, PER_KM_V = 0x2140f440, DIST_UNIT = 0x2140f439;
    // CarAdvancedAssistedDrivingManager: consumption (kWh); variants used by the original app for some configurations
    static final int TOT_START = 0x2160a19a, TOT_CHARGE = 0x2160a199, ACC_START = 0x2160a198, ACC_CHARGE = 0x2160a197,
            REGEN_START = 0x2160a1a1, REGEN_CHARGE = 0x2160a1a2, REGEN_KM_START = 0x2160a1a3, REGEN_KM_CHARGE = 0x2160a1a4,
            TOT_START_2 = 0x2160a1bc, TOT_CHARGE_2 = 0x2160a1bb, ACC_START_2 = 0x2160a1c2, ACC_CHARGE_2 = 0x2160a1c1,
            REGEN_START_2 = 0x2160a1c0, REGEN_CHARGE_2 = 0x2160a1bf;
    // CarInfoManager: configuration bytes
    static final int INFO_BATTERY = 0x21704244, INFO_CHARGER = 0x21704261;

    private final Context ctx;
    private CarBms own;
    private final java.util.Set<Integer> unsupported = java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    EnergyCar(Context c) {
        ctx = c.getApplicationContext();
    }

    private static VehicleClient vehicle() {
        return SelfCheck.vehicle();
    }

    /** The launcher's battery manager, or one of our own (started at the first use). */
    private synchronized CarBms bms() {
        VehicleClient v = vehicle();
        CarBms b = v != null ? v.bms() : null;
        if (b != null) return b;
        if (own == null) {
            own = new CarBms(ctx);
            own.start();
        }
        return own;
    }

    String name() {
        CarBms b = bms();
        return "CarService " + (b.isReady() ? "connected" : "not connected") + (vehicle() != null ? " (launcher connection)"
                : " (own connection: gear and ignition unknown)");
    }

    void start() {
        bms();
    }

    // ---- readings ----------------------------------------------------------------------------------------------------

    private int i(EnergyState s, CarBms b, int id, String what) {
        int v = b.getInt(id);
        if (v == Integer.MIN_VALUE) {
            if (!b.supported(id)) s.errors.put(what, "not available");
            return -1;
        }
        return v;
    }

    private float f(CarBms b, int id) {
        return b.getFloat(id);
    }

    /** Boolean validity (0x2120f4xx family): true = NOT valid, as in the original app. */
    private boolean validB(CarBms b, int id) {
        return Boolean.FALSE.equals(b.getBool(id));
    }

    /** Integer validity: 0 = valid. */
    private boolean validI(CarBms b, int id) {
        return b.getInt(id) == 0;
    }

    /** Property of another SAIC manager (aad): getProperty(Class, id, 0), or getGlobalProperty(Class, id). */
    private Object other(EnergyState s, Object m, Class<?> type, int id, String what) {
        if (m == null || unsupported.contains(id)) return null;
        try {
            Object v;
            try {
                v = m.getClass().getMethod("getProperty", Class.class, int.class, int.class).invoke(m, type, id, 0);
            } catch (NoSuchMethodException e) {
                v = m.getClass().getMethod("getGlobalProperty", Class.class, int.class).invoke(m, type, id);
            }
            if (v == null) unsupported.add(id);
            return v;
        } catch (Throwable e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            if (c instanceof NullPointerException || c instanceof IllegalArgumentException) unsupported.add(id);
            s.errors.put(what, c.getClass().getSimpleName());
            return null;
        }
    }

    private float otherF(EnergyState s, Object m, int id, String what) {
        Object v = other(s, m, Float.class, id, what);
        return v instanceof Float ? (Float) v : Float.NaN;
    }

    private static int infoByte(Object m, int id) {
        if (m == null) return -1;
        try {
            byte[] b = (byte[]) m.getClass().getMethod("getByteProperty", int.class).invoke(m, id);
            return b == null || b.length == 0 ? -1 : b[b.length - 1];   // as the original app: the last byte
        } catch (Throwable e) {
            return -1;
        }
    }

    /** Reads everything (worker thread: binder calls). */
    EnergyState read() {
        EnergyState s = new EnergyState();
        s.at = System.currentTimeMillis();
        CarBms b = bms();
        s.bmsSession = b.session();
        if (s.bmsSession == null) {
            s.errors.put("service", "CarService not connected");
            return s;
        }
        int r = b.getInt(VEH_RNG);
        if (validB(b, VEH_RNG_V) && r != Integer.MIN_VALUE) s.range = r;
        int rl = b.getInt(ESTD_RNG);
        if (validB(b, ESTD_RNG_V) && rl != Integer.MIN_VALUE) s.rangeAtLimit = rl;
        int rm = b.getInt(RMNNG);
        if (validB(b, RMNNG_V) && rm != Integer.MIN_VALUE) s.remainMin = rm;
        float v = f(b, PACK_VOL);
        if (validI(b, PACK_VOL_V)) s.packV = v;
        float a = f(b, PACK_CRNT);
        if (validB(b, PACK_CRNT_V)) s.packA = a;
        s.stopReason = i(s, b, SP_RSN, "stop reason");
        s.door = i(s, b, DOOR, "charging flap");
        s.resPile = i(s, b, PILE, "schedule.chargers");
        s.v2xResult = i(s, b, V2X_RESULT, "V2L.result");
        int dt = b.getInt(DIS_TIME);
        if (validI(b, DIS_TIME_V) && dt != Integer.MIN_VALUE) s.dischMin = dt;
        int dr = b.getInt(DIS_RNG);
        if (validI(b, DIS_RNG_V) && dr != Integer.MIN_VALUE) s.dischRange = dr;
        float pk = f(b, PER_KM);
        if (validI(b, PER_KM_V) && pk > 0) s.perKm = pk;
        s.distUnit = i(s, b, DIST_UNIT, "unit");

        Object aad = b.manager("advanced_assisted_driving");
        s.totStart = pick(s, aad, TOT_START, TOT_START_2);
        s.totCharge = pick(s, aad, TOT_CHARGE, TOT_CHARGE_2);
        s.accStart = pick(s, aad, ACC_START, ACC_START_2);
        s.accCharge = pick(s, aad, ACC_CHARGE, ACC_CHARGE_2);
        s.regenStart = pick(s, aad, REGEN_START, REGEN_START_2);
        s.regenCharge = pick(s, aad, REGEN_CHARGE, REGEN_CHARGE_2);
        s.regenKmStart = otherF(s, aad, REGEN_KM_START, "consumption.regen");
        s.regenKmCharge = otherF(s, aad, REGEN_KM_CHARGE, "consumption.regen");

        readControls(s, b);
        if (!s.connected) {
            EnergyState lost = new EnergyState();
            lost.at = s.at;
            lost.errors.put("service", "CarService connection changed during read");
            return lost;
        }
        return s;
    }

    /** Keep trips to unrelated services, history, file I/O and UI notifications out of the
     * interval between reading the command inputs and writing the requested property. */
    EnergyState readForCommand() {
        EnergyState s = new EnergyState();
        CarBms b = bms();
        s.bmsSession = b.session();
        if (s.bmsSession != null) readControls(s, b);
        return s.connected ? s : new EnergyState();
    }

    private void readControls(EnergyState s, CarBms b) {
        // V2L present: charger byte = 0 (as the original app); limit settable: battery 7 or 9 (E0)
        Object info = b.manager("info");
        int charger = infoByte(info, INFO_CHARGER);
        s.v2lPresent = charger < 0 ? null : charger == 0;
        int battery = infoByte(info, INFO_BATTERY);
        s.limitSettable = battery < 0 ? null : battery == 7 || battery == 9;

        float soc = f(b, PACK_SOC);
        if (validB(b, PACK_SOC_V)) s.soc = soc;
        s.resCtrl = i(s, b, RES, "schedule");
        s.resStH = i(s, b, RES_ST_H, "schedule.start");
        s.resStM = i(s, b, RES_ST_M, "schedule.start");
        s.resSpH = i(s, b, RES_SP_H, "schedule.end");
        s.resSpM = i(s, b, RES_SP_M, "schedule.end");
        s.currentCode = i(s, b, CRNT, "AC current");
        s.limitCode = i(s, b, TRGT_SOC, "charge limit");
        s.heat = i(s, b, HEAT, "battery heating");
        s.lock = i(s, b, LOCK, "plug lock");
        s.v2xLimitCode = i(s, b, V2X_SP_SOC, "V2L.limit");
        s.v2x = i(s, b, V2X, "V2L");
        s.ctrl = i(s, b, CTRL, "charging start");
        s.status = i(s, b, CHRG_STS, "charging status");
        readCar(s);
        s.connected = b == bms() && s.bmsSession == b.session();
    }

    /** First readable ID between the main one and the variant (NaN if none). */
    private float pick(EnergyState s, Object aad, int id, int alt) {
        float v = otherF(s, aad, id, "consumption");
        if (Float.isNaN(v)) v = otherF(s, aad, alt, "consumption");
        return v;
    }

    /** Speed, gear, ignition and outside temperature from the launcher's vehicle client. */
    private void readCar(EnergyState s) {
        VehicleClient v = vehicle();
        if (v == null) return;
        try {
            int g = v.gearState();
            if (g >= 0 && g <= 11) {
                s.gear = g;
                s.gearKnown = true;
                int gear = VehicleClient.gear();
                s.parked = g == VehicleClient.GEAR_P
                        && (gear == Integer.MIN_VALUE || gear == VehicleClient.GEAR_PARK);
            }
        } catch (Throwable e) {
            s.errors.put("gear", e.getClass().getSimpleName());
        }
        try {
            int on = v.carOnNow();   // 1 on, 0 off, -1 unknown (does not block the commands)
            s.canCommand = on == 1 ? Boolean.TRUE : on == 0 ? Boolean.FALSE : null;
        } catch (Throwable e) {
            s.errors.put("ignition", e.getClass().getSimpleName());
        }
        s.plug = v.chargePlugNow();
        s.speedKmh = VehicleClient.speedKmh();
        float out = v.last().outsideTemp;
        if (out > -100 && out < 100) s.outside = out;
    }

    // ---- commands ----------------------------------------------------------------------------------------------------

    boolean current(EnergyState origin) {
        return origin.connected && origin.bmsSession != null && bms().session() == origin.bmsSession;
    }

    /** Sends a command (worker thread). Null if sent, otherwise the reason. */
    String send(EnergyState before, Cmd cmd, int a, int b, java.util.function.BooleanSupplier valid) {
        CarBms car = bms();
        if (!before.connected || before.bmsSession == null || car.session() != before.bmsSession)
            return "CarService connection changed";
        Writer m = (id, value) -> car == bms() && car.session() == before.bmsSession
                && (id != RES || scheduleMatches(car, before, cmd))
                && valid.getAsBoolean() && car.setInt(before.bmsSession, id, value);
        return write(m, before.resCtrl, cmd, a, b) ? null : "not sent or connection changed (see bms.command)";
    }

    // Check immediately before changing or reapplying the mode. When editing one
    // endpoint the other must still match, even if the car latches edits on reapply.
    private static boolean scheduleMatches(CarBms car, EnergyState before, Cmd cmd) {
        return (cmd == Cmd.SCHEDULE_START || car.getInt(RES_ST_H) == before.resStH && car.getInt(RES_ST_M) == before.resStM)
                && (cmd == Cmd.SCHEDULE_STOP || car.getInt(RES_SP_H) == before.resSpH && car.getInt(RES_SP_M) == before.resSpM)
                && car.getInt(RES) == before.resCtrl;
    }

    interface Writer {
        boolean setInt(int id, int value);
    }

    static boolean write(Writer m, int scheduleMode, Cmd cmd, int a, int b) {
        boolean ok;
        switch (cmd) {
            case LIMIT:
                ok = m.setInt(TRGT_SOC, a);
                break;
            case CURRENT:
                ok = m.setInt(CRNT, a);
                break;
            case CHARGE:
                ok = m.setInt(CTRL, a);
                break;
            case SCHEDULE:
                ok = m.setInt(RES, a);
                break;
            case UNLOCK:
                ok = m.setInt(LOCK, 2);
                break;
            case SCHEDULE_WINDOW:
                ok = m.setInt(RES_ST_H, a / 60) && m.setInt(RES_ST_M, a % 60)
                        && m.setInt(RES_SP_H, b / 60) && m.setInt(RES_SP_M, b % 60);
                break;
            case SCHEDULE_START:
                ok = m.setInt(RES_ST_H, a) && m.setInt(RES_ST_M, b);
                if (ok) ok = reapplySchedule(m, scheduleMode);
                break;
            case SCHEDULE_STOP:
                ok = m.setInt(RES_SP_H, a) && m.setInt(RES_SP_M, b);
                if (ok) ok = reapplySchedule(m, scheduleMode);
                break;
            case HEAT:
                ok = m.setInt(HEAT, a);
                break;
            case V2L:
                ok = m.setInt(V2X, a);
                break;
            case V2L_LIMIT:
                ok = m.setInt(V2X_SP_SOC, a);
                break;
            default:
                return false;
        }
        return ok;
    }

    /** Reapply only the mode that was confirmed, through the same guarded writer. */
    private static boolean reapplySchedule(Writer m, int mode) {
        android.os.SystemClock.sleep(50);
        return (mode == 1 || mode == 3) && m.setInt(RES, mode);
    }
}
