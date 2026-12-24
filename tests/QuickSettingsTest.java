package com.mg4.launcher.ui;

import com.mg4.launcher.svc.QuickCar;
import com.mg4.launcher.svc.QuickSystem;

/** Quick settings: the conversions and rules that do not need the car or an Android runtime. */
public final class QuickSettingsTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        // brightness: 0..255 on the car, percent on the slider, never black
        check(QuickSystem.brightnessToNative(100) == 255, "brightness full");
        check(QuickSystem.brightnessToNative(50) == 128, "brightness half");
        check(QuickSystem.brightnessToNative(0) == QuickSystem.brightnessToNative(QuickSystem.MIN_BRIGHTNESS_PERCENT),
                "brightness floor");
        check(QuickSystem.brightnessToNative(0) > 0, "brightness never zero");
        check(QuickSystem.brightnessToNative(500) == 255, "brightness ceiling");
        check(QuickSystem.brightnessToPercent(255) == 100 && QuickSystem.brightnessToPercent(0) == 0, "brightness ends");
        check(QuickSystem.brightnessToPercent(-5) == 0 && QuickSystem.brightnessToPercent(999) == 100, "brightness clamps");
        for (int p = QuickSystem.MIN_BRIGHTNESS_PERCENT; p <= 100; p++)
            check(Math.abs(QuickSystem.brightnessToPercent(QuickSystem.brightnessToNative(p)) - p) <= 1, "brightness round trip " + p);

        // slider: touch position to percent, with the floor
        check(QuickSlider.percentAt(0, 500, 5) == 5, "slider floor");
        check(QuickSlider.percentAt(250, 500, 0) == 50, "slider middle");
        check(QuickSlider.percentAt(500, 500, 0) == 100 && QuickSlider.percentAt(900, 500, 0) == 100, "slider ceiling");
        check(QuickSlider.percentAt(-40, 500, 0) == 0, "slider left of the bar");
        check(QuickSlider.percentAt(10, 0, 7) == 7, "slider without width");

        // a tile keeps the requested state while the system catches up, then follows the reading
        check(QuickSettings.keepRequested(true, false, 100, 200), "old reading ignored during the hold");
        check(!QuickSettings.keepRequested(true, true, 100, 200), "matching reading accepted");
        check(!QuickSettings.keepRequested(true, false, 200, 200), "reading wins after the hold");
        check(!QuickSettings.keepRequested(true, false, 100, 0), "no hold without a request");

        // the car's tiles are offered only when the car reports them
        check(QuickSettings.offered(-1, -1, false) == 0, "nothing offered without the car");
        check(QuickSettings.offered(0, 0, true) == 7, "a state of 0 is an answer");
        check(QuickSettings.offered(1, -1, false) == 1, "only ESC");

        // values of the car
        check(QuickCar.escState(1) == 1 && QuickCar.escState(0) == 0, "ESC states");
        check(QuickCar.escState(Integer.MIN_VALUE) == -1 && QuickCar.escState(7) == -1, "ESC unknown");
        check(QuickCar.doorState(0) == 0, "doors unlocked");
        for (int raw = 1; raw <= 4; raw++) check(QuickCar.doorState(raw) == 1, "doors locked " + raw);
        check(QuickCar.doorState(5) == -1 && QuickCar.doorState(Integer.MIN_VALUE) == -1, "doors unknown");
        check(QuickCar.doorValue(true) == 1 && QuickCar.doorValue(false) == 2, "door commands");

        // unlocking and the screen need P, stopped, with both readings present
        check(QuickCar.parked(1, 0f), "parked");
        check(!QuickCar.parked(1, 1f) && !QuickCar.parked(2, 0f) && !QuickCar.parked(3, 0f), "moving or out of P");
        check(!QuickCar.parked(Integer.MIN_VALUE, 0f) && !QuickCar.parked(1, Float.NaN), "missing reading blocks");

        System.out.println("Quick settings: " + checks + " checks passed");
    }
}
