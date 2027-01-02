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

    private static int over(int top, int below) {
        float a = (top >>> 24) / 255f;
        int out = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) out = out << 8 | Math.round((top >> shift & 255) * a + (below >> shift & 255) * (1 - a));
        return out;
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
        // The media panel lets the landscape through. These are its hardest colours there, measured on the emulator in every
        // weather and sun height (without rain, snow and stars): top, title, timeline and bottom of the panel.
        int[] dayLand = {0xFFA9BACD, 0xFFC6A5AB, 0xFFB1A4AF, 0xFFB0B4C6}, nightLand = {0xFF213953, 0xFF8B6270, 0xFF946773, 0xFF304255};
        for (boolean day : new boolean[]{true, false}) {
            Theme t = Theme.cockpit(day);
            int[] land = day ? dayLand : nightLand, texts = day ? new int[]{t.text, t.sub, t.accent} : new int[]{0xFFF2F7FC, 0xFFC1D3E5, 0xFF9DDAE9};
            String mode = day ? "Day media panel " : "Night media panel ";
            for (int i = 0; i < land.length; i++) {
                int panel = over(t.glassPanel, land[i]);
                for (int text : texts) contrast(mode + i, text, panel, 4.5);
                // previous and next are icons, not text
                contrast(mode + "button " + i, t.text, over(t.glassTop, panel), 3.0);
                contrast(mode + "button " + i, t.text, over(t.glassBottom, panel), 3.0);
            }
            // names, frequencies and initials of the radio favourites, at the bottom; FM/DAB is at the top
            int top = over(t.glassPanel, land[0]), bottom = over(t.glassPanel, land[3]);
            contrast(mode + "band", t.text, over(t.glassTop, top), 4.5);
            contrast(mode + "initials", t.text, over(t.glassTop, bottom), 4.5);
            contrast(mode + "frequency", t.sub, bottom, 4.5);
            contrast(mode + "station on air", t.accent, bottom, 4.5);
            contrast(mode + "initials on air", t.accent, over(t.glassBottom, bottom), 4.5);
            // without the car drawing there is no landscape, only the plain background
            for (int text : texts) contrast(mode + "plain", text, over(t.glassPanel, t.bg), 4.5);
            if ((t.glassPanel >>> 24) > 0x80) throw new AssertionError(mode + "hides the landscape");
        }
        contrast("Battery heat label", 0xFFFFFFFF, DriveItems.HEAT_RED, 4.5);
        contrast("Power off", 0xFFFFFFFF, PowerOff.DANGER, 4.5);
        System.out.println("Day and night control contrast checks passed");
    }
}
