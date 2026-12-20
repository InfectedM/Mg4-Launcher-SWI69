package com.mg4.launcher.energy;

import java.util.Locale;

/**
 * Snapshot of the charging data read from the car (CarBMSManager IDs of the SWI69 firmware). -1 / NaN / null = not
 * read. From MG4 Energia (Stato).
 */
final class EnergyState {
    long at;
    boolean connected;
    Object bmsSession;

    boolean sameSession(EnergyState other) {
        return connected && bmsSession != null && other != null && other.connected && bmsSession == other.bmsSession;
    }

    boolean sameTimes(EnergyState other) {
        return resStH == other.resStH && resStM == other.resStM && resSpH == other.resSpH && resSpM == other.resSpM;
    }

    boolean sameSchedule(EnergyState other) {
        return resCtrl == other.resCtrl && sameTimes(other);
    }

    boolean scheduleOff() {
        return resCtrl == 0 || resCtrl == 2;
    }

    boolean validWindow() {
        return resStH >= 0 && resStH < 24 && resStM >= 0 && resStM < 60
                && resSpH >= 0 && resSpH < 24 && resSpM >= 0 && resSpM < 60
                && (resStH != resSpH || resStM != resSpM);
    }

    // ---- battery and charging
    float soc = Float.NaN;            // displayed %
    int range = -1;                   // km (or miles, see distUnit)
    int rangeAtLimit = -1;            // expected range at the limit
    int status = -1;                  // BMS_CHRG_STS 0..16
    int limitCode = -1;               // CHRG_TRGT_SOC 1..7 = 40..100 %
    int currentCode = -1;             // ALTNG_CHRG_CRNT 1..4 = 6, 8, 16 A, max
    int ctrl = -1;                    // CHRG_CTRL 1 charging, 2 stopped, 3 preparing
    int plug = -1;                    // socket sensor: 0 connected, 1 disconnected
    int lock = -1;                    // ELEC_CLCK_CTRL 1 locked, 2 unlocked
    int door = -1;                    // charging flap 0 closed, 1 open
    int remainMin = -1;               // minutes to the end of charging (-1 = not valid)
    int stopReason = -1;              // BMS_CHRG_SP_RSN
    float packV = Float.NaN, packA = Float.NaN;   // pack voltage and current (negative current while charging)
    Boolean limitSettable;            // null = unknown (tried and read back)

    // ---- scheduled charging
    int resCtrl = -1;                 // RESER_CTRL read: 0 none, 1 on, 2 off, 3 on and continues
    int resStH = -1, resStM = -1, resSpH = -1, resSpM = -1;
    int resPile = -1;                 // read: 1 all chargers, 2 MG only

    // ---- smart battery heating
    int heat = -1;                    // DRVNG_PTC_HEAT read: 0 ON, 1 off (command: 1 turns on, 2 turns off)
    float outside = Float.NaN;        // outside temperature °C

    // ---- V2L
    Boolean v2lPresent;               // null = unknown
    int v2x = -1;                     // V2X read 1 on, 2 stopped, 3 preparing
    int v2xLimitCode = -1;            // V2X_SP_SOC 1..7 = 20..80 %
    int v2xResult = -1;               // BMS_DIS_CHRG_CTRL
    int dischMin = -1, dischRange = -1;

    // ---- consumption (kWh) since start and since the last charge
    float totStart = Float.NaN, totCharge = Float.NaN;
    float accStart = Float.NaN, accCharge = Float.NaN;
    float regenStart = Float.NaN, regenCharge = Float.NaN;
    float regenKmStart = Float.NaN, regenKmCharge = Float.NaN;
    float perKm = Float.NaN;          // kWh/100 km (valid)
    int distUnit = -1;                // 0 km, 1 miles
    float[] history;                  // last consumption values (null = none)

    // ---- car
    float speedKmh = Float.NaN;
    int gear = Integer.MIN_VALUE;     // car state service numbering (1 = P)
    boolean parked;                   // gear P read
    boolean gearKnown;
    Boolean canCommand;               // car switched on; null = unknown (does not block)

    // ---- failed readings (for the self-check)
    final java.util.Map<String, String> errors = new java.util.LinkedHashMap<>();

    // ---------------------------------------------------------------------------------------------------------

    static int limitPercent(int code) {
        return code >= 1 && code <= 7 ? (code + 3) * 10 : -1;
    }

    static int limitCode(int percent) {
        return percent >= 40 && percent <= 100 ? percent / 10 - 3 : -1;
    }

    static int v2xPercent(int code) {
        return code >= 1 && code <= 7 ? (code + 1) * 10 : -1;
    }

    static int v2xCode(int percent) {
        return percent >= 20 && percent <= 80 ? percent / 10 - 1 : -1;
    }

    /** Charging cable plugged in (BMS state: 1–5, 7–10, 12; 16 wireless). */
    boolean plugged() {
        return Transfer.plugged(status);
    }

    /** Charging in progress (as the original Energy app: 1, 3, 10, 12, 16). */
    boolean charging() {
        return Transfer.charging(status);
    }

    boolean dcCharging() {
        return status == 10;
    }

    boolean done() {
        return status == 2;
    }

    /** V2L discharge connected or running (11, 13, 14, 15). */
    boolean discharging() {
        return Transfer.v2l(status);
    }

    /** Power in kW (positive), NaN if it cannot be computed. */
    float powerKw() {
        if (Float.isNaN(packV) || Float.isNaN(packA)) return Float.NaN;
        return Math.abs(packV * packA) / 1000f;
    }

    Transfer action() {
        return connected ? Transfer.action(status, ctrl, v2x, plug, soc, v2xPercent(v2xLimitCode)) : Transfer.UNKNOWN;
    }

    /** Require confirmed Park. A measured speed can veto it. */
    boolean stoppedInPark() {
        return gearKnown && parked && (Float.isNaN(speedKmh) || speedKmh >= 0 && speedKmh < 1f);
    }

    /** Car moving (above 3 km/h). */
    boolean moving() {
        return !Float.isNaN(speedKmh) && speedKmh >= 3f;
    }

    /** Line for the diagnostics (no personal data). */
    String line() {
        return String.format(Locale.ROOT,
                "connected %s · status %d · soc %.1f · range %d (at limit %d) · limit %d (%d%%) · current %d · start %d · "
                        + "lock %d · flap %d · ends in %d min · stop %d · %.1f V %.1f A · schedule %d %02d:%02d-%02d:%02d chargers %d · "
                        + "heating %d · outside %.1f · V2L %s %d limit %d result %d time %d km %d · consumption tot %.2f/%.2f acc %.2f/%.2f "
                        + "regen %.2f/%.2f km %.1f/%.1f · average %.1f · unit %d · speed %.1f · gear %s · commands %s",
                connected, status, soc, range, rangeAtLimit, limitCode, limitPercent(limitCode), currentCode, ctrl,
                lock, door, remainMin, stopReason, packV, packA, resCtrl, Math.max(resStH, 0), Math.max(resStM, 0), Math.max(resSpH, 0),
                Math.max(resSpM, 0), resPile, heat, outside, v2lPresent == null ? "?" : v2lPresent ? "yes" : "no", v2x, v2xLimitCode,
                v2xResult, dischMin, dischRange, totStart, totCharge, accStart, accCharge, regenStart, regenCharge, regenKmStart,
                regenKmCharge, perKm, distUnit, speedKmh, gearKnown ? (parked ? "P" : String.valueOf(gear)) : "not read",
                canCommand == null ? "?" : canCommand ? "available" : "not available")
                + (errors.isEmpty() ? "" : " · errors " + errors);
    }
}
