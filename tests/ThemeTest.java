package com.mg4.launcher.ui;

/** Guard the foreground/background combinations used by launcher controls, without an Android runtime. */
public final class ThemeTest {
    private static double channel(int value) {
        double v = (value & 255) / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static double luminance(int color) {
        return 0.2126 * channel(color >> 16) + 0.7152 * channel(color >> 8) + 0.0722 * channel(color);
    }

    private static void contrast(String label, int fg, int bg, double min) {
        double a = luminance(fg), b = luminance(bg);
        double ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
        if (ratio < min) throw new AssertionError(label + " contrast " + ratio);
    }

    public static void main(String[] args) {
        for (boolean day : new boolean[]{true, false}) {
            Theme t = Theme.cockpit(day);
            String mode = day ? "Day " : "Night ";
            contrast(mode + "selection", t.onAccent, t.accent, 4.5);
            contrast(mode + "shortcut", t.text, t.chip, 4.5);
            contrast(mode + "secondary label", t.sub, t.chip, 4.5);
            contrast(mode + "favourite", t.accent, t.chip, 4.5);
            contrast(mode + "mode label", t.sub, t.panel, 4.5);
            contrast(mode + "heating", t.heat, t.warnBg, 4.5);
            contrast(mode + "front fog", t.fogFront, t.chip, 3.0);
            contrast(mode + "rear fog", t.warn, t.warnBg, 3.0);
            contrast(mode + "battery heat dot", DriveItems.HEAT_RED, t.panel, 3.0);
        }
        contrast("Battery heat label", 0xFFFFFFFF, DriveItems.HEAT_RED, 4.5);
        contrast("Power off", 0xFFFFFFFF, PowerOff.DANGER, 4.5);
        System.out.println("Day and night control contrast checks passed");
    }
}
