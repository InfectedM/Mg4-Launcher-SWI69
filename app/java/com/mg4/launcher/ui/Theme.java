package com.mg4.launcher.ui;

import android.content.Context;

/** Shared cockpit palette for daylight and night driving. */
public final class Theme {
    /** Solid red behind white text on battery heat and destructive actions. */
    public static final int DANGER = 0xFFD3333D;
    public final boolean day;
    public final int bg, panel, text, sub, track, chip, battery, accent, onAccent, overlay, map, road, roadMinor, glow, shadow;
    public final int warn, warnBg, heat, fogFront;
    /** See-through media panel: just enough veil over the landscape to read the text in any weather. */
    final int glassPanel;
    /** Frosted glass of the controls on the media panel: white, clearer at the top; by day a faint shade marks the edge. */
    final int glassTop, glassBottom, glassEdge;

    public android.graphics.drawable.GradientDrawable mediaBackground() {
        return new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BL_TR,
                day ? new int[]{0xFFC6ECEB, 0xFFDCEBF6, 0xFFE1E5FA}
                      : new int[]{0xFF111D33, 0xFF1E3047, 0xFF28263E});
    }

    private static final Theme DAY = new Theme(true);
    private static final Theme NIGHT = new Theme(false);

    public static Theme cockpit(boolean day) {
        return day ? DAY : NIGHT;
    }

    private Theme(boolean day) {
        this.day = day;
        if (day) {
            bg = 0xFFD4E0EF; panel = 0xFFFFFFFF; chip = 0xFFE2ECF6;
            text = 0xFF091B31; sub = 0xFF324B64; track = 0xFFA3B8CD;
            battery = 0xFF00674F; overlay = 0xF5FFFFFF;
            map = panel; road = track; roadMinor = chip;
            glow = 0xFF97C7DE; shadow = 0x240C2642;
            warn = 0xFF884000; warnBg = 0xFFFFE6D6; heat = 0xFFA33308; fogFront = battery;
        } else {
            bg = 0xFF091220;
            panel = 0xFF0D1929;
            text = 0xFFC9D8EA;
            sub = 0xFF93AAC1;
            track = 0xFF344A62;
            chip = 0xFF182A3E;
            battery = 0xFF69E6BE;
            overlay = 0xF5112137;
            map = panel;
            road = track;
            roadMinor = chip;
            glow = 0xFF667FA1;
            shadow = 0x80000000;
            warn = 0xFFFFB74C;
            warnBg = 0xFF423225;
            heat = 0xFFFF8B57;
            fogFront = battery;
        }
        glassPanel = day ? 0x66FFFFFF : 0x5A0D1929;
        glassTop = day ? 0xC0FFFFFF : 0x20FFFFFF;
        glassBottom = day ? 0x70FFFFFF : 0x18FFFFFF;
        glassEdge = day ? 0x260C2642 : 0;
        accent = day ? 0xFF005E68 : 0xFF72C9C4;
        onAccent = day ? 0xFFFFFFFF : 0xFF142239;
    }

    /**
     * 0.4.2 (point 1): manual Day/Night choice, otherwise the automatic theme from {@link com.mg4.launcher.svc.DayNight}
     * (uiMode if it really changes, the car's NIGHT_MODE, headlights, sunrise/sunset; switch after 60 s stable).
     */
    public static Theme resolve(Context c, Prefs p) {
        return cockpit(wouldBeDay(c, p));
    }

    /** Theme that would apply right now (to re-check when returning to the launcher). */
    public static boolean wouldBeDay(Context c, Prefs p) {
        String mode = p.themeMode();
        if (Prefs.THEME_DAY.equals(mode)) return true;
        if (Prefs.THEME_NIGHT.equals(mode)) return false;
        return com.mg4.launcher.svc.DayNight.get(c).isDay();
    }
}
