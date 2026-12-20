package com.mg4.launcher.climate;

public final class ClimateLimitsTest {
    private static void eq(int expected, int actual, String name) {
        if (expected != actual) throw new AssertionError(name + ": expected " + expected + ", got " + actual);
    }
    private static void close(float expected, float actual, String name) {
        if (Math.abs(expected - actual) > .001f) throw new AssertionError(name + ": expected " + expected + ", got " + actual);
    }
    public static void main(String[] args) {
        if (ClimateLimits.stopped(Float.NaN) || ClimateLimits.stopped(-1) || ClimateLimits.stopped(1)
                || !ClimateLimits.stopped(0)) throw new AssertionError("calibration speed");
        ClimateLimits.observeFan(1, 0, 3, 8);
        for (int fan : new int[]{0, 7, ClimateLimits.FAN_AUTO}) {
            ClimateLimits.observeFan(1, 1, fan, 8);
            int level = ClimateLimits.fanLevel(1, 1, fan, 8);
            eq(ClimateLimits.FAN_AUTO, level, "AUTO wins over numeric fan");
            eq(3, ClimateLimits.nextFanLevel(level, 1, ClimateLimits.manualFan(8), 8), "return to manual");
        }
        ClimateLimits.observeFan(0, 0, 5, 8);
        ClimateLimits.observeFan(1, -1, 6, 8);
        eq(0, ClimateLimits.fanLevel(0, 1, 5, 8), "power off wins over stale AUTO");
        eq(3, ClimateLimits.manualFan(8), "last level preserved");
        eq(0, ClimateLimits.nextFanLevel(1, -1, 3, 8), "minimum to OFF");
        eq(0, ClimateLimits.nextFanLevel(0, -1, 3, 8), "OFF stays OFF");
        eq(8, ClimateLimits.fanMax(8), "calibrated fan max 8");
        eq(11, ClimateLimits.fanMax(11), "calibrated fan max 11");
        eq(8, ClimateLimits.nextFanLevel(8, 1, 4, 8), "fan clamps at calibrated 8");
        eq(11, ClimateLimits.nextFanLevel(10, 1, 4, 11), "fan max 11");
        eq(3, ClimateLimits.nextFanLevel(ClimateLimits.FAN_AUTO, 1, 3, 11), "AUTO exits at last manual");
        eq(15, ClimateLimits.temperatureFromCar(15.5f, 15.5f, 30.5f, 15, 31), "LO conversion");
        eq(31, ClimateLimits.temperatureFromCar(30.5f, 15.5f, 30.5f, 15, 31), "HI conversion");
        close(15.5f, ClimateLimits.temperatureToCar(15, 15.5f, 30.5f, 15, 31), "LO raw");
        close(30.5f, ClimateLimits.temperatureToCar(31, 15.5f, 30.5f, 15, 31), "HI raw");
        eq(16, ClimateLimits.nextTemperature(15, 1, 15, 31, true, false), "hidden LO");
        eq(30, ClimateLimits.nextTemperature(31, -1, 15, 31, false, true), "hidden HI");
    }
}
