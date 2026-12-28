package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import com.mg4.launcher.climate.CarAdapterBackend;
import com.mg4.launcher.climate.ClimateLimits;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

import static android.os.SystemClock.elapsedRealtime;

/**
 * Vehicle, SWI69 version (EH32 Color Radio). Same interface as the SWI68 version, but with the SWI69 services:
 * <ul>
 *   <li>com.saicmotor.caradapter: "hub" (ICarAdapterService.queryClient(code)) that returns the binders for
 *       charging, climate, lights, configuration, cluster and vehicle settings, like the original home (carapi);</li>
 *   <li>"bms" battery manager of the CarService (CarBms): percentage, power and charging commands, like the
 *       Charging management page of the Energy app (com.saicmotor.saicev, EH32 EU/UK boards);</li>
 *   <li>CarService properties (CarProps): tyre pressure and inside temperature.</li>
 * </ul>
 */
public final class VehicleClient {
    private static final String PKG = "com.saicmotor.caradapter";
    private static final String ACTION = "com.saicmotor.caradapter.CarAdapterService";

    private static final String HUB = "com.saicmotor.carapi.ICarAdapterService";
    private static final int HUB_QUERY_CLIENT = 1;
    private static final int BIND_EV = 4, BIND_HVAC = 7, BIND_CONFIG = 2, BIND_LAMP = 13, BIND_IPK = 5, BIND_VS = 8;

    private static final String EV = "com.saicmotor.carapi.ev.ICarEvService";
    private static final int EV_PERCENT = 3;          // int  getChargePercentChange
    private static final int EV_STATUS = 4;           // int  getChargeStatus (same codes as SWI68)
    private static final int EV_REMAIN_TIME = 6;      // int  getChargingRemainTime (minutes)
    private static final int EV_DISCHG_TIME = 7;      // int  getDisChargingRemainTime
    private static final int EV_UNITS = 11;           // int  getDistanceUnits (0 = km, 1 = miles)
    private static final int EV_RANGE = 12;           // int  getCurrentRange
    private static final int EV_CHG_CTRL = 20;        // int  getChargeCtrlStatus
    private static final int EV_DISCHG_CTRL = 24;     // int  getDisChargeCtrl
    /** AC charging currents allowed by the car (codes 1..4, CarBMSManager.ALTNG_CHRG_CRNT_*). */
    public static final String[] CURRENT_LABELS = {"6 A", "8 A", "16 A", "Max"};

    private static final String AC = "com.saicmotor.carapi.hvac.ICarHvacService";
    private static final int AC_SWITCH_POWER = 5;     // void switchHvacPowerStatus()
    private static final int AC_GET_POWER = 6;        // bool getHvacPowerStatus
    private static final int AC_SWITCH_AUTO = 9;      // void switchAutoStatus()
    private static final int AC_GET_AUTO = 10;        // bool getAutoStatus
    private static final int AC_SET_FAN = 19;         // void setFanSpeed(int)
    private static final int AC_GET_FAN = 20;         // int  getFanSpeed
    private static final int AC_GET_DRV_TEMP = 22;    // float getDriverTemperature
    private static final int AC_GET_OUT_TEMP = 25;    // float getOutSideTemperature
    private static final int AC_SWITCH_AC = 7, AC_GET_AC = 8;                 // switchACStatus / getACStatus
    private static final int AC_SWITCH_DEFROST = 27, AC_GET_DEFROST = 28;     // windscreen
    // recirculation, like the climate bar of the original home: "toggle" without arguments; 0 inside, 1 outside, 2 auto
    private static final int AC_SWITCH_LOOP = 15, AC_GET_LOOP = 16;
    /** 0.4.2 (point 9): like the original EH32 climate app: seats switchSeatHeatStatus(1 left / 2 right), getSeatHeatStatus(side);
     *  steering wheel setSteeringWheelHeatStatus(1) which toggles, getSteeringWheelHeatStatus (3 = on). */
    private static final int AC_SWITCH_SEAT_HEAT = 31, AC_GET_SEAT_HEAT = 32, AC_SET_WHEEL_HEAT = 70, AC_GET_WHEEL_HEAT = 71;

    // fog lights, like the original car screen: set(1) = "pressed" (toggles), get 1 = on
    private static final String LAMP = "com.saicmotor.carapi.lamp.ICarLampService";
    private static final int LAMP_SET_REAR_FOG = 30, LAMP_GET_REAR_FOG = 31, LAMP_SET_FRONT_FOG = 40, LAMP_GET_FRONT_FOG = 41;
    /** 0.4.2: dipped beam (0/1), position lights (3 = on), light switch (1 = dipped beam by hand), like the original home. */
    private static final int LAMP_GET_DIPD_BEAM = 42, LAMP_GET_SIDE_LIGHT = 43, LAMP_GET_SWITCH_POS = 44;
    private static final String CONFIG = "com.saicmotor.carapi.config.ICarConfigService";
    private static final int CONFIG_FRONT_FOG = 60;   // getFrontFrogConfigData: 0 = front fog lights present (not reliable: see CarFeatures.frontFog)
    // driving assistance, like the original Vehicle settings app of SWI69 R45 (ICarConfigService)
    private static final int CONFIG_LKA = 20;         // getLkaConfigData: 0 = LKA present, 1 absent
    private static final int CONFIG_ONE_PEDAL = 43;
    /** getRvcAvmConfigData, like the original SWI69 R45 home: 0 = no camera; 1, 2, 4 = EVS; 3 = AVM; 5 = cluster AVM. */
    private static final int CONFIG_RVC_AVM = 11;
    /** 0.4.2 (point 9): configuration used by the original EH32 climate app (HvacService/HvacMainFragment t11_eh32). */
    private static final int CONFIG_CAR_MODEL = 8, CONFIG_SEAT_HEAT = 23, CONFIG_WHEEL_HEAT = 52;
    /** Models for which the original climate app shows the heated steering wheel (AppCache.hasSteeringWheelHeatEH32CarModeConfig). */
    private static final int[] WHEEL_HEAT_MODELS = {69, 130, 131, 166, 173, 177, 132, 198, 200};   // getOnePedalConfig: 0 = One Pedal present (H17A), 1 absent
    private static final String VS = "com.saicmotor.carapi.vs.ICarVehicleSettingService";
    // LKA (getLasMode/setLasMode): 0 no request, 1 off, 2 LDW, 3 LDP, 4 LKA, 5 ELK
    private static final int VS_SET_LAS = 30, VS_GET_LAS = 31;
    // One Pedal: setSignalPedalState / getSignalPedalState (1 on, 0 off) / getSignalPedalEnable (inhibit:
    // 1 charge limit, 2 braking system, 3 conditions, 0 none)
    private static final int VS_SET_OPD = 162, VS_GET_OPD = 163, VS_GET_OPD_INHIBIT = 164;
    // keys of the "expected" state (different from the light codes: 31 is also the rear fog light)
    private static final int K_LKA = 80031, K_OPD = 80163;
    // driving assistant (ACC/TJA) and brake pedal (0.3.8 / 0.2.5): same car properties as SWI68
    private static final int VS_SET_ACC_TJA = 152, VS_GET_ACC_TJA = 153, VS_SET_PEDAL = 156, VS_GET_PEDAL = 157;
    private static final int K_PEDAL = 80157;
    // phase 5 (upstream 0.5.0): Custom drive mode items on the same service (setSteeringMode / getSteeringMode,
    // setPowerTrainCustomMode / getPowerTrainCustomMode). SWI69 (A9/EH32) values: power 2 Eco, 3 Normal, 4 Sport;
    // steering 1 Comfort, 2 Normal, 3 Sport. They only count with the drive mode Custom (7).
    private static final int VS_SET_STEERING = 154, VS_GET_STEERING = 155, VS_SET_POWERTRAIN = 177, VS_GET_POWERTRAIN = 178;
    private static final int K_STEER = 80155, K_POWER = 80178;
    private static final String IPK = "com.saicmotor.carapi.ipk.ICarIpkService";
    private static final int IPK_TYRE_UNIT = 29;      // 0 bar, 1 kPa, 2 psi (user's choice on the cluster)
    private static final int IPK_DAY_NIGHT = 23;      // 0.4.2: getClusterDayNightMode (only diagnostics tema.candidati)

    /** Fan like the launcher bar: 0 = climate off, 1..11, 15 = automatic. */
    public static final int FAN_OFF = 0, FAN_AUTO = 15;
    private static final int FAN_MIN = 1, FAN_MAX = 11;
    /** How long the value set by the user prevails over the readings (which arrive late). */
    private static final long HOLD_MS = 4000;

    /**
     * Temperature in the bar: MG4 EU/UK on SWI69 goes from 16 to 30 °C, with LO = 15.5 and HI = 30.5
     * (CarModel.isTempRange16to30CarModel of the original home). In the launcher: 15 = "LO", 31 = "HI".
     */
    public static final int TEMP_MIN = 15;   // "LO"
    public static final int TEMP_MAX = 31;   // "HI"

    /** Snapshot of the vehicle state read from the services. */
    public static final class State {
        public boolean connected;
        private IBinder adapterSession, climateSession;
        private Object bmsSession;

        public Object batterySession() {
            return bmsAvailable ? bmsSession : null;
        }
        /** 1.0.4: charging socket BMS_CHRG_PLUG_CNCTNIO (0 cable plugged in, 1 no, -1 not read). */
        public int plugProp = -1;
        /**
         * 0.4.5: true READY from SENSOR_EPTRDY (SAIC car state service, ICarStateService.getSensorEptrdyState):
         * 1 = READY, 0 = not in READY, -1 = unknown. Ignition (cluster on) is NOT READY.
         */
        public int ready = -1;
        public String readySource = "not read";
        /** 0.4.5: gear from the car state service (CarState: 1 P, 2 R, 3 N, 4-11 forward, 0 between two gears); -1 not read. */
        public int gear = -1;
        public float speedKmh = Float.NaN;
        public float soc = -1;            // %
        public int rangeKm = -1;
        public int chargingStatus = -1;   // SAIC codes (same as SWI68), see chargeText
        public int predictMinutes = -1;
        public float chargeKw = 0;
        public int chargeLimit = -1;      // % (converted from the SAIC code)
        public int chargeLimitCode = -1;  // 1..7
        public int currentLimit = -1;     // 1..4 (6 A, 8 A, 16 A, Max), 0 = unavailable
        public int chargeLock = -1;       // 0.4.0 (point 6): 1 locked, 2 unlocked, -1 not read
        public float bmsSoc = Float.NaN;  // only a validated pack reading can authorize V2L
        public int bmsStatus = -1;        // BMS_CHRG_STS for commands, distinct from EV chargingStatus
        public int bmsHeat = -1;          // BMS readback, 0 on / 1 off, never an optimistic tile value
        public int chargeControl = -1;    // 1 charging, 2 stopped, 3 preparing
        public int dischargeControl = -1; // same for V2L
        public int dischargeLimit = -1;   // % below which V2L stops
        public int dischargeMinutes = -1;
        public boolean bmsAvailable;
        public int distUnit = -1;         // 0 km, 1 miles (from the cluster)
        public int tyreUnitCluster = -1;  // cluster pressure unit: 0 bar, 1 kPa, 2 psi
        public int dischargeStatus = -1;
        public int loopMode = -1;         // recirculation: 0 inside, 1 outside, 2 auto, -1 not supported
        public int acTemp = -1, tempMin = TEMP_MIN, tempMax = TEMP_MAX;
        public int hvacPower = -1;
        public int acOn = -1, autoOn = -1, defrostOn = -1;   // 1 on, 0 off, -1 unknown
        public int seatLeft = -1, seatRight = -1;          // 0.4.2: level 0..3, -1 = button hidden (car without it or Hide chosen)
        public int wheelHeat = -1;                         // 0.4.2: 1 on, 0 off, -1 hidden
        /** 0.4.2: lights from the car: dipped beam 0/1, position lights (3 = on), switch (1 = by hand); -1 not read. */
        public int lowBeam = -1, sideLight = -1, lightSwitch = -1;
        /** 0.4.2 (point 7d): charge limit visible (car supports the command or Show chosen). */
        public boolean chargeLimitShown;
        /** 0.4.2 (point 7d): scheduled charging: mode 1 timed, 2 off, 3 up to the limit; -1 = the car does not support it. */
        public int schedMode = -1, schedStartH = -1, schedStartM = -1, schedEndH = -1, schedEndM = -1;
        public float[] tireBar = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};   // FL, FR, RL, RR
        public float insideTemp = Float.NaN;
        public String insideSource = "";            // 0.4.3: where the inside temperature comes from ("" = no valid source)
        public int rearFog = -1, frontFog = -1;           // 1 on, 0 off, -1 unavailable
        public boolean hasFrontFog;
        /** Camera configuration (getRvcAvmConfigData); Integer.MIN_VALUE until known. */
        public int cameraConfig = Integer.MIN_VALUE;
        public int lka = -1;              // 1 on, 0 off, -1 unavailable
        public int lkaMode = -1;          // raw value from the car (see VS_GET_LAS)
        /** Driving assistant (car values): 1 ACC, 2 TJA, 4 off; -1 unavailable. */
        public int accTja = -1;
        /** Brake pedal sensitivity: 1 Comfort, 0 Medium, 2 Sport; -1 unavailable. */
        public int pedal = -1;
        public int opd = -1;              // One Pedal Drive: 1 on, 0 off, -1 unavailable
        /** Smart battery heating (fork): 1 on, 0 off, -1 unavailable. */
        public int batHeat = -1;
        /** 0.4.14: drive mode (car value: 2 Eco, 3 Normal, 4 Sport, 6 Snow, 7 Custom) and regeneration
         *  (0 low, 1 medium, 2 high, 3 adaptive, 5 off, 6 One Pedal); -1 unavailable. */
        public int driveMode = -1, regen = -1;
        /** Phase 5: Custom mode items (car values: power 2 Eco, 3 Normal, 4 Sport; steering 1 Comfort, 2 Normal,
         *  3 Sport); -1 unavailable. */
        public int powertrain = -1, steering = -1;
        public int opdInhibit;            // OPD inhibit reason (1 charging, 2 system, 3 conditions), 0 none
        public int fanLevel = -1;         // 0 off, 1..max, 15 auto
        public int fanMin = FAN_MIN, fanMax = FAN_MAX;
        public float outsideTemp = -10000f;   // °C
        /** Car picture (upstream 0.6.5, only with the option on): high beam 0/1, turn signal lever 0-3; -1 not read. */
        public int highBeam = -1, lever = -1;
        /** Tyre temperature °C (FL, FR, RL, RR), only in P with the car picture option on. */
        public float[] tireTemp = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
        /** Traction battery voltage (V), -1 not read: tells whether the instant consumption can be shown. */
        public float batteryVolts = -1;
    }

    public interface Listener {
        void onVehicleState(State s);
    }

    private final Context ctx;
    private final ServiceLink hub;
    private final CarBms bms;
    private final Map<Integer, IBinder> subs = new HashMap<>();
    private final HandlerThread thread = new HandlerThread("mg4-vehicle");
    private Handler bg;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private volatile State last = new State();
    private final HvacRequests climate = new HvacRequests();
    private volatile boolean running;

    public VehicleClient(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        hub = new ServiceLink(ctx, "vehicle", ServiceLink.byAction(PKG, ACTION));
        bms = new CarBms(ctx);
        hub.setOnConnected(() -> {
            climate.clear();
            synchronized (subs) {
                subs.clear();
            }
            if (bg != null) bg.post(this::poll);
        });
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public State last() {
        return last;
    }

    /** A confirmation must not survive replacing either service, even between two polls. */
    public boolean sameConnection(State origin, boolean battery) {
        return origin.connected && origin.adapterSession != null && origin.adapterSession == hub.binder()
                && (!battery || origin.bmsAvailable && bms.isReady() && origin.bmsSession == bms.session());
    }

    /** Battery manager of the CarService (shared with the built-in energy screen: one connection only). */
    public CarBms bms() {
        return bms;
    }

    public void start() {
        if (running) return;
        running = true;
        if (bg == null) {
            thread.start();
            bg = new Handler(thread.getLooper());
            bg.post(() -> CarAdapterBackend.loadLimits(ctx));
            loop = new PollLoop(bg, this::poll, 2000);
            readyLoop = new PollLoop(bg, this::checkStartReady, DrivePolicy.ReadyWatch.INTERVAL_MS);
            powerLoop = new PollLoop(bg, this::readPower, POWER_MS);
        }
        hub.start();
        bms.start();
        loop.restart(0);
        restartPower();
    }

    public void stop() {
        pause();
        if (readyLoop != null) readyLoop.stop();
        hub.stop();
    }

    /** Suspend UI reads. The short start watch survives another activity covering HOME. */
    public void pause() {
        running = false;
        if (bg != null) {
            loop.stop();
            powerLoop.stop();
        }
    }

    public void resume() {
        if (bg == null || running) return;
        running = true;
        loop.restart(0);
        restartPower();
    }

    private PollLoop loop, readyLoop;
    private final DrivePolicy.ReadyWatch readyWatch = new DrivePolicy.ReadyWatch();

    /** Phase 5 (full diagnostics): sub-service of the hub by code, null if unavailable (read-only use). */
    public IBinder subService(int code) {
        try {
            return sub(code);
        } catch (Throwable e) {
            return null;
        }
    }

    private IBinder sub(int code) throws RemoteException {
        synchronized (subs) {
            IBinder b = subs.get(code);
            if (b != null && b.isBinderAlive()) return b;
        }
        IBinder h = hub.binder();
        if (h == null) return null;
        IBinder b = Rpc.callBinder(h, HUB, HUB_QUERY_CLIENT, p -> p.writeInt(code));
        if (b != null) {
            synchronized (subs) {
                subs.put(code, b);
            }
        }
        return b;
    }

    private void forget(int code) {
        if (code == BIND_HVAC) {
            climate.clear();
            CarAdapterBackend.cancelAcRestore();
        }
        synchronized (subs) {
            subs.remove(code);
        }
    }

    /**
     * Upstream 0.6.9: one ICarConfigService value by transaction code (e.g. 57 getWirelessChargingConfig), read only.
     * Integer.MIN_VALUE if the service is not connected or the answer is empty.
     */
    public int configValue(int code) {
        try {
            IBinder cfg = sub(BIND_CONFIG);
            if (cfg == null) return Integer.MIN_VALUE;
            Integer v = Rpc.call(cfg, CONFIG, code, Rpc.NONE, p -> p.dataAvail() >= 4 ? p.readInt() : null);
            return v == null ? Integer.MIN_VALUE : v;
        } catch (Exception e) {
            forget(BIND_CONFIG);
            return Integer.MIN_VALUE;
        }
    }

    /** Charge limit: code 1 = 40% … 7 = 100% (CarBMSManager.CHRG_TRGT_SOC_*). */
    static int limitPercent(int code) {
        if (code >= 1 && code <= 7) return (code + 3) * 10;
        return -1;
    }

    private static boolean ok(float v) {
        return !Float.isNaN(v);
    }

    private int distUnit = -1;

    private void poll() {
        State s = new State();
        s.adapterSession = hub.binder();
        s.connected = s.adapterSession != null;
        long now = android.os.SystemClock.uptimeMillis();
        if (s.connected) {
            try {
                IBinder e = sub(BIND_EV);
                if (e != null) {
                    s.soc = Rpc.callInt(e, EV, EV_PERCENT);
                    s.rangeKm = Rpc.callInt(e, EV, EV_RANGE);
                    s.chargingStatus = Rpc.callInt(e, EV, EV_STATUS);
                    s.predictMinutes = Rpc.callInt(e, EV, EV_REMAIN_TIME);
                    s.dischargeStatus = Rpc.callInt(e, EV, EV_DISCHG_CTRL);
                    if (isDischarging(s.chargingStatus)) s.dischargeMinutes = Rpc.callInt(e, EV, EV_DISCHG_TIME);
                    if (distUnit < 0) distUnit = Rpc.callInt(e, EV, EV_UNITS);
                    s.distUnit = distUnit;
                    Diag.put("vehicle.range", s.rangeKm + " (unit " + distUnit + ")");
                    Diag.put("vehicle.chargeState", s.chargingStatus);
                    Diag.put("vehicle.chargeMinutes", s.predictMinutes);
                    Diag.put("vehicle.chargeCommand(ev)", Rpc.callInt(e, EV, EV_CHG_CTRL));
                    Diag.put("vehicle.dischargeState(V2L)", s.dischargeStatus);
                }
            } catch (Exception ex) {
                Diag.error("charge", ex.toString());
                forget(BIND_EV);
            }
            try {
                IBinder a = sub(BIND_HVAC);
                if (a != null) {
                    s.climateSession = a;
                    boolean power = Rpc.callBool(a, AC, AC_GET_POWER);
                    boolean auto = Rpc.callBool(a, AC, AC_GET_AUTO);
                    float drv = Rpc.callFloat(a, AC, AC_GET_DRV_TEMP);
                    s.tempMin = CarAdapterBackend.calibratedTempMin();
                    s.tempMax = CarAdapterBackend.calibratedTempMax();
                    s.acTemp = CarAdapterBackend.tempFromCar(drv);
                    int speed = Rpc.callInt(a, AC, AC_GET_FAN);
                    s.fanMax = ClimateLimits.fanMax(CarAdapterBackend.calibratedFanMax());
                    s.hvacPower = power ? 1 : 0;
                    s.fanLevel = ClimateLimits.fanLevel(s.hvacPower, auto ? 1 : 0, speed, s.fanMax);
                    ClimateLimits.observeFan(s.hvacPower, auto ? 1 : 0, speed, s.fanMax);
                    s.outsideTemp = Rpc.callFloat(a, AC, AC_GET_OUT_TEMP);
                    // 0.9.3: invalid value (firmware flag, like the original SystemUI) or -40 for "no data": not shown
                    float rawOut = s.outsideTemp;
                    int outV = outValid;
                    // 0.3.8/0.2.5: here "no data" is 0, same as a real 0 °C: 0 is shown only if the car marks it valid
                    boolean outBad = outV == 1 || rawOut <= -39.5f || (rawOut == 0f && outV != 0);
                    if (outBad) s.outsideTemp = -10000f;
                    else lastOutside = rawOut;
                    Diag.put("climate.tempOutside", rawOut + (outV == Integer.MIN_VALUE ? "" : " · validity " + (outV == 0 ? "ok" : outV == 1 ? "NOT valid" : String.valueOf(outV)))
                            + (outBad ? " → hidden" : ""));
                    Diag.put("climate.tempDriver", drv);
                    Diag.put("climate.fan", speed + (auto ? " auto" : ""));
                    Diag.put("climate.power", power);
                    s.acOn = held(AC_GET_AC, Rpc.callBool(a, AC, AC_GET_AC) ? 1 : 0, now);
                    s.autoOn = held(AC_GET_AUTO, auto ? 1 : 0, now);
                    s.defrostOn = held(AC_GET_DEFROST, Rpc.callBool(a, AC, AC_GET_DEFROST) ? 1 : 0, now);
                    Diag.put("climate.ac/auto/defrost", s.acOn + " / " + s.autoOn + " / " + s.defrostOn);
                    if (loopSupported) {
                        try {
                            int loop = Rpc.callInt(a, AC, AC_GET_LOOP);
                            s.loopMode = held(AC_GET_LOOP, loop >= 0 && loop <= 2 ? loop : -1, now);
                            Diag.put("climate.recirc", loop + " (0 inside, 1 outside, 2 auto)");
                        } catch (Exception ex) {
                            loopSupported = false;   // no longer requested: the button stays hidden
                            Diag.put("climate.recirc", "not supported: " + ex.getClass().getSimpleName());
                        }
                    }
                }
            } catch (Exception ex) {
                // A partial HVAC read is not a valid OFF or a fresh command confirmation.
                s.hvacPower = s.fanLevel = s.acTemp = -1;
                s.acOn = s.autoOn = s.defrostOn = s.loopMode = -1;
                s.climateSession = null;
                s.outsideTemp = -10000f;
                Diag.error("climate", ex.toString());
                forget(BIND_HVAC);
            }
            readHeat(s, now);
            readCluster(s);
        }
        readLamps(s);
        s.bmsSession = bms.session();
        readBms(s);
        if (!sameConnection(s, false)) s.connected = false;
        if (s.bmsSession != bms.session() || !bms.isReady()) s.bmsAvailable = false;
        readCarProps(s);
        readInside(s);
        readChargeSignals(s);
        last = s;
        lastShared = s;
        main.post(() -> {
            if (listener != null) listener.onVehicleState(s);
        });
        observeStart(s, false);
    }

    private void observeStart(State s, boolean quick) {
        boolean due = StartProfile.onVehicle(ctx, this, s, quick);
        if (s.ready == 1) {
            readyWatch.ready();
            readyLoop.stop();
        } else if (due && readyWatch.arm(s.ready, s.gear, elapsedRealtime()) && StartProfile.hasEarlyTarget(ctx)) {
            readyLoop.restart(DrivePolicy.ReadyWatch.INTERVAL_MS);
        }
    }

    /** Probe only EPTRDY between full reads. A positive hint needs a fresh service,
     * READY, gear and speed sample. Never publish this partial state to the cockpit. */
    private void checkStartReady() {
        if (!readyWatch.waiting(elapsedRealtime()) || !DriveProfiles.currentClient(this)) {
            readyLoop.stop();
            return;
        }
        if (readReadyNow() != 1) return;
        State sample = new State();
        readCarState(sample);
        if (sample.ready != 1) return;
        sample.speedKmh = speedKmh();
        if (readyWatch.waiting(elapsedRealtime())) observeStart(sample, true);
        else readyLoop.stop();
    }

    private boolean loopSupported = true;
    private boolean limitSupported;

    /** Pressure unit chosen on the cluster (for "Automatic"). */
    private void readCluster(State s) {
        if (clusterUnit != Integer.MIN_VALUE && android.os.SystemClock.uptimeMillis() - clusterAt < 60_000) {
            s.tyreUnitCluster = clusterUnit;
            return;
        }
        try {
            IBinder ipk = sub(BIND_IPK);
            if (ipk != null) {
                clusterUnit = Rpc.callInt(ipk, IPK, IPK_TYRE_UNIT);
                clusterAt = android.os.SystemClock.uptimeMillis();
                try {
                    clusterDayNight = Rpc.callInt(ipk, IPK, IPK_DAY_NIGHT);
                } catch (Exception ignored) {
                }
                Diag.put("tpms.clusterUnit", clusterUnit + " (0 bar, 1 kPa, 2 psi)");
            }
        } catch (Exception e) {
            forget(BIND_IPK);
        }
        s.tyreUnitCluster = clusterUnit == Integer.MIN_VALUE ? -1 : clusterUnit;
    }

    private int clusterUnit = Integer.MIN_VALUE;
    private volatile int clusterDayNight = Integer.MIN_VALUE;
    private long clusterAt;

    /** Battery manager: percentage with decimals, power, limit and charging commands (like the Energy app). */
    private void readBms(State s) {
        if (!bms.isReady()) {
            Diag.put("bms.readings", "unavailable");
            return;
        }
        s.bmsAvailable = true;
        int status = bms.getInt(CarBms.CHRG_STS);
        s.bmsStatus = status == Integer.MIN_VALUE ? -1 : status;
        int heat = bms.getInt(BAT_HEAT);
        s.bmsHeat = heat == 0 || heat == 1 ? heat : -1;
        float socDsp = bms.getFloat(CarBms.PACK_SOC_DSP);
        if (ok(socDsp) && socDsp >= 0 && socDsp <= 100) {
            s.soc = socDsp;
            if (s.bmsStatus == 11 && Boolean.FALSE.equals(bms.getBool(CarBms.PACK_SOC_INVALID))) s.bmsSoc = socDsp;
        }
        int code = bms.getInt(CarBms.CHRG_TRGT_SOC);
        if (code >= 1 && code <= 7) {
            s.chargeLimitCode = code;
            s.chargeLimit = limitPercent(code);
        }
        // 0.4.2 (point 7d): limit shown only if the car supports the command (valid reading), or by user choice
        if (code >= 1 && code <= 7) limitSupported = true;
        String lm = com.mg4.launcher.ui.Prefs.sp(ctx).getString("chargeLimitMode", "auto");
        s.chargeLimitShown = "show".equals(lm) || (!"hide".equals(lm) && limitSupported);
        Diag.putQuiet("charge.limit", "supported " + (limitSupported ? "yes" : "no") + " · value read " + code
                + (code >= 1 && code <= 7 ? " (" + limitPercent(code) + "%)" : "") + " · choice " + lm + " · shown " + (s.chargeLimitShown ? "yes" : "no"));
        readSchedule(s);
        int cur = bms.getInt(CarBms.ALTNG_CHRG_CRNT);
        s.currentLimit = cur >= 0 && cur <= 4 ? cur : -1;
        int ctl = bms.getInt(CarBms.CHRG_CTRL);
        s.chargeControl = ctl == Integer.MIN_VALUE ? -1 : ctl;
        int v2x = bms.getInt(CarBms.V2X);
        s.dischargeControl = v2x == Integer.MIN_VALUE ? -1 : v2x;
        int lk = bms.getInt(CarBms.CHRG_LOCK);
        s.chargeLock = lk == 1 || lk == 2 ? lk : -1;
        Diag.putQuiet("charge.portLock", s.chargeLock > 0 ? (s.chargeLock == 1 ? "locked" : "unlocked") : "not read");
        int dl = bms.getInt(CarBms.V2X_SP_SOC);
        s.dischargeLimit = dl >= 1 && dl <= 7 ? (dl + 1) * 10 : -1;
        float amps = bms.getFloat(CarBms.PACK_CRNT);
        float volts = bms.getFloat(CarBms.PACK_VOL);
        if (ok(amps) && ok(volts)) s.chargeKw = Math.abs(amps * volts) / 1000f;
        s.batteryVolts = ok(volts) ? volts : -1;   // instant consumption option
        if (s.rangeKm <= 0) {
            int r = bms.getInt(CarBms.ESTD_ELEC_RNG);
            if (r > 0 && r < 2000) s.rangeKm = r;
        }
        Diag.put("bms.soc", socDsp);
        Diag.put("vehicle.chargeLimit", "code " + code + " = " + s.chargeLimit + "%");
        Diag.put("charge.commands", "current " + cur + " · start/stop " + ctl + " · V2L " + v2x + " · V2L limit " + dl
                + " · unit " + distUnit);
        Diag.putQuiet("vehicle.currentA/voltageV", amps + " / " + volts);
    }

    // ---- TPMS and outside temperature validity from the CarService (0.9.5: the inside temperature is not there) ----------------------------------------------

    private CarProps props;
    private static volatile CarProps shared;

    /** Shared CarService reader (null until the vehicle service has created it). */
    public static CarProps carProps() {
        return shared;
    }

    private long propsAt, propsSession = -1;
    private final float[] tireCache = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    private volatile int outValid = Integer.MIN_VALUE;
    private volatile float lastOutside = Float.NaN;

    private void readCarProps(State s) {
        if (props == null) {
            props = new CarProps(ctx);
            props.connect();
            shared = props;
        }
        long now = android.os.SystemClock.uptimeMillis();
        readBatteryHeat(s, now);
        readDriving(s, now);
        long session = props.session();
        if (!s.connected || !props.ready() || session != propsSession) {
            propsAt = insideAt = 0;
            java.util.Arrays.fill(tireCache, Float.NaN);
            insideCache = Float.NaN;
            insideSrc = "";
            outValid = Integer.MIN_VALUE;
            propsSession = session;
        }
        if (!s.connected || !props.ready()) return;
        if (propsAt == 0 || now - propsAt > 5000) {
            propsAt = now;
            int[] ids = {CarProps.TIRE_FL, CarProps.TIRE_FR, CarProps.TIRE_RL, CarProps.TIRE_RR};
            StringBuilder raw = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                int v = props.getInt(ids[i]);
                tireCache[i] = CarProps.toBar(v);
                raw.append(i == 0 ? "" : " / ").append(v == Integer.MIN_VALUE ? "?" : String.valueOf(v));
            }
            Diag.put("tyres (raw FL/FR/RL/RR)", raw);
            // 0.9.3: outside temperature, validity (0 valid, 1 invalid)
            outValid = props.getIntQuiet(CarProps.HVAC_TEMPERATURE_OUTCARV);
        }
        if (props.ready() && props.session() == session) System.arraycopy(tireCache, 0, s.tireBar, 0, 4);
    }

    // ---- 0.4.2 (point 3): inside temperature, only with the option on; never the outside one in its place -----------

    private long insideAt;
    private float insideCache = Float.NaN;
    private String insideSrc = "";

    private void readInside(State s) {
        android.content.SharedPreferences sp = com.mg4.launcher.ui.Prefs.sp(ctx);
        long now = android.os.SystemClock.uptimeMillis();
        if (!s.connected || props == null || !props.ready() || props.session() != propsSession) {
            Diag.putQuiet("climate.tempInside", "CarService not ready → \"--\"");
            return;
        }
        // 0.4.3 (point 3): property missing on this car (list already read) → the "Automatic" option hides itself
        boolean missing = !props.has(CarProps.HVAC_TEMPERATURE_CURRENT);
        if (sp.getBoolean("insideTempMissing", false) != missing) sp.edit().putBoolean("insideTempMissing", missing).apply();
        String mode = sp.getString("insideTempMode", null);
        if (mode == null) mode = sp.getBoolean("showInsideTemp", false) ? "auto" : "hide";
        if ("hide".equals(mode)) {
            Diag.putQuiet("climate.tempInside", "not read (Hide option)" + (missing ? " · property absent on this car" : ""));
            return;
        }
        if (insideAt == 0 || now - insideAt > 5000) {
            insideAt = now;
            // only cabin source: HVAC_TEMPERATURE_CURRENT (all areas). HVAC_AMBIENT_TEMPERATURE is the OUTSIDE one: not used.
            float best = Float.NaN;
            String src = "none";
            StringBuilder all = new StringBuilder();
            for (int a : props.areasOf(CarProps.HVAC_TEMPERATURE_CURRENT)) {
                float v = props.getFloatQuiet(CarProps.HVAC_TEMPERATURE_CURRENT, a);
                all.append(all.length() == 0 ? "" : ", ").append(a).append('=').append(v);
                if (Float.isNaN(best) && valid(v)) {
                    best = v;
                    src = "HVAC_TEMPERATURE_CURRENT area " + a;
                }
            }
            float out = lastOutside;
            boolean same = !Float.isNaN(best) && !Float.isNaN(out) && Math.abs(best - out) < 0.05f;
            insideCache = best;
            insideSrc = Float.isNaN(best) ? "" : src;
            Diag.putQuiet("climate.tempInside", (Float.isNaN(best) ? "--" : String.valueOf(best)) + " · source " + src
                    + " · valid " + (Float.isNaN(best) ? "no" : "yes") + " · outside " + (Float.isNaN(out) ? "?" : String.valueOf(out))
                    + (same ? " (same as outside)" : "") + " · areas [" + all + "]");
        }
        if (!props.ready() || props.session() != propsSession) return;
        s.insideTemp = insideCache;
        s.insideSource = insideSrc;
    }

    /**
     * Signals for the charging animation (SWI69 R45, EH32 family: also valid for SWI131/SWI132):
     * <ul>
     *   <li>socket: SWI68 BMS property (YFVehicleProperty BMS_CHRG_PLUG_CNCTNIO 557904904: 0 plugged in, 1 no);</li>
     *   <li>0.4.5: true READY from SENSOR_EPTRDY. SAIC car state service: CarAdapterService, code 11
     *       (BIND_CODE_CAR_STATE), interface com.saicmotor.carapi.carstate.ICarStateService, 8 = getSensorEptrdyState
     *       (CarState: 1 READY, 0 not READY), 3 = isServiceReady, 5 = getGearState. With the service not ready or an
     *       error, READY stays unknown. Ignition (2 = cluster on) is no longer used as READY;</li>
     *   <li>speed PERF_VEHICLE_SPEED.</li>
     * </ul>
     */
    private static final int BIND_STATE = 11, ST_SERVICE_READY = 3, ST_GEAR = 5, ST_EPTRDY = 8;
    private static final String STATE_DESC = "com.saicmotor.carapi.carstate.ICarStateService";

    /** Direct socket reading for the cockpit and Energy. No cached value after a service loss. */
    public int chargePlugNow() {
        CarProps p = props;
        if (p == null || !p.ready()) return -1;
        String[] why = new String[1];
        Integer plug = p.readLight(CarProps.BMS_CHRG_PLUG_CNCTNIO, false, why);
        Diag.putQuiet("charge.port.signal", plug == null ? "not read (" + why[0] + ")" : (plug == 0 ? "cable plugged in" : "cable not plugged in") + " (" + plug + ")");
        return plug == null ? -1 : plug;
    }

    private void readChargeSignals(State s) {
        s.plugProp = chargePlugNow();
        s.speedKmh = speedKmh();
        readCarState(s);
        Diag.putQuiet("car.ready", "ready " + s.ready + " (" + s.readySource + ") · gear " + gearName(s.gear));
        // phase 5 (upstream 0.5.4): black box, only changes of gear, speed (to 10 km/h), READY and ignition
        int ign = readIgnition();
        BlackBox.vehicle(s.gear, s.speedKmh, s.ready, ign == Integer.MIN_VALUE ? -1 : ign);
    }

    private void readCarState(State s) {
        try {
            IBinder st = sub(BIND_STATE);
            if (st == null) {
                s.readySource = "car state service unavailable";
            } else {
                Boolean ok = Rpc.call(st, STATE_DESC, ST_SERVICE_READY, Rpc.NONE, p -> p.readInt() != 0);
                int r = Rpc.callInt(st, STATE_DESC, ST_EPTRDY);
                int g = Rpc.callInt(st, STATE_DESC, ST_GEAR);
                if (ok == null || !ok) s.readySource = "SENSOR_EPTRDY, service not ready";
                else if (r == 0 || r == 1) {
                    s.ready = r;
                    s.readySource = "SENSOR_EPTRDY";
                } else s.readySource = "SENSOR_EPTRDY value " + (r == Integer.MIN_VALUE ? "not read" : String.valueOf(r));
                if (ok != null && ok && g != Integer.MIN_VALUE && g >= 0 && g <= 11) s.gear = g;
            }
        } catch (Exception e) {
            s.readySource = "SENSOR_EPTRDY error " + e.getClass().getSimpleName();
        }
    }

    /** Gear name from the car state service, for the logs. */
    public static String gearName(int g) {
        switch (g) {
            case -1: return "not read";
            case 0: return "between gears";
            case 1: return "P";
            case 2: return "R";
            case 3: return "N";
            default: return "D (" + g + ")";
        }
    }

    /** Inside temperature readable? true / false, null until known (CarService not ready yet). */
    public static Boolean insideAvailable() {
        CarProps p = shared;
        if (p == null) return null;
        Boolean a = p.available(CarProps.HVAC_TEMPERATURE_CURRENT), b = p.available(CarProps.HVAC_AMBIENT_TEMPERATURE);
        if (Boolean.TRUE.equals(a) || Boolean.TRUE.equals(b)) return true;
        if (Boolean.FALSE.equals(a) && Boolean.FALSE.equals(b)) return false;
        return null;
    }

    private static boolean valid(float t) {
        return !Float.isNaN(t) && t > -40 && t < 80 && t != 0f;
    }

    private int rvcAvmConfig = Integer.MIN_VALUE;

    /**
     * Cameras present according to the car configuration: true / false, null if not known yet
     * (in that case the 360° button stays as before). Same values as the original SWI69 home.
     */
    public static Boolean cameraPresent(int cfg) {
        if (cfg < 0) return null;
        return cfg >= 1 && cfg <= 5;
    }

    /** 0.4.4: immediate re-read of the lights (Feature check test, off the main thread). */
    public void refreshLightsNow() {
        Handler h = bg;
        if (h == null) return;
        final Object done = new Object();
        final boolean[] ok = {false};
        h.post(() -> {
            try {
                State s = new State();
                s.connected = last.connected;
                readLamps(s);
            } catch (Throwable ignored) {
            }
            synchronized (done) {
                ok[0] = true;
                done.notifyAll();
            }
        });
        synchronized (done) {   // the Feature check test waits for the reading (at most 1.5 s)
            long until = android.os.SystemClock.uptimeMillis() + 1500;
            while (!ok[0] && android.os.SystemClock.uptimeMillis() < until) {
                try {
                    done.wait(200);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    private void readLamps(State s) {
        if (!s.connected) return;
        try {
            if (rvcAvmConfig < 0) {
                IBinder cfg = sub(BIND_CONFIG);
                if (cfg != null) {
                    rvcAvmConfig = Rpc.callInt(cfg, CONFIG, CONFIG_RVC_AVM);
                    Diag.put("cameras.config", rvcAvmConfig + " (" + (rvcAvmConfig == 0 ? "no camera"
                            : rvcAvmConfig == 3 ? "360° AVM" : rvcAvmConfig == 5 ? "360° AVM quad"
                            : rvcAvmConfig >= 1 && rvcAvmConfig <= 5 ? "rear camera / 360° EVS" : rvcAvmConfig < 0 ? "not yet known" : "unknown: no camera") + ")");
                }
            }
        } catch (Exception e) {
            Diag.error("cameras.config", e.toString());
        }
        s.cameraConfig = rvcAvmConfig;
        try {
            if (frontFogConfig == Integer.MIN_VALUE) {
                IBinder cfg = sub(BIND_CONFIG);
                if (cfg != null) {
                    frontFogConfig = Rpc.callInt(cfg, CONFIG, CONFIG_FRONT_FOG);
                    Diag.put("lights.frontFogConfig", frontFogConfig);
                }
            }
        } catch (Exception e) {
            Diag.error("lights.config", e.toString());
            forget(BIND_CONFIG);
        }
        try {
            IBinder l = sub(BIND_LAMP);
            if (l != null) {
                long now = android.os.SystemClock.uptimeMillis();
                s.rearFog = held(LAMP_GET_REAR_FOG, Rpc.callInt(l, LAMP, LAMP_GET_REAR_FOG) == 1 ? 1 : 0, now);
                s.hasFrontFog = CarFeatures.hasFrontFog(ctx, frontFogConfig);
                if (s.hasFrontFog) s.frontFog = held(LAMP_GET_FRONT_FOG, Rpc.callInt(l, LAMP, LAMP_GET_FRONT_FOG) == 1 ? 1 : 0, now);
                Diag.put("lights.fog front/rear", s.frontFog + " / " + s.rearFog);
                // 0.4.2 (points 1 and 7b): lights, as the original home reads them (ModeManager.initCarLampData)
                if (lampStateOk) {
                    try {
                        s.lowBeam = Rpc.callInt(l, LAMP, LAMP_GET_DIPD_BEAM);
                        s.sideLight = Rpc.callInt(l, LAMP, LAMP_GET_SIDE_LIGHT);
                        s.lightSwitch = Rpc.callInt(l, LAMP, LAMP_GET_SWITCH_POS);
                    } catch (Exception ex) {
                        lampStateOk = false;   // service without these commands: switch to the vehicle properties
                        Diag.put("lights.headlights", "lights service without headlight state (" + ex.getClass().getSimpleName() + "): using CarService");
                    }
                }
            }
        } catch (Exception e) {
            Diag.error("lights", e.toString());
            forget(BIND_LAMP);
        }
        if (s.lowBeam < 0 && props != null && props.ready()) {
            // fallback: vehicle properties used by the original SystemUI (CarLampController)
            s.lowBeam = props.getBoolQuiet(DIPD_BEAM_LGHT);
            int side = props.getIntQuiet(VEH_SIDE_LGHT), sw = props.getIntQuiet(LIGHT_SWITCH_POS_STS);
            s.sideLight = side == Integer.MIN_VALUE ? -1 : side;
            s.lightSwitch = sw == Integer.MIN_VALUE ? -1 : sw;
        }
        // 0.4.3: light state for the automatic theme (DayNight, same as SWI68): 1 on, 0 off, -1 not read
        int lightsBefore = lightsState;
        lightsState = s.lowBeam == 1 || s.sideLight == 3 || s.lightSwitch == 1 ? 1 : s.lowBeam == 0 || s.sideLight >= 0 ? 0 : -1;
        // upstream 0.4.6: lights unreadable before (service not ready at startup) and readable now: decide the theme right away
        if (lightsBefore < 0 && lightsState >= 0) DayNight.redecideNow("headlights readable (" + (lightsState == 1 ? "on" : "off") + ")");
        lightsDesc = "low beam " + s.lowBeam + " · side lights " + s.sideLight + " · switch " + s.lightSwitch
                + (lampStateOk ? " (lights service)" : " (CarService)");
        Diag.putQuiet("lights.headlights", "low beam " + s.lowBeam + " · side lights " + s.sideLight + " · switch " + s.lightSwitch
                + (lampStateOk ? " (lights service)" : " (CarService)"));
        CarFigure.read(props, s);
        try {
            readAssist(s, android.os.SystemClock.uptimeMillis());
        } catch (Exception e) {
            Diag.error("adas", e.toString());
            forget(BIND_VS);
        }
    }

    private int lkaConfig = Integer.MIN_VALUE, onePedalConfig = Integer.MIN_VALUE;
    private Boolean vsValid;

    /** Vehicle settings service, only if binding 8 answers with the right interface. */
    private IBinder vs() throws RemoteException {
        IBinder b = sub(BIND_VS);
        if (b == null) return null;
        if (vsValid == null) {
            String d = b.getInterfaceDescriptor();
            vsValid = VS.equals(d);
            Diag.put("adas.service", String.valueOf(d));
        }
        return vsValid ? b : null;
    }

    /** LKA and OPD: configuration read once, state on every loop. Without a valid configuration there is no button. */
    private void readAssist(State s, long now) throws Exception {
        if (lkaConfig == Integer.MIN_VALUE || onePedalConfig == Integer.MIN_VALUE) {
            IBinder cfg = sub(BIND_CONFIG);
            if (cfg == null) return;
            lkaConfig = Rpc.callInt(cfg, CONFIG, CONFIG_LKA);
            onePedalConfig = Rpc.callInt(cfg, CONFIG, CONFIG_ONE_PEDAL);
            Diag.put("adas.config", "LKA " + lkaConfig + ", One Pedal " + onePedalConfig);
        }
        IBinder v = vs();
        if (v == null) return;
        try {
            int at = Rpc.callInt(v, VS, VS_GET_ACC_TJA);
            s.accTja = AccControl.next(at) != 0 ? at : -1;
            int bp = Rpc.callInt(v, VS, VS_GET_PEDAL);
            s.pedal = held(K_PEDAL, bp >= 0 && bp <= 2 ? bp : -1, now);
            int pw = Rpc.callInt(v, VS, VS_GET_POWERTRAIN), sg = Rpc.callInt(v, VS, VS_GET_STEERING);
            s.powertrain = held(K_POWER, customValid(ITEM_POWER, pw) ? pw : -1, now);
            s.steering = held(K_STEER, customValid(ITEM_STEER, sg) ? sg : -1, now);
            Diag.put("adas.driving", "ACC/TJA " + at + ", pedal " + bp + ", Custom power " + pw + ", steering " + sg);
        } catch (Exception e) {
            Diag.put("adas.driving", "unreadable: " + e);
        }
        if (lkaConfig == 0) {
            int mode = Rpc.callInt(v, VS, VS_GET_LAS);
            s.lkaMode = mode;
            int on = mode == 1 ? 0 : mode >= 2 && mode <= 5 ? 1 : -1;
            s.lka = held(K_LKA, on, now);
        }
        if (onePedalConfig == 0) {
            int o = Rpc.callInt(v, VS, VS_GET_OPD);
            s.opd = held(K_OPD, o == 1 ? 1 : o == 0 ? 0 : -1, now);
            s.opdInhibit = Rpc.callInt(v, VS, VS_GET_OPD_INHIBIT);
        }
        Diag.put("adas.state", "LKA " + s.lka + " (mode " + s.lkaMode + "), OPD " + s.opd + " (inhibit " + s.opdInhibit + ")");
    }

    // LKA on/off: like the switch of the original SWI69 vehicle settings app, turns on with 2 (LDW) and off with 1.
    // Upstream 0.4.8: LKA and One Pedal can be changed while driving too, as in the original app (the ONLY exception
    // to the "no commands while driving" rule). One tap = one command: until the re-read arrives further taps are
    // ignored. The value is re-read right before the command (never sent with -1/unavailable) and again after 1 s: if
    // it did not change the button goes back to how it was. Diag key adas.command: which, before, command, after,
    // speed, result.
    private static final long ASSIST_REREAD_MS = 1000;
    private volatile boolean lkaBusy, opdBusy;

    private static int lkaOn(int mode) {
        return mode == 1 ? 0 : mode >= 2 && mode <= 5 ? 1 : -1;
    }

    private static String speedTxt() {
        float v = speedKmh();
        return Float.isNaN(v) ? "speed not read" : String.format(java.util.Locale.US, "%.0f km/h", Math.abs(v));
    }

    private void unhold(int key) {
        synchronized (holds) {
            holds.remove(key);
        }
    }

    public void toggleLka() {
        if (bg == null || lkaBusy) return;
        int cur = predicted(K_LKA, last.lka);
        if (cur < 0) return;
        DriveProfiles.itemByHand(ITEM_LKA);
        lkaBusy = true;
        hold(K_LKA, cur == 0 ? 1 : 0);
        bg.post(() -> {
            try {
                IBinder st = vs();
                if (st == null) throw new RemoteException("vehicle settings service missing");
                int modeBefore = Rpc.callInt(st, VS, VS_GET_LAS);
                int before = lkaOn(modeBefore);
                if (before < 0) {
                    unhold(K_LKA);
                    lkaBusy = false;
                    Diag.put("adas.command", "LKA · before " + modeBefore + " (unavailable) · no command · " + speedTxt());
                    poll();
                    return;
                }
                boolean turnOn = before == 0;
                final int v = turnOn ? 2 : 1;
                Rpc.call(st, VS, VS_SET_LAS, p -> p.writeInt(v));
                Diag.put("command.last", "assist.lka · " + (turnOn ? "on (mode " + v + ")" : "off"));
                final String head = "LKA · before " + (before == 1 ? "on" : "off") + " (mode " + modeBefore + ") · command setLasMode " + v
                        + " · " + speedTxt();
                bg.postDelayed(() -> {
                    String after;
                    try {
                        int modeAfter = Rpc.callInt(st, VS, VS_GET_LAS);
                        boolean ok = lkaOn(modeAfter) == (turnOn ? 1 : 0);
                        if (!ok) unhold(K_LKA);
                        after = "after " + (lkaOn(modeAfter) == 1 ? "on" : lkaOn(modeAfter) == 0 ? "off" : "unavailable")
                                + " (mode " + modeAfter + ")" + (ok ? " · ok" : " · NOT changed: button put back as it was");
                    } catch (Exception e) {
                        unhold(K_LKA);
                        after = "re-read failed: " + e.getClass().getSimpleName();
                    }
                    Diag.put("adas.command", head + " · " + after);
                    lkaBusy = false;
                    poll();
                }, ASSIST_REREAD_MS);
            } catch (Exception e) {
                unhold(K_LKA);
                lkaBusy = false;
                Diag.error("adas.lka", e.toString());
                forget(BIND_VS);
                poll();
            }
        });
    }

    // ---- driving assistant and pedal (0.9.5 / 0.3.8 / 0.2.5) -------------------------------------

    /** Speed in km/h from the CarService (NaN if not readable). */
    public static float speedKmh() {
        CarProps p = shared;
        if (p == null) return Float.NaN;
        float v = p.getFloat(CarProps.PERF_VEHICLE_SPEED);   // m/s; NaN if the car does not grant CAR_SPEED (read only once)
        return Float.isNaN(v) ? Float.NaN : Math.abs(v) * 3.6f;
    }

    /** Changed only with the car stopped (not above 3 km/h): they are driving settings. */
    public static boolean stopped() {
        return stopped(speedKmh());
    }

    public static boolean stopped(float speedKmh) {
        return DrivePolicy.stopped(speedKmh);
    }

    /** Read again on a worker, never trust the values from when a profile was selected. */
    String profileBlock(boolean automatic, DrivePolicy.StartDrive startDrive) {
        int ready = automatic ? readReadyNow() : -1;
        int carStateGear = automatic ? readGearNow() : -1;
        int vehicleGear = automatic ? gear() : Integer.MIN_VALUE;
        float speed = speedKmh();
        if (startDrive != null) startDrive.observe(carStateGear, speed);
        return DrivePolicy.block(automatic, ready, carStateGear, vehicleGear, speed);
    }

    /** VehicleProperty GEAR_SELECTION / CURRENT_GEAR (VehicleGear: 2 reverse, 4 park). */
    public static final int GEAR_SELECTION = 289408000, CURRENT_GEAR = 289408001, GEAR_REVERSE = 2, GEAR_PARK = DrivePolicy.VEHICLE_GEAR_P;

    /** Current gear, Integer.MIN_VALUE if not readable. */
    public static int gear() {
        CarProps p = shared;
        if (p == null || !p.ready()) return Integer.MIN_VALUE;
        int g = p.getIntQuiet(CURRENT_GEAR);
        if (g == Integer.MIN_VALUE) g = p.getIntQuiet(GEAR_SELECTION);
        return g;
    }

    static final AccControl ACC = new AccControl();
    public interface AccResult { void done(boolean confirmed); }

    /** The tile always shows the reported mode. Never predict an accepted change. */
    public void cycleAccTja(AccResult result) {
        if (!requestAcc(AccControl.CYCLE, AccControl.Source.MANUAL, ACC.revision(),
                ok -> main.post(() -> result.done(ok)))) main.post(() -> result.done(false));
    }

    /** Shared by the button, manual profiles and a pending start profile. Callback on vehicle thread. */
    boolean requestAcc(int mode, AccControl.Source source, long expected, AccResult result) {
        Handler h = bg;
        if (h == null) return false;
        long revision = ACC.begin(source, expected);
        if (revision < 0) return false;
        long deadline = elapsedRealtime() + 2000;
        boolean queued = h.post(() -> {
            boolean checking = false;
            try {
                IBinder st = vs();
                if (st == null) return;
                int before = Rpc.callInt(st, VS, VS_GET_ACC_TJA);
                int target = mode == AccControl.CYCLE ? AccControl.next(before) : mode;
                if (AccControl.next(before) == 0 || AccControl.next(target) == 0) return;
                boolean parkedOnly = source != AccControl.Source.MANUAL;
                int ready = parkedOnly ? readReadyNow() : -1;
                int gear = readGearNow();
                int vehicleGear = parkedOnly ? gear() : Integer.MIN_VALUE;
                float speed = parkedOnly ? speedKmh() : Float.NaN;
                if ((parkedOnly && DrivePolicy.block(true, ready, gear, vehicleGear, speed) != null)
                        || elapsedRealtime() >= deadline
                        || !ACC.authorize(revision, source, ready, gear, speed)) {
                    Diag.put("adas.accTja", "blocked · gear " + gear);
                    return;
                }
                if (before == target) {
                    checking = true;
                    completeAcc(revision, result, true);
                    return;
                }
                Rpc.call(st, VS, VS_SET_ACC_TJA, p -> p.writeInt(target));
                checking = h.postDelayed(() -> {
                    int after = Integer.MIN_VALUE;
                    try {
                        after = Rpc.callInt(st, VS, VS_GET_ACC_TJA);
                    } catch (Exception e) {
                        forget(BIND_VS);
                    } finally {
                        Diag.put("adas.accTja", before + " → " + target + " · read " + after);
                        completeAcc(revision, result, after == target);
                        if (after != target) poll();
                    }
                }, ASSIST_REREAD_MS);
            } catch (Exception e) {
                Diag.error("adas.accTja", e.toString());
                forget(BIND_VS);
            } finally {
                if (!checking) completeAcc(revision, result, false);
            }
        });
        if (!queued) ACC.finish(revision);
        return queued;
    }

    private void completeAcc(long revision, AccResult result, boolean ok) {
        ACC.finish(revision);
        result.done(ok);
        if (bg != null && ok) bg.post(this::poll);
    }

    /** Brake pedal: Comfort → Medium → Sport → Comfort. */
    public boolean cyclePedal() {
        if (bg == null || !stopped()) return false;
        int cur = predicted(K_PEDAL, last.pedal);
        if (cur < 0) return false;
        int next = cur == 1 ? 0 : cur == 0 ? 2 : 1;
        DrivePolicy.Attempt attempt = new DrivePolicy.Attempt(elapsedRealtime(), 2000);
        DriveProfiles.itemByHand(ITEM_PEDAL);
        hold(K_PEDAL, next);
        bg.post(() -> {
            try {
                IBinder b = vs();
                if (b == null || !stopped()
                        || !DriveProfiles.currentClient(this) || !attempt.fresh(elapsedRealtime())) {
                    unhold(K_PEDAL);
                    Diag.put("adas.pedal", "cancelled: service, speed or deadline");
                } else {
                    Rpc.call(b, VS, VS_SET_PEDAL, p -> p.writeInt(next));
                    Diag.put("command.last", "assist.pedal · " + cur + " → " + next);
                }
            } catch (Exception e) {
                unhold(K_PEDAL);
                Diag.error("adas.pedal", e.toString());
                forget(BIND_VS);
            }
            poll();
        });
        return true;
    }

    /** One Pedal Drive on/off. If the car inhibits it (charging, conditions…) the read state stays as it was. */
    public void toggleOpd() {
        // upstream 0.4.8: also while driving; one tap = one command, value re-read before and 1 s after (see toggleLka)
        if (bg == null || opdBusy) return;
        int cur = predicted(K_OPD, last.opd);
        if (cur < 0) return;
        DriveProfiles.drivingChanged();
        opdBusy = true;
        hold(K_OPD, cur == 1 ? 0 : 1);
        bg.post(() -> {
            try {
                IBinder st = vs();
                if (st == null) throw new RemoteException("vehicle settings service missing");
                int before = Rpc.callInt(st, VS, VS_GET_OPD);
                if (before != 0 && before != 1) {
                    unhold(K_OPD);
                    opdBusy = false;
                    Diag.put("adas.command", "OPD · before " + before + " (unavailable) · no command · " + speedTxt());
                    poll();
                    return;
                }
                int next = before == 1 ? 0 : 1;
                Rpc.call(st, VS, VS_SET_OPD, p -> p.writeInt(next));
                Diag.put("command.last", "assist.opd · " + (next == 1 ? "on" : "off"));
                final String head = "OPD · before " + (before == 1 ? "on" : "off") + " · command setSignalPedalState " + next + " · " + speedTxt();
                bg.postDelayed(() -> {
                    String after;
                    try {
                        int a2 = Rpc.callInt(st, VS, VS_GET_OPD);
                        boolean ok = a2 == next;
                        if (!ok) unhold(K_OPD);
                        after = "after " + (a2 == 1 ? "on" : a2 == 0 ? "off" : String.valueOf(a2)) + " · inhibit "
                                + Rpc.callInt(st, VS, VS_GET_OPD_INHIBIT) + (ok ? " · ok" : " · NOT changed: button put back as it was");
                    } catch (Exception e) {
                        unhold(K_OPD);
                        after = "re-read failed: " + e.getClass().getSimpleName();
                    }
                    Diag.put("adas.command", head + " · " + after);
                    opdBusy = false;
                    poll();
                }, ASSIST_REREAD_MS);
            } catch (Exception e) {
                unhold(K_OPD);
                opdBusy = false;
                Diag.error("adas.opd", e.toString());
                forget(BIND_VS);
                poll();
            }
        });
    }

    // ---- smart battery heating (fork) -----------------------------------------------

    /**
     * Smart battery heating (DRVNG_PTC_HEAT), the option hidden in the car's battery widget: heats the
     * battery while driving (better fast charging, less range) and does not turn itself off.
     * Global CarService property (area 0), like the original A9 app / MG4Control: read 0 = on, 1 = off;
     * write 1 = turn on, 2 = turn off. The car takes a few seconds to reflect the change.
     */
    private static final int BAT_HEAT = 0x2140f429, K_BAT_HEAT = 90429;
    private static final long BAT_HEAT_HOLD_MS = 15_000;

    private void readBatteryHeat(State s, long now) {
        if (props == null || !props.ready()) return;
        int raw = props.getIntAt(BAT_HEAT, 0);
        int on = raw == 0 ? 1 : raw == 1 ? 0 : -1;
        s.batHeat = held(K_BAT_HEAT, on, now);
        Diag.putQuiet("battery.heating", raw == Integer.MIN_VALUE ? "unreadable" : "value " + raw + " → " + (on == 1 ? "on" : on == 0 ? "off" : "?"));
    }

    /** Battery heating command result: accepted, refused by the car (value unchanged), or not sent. */
    public static final int HEAT_OK = 0, HEAT_REFUSED = 2, HEAT_OTHER = 3;

    /** Result of {@link #setBatteryHeat}: state read back (1 on, 0 off, -1 unknown) and outcome. Main thread. */
    public interface HeatDone {
        void done(int state, int result);
    }

    private volatile boolean heatBusy;

    private int readBatteryHeatNow() {
        int raw = props == null || !props.ready() ? Integer.MIN_VALUE : props.getIntAt(BAT_HEAT, 0);
        return raw == 0 ? 1 : raw == 1 ? 0 : -1;
    }

    private static String heatName(int v) {
        return v == 1 ? "on" : v == 0 ? "off" : "unavailable";
    }

    /**
     * Turns battery heating on / off (upstream 0.5.3: also while driving, as in the original app). The state is
     * re-read right before the command (nothing is sent if it is unavailable or already as requested) and again
     * after it, every 2 s for up to 8 s (the car takes a few seconds): if it did not change the button goes back
     * and {@code done} says {@link #HEAT_REFUSED}. The launcher never turns it on by itself.
     */
    public void setBatteryHeat(boolean on, HeatDone done) {
        Handler main = new Handler(Looper.getMainLooper());
        if (bg == null || props == null || heatBusy) {
            int cur = last.batHeat;
            main.post(() -> done.done(cur, HEAT_OTHER));
            return;
        }
        heatBusy = true;
        bg.post(() -> {
            int before = readBatteryHeatNow();
            if (before < 0 || (before == 1) == on) {
                Diag.put("battery.heating", "before " + heatName(before) + " · requested " + (on ? "on" : "off")
                        + " · " + (before < 0 ? "unavailable" : "already so") + ": no command");
                heatBusy = false;
                main.post(() -> done.done(before, HEAT_OTHER));
                return;
            }
            synchronized (holds) {
                holds.put(K_BAT_HEAT, new long[]{on ? 1 : 0, android.os.SystemClock.uptimeMillis() + BAT_HEAT_HOLD_MS});
            }
            boolean sent = props.setIntAt(BAT_HEAT, 0, on ? 1 : 2);
            poll();
            checkBatteryHeat(on, before, sent, sent ? 1 : 4, main, done);
        });
    }

    private void checkBatteryHeat(boolean on, int before, boolean sent, int attempt, Handler main, HeatDone done) {
        bg.postDelayed(() -> {
            int after = readBatteryHeatNow();
            boolean ok = after == (on ? 1 : 0);
            if (!ok && attempt < 4) {
                checkBatteryHeat(on, before, sent, attempt + 1, main, done);
                return;
            }
            Diag.put("battery.heating", "before " + heatName(before) + " · command " + (on ? "1 (turn on)" : "2 (turn off)")
                    + (sent ? "" : " (send failed)") + " · after " + heatName(after) + " · " + speedTxt() + " · "
                    + (ok ? "ok" : "NOT accepted by the car: button restored"));
            if (!ok) unhold(K_BAT_HEAT);
            heatBusy = false;
            poll();
            int state = after < 0 ? before : after;
            main.post(() -> done.done(state, ok ? HEAT_OK : HEAT_REFUSED));
        }, 2000);
    }

    // ---- 0.4.14: drive mode and regeneration (CarService properties, as MG4Control) ------------

    /**
     * DRIVE_MODE 0x2140A17C and REGEN_LEVEL 0x2140A191, global properties documented by MG4Control (SliDeeN).
     * The area is taken from the property list; if the property is not listed, the global area 0x1000000 and
     * then 0 are tried, and the one that reads is kept.
     */
    public static final int DRIVE_MODE = 0x2140a17c, REGEN_LEVEL = 0x2140a191;
    public static final int MODE_ECO = 2, MODE_NORMAL = 3, MODE_SPORT = 4, MODE_SNOW = 6, MODE_CUSTOM = 7;
    public static final int REGEN_LOW = 0, REGEN_MEDIUM = 1, REGEN_HIGH = 2, REGEN_ADAPTIVE = 3, REGEN_OFF = 5, REGEN_ONE_PEDAL = 6;
    private static final int K_DRIVE_MODE = 0x2140a17c, K_REGEN = 0x2140a191;
    private static final long DRIVE_HOLD_MS = 6000;
    private final Map<Integer, Integer> propArea = new HashMap<>();
    private String drivingLog = "";

    private int areaFor(int prop) {
        Integer a = propArea.get(prop);
        if (a != null) return a;
        java.util.LinkedHashSet<Integer> tries = new java.util.LinkedHashSet<>();
        if (props.has(prop)) for (int x : props.areasOf(prop)) tries.add(x);
        tries.add(0x1000000);
        tries.add(0);
        for (int x : tries) {
            if (props.getIntAt(prop, x) != Integer.MIN_VALUE) {
                propArea.put(prop, x);
                return x;
            }
        }
        return Integer.MIN_VALUE;
    }

    private int readProp(int prop) {
        int area = areaFor(prop);
        return area == Integer.MIN_VALUE ? Integer.MIN_VALUE : props.getIntAt(prop, area);
    }

    private void readDriving(State s, long now) {
        if (props == null || !props.ready()) return;
        int m = readProp(DRIVE_MODE), r = readProp(REGEN_LEVEL);
        s.driveMode = held(K_DRIVE_MODE, m == Integer.MIN_VALUE ? -1 : m, now);
        s.regen = held(K_REGEN, r == Integer.MIN_VALUE ? -1 : r, now);
        String txt = "mode " + (m == Integer.MIN_VALUE ? "unreadable" : m + " (" + driveModeName(m) + ")")
                + " · regeneration " + (r == Integer.MIN_VALUE ? "unreadable" : r + " (" + regenName(r) + ")")
                + " · areas " + propArea;
        if (!txt.equals(drivingLog)) {
            drivingLog = txt;
            Diag.put("drive.state", txt);
        }
    }

    public static String driveModeName(int v) {
        switch (v) {
            case MODE_ECO: return "Eco";
            case MODE_NORMAL: return "Normal";
            case MODE_SPORT: return "Sport";
            case MODE_SNOW: return "Snow";
            case MODE_CUSTOM: return "Custom";
            default: return "unknown";
        }
    }

    public static String regenName(int v) {
        switch (v) {
            case REGEN_LOW: return "low";
            case REGEN_MEDIUM: return "medium";
            case REGEN_HIGH: return "high";
            case REGEN_ADAPTIVE: return "adaptive";
            case REGEN_OFF: return "off";
            case REGEN_ONE_PEDAL: return "One Pedal";
            default: return "unknown";
        }
    }

    /** Writes the drive mode (car value). Must run on the vehicle thread; true if the write was accepted. */
    private boolean writeDriveMode(int value, BooleanSupplier permitted) {
        if (props == null || !props.ready()) return false;
        int area = areaFor(DRIVE_MODE);
        if (!permitted.getAsBoolean()) return false;
        boolean ok = props.setIntAt(DRIVE_MODE, area == Integer.MIN_VALUE ? 0x1000000 : area, value);
        Diag.put("command.last", "drive.mode · " + driveModeName(value) + " (" + value + ")" + (ok ? "" : " · failed"));
        return ok;
    }

    /**
     * Writes the regeneration level. One Pedal goes through its own switch (as the One Pedal tile); any other level
     * first turns One Pedal off, as MG4Control does, whatever the last reading said: a stale reading must not leave the
     * car in One Pedal. Cars without One Pedal are not touched. Vehicle thread; true if the write was accepted.
     */
    private boolean writeRegen(int value, BooleanSupplier permitted) {
        if (props == null || !props.ready()) return false;
        boolean ok;
        if (value == REGEN_ONE_PEDAL) {
            ok = setOpdNow(1, permitted);
        } else {
            boolean knownOn = last.opd == 1;
            if ((knownOn || onePedalConfig == 0) && !setOpdNow(0, permitted) && knownOn) return false;
            int area = areaFor(REGEN_LEVEL);
            if (!permitted.getAsBoolean()) return false;
            ok = props.setIntAt(REGEN_LEVEL, area == Integer.MIN_VALUE ? 0x1000000 : area, value);
        }
        Diag.put("command.last", "drive.regen · " + regenName(value) + " (" + value + ")" + (ok ? "" : " · failed"));
        return ok;
    }

    private boolean setOpdNow(int on, BooleanSupplier permitted) {
        try {
            IBinder v = vs();
            if (v == null || !permitted.getAsBoolean()) return false;
            Rpc.call(v, VS, VS_SET_OPD, p -> p.writeInt(on));
            return true;
        } catch (Exception e) {
            Diag.error("adas.opd", e.toString());
            forget(BIND_VS);
            return false;
        }
    }

    /** Reads the two values now (vehicle thread), -1 if unreadable: {mode, regeneration}. */
    int[] readDrivingNow() {
        if (props == null || !props.ready()) return new int[]{-1, -1};
        int m = readProp(DRIVE_MODE), r = readProp(REGEN_LEVEL);
        return new int[]{m == Integer.MIN_VALUE ? -1 : m, r == Integer.MIN_VALUE ? -1 : r};
    }

    /** Check every write, including One Pedal and retries. Return null on success or the
     * reason at the time of the write, without sampling a possibly different gear later. */
    String writeProfileSync(int mode, int regen, DriveProfiles.Request request) {
        String[] blocked = {null};
        int result = onVehicle(fresh -> {
            BooleanSupplier permitted = () -> {
                blocked[0] = request.drivingBlock();
                return blocked[0] == null && fresh.getAsBoolean();
            };
            if (mode != com.mg4.launcher.ui.Prefs.KEEP && !writeDriveMode(mode, permitted)) return 0;
            if (regen != com.mg4.launcher.ui.Prefs.KEEP && !writeRegen(regen, permitted)) return 0;
            return 1;
        });
        if (result == 1) return null;
        return result == 0 && blocked[0] != null ? blocked[0] : "command not confirmed";
    }

    /** Next drive mode from the bar: Eco → Normal → Sport → Eco. */
    public void cycleDriveMode() {
        if (bg == null) return;
        int cur = predicted(K_DRIVE_MODE, last.driveMode);
        if (cur < 0) return;
        DriveProfiles.drivingChanged();
        int next = cur == MODE_ECO ? MODE_NORMAL : cur == MODE_NORMAL ? MODE_SPORT : MODE_ECO;
        synchronized (holds) {
            holds.put(K_DRIVE_MODE, new long[]{next, android.os.SystemClock.uptimeMillis() + DRIVE_HOLD_MS});
        }
        bg.post(() -> {
            writeDriveMode(next, () -> true);
            poll();
        });
    }

    /** Next regeneration level from the bar: low → medium → high → adaptive → low (One Pedal has its own tile). */
    public void cycleRegen() {
        if (bg == null) return;
        int cur = predicted(K_REGEN, last.regen);
        if (cur < 0) return;
        DriveProfiles.drivingChanged();
        int next = cur == REGEN_LOW ? REGEN_MEDIUM : cur == REGEN_MEDIUM ? REGEN_HIGH : cur == REGEN_HIGH ? REGEN_ADAPTIVE : REGEN_LOW;
        synchronized (holds) {
            holds.put(K_REGEN, new long[]{next, android.os.SystemClock.uptimeMillis() + DRIVE_HOLD_MS});
        }
        bg.post(() -> {
            writeRegen(next, () -> true);
            poll();
        });
    }

    // ---- phase 5 (upstream 0.5.0): Custom mode items and synchronous items for the drive profiles ----------------

    /** Items a drive profile can set besides drive mode and regeneration (see {@link #setItemSync}). */
    public static final int ITEM_LKA = 1, ITEM_PEDAL = 3, ITEM_POWER = 4, ITEM_STEER = 5;
    /** Results of {@link #setItemSync}. */
    public static final int ITEM_OK = 0, ITEM_SAME = 1, ITEM_REFUSED = 2, ITEM_UNAVAILABLE = 3, ITEM_NOT_CUSTOM = 4, ITEM_BY_HAND = 5;

    /** Valid car values of a Custom item (power 2/3/4, steering 1/2/3). */
    public static boolean customValid(int item, int v) {
        return item == ITEM_POWER ? v >= 2 && v <= 4 : item == ITEM_STEER && v >= 1 && v <= 3;
    }

    /**
     * Custom power / steering from the Driving group: next value, only with the car stopped and the drive mode Custom
     * (as the car's own settings). False if not sent.
     */
    public boolean cycleCustom(int item) {
        if (bg == null || !stopped() || last.driveMode != MODE_CUSTOM) return false;
        boolean power = item == ITEM_POWER;
        int key = power ? K_POWER : K_STEER;
        int cur = predicted(key, power ? last.powertrain : last.steering);
        if (!customValid(item, cur)) return false;
        int next = power ? (cur == 4 ? 2 : cur + 1) : (cur == 3 ? 1 : cur + 1);
        DrivePolicy.Attempt attempt = new DrivePolicy.Attempt(elapsedRealtime(), 2000);
        DriveProfiles.itemByHand(item);
        hold(key, next);
        bg.post(() -> {
            try {
                IBinder b = vs();
                if (b == null || readProp(DRIVE_MODE) != MODE_CUSTOM || !stopped()
                        || !DriveProfiles.currentClient(this) || !attempt.fresh(elapsedRealtime())) {
                    unhold(key);
                    Diag.put("drive.custom", "cancelled: service, mode, speed or deadline");
                } else {
                    Rpc.call(b, VS, power ? VS_SET_POWERTRAIN : VS_SET_STEERING, p -> p.writeInt(next));
                    Diag.put("command.last", "drive.custom · " + (power ? "power " : "steering ") + cur + " → " + next);
                }
            } catch (Exception e) {
                unhold(key);
                Diag.error("drive.custom", e.toString());
                forget(BIND_VS);
            }
            poll();
        });
        return true;
    }

    private interface VehicleCall {
        int run(BooleanSupplier fresh) throws Exception;
    }

    /** Each attempt has its own result and expiry, including time queued or in Binder calls. */
    private int onVehicle(VehicleCall f) {
        Handler h = bg;
        if (h == null || Looper.myLooper() == h.getLooper()) return Integer.MIN_VALUE;
        DrivePolicy.Attempt attempt = new DrivePolicy.Attempt(elapsedRealtime(), 5000);
        BooleanSupplier fresh = () -> attempt.fresh(elapsedRealtime());
        FutureTask<Integer> task = new FutureTask<>(() ->
                fresh.getAsBoolean() ? f.run(fresh) : Integer.MIN_VALUE);
        if (!h.post(task)) return Integer.MIN_VALUE;
        try {
            return task.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            Diag.put("drive.profileTimeout", "expired, outcome unconfirmed");
        } catch (ExecutionException e) {
            forget(BIND_VS);
        } finally {
            attempt.cancel();
            if (!task.isDone()) {
                task.cancel(false);
                h.removeCallbacks(task);
            }
        }
        return Integer.MIN_VALUE;
    }

    /** Current value of a profile item as the car reports it (vehicle thread), Integer.MIN_VALUE if not readable. */
    private int readItem(IBinder st, int item) throws Exception {
        switch (item) {
            case ITEM_LKA:
                return lkaConfig == 0 ? lkaOn(Rpc.callInt(st, VS, VS_GET_LAS)) : Integer.MIN_VALUE;
            case ITEM_PEDAL:
                return Rpc.callInt(st, VS, VS_GET_PEDAL);
            case ITEM_POWER:
                return Rpc.callInt(st, VS, VS_GET_POWERTRAIN);
            default:
                return Rpc.callInt(st, VS, VS_GET_STEERING);
        }
    }

    private static boolean itemValid(int item, int v) {
        switch (item) {
            case ITEM_LKA: return v == 0 || v == 1;
            case ITEM_PEDAL: return v >= 0 && v <= 2;
            default: return customValid(item, v);
        }
    }

    /**
     * One drive profile item, from a worker thread (never the vehicle thread): the value is read right before (if it
     * is not valid or already the wanted one, nothing is sent), the command is sent, then read again after 1 s.
     * Custom items only with the drive mode Custom. Returns {before, after, ITEM_*}. Diag key drive.profileItem.
     */
    int[] setItemSync(int item, int want, DriveProfiles.Request request) {
        final int[] before = {Integer.MIN_VALUE};
        int res = onVehicle(fresh -> {
            IBinder st = vs();
            if (st == null) return ITEM_UNAVAILABLE;
            int b = readItem(st, item);
            before[0] = b;
            if (!itemValid(item, b) || !itemValid(item, want)) return ITEM_UNAVAILABLE;
            if (b == want) return ITEM_SAME;
            if (item >= ITEM_POWER) {
                int m = readProp(DRIVE_MODE);
                if (m != MODE_CUSTOM) return ITEM_NOT_CUSTOM;
            }
            if (!request.allowed() || !fresh.getAsBoolean()) return ITEM_UNAVAILABLE;
            if (request.leaves(item)) return ITEM_BY_HAND;
            switch (item) {
                case ITEM_LKA: {
                    final int v = want == 1 ? 2 : 1;   // as toggleLka: 2 (LDW) turns on, 1 turns off
                    Rpc.call(st, VS, VS_SET_LAS, p -> p.writeInt(v));
                    break;
                }
                case ITEM_PEDAL: Rpc.call(st, VS, VS_SET_PEDAL, p -> p.writeInt(want)); break;
                case ITEM_POWER: Rpc.call(st, VS, VS_SET_POWERTRAIN, p -> p.writeInt(want)); break;
                default: Rpc.call(st, VS, VS_SET_STEERING, p -> p.writeInt(want)); break;
            }
            return ITEM_OK;
        });
        int after = before[0];
        if (res == ITEM_OK) {
            try {
                Thread.sleep(ASSIST_REREAD_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            after = onVehicle(fresh -> {
                IBinder st = vs();
                return st == null ? Integer.MIN_VALUE : readItem(st, item);
            });
            if (after != want) res = ITEM_REFUSED;
        } else if (res == Integer.MIN_VALUE) {
            res = ITEM_UNAVAILABLE;
        }
        Diag.put("drive.profileItem", itemName(item) + " · before " + (before[0] == Integer.MIN_VALUE ? "not read" : before[0])
                + " · wanted " + want + " · after " + (after == Integer.MIN_VALUE ? "not read" : after) + " · " + itemResult(res) + " · " + speedTxt());
        Handler h = bg;
        if (h != null) h.post(this::poll);
        return new int[]{before[0], after, res};
    }

    public static String itemName(int item) {
        switch (item) {
            case ITEM_LKA: return "LKA";
            case ITEM_PEDAL: return "brake pedal";
            case ITEM_POWER: return "Custom power";
            default: return "Custom steering";
        }
    }

    public static String itemResult(int res) {
        switch (res) {
            case ITEM_OK: return "ok";
            case ITEM_SAME: return "already so";
            case ITEM_REFUSED: return "NOT accepted by the car";
            case ITEM_BY_HAND: return "changed by hand in this trip: left alone";
            case ITEM_NOT_CUSTOM: return "drive mode not Custom: no command";
            default: return "unavailable or outcome unknown";
        }
    }

    /** {mode, regeneration} read now, from a worker thread (never the vehicle thread); -1 if unreadable. */
    public int[] readDrivingSync() {
        final int[] out = {-1, -1};
        int ok = onVehicle(fresh -> {
            int[] r = readDrivingNow();
            out[0] = r[0];
            out[1] = r[1];
            return 1;
        });
        return ok == 1 ? out : new int[]{-1, -1};
    }

    // ---- charging states ----------------------------------------------------------------------

    private int frontFogConfig = Integer.MIN_VALUE;
    private boolean lampStateOk = true;

    /** Light properties used by the original R45 SystemUI (CarLampController). */
    static final int DIPD_BEAM_LGHT = 555782944, VEH_SIDE_LGHT = 557880099, LIGHT_SWITCH_POS_STS = 557880119;
    private static volatile int lightsState = -1;
    private static volatile String lightsDesc = "not read";

    /** 0.4.3: lights for the automatic theme: 1 on, 0 off, -1 not readable. */
    public static int lights() {
        return lightsState;
    }

    public static String lightsDescription() {
        return lightsDesc;
    }

    /** Charging states (same codes as SWI68): charging / balancing / fast / wireless. */
    public static boolean isCharging(int st) {
        return st == 1 || st == 3 || st == 10 || st == 16 || st == 11;
    }

    /** V2L: discharging (13). */
    public static boolean isDischarging(int st) {
        return st == 13;
    }

    /**
     * Mode of the start/stop button, like the two tabs of the original Charging management:
     * 2 = V2L socket connected (11 connected, 13 discharging, 14 suspended, 15 finished), 1 = charging cable connected,
     * 0 = nothing connected.
     */
    /**
     * 1.0.4 (point F): charging cable plugged in, even before the charger starts. Socket signal
     * (BMS_CHRG_PLUG_CNCTNIO = 0) or a charging state with the cable attached (1-5, 7-10, 12; 11 only with power).
     * V2L excluded (13, 14, 15).
     */
    private static volatile State lastShared;

    /** 0.4.4: cable plugged in now (latest reading); false if unknown. */
    public static boolean cablePluggedNow() {
        State s = lastShared;
        return s != null && s.connected && cablePlugged(s);
    }

    /**
     * 0.4.5: cable plugged in. The socket saying "attached" is enough on its own; the socket saying "detached" does NOT win over a
     * charging state saying cable attached (1-5, 7-10, 12; 11 only with power). If they disagree it writes
     * "ricarica.presa = contrasto: presa <p> · stato <s>".
     */
    public static boolean cablePlugged(State s) {
        int st = s.chargingStatus;
        if (st == 13 || st == 14 || st == 15) return false;   // V2L: no charging cable
        boolean byState = st == 11 ? s.chargeKw > 0.3f : st >= 1 && st <= 5 || st >= 7 && st <= 10 || st == 12;
        boolean plugged = s.plugProp == 0 || byState;
        String txt;
        if (s.plugProp == 1 && byState || s.plugProp == 0 && !byState && st >= 0) {
            txt = "conflict: socket " + s.plugProp + " · state " + st + " → " + (plugged ? "cable plugged in" : "cable not plugged in");
        } else {
            txt = (plugged ? "cable plugged in" : "cable not plugged in") + " · socket " + s.plugProp + " · state " + st;
        }
        Diag.putQuiet("charge.port", txt);
        return plugged;
    }

    /** 1.0.4: charging finished (2) or stopped at the limit (7/8 with the battery at the chosen limit). */
    public static boolean chargeDone(State s) {
        int st = s.chargingStatus;
        if (st == 2) return true;
        return (st == 7 || st == 8) && s.chargeLimit > 0 && s.soc >= s.chargeLimit - 1;
    }

    // ---- toggle buttons ----------------------------------------------------------------

    private final Map<Integer, long[]> holds = new HashMap<>();   // read code -> {value, expiry}

    /** After a tap, shows the new state right away for a few seconds, until the car confirms it. */
    private int held(int getCode, int read, long now) {
        synchronized (holds) {
            long[] h = holds.get(getCode);
            if (h == null) return read;
            if (now < h[1] && read != h[0]) return (int) h[0];
            holds.remove(getCode);
            return read;
        }
    }

    private int predicted(int getCode, int fallback) {
        synchronized (holds) {
            long[] h = holds.get(getCode);
            return h != null && android.os.SystemClock.uptimeMillis() < h[1] ? (int) h[0] : fallback;
        }
    }

    private void hold(int getCode, int value) {
        synchronized (holds) {
            holds.put(getCode, new long[]{value, android.os.SystemClock.uptimeMillis() + HOLD_MS});
        }
    }

    /** Toggles: the SWI69 service only has "toggle state" (no arguments) for the climate, set(1) for the lights. */
    private void press(int bind, String desc, int setCode, boolean withOne, int getCode, int current, String what) {
        if (bg == null) return;
        if (bind == BIND_HVAC) CarAdapterBackend.cancelAcRestore();
        if (current == 0 || current == 1) hold(getCode, 1 - current);
        bg.post(() -> {
            try {
                IBinder b = sub(bind);
                if (b != null) {
                    if (withOne) Rpc.call(b, desc, setCode, p -> p.writeInt(1));
                    else Rpc.call(b, desc, setCode, Rpc.NONE);
                }
            } catch (Exception e) {
                Diag.error(what, e.toString());
                forget(bind);
            }
            poll();
        });
    }

    public void toggleAc() {
        press(BIND_HVAC, AC, AC_SWITCH_AC, false, AC_GET_AC, last.acOn, "climate.ac");
    }

    public void toggleAuto() {
        press(BIND_HVAC, AC, AC_SWITCH_AUTO, false, AC_GET_AUTO, last.autoOn, "climate.auto");
    }

    public void toggleFrontDefrost() {
        press(BIND_HVAC, AC, AC_SWITCH_DEFROST, false, AC_GET_DEFROST, last.defrostOn, "climate.defrost");
    }

    public void toggleRearFog() {
        press(BIND_LAMP, LAMP, LAMP_SET_REAR_FOG, true, LAMP_GET_REAR_FOG, last.rearFog, "lights.rearFog");
    }

    // ---- quick settings: ESC, doors, central screen (commands identified by MG4Dash, see QuickCar) ------------------

    private static final int BIND_GENERAL = 1, GEN_SET_DISPLAY = 4;
    private static final String GENERAL = "com.saicmotor.carapi.general.ICarGeneralService";
    private static final int QUICK_AREA = 0x1000000;
    private static final long QUICK_CHECK_MS = 1500;
    private String quickSeen = "";
    private volatile int fogPress;

    /** Reads the car's own tiles; the answer comes on the main thread. Only asked while the panel is open. */
    public void readQuick(java.util.function.Consumer<QuickCar> done) {
        if (bg == null) return;
        bg.post(() -> {
            int esc = quickRaw(QuickCar.PROP_ESC), doors = quickRaw(QuickCar.PROP_DOORS);
            boolean display = subService(BIND_GENERAL) != null;
            String seen = "ESC " + rawText(esc) + " · doors " + rawText(doors) + " · screen service " + (display ? "yes" : "no");
            if (!seen.equals(quickSeen)) {
                quickSeen = seen;
                Diag.put("quick.car", seen);
            }
            QuickCar q = new QuickCar(QuickCar.escState(esc), QuickCar.doorState(doors), display);
            main.post(() -> done.accept(q));
        });
    }

    private static String rawText(int v) {
        return v == Integer.MIN_VALUE ? "not read" : String.valueOf(v);
    }

    private int quickRaw(int prop) {
        return props == null || !props.ready() ? Integer.MIN_VALUE : props.getIntAt(prop, QUICK_AREA);
    }

    /** Stopped in P, read now. Binder calls: never on the main thread. */
    public boolean parkedNow() {
        return QuickCar.parked(readGearNow(), speedKmh());
    }

    /** ESC on or off. The command is a press that toggles, so it is only sent when the car reads the other state. */
    public void setEsc(boolean on, java.util.function.Consumer<String> done) {
        quickWrite("ESC", QuickCar.PROP_ESC, on ? 1 : 0, QuickCar.ESC_PRESS, QuickCar::escState, false, done);
    }

    /** Locks the doors, or unlocks them only when stopped in P. */
    public void setDoors(boolean lock, java.util.function.Consumer<String> done) {
        quickWrite("doors", QuickCar.PROP_DOORS, lock ? 1 : 0, QuickCar.doorValue(lock), QuickCar::doorState, !lock, done);
    }

    /** One write, never repeated, then one reading: the result is what the car says, not what was sent. */
    private void quickWrite(String what, int prop, int wanted, int value, java.util.function.IntUnaryOperator state,
                            boolean onlyParked, java.util.function.Consumer<String> done) {
        if (bg == null) return;
        bg.post(() -> {
            int before = state.applyAsInt(quickRaw(prop));
            String now = before < 0 ? QuickCar.NOT_CONFIRMED : before == wanted ? QuickCar.DONE
                    : onlyParked && !parkedNow() ? QuickCar.NOT_PARKED
                    : props.setIntAt(prop, QUICK_AREA, value) ? null : QuickCar.NOT_CONFIRMED;
            if (now != null) {
                quickDone(what, wanted, before, now, done);
                return;
            }
            bg.postDelayed(() -> quickDone(what, wanted, before, state.applyAsInt(quickRaw(prop)) == wanted
                    ? QuickCar.DONE : QuickCar.NOT_CONFIRMED, done), QUICK_CHECK_MS);
        });
    }

    private void quickDone(String what, int wanted, int before, String result, java.util.function.Consumer<String> done) {
        Diag.put("quick.command", what + " " + before + " → " + wanted + " · " + result);
        main.post(() -> done.accept(result));
    }

    /** Central screen backlight. True if the service took the command. Binder call: never on the main thread. */
    public boolean setDisplay(boolean on) {
        try {
            IBinder g = sub(BIND_GENERAL);
            if (g == null) return false;
            Rpc.call(g, GENERAL, GEN_SET_DISPLAY, p -> p.writeInt(on ? 1 : 0));
            return true;
        } catch (Exception e) {
            Diag.error("quick.screen", e.toString());
            forget(BIND_GENERAL);
            return false;
        }
    }

    /** Presses the rear fog switch and says if the light followed: the car refuses it without Auto or dipped beam. */
    public void toggleRearFog(java.util.function.Consumer<String> done) {
        if (bg == null) return;
        int wanted = 1 - last.rearFog, press = ++fogPress;
        toggleRearFog();
        bg.postDelayed(() -> {
            if (press != fogPress) return;   // pressed again meanwhile: only the last press is checked
            int now = -1;
            try {
                IBinder l = sub(BIND_LAMP);
                if (l != null) now = Rpc.callInt(l, LAMP, LAMP_GET_REAR_FOG) == 1 ? 1 : 0;
            } catch (Exception e) {
                Diag.error("lights.rearFog", e.toString());
            }
            boolean ok = now == wanted;
            if (!ok) {
                synchronized (holds) {
                    holds.remove(LAMP_GET_REAR_FOG);
                }
                poll();
            }
            quickDone("rear fog", wanted, 1 - wanted, ok ? QuickCar.DONE : QuickCar.NOT_CONFIRMED, done);
        }, QUICK_CHECK_MS);
    }

    public void toggleFrontFog() {
        press(BIND_LAMP, LAMP, LAMP_SET_FRONT_FOG, true, LAMP_GET_FRONT_FOG, last.frontFog, "lights.frontFog");
    }

    // ---- 0.4.2 (point 9): heated seats and steering wheel, like the original EH32 climate app ------------------------

    private int seatCfg = Integer.MIN_VALUE, wheelCfg = Integer.MIN_VALUE, carModel = Integer.MIN_VALUE;
    private String heatCmd = "none";

    private String heatMode() {
        String v = com.mg4.launcher.ui.Prefs.sp(ctx).getString("heatMode", "auto");
        return "show".equals(v) || "hide".equals(v) ? v : "auto";
    }

    private static boolean wheelModel(int m) {
        for (int x : WHEEL_HEAT_MODELS) if (x == m) return true;
        return false;
    }

    /** SWI69 HVAC readback shared by Comfort and the climate dashboard. Only 3 means on. */
    public static int readWheelHeatRaw(IBinder hvac) throws RemoteException {
        return Rpc.callInt(hvac, AC, AC_GET_WHEEL_HEAT);
    }

    /**
     * Presence like the original climate app (car configuration, NOT whether the reads answer: the SWI69 answers
     * even on cars that do not have them). Seats: configuration 4 = 3-level seats (2 = absent; other values
     * are not certain and stay hidden in Automatic). Steering wheel: configuration 0 and model among the original app's ones.
     */
    private void readHeat(VehicleClient.State s, long now) {
        String mode = heatMode();
        try {
            if (seatCfg == Integer.MIN_VALUE || wheelCfg == Integer.MIN_VALUE || carModel == Integer.MIN_VALUE) {
                IBinder cfg = sub(BIND_CONFIG);
                if (cfg != null) {
                    if (seatCfg == Integer.MIN_VALUE) seatCfg = Rpc.callInt(cfg, CONFIG, CONFIG_SEAT_HEAT);
                    if (wheelCfg == Integer.MIN_VALUE) wheelCfg = Rpc.callInt(cfg, CONFIG, CONFIG_WHEEL_HEAT);
                    if (carModel == Integer.MIN_VALUE) carModel = Rpc.callInt(cfg, CONFIG, CONFIG_CAR_MODEL);
                }
            }
        } catch (Exception e) {
            forget(BIND_CONFIG);
        }
        boolean seatAuto = seatCfg == 4;
        boolean wheelAuto = wheelCfg == 0 && wheelModel(carModel);
        boolean seatOn = "show".equals(mode) || ("auto".equals(mode) && seatAuto);
        boolean wheelOn = "show".equals(mode) || ("auto".equals(mode) && wheelAuto);
        int rl = -1, rr = -1, rw = -1;
        if (seatOn || wheelOn || "auto".equals(mode)) {
            try {
                IBinder a = sub(BIND_HVAC);
                if (a != null) {
                    rl = Rpc.call(a, AC, AC_GET_SEAT_HEAT, p -> p.writeInt(1), android.os.Parcel::readInt);
                    rr = Rpc.call(a, AC, AC_GET_SEAT_HEAT, p -> p.writeInt(2), android.os.Parcel::readInt);
                    rw = readWheelHeatRaw(a);
                }
            } catch (Exception e) {
                Diag.putQuiet("comfort.reading", "failed: " + e.getClass().getSimpleName());
            }
        }
        // A seat press advances the HVAC controller's own cycle. Only display reported levels.
        if (seatOn && rl >= 0 && rl <= 3) s.seatLeft = rl;
        if (seatOn && rr >= 0 && rr <= 3) s.seatRight = rr;
        if (wheelOn) s.wheelHeat = held(AC_GET_WHEEL_HEAT, rw == 3 ? 1 : 0, now);
        Diag.putQuiet("comfort.heating", "presence: seats config " + q(seatCfg) + (seatAuto ? " (yes)" : " (no)")
                + ", wheel config " + q(wheelCfg) + " model " + q(carModel) + (wheelAuto ? " (yes)" : " (no)")
                + " · source car configuration (EH32 climate app) · choice " + mode
                + " · read seat L " + rl + " R " + rr + " wheel " + rw + " (3 = on)"
                + " · shown seats " + (seatOn ? "yes" : "no") + " wheel " + (wheelOn ? "yes" : "no")
                + " · last command " + heatCmd);
    }

    private static String q(int v) {
        return v == Integer.MIN_VALUE ? "?" : String.valueOf(v);
    }

    private final Runnable refreshSeats = this::poll;

    /** HVAC uses physical sides (1 left, 2 right) and accepts one press at a time. */
    public void pressSeatLeft() {
        seatCommand(1);
    }

    public void pressSeatRight() {
        seatCommand(2);
    }

    /** Comfort group: driver's or passenger's seat (with right-hand drive the driver is side 2). */
    public void stepSeat(boolean driver) {
        boolean rhd = CarFeatures.isRightHandDrive(ctx);
        seatCommand(driver == !rhd ? 1 : 2);
    }

    private void seatCommand(int side) {
        if (bg == null) return;
        int before = side == 1 ? last.seatLeft : last.seatRight;
        if (before < 0) return;
        bg.post(() -> {
            String command = "seat " + (side == 1 ? "L" : "R") + " from " + before;
            try {
                IBinder a = sub(BIND_HVAC);
                if (a == null) throw new RemoteException("climate service not connected");
                Rpc.call(a, AC, AC_SWITCH_SEAT_HEAT, p -> p.writeInt(side));
                heatCmd = command + " press sent";
            } catch (Exception e) {
                heatCmd = command + " not sent: " + e.getClass().getSimpleName();
                forget(BIND_HVAC);
            }
            Diag.put("comfort.lastCommand", heatCmd);
            // Each poll reads both seats. Coalesce only the reads after rapid presses.
            bg.removeCallbacks(refreshSeats);
            bg.postDelayed(refreshSeats, 300);
            bg.postDelayed(refreshSeats, 1100);
        });
    }

    public void toggleWheelHeat() {
        if (bg == null) return;
        int cur = predicted(AC_GET_WHEEL_HEAT, last.wheelHeat);
        if (cur < 0) return;
        hold(AC_GET_WHEEL_HEAT, 1 - cur);
        bg.post(() -> {
            try {
                IBinder a = sub(BIND_HVAC);
                if (a == null) throw new RemoteException("climate service not connected");
                Rpc.call(a, AC, AC_SET_WHEEL_HEAT, p -> p.writeInt(1));
                heatCmd = "wheel " + (cur == 1 ? "turn off" : "turn on") + " sent";
            } catch (Exception e) {
                heatCmd = "wheel not sent: " + e.getClass().getSimpleName();
                forget(BIND_HVAC);
            }
            bg.postDelayed(() -> verifyWheelHeat(cur), 1100);
        });
    }

    private void verifyWheelHeat(int before) {
        int now = -1;
        try {
            IBinder a = sub(BIND_HVAC);
            if (a != null) now = readWheelHeatRaw(a) == 3 ? 1 : 0;
        } catch (Exception ignored) {
        }
        boolean changed = now >= 0 && now != before;
        if (!changed) {
            synchronized (holds) {
                holds.remove(AC_GET_WHEEL_HEAT);   // the button returns to the real state right away
            }
        }
        heatCmd = "wheel from " + before + " · re-read " + now + (changed ? " (confirmed)" : " (NOT changed: back to the real state)");
        Diag.put("comfort.lastCommand", heatCmd);
        poll();
    }

    /**
     * Recirculation: the service only has "toggle" (moves to the next state, like the original home's button);
     * the expected state (inside ↔ outside) is shown right away, then the one read from the car.
     */
    public void toggleRecirc() {
        if (bg == null) return;
        int cur = predicted(AC_GET_LOOP, last.loopMode);
        if (cur < 0) return;
        hold(AC_GET_LOOP, cur == 0 ? 1 : cur == 1 ? 2 : 0);   // cycle Inside → Outside → Auto
        bg.post(() -> {
            try {
                IBinder a = sub(BIND_HVAC);
                if (a != null) Rpc.call(a, AC, AC_SWITCH_LOOP, Rpc.NONE);
                Diag.put("climate.recircCommand", "toggle (was " + cur + ")");
            } catch (Exception e) {
                Diag.error("climate.recirc", e.toString());
                forget(BIND_HVAC);
            }
            poll();
        });
    }

    // ---- temperature and fan --------------------------------------------------------------------

    public int nextFanLevel(int current, int delta) {
        int max = last.fanMax;
        return ClimateLimits.nextFanLevel(current, delta, ClimateLimits.manualFan(max), max);
    }

    public int nextDriverTemp(int current, int delta) {
        State s = last;
        return ClimateLimits.nextTemperature(current, delta, s.tempMin, s.tempMax,
                CarAdapterBackend.calibratedNoLo(), CarAdapterBackend.calibratedNoHi());
    }

    public void setDriverTemp(int celsius) {
        State s = last;
        int target = ClimateLimits.nextTemperature(celsius, 0, s.tempMin, s.tempMax,
                CarAdapterBackend.calibratedNoLo(), CarAdapterBackend.calibratedNoHi());
        if (target == celsius) submitClimate(s, HvacRequests.Kind.TEMPERATURE, target);
    }

    public void setFanLevel(int level) {
        State s = last;
        if (level == FAN_OFF) setHvacPower(false);
        else if (level == FAN_AUTO || level >= FAN_MIN && level <= s.fanMax)
            submitClimate(s, HvacRequests.Kind.FAN, level);
    }

    public void setHvacPower(boolean on) {
        submitClimate(last, HvacRequests.Kind.POWER, on ? 1 : 0);
    }

    /** Never replay a tap on a different HVAC service. POWER supersedes pending fan/temperature
     * requests immediately, including a worker blocked on the remote power read. */
    private void submitClimate(State origin, HvacRequests.Kind kind, int value) {
        if (kind == HvacRequests.Kind.POWER && value == 0) QuickDefrost.powerByHand();
        if (kind == HvacRequests.Kind.POWER || (kind == HvacRequests.Kind.FAN && value == FAN_AUTO))
            CarAdapterBackend.cancelAcRestore();
        HvacRequests.Request request = climate.submit(kind, value, elapsedRealtime(), origin.climateSession);
        if (bg == null || origin.hvacPower < 0 || !sameConnection(origin, false)) {
            climate.finish(request);
            return;
        }
        bg.post(() -> {
            try {
                IBinder a = sub(BIND_HVAC);
                BooleanSupplier valid = () -> sameConnection(origin, false)
                        && climate.valid(request, elapsedRealtime(), a);
                if (!valid.getAsBoolean()) return;
                if (kind == HvacRequests.Kind.TEMPERATURE) {
                    CarAdapterBackend.setDriverTemperature(ctx, a, value, valid, () -> sameConnection(origin, false));
                } else if (kind == HvacRequests.Kind.POWER) {
                    if (Rpc.callBool(a, AC, AC_GET_POWER) != (value == 1) && valid.getAsBoolean()) {
                        if (value == 1) QuickDefrost.powerByHand();   // not if the car was already on: nothing changes
                        Rpc.call(a, AC, AC_SWITCH_POWER, Rpc.NONE);
                    }
                } else if (value == FAN_AUTO) {
                    if (!Rpc.callBool(a, AC, AC_GET_AUTO) && valid.getAsBoolean())
                        Rpc.call(a, AC, AC_SWITCH_AUTO, Rpc.NONE);
                } else if (Rpc.callBool(a, AC, AC_GET_POWER) && valid.getAsBoolean()) {
                    Rpc.call(a, AC, AC_SET_FAN, p -> p.writeInt(value));
                }
            } catch (Exception e) {
                Diag.error("climate.command", e.toString());
                forget(BIND_HVAC);
            } finally {
                climate.finish(request);
            }
            if (kind == HvacRequests.Kind.POWER) poll();
        });
    }

    // ---- 0.4.2 (point 7d): scheduled charging, only if the car supports it -------------------------------------

    private void readSchedule(State s) {
        int mode = bms.getInt(CarBms.RESER_CTRL);
        int sh = bms.getInt(CarBms.RESER_ST_HOUR), sm = bms.getInt(CarBms.RESER_ST_MIN);
        int eh = bms.getInt(CarBms.RESER_SP_HOUR), em = bms.getInt(CarBms.RESER_SP_MIN);
        boolean ok = mode >= 1 && mode <= 3 && sh >= 0 && sh <= 23 && sm >= 0 && sm <= 59 && eh >= 0 && eh <= 23 && em >= 0 && em <= 59;
        if (ok) {
            s.schedMode = mode;
            s.schedStartH = sh;
            s.schedStartM = sm;
            s.schedEndH = eh;
            s.schedEndM = em;
        }
        Diag.putQuiet("charge.scheduled", "supported " + (ok ? "yes" : "no") + " · mode " + mode + " (1 schedule, 2 off, 3 up to limit)"
                + " · start " + sh + ":" + sm + " · end " + eh + ":" + em);
    }

    // ---- upstream 0.5.0: is the car really on? (used by MediaClient to resume the source once per trip) -------------

    /** SAIC ignition state from the CarService (SWI69). */
    private static final int IGNITION_STS = 289412477;
    /** Last state read by carOnNow(), for the logs. */
    private static volatile int powerIgn = Integer.MIN_VALUE, powerRdy = Integer.MIN_VALUE;

    private int readIgnition() {
        try {
            CarProps p = props;
            return p != null && p.ready() ? p.getIntSafe(IGNITION_STS) : Integer.MIN_VALUE;
        } catch (Throwable e) {
            return Integer.MIN_VALUE;
        }
    }

    private int readReadyNow() {
        try {
            IBinder st = sub(BIND_STATE);
            return st == null ? Integer.MIN_VALUE : Rpc.callInt(st, STATE_DESC, ST_EPTRDY);
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    /**
     * upstream 0.5.0: car really on? Read now (from a worker thread): 1 = on (SAIC ignition 2 dashboard on or 3 start,
     * or READY 1), 0 = off (ignition 0 or 1 and not READY), -1 = unknown (services not ready). At night the
     * infotainment can wake up by itself (charging, updates) with the car off.
     */
    public int carOnNow() {
        int ign = readIgnition(), rdy = readReadyNow();
        powerIgn = ign;
        powerRdy = rdy;
        if (rdy == 1 || ign == 2 || ign == 3) return 1;
        if ((ign == 0 || ign == 1) && rdy != 1) return 0;
        return -1;
    }

    /** "ignition 2 · ready 1" of the last carOnNow() read (for the logs). */
    public static String powerText() {
        int i = powerIgn, r = powerRdy;
        return "ignition " + (i == Integer.MIN_VALUE ? "not read" : String.valueOf(i)) + " · ready " + (r == Integer.MIN_VALUE ? "not read" : String.valueOf(r));
    }

    // ---- instant consumption (upstream 0.4.7) ---------------------------------------------------------------------

    /** Smoothed and instant kW: positive = consumption, negative = regeneration; NaN = not readable. On the main thread. */
    public interface PowerListener {
        void onPower(float kw, float instantKw);
    }

    private volatile PowerListener powerListener;
    private float powerSmooth = Float.NaN;
    private static volatile boolean powerLogged;
    private static final long POWER_MS = 500;   // at most twice a second

    /**
     * Instant power = traction battery current × voltage: BMS PACK_CRNT (560002055, A) × PACK_VOL (560002054, V), the
     * same as the charging power. Positive current = consumption, negative = regeneration (direction to be confirmed in
     * the car, log "power.source"). Read only, and only while the launcher is visible (pause() stops it). null = stop.
     */
    public void setPowerListener(PowerListener l) {
        powerListener = l;
        restartPower();
    }

    /** Removes the listener only if it is still the given one (a rebuilt home has already set its own). */
    public void clearPowerListener(PowerListener l) {
        if (powerListener == l) setPowerListener(null);
    }

    private PollLoop powerLoop;

    private void restartPower() {
        if (powerLoop == null) return;
        powerLoop.stop();
        if (powerListener == null || !running) return;
        bg.post(() -> powerSmooth = Float.NaN);
        powerLoop.restart(0);
    }

    private void readPower() {
        PowerListener l = powerListener;
        if (l == null || !running) return;
        float kw = Float.NaN;
        try {
            if (last.connected && bms.isReady()) {
                float a = bms.getFloat(CarBms.PACK_CRNT), v = bms.getFloat(CarBms.PACK_VOL);
                // voltage out of range or values not read = no valid value
                if (ok(a) && ok(v) && v > 100 && v < 1000 && Math.abs(a) < 1000) kw = a * v / 1000f;
                if (!powerLogged) {
                    powerLogged = true;
                    Diag.put("power.source", "BMS PACK_CRNT 560002055 × PACK_VOL 560002054 · "
                            + (Float.isNaN(kw) ? "not readable (" + a + " A / " + v + " V)"
                            : String.format(java.util.Locale.US, "first value %.1f kW (%.1f A × %.0f V, charging state %d)", kw, a, v, last.chargingStatus)));
                }
            }
        } catch (Exception ignored) {
        }
        // exponential smoothing: the bar does not jump at every reading
        if (Float.isNaN(kw)) powerSmooth = Float.NaN;
        else powerSmooth = Float.isNaN(powerSmooth) ? kw : powerSmooth + 0.3f * (kw - powerSmooth);
        final float out = powerSmooth, instant = kw;
        main.post(() -> {
            PowerListener cur = powerListener;
            if (cur == l && running) cur.onPower(out, instant);
        });
    }

    /** True if the battery power can be read (to offer the option in the settings). */
    public static boolean powerReadable(State s) {
        return s != null && s.connected && s.batteryVolts > 100 && s.batteryVolts < 1000;
    }

    // ---- "Turn off the car" (upstream 0.4.6) ---------------------------------------------------------------------

    /**
     * EH32: like the "Power off" tile of the system panel (SystemUI PowerTile → CarComfortableController
     * .setPowerModeSwitch(2)): comfort service of CarAdapterService (bind 15, ICarComfortabletService), code 8
     * setPowerModeSwitch(int) → property 557897487. There is no getPowerModeSwitch on EH32. WARNING: the firmware does
     * NOT block the power off while driving: gear P and speed below 1 km/h are checked again here, right before.
     */
    private static final int BIND_COMFORT = 15, COMF_READY = 3, COMF_SET_POWER = 8, POWER_OFF = 2;
    private static final String COMFORT = "com.saicmotor.carapi.comfortablet.ICarComfortabletService";
    /** Gear P of the car state service (State.gear). */
    public static final int GEAR_P = DrivePolicy.CAR_STATE_P;
    public static final String POWER_SENT = "sent", POWER_NOT_P = "not in P", POWER_UNAVAILABLE = "unavailable", POWER_ERROR = "error";

    /** Function check (read only): comfort service present and ready? null = not available. */
    public String powerOffAvailable() {
        try {
            IBinder c = sub(BIND_COMFORT);
            if (c == null) return null;
            if (!COMFORT.equals(c.getInterfaceDescriptor())) return null;
            Boolean ok = Rpc.call(c, COMFORT, COMF_READY, Rpc.NONE, p -> p.readInt() != 0);
            return "comfort service (bind 15) present, ready " + (ok != null && ok ? "yes" : "no") + " · setPowerModeSwitch (code 8)";
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Upstream 0.6.9: gear read now from the car state service (1 P, 2 R, 3 N), also with the launcher in the
     * background (RetroNet). Binder call: never on the main thread. MIN_VALUE if not readable.
     */
    public int gearState() {
        return readGearNow();
    }

    /** Gear read now from the car state service (1 = P); MIN_VALUE if not readable. */
    private int readGearNow() {
        try {
            IBinder st = sub(BIND_STATE);
            if (st == null) return Integer.MIN_VALUE;
            Boolean ok = Rpc.call(st, STATE_DESC, ST_SERVICE_READY, Rpc.NONE, p -> p.readInt() != 0);
            if (ok == null || !ok) return Integer.MIN_VALUE;
            return Rpc.callInt(st, STATE_DESC, ST_GEAR);
        } catch (Exception e) {
            return Integer.MIN_VALUE;
        }
    }

    /** Result of the power off: one of POWER_SENT, POWER_NOT_P, POWER_UNAVAILABLE, POWER_ERROR. */
    public interface PowerOffDone {
        void done(String result);
    }

    /**
     * Turns the car off. Only in P and stopped: gear and speed are READ AGAIN here, right before the command (besides
     * the check made before the confirmation); if either cannot be read nothing is sent. After 5 s ignition and READY
     * are read again: log "car.powerOff" "confirmed" or "no effect".
     */
    public void powerOff(PowerOffDone done) {
        if (bg == null) {
            Diag.put("car.powerOff", "requested · service not connected · not sent");
            main.post(() -> done.done(POWER_ERROR));
            return;
        }
        bg.post(() -> {
            String res;
            int gear = readGearNow(), ign0 = readIgnition(), rdy0 = readReadyNow();
            float speed = speedKmh();
            try {
                IBinder c = sub(BIND_COMFORT);
                if (c == null) res = POWER_UNAVAILABLE;
                else if (gear != GEAR_P || Float.isNaN(speed) || Math.abs(speed) >= 1f) res = POWER_NOT_P;
                else {
                    Rpc.call(c, COMFORT, COMF_SET_POWER, p -> p.writeInt(POWER_OFF));
                    res = POWER_SENT;
                }
            } catch (Exception e) {
                res = POWER_ERROR;
                Diag.error("car.powerOff", e.toString());
            }
            Diag.put("car.powerOff", "requested · gear " + (gear == Integer.MIN_VALUE ? "not read" : gearName(gear))
                    + " · speed " + (Float.isNaN(speed) ? "not read" : String.valueOf(speed))
                    + " · ICarComfortabletService.setPowerModeSwitch(2) (bind 15, code 8)"
                    + " · ignition " + ign0 + " · ready " + rdy0 + " · result " + res);
            if (POWER_SENT.equals(res)) bg.postDelayed(() -> checkPowerOff(ign0, rdy0), 5000);
            String r = res;
            main.post(() -> done.done(r));
        });
    }

    private void checkPowerOff(int ignBefore, int rdyBefore) {
        int ign = readIgnition(), rdy = readReadyNow();
        boolean off = ign != Integer.MIN_VALUE && ign < 2 && (ignBefore == Integer.MIN_VALUE || ign < ignBefore)
                || rdyBefore == 1 && rdy == 0;
        Diag.put("car.powerOff", "after 5 s · ignition " + ignBefore + " → " + ign + " · ready " + rdyBefore + " → " + rdy
                + " · " + (off ? "confirmed" : "no effect"));
    }
}
