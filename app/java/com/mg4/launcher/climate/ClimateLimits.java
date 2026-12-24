package com.mg4.launcher.climate;

/** Shared, UI-independent climate limits and conversions. */
public final class ClimateLimits {
    private ClimateLimits() {}

    public static final int FAN_AUTO = 15;
    public static final int FAN_OFF = 0;
    private static volatile int lastManual = 4;

    /** Some firmware reports the actual blower speed even when AUTO controls it. */
    public static int fanLevel(int power, int auto, int fan, int max) {
        if (power == 0) return FAN_OFF;
        if (power != 1) return -1;
        if (auto == 1) return FAN_AUTO;
        return auto == 0 && fan >= 1 && fan <= fanMax(max) ? fan : -1;
    }

    public static void observeFan(int power, int auto, int fan, int max) {
        int level = fanLevel(power, auto, fan, max);
        if (level > 0 && level != FAN_AUTO) lastManual = level;
    }

    public static int manualFan(int max) {
        return Math.min(lastManual, fanMax(max));
    }

    static boolean stopped(float speed) {
        return speed >= 0 && speed < 1;
    }

    public static int fanMax(int calibratedMax) {
        return calibratedMax >= 4 && calibratedMax <= 11 ? calibratedMax : 11;
    }

    /** Fan +/- behavior shared by the climate screen and compact bar. AUTO returns to the last manual level. */
    public static int nextFanLevel(int current, int delta, int lastManual, int calibratedMax) {
        int min = 1, max = fanMax(calibratedMax);
        int base = current >= min && current <= max ? current
                : lastManual >= min && lastManual <= max ? lastManual : Math.min(4, max);
        if (current == FAN_AUTO) return base;
        if (current == FAN_OFF) return delta > 0 ? base : FAN_OFF;
        if (current == min && delta < 0) return FAN_OFF;
        return Math.max(min, Math.min(max, base + (delta < 0 ? -1 : 1)));
    }

    /** Logical temperature is LO, 16..30, HI; hidden LO/HI are excluded from the writable range. */
    public static int nextTemperature(int current, int delta, int min, int max, boolean noLo, boolean noHi) {
        int setMin = noLo ? min + 1 : min;
        int setMax = noHi ? max - 1 : max;
        int base = current < min || current > max ? 22 : current;
        return Math.max(setMin, Math.min(setMax, base + Integer.signum(delta)));
    }

    public static int temperatureFromCar(float value, float loRead, float hiRead, int min, int max) {
        if (!Float.isFinite(value) || value <= 0) return -1;
        if (value <= loRead + .01f) return min;
        if (value >= hiRead - .01f) return max;
        return Math.max(min + 1, Math.min(max - 1, Math.round(value)));
    }

    public static float temperatureToCar(int value, float loSend, float hiSend, int min, int max) {
        if (value <= min) return loSend;
        if (value >= max) return hiSend;
        return value;
    }
}
