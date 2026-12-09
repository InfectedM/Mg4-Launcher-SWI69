package com.mg4.launcher.svc;

/**
 * Values for "Lights and tyres on the car picture" (ported from upstream 0.6.5, issue #10). Off by default: with the
 * option off nothing is read.
 * <ul>
 *   <li>In P and stopped: high beam (MAIN_BEAM_LGHT, boolean like the dipped beam) and the turn signal lever at every
 *       reading, tyre temperature every 5 s (only properties the car lists).</li>
 *   <li>While driving (or gear not read yet) no new calls: high beam and tyre temperature are not shown; the lever
 *       comes only from {@link LampEvents} (events the car sends anyway, no polling).</li>
 * </ul>
 * Log key "home.carFigure", one line only when something changes.
 */
public final class CarFigure {

    /** Set by the home from the setting. */
    public static volatile boolean wanted;

    /** YFVehicleProperty.MAIN_BEAM_LGHT. */
    static final int MAIN_BEAM_LGHT = 555782943;
    /** YFVehicleProperty.SENSOR_TIRE_TEMP_FL/FR/RL/RR, next to the pressures 557847891-894. */
    static final int[] TIRE_TEMP = {557847899, 557847900, 557847901, 557847902};

    private static long tempAt;
    private static int high = -1;
    private static final float[] temp = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};
    private static String tempRaw = "", lastDesc = "";

    private CarFigure() {}

    /** From the vehicle thread, after the lights have been read. */
    static synchronized void read(CarProps props, VehicleClient.State s) {
        if (!wanted) {
            high = -1;
            java.util.Arrays.fill(temp, Float.NaN);
            lastDesc = "";
            return;
        }
        boolean stopped = s.gear == VehicleClient.GEAR_P && !Float.isNaN(s.speedKmh) && Math.abs(s.speedKmh) < 1f;
        boolean events = LampEvents.active() && LampEvents.lastValue() >= 0;
        String leverFrom;
        if (events) {
            s.lever = TurnSignal.clean(LampEvents.lastValue());
            leverFrom = "lamp events";
        } else if (stopped && props != null && props.ready()) {
            s.lever = TurnSignal.read();
            leverFrom = TurnSignal.source();
        } else {
            s.lever = -1;
            leverFrom = "not read while driving";
        }
        if (stopped && props != null && props.ready()) {
            high = props.getBoolQuiet(MAIN_BEAM_LGHT);
            long now = android.os.SystemClock.uptimeMillis();
            if (now - tempAt > 5000) {
                tempAt = now;
                StringBuilder raw = new StringBuilder();
                boolean allZero = true;
                int[] v = new int[4];
                for (int i = 0; i < 4; i++) {
                    v[i] = props.has(TIRE_TEMP[i]) ? props.getIntQuiet(TIRE_TEMP[i]) : Integer.MIN_VALUE;
                    if (v[i] != 0 && v[i] != Integer.MIN_VALUE) allZero = false;
                    raw.append(i == 0 ? "" : " / ").append(v[i] == Integer.MIN_VALUE ? "?" : String.valueOf(v[i]));
                }
                // °C like the other CarService temperatures; outside -30..110 or all 0 (sensor not answering) = not shown
                for (int i = 0; i < 4; i++) temp[i] = allZero || v[i] == Integer.MIN_VALUE || v[i] < -30 || v[i] > 110 ? Float.NaN : v[i];
                tempRaw = raw.toString();
            }
        } else {
            high = -1;
            java.util.Arrays.fill(temp, Float.NaN);
        }
        s.highBeam = high;
        System.arraycopy(temp, 0, s.tireTemp, 0, 4);
        String desc = (stopped ? "in P" : "driving: no new readings") + " · low beam " + s.lowBeam + " · side lights " + s.sideLight
                + " · high beam " + s.highBeam + " · lever " + s.lever + " (" + leverFrom + ")"
                + " · tyres °C raw " + (tempRaw.isEmpty() ? "—" : tempRaw);
        Diag.putQuiet("home.carFigure", desc);
        if (!desc.equals(lastDesc)) {
            lastDesc = desc;
            Diag.put("home.carFigure", desc);
        }
    }
}
