package com.mg4.launcher.ui;

import com.mg4.launcher.svc.MediaClient;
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

        // volume: stream indices of any range
        check(QuickSystem.volumeIndex(100, 15) == 15 && QuickSystem.volumeIndex(0, 15) == 0, "volume ends");
        check(QuickSystem.volumeIndex(1, 30) >= 1, "a low volume does not become silence");
        check(QuickSystem.volumeIndex(50, 0) == 0, "volume without range");
        check(QuickSystem.volumeIndex(-10, 15) == 0 && QuickSystem.volumeIndex(300, 15) == 15, "volume clamps");
        check(QuickSystem.volumePercent(15, 15) == 100 && QuickSystem.volumePercent(0, 15) == 0, "volume percent ends");
        check(QuickSystem.volumePercent(7, 0) == 0, "volume percent without range");
        for (int max : new int[]{7, 15, 30, 40})
            for (int i = 0; i <= max; i++)
                check(QuickSystem.volumeIndex(QuickSystem.volumePercent(i, max), max) == i, "volume round trip " + i + "/" + max);

        // slider: touch position to percent, with the floor
        check(QuickSlider.percentAt(0, 500, 5) == 5, "slider floor");
        check(QuickSlider.percentAt(250, 500, 0) == 50, "slider middle");
        check(QuickSlider.percentAt(500, 500, 0) == 100 && QuickSlider.percentAt(900, 500, 0) == 100, "slider ceiling");
        check(QuickSlider.percentAt(-40, 500, 0) == 0, "slider left of the bar");
        check(QuickSlider.percentAt(10, 0, 7) == 7, "slider without width");

        // the button is hidden over Android Auto and CarPlay, shown otherwise
        check(!QuickSettings.buttonVisible(MediaClient.DEV_AAUTO), "hidden with Android Auto");
        check(!QuickSettings.buttonVisible(MediaClient.DEV_CARPLAY), "hidden with CarPlay");
        check(QuickSettings.buttonVisible(0), "shown without projection");

        // a tile keeps the requested state while the system catches up, then follows the reading
        check(QuickSettings.keepRequested(true, false, 100, 200), "old reading ignored during the hold");
        check(!QuickSettings.keepRequested(true, true, 100, 200), "matching reading accepted");
        check(!QuickSettings.keepRequested(true, false, 200, 200), "reading wins after the hold");
        check(!QuickSettings.keepRequested(true, false, 100, 0), "no hold without a request");

        System.out.println("Quick settings: " + checks + " checks passed");
    }
}
