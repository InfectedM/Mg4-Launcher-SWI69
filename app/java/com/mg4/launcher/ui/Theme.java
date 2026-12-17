package com.mg4.launcher.ui;

import android.content.Context;

/** Shared cockpit palette for daylight and night driving. */
public final class Theme {
    public final boolean day;
    public final int bg, panel, text, sub, track, chip, battery, accent, onAccent, overlay, map, road, roadMinor, glow, shadow;
    /**
     * Fork: warning colors per theme. The old ones (amber FFB020, green 34C77B, orange FF7A3D) were picked for a dark
     * background and by day had 1.6–2.3:1 contrast (rear fog light on looked worse than off).
     * Day: warn 4.5:1 and fogFront 4.5:1 on the chip; heat = MG4 Clima day orange (clima_caldo), 3.2:1 (icons).
     * Night: the usual values.
     */
    public final int warn, warnBg, heat, fogFront;

    public android.graphics.drawable.GradientDrawable mediaBackground() {
        return new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BL_TR,
                day ? new int[]{0xFFC6ECEB, 0xFFDCEBF6, 0xFFE1E5FA}
                      : new int[]{0xFF111D33, 0xFF1E3047, 0xFF28263E});
    }

    public static Theme cockpit(boolean day) {
        return new Theme(day, true);
    }

    private Theme(boolean day) {
        this(day, false);
    }

    private Theme(boolean day, boolean cockpit) {
        this.day = day;
        if (cockpit && day) {
            bg = 0xFFD4E0EF; panel = 0xFFFFFFFF; chip = 0xFFE2ECF6;
            text = 0xFF091B31; sub = 0xFF324B64; track = 0xFFA3B8CD;
            battery = 0xFF00674F; overlay = 0xF5FFFFFF;
            map = panel; road = track; roadMinor = chip;
            glow = 0xFF97C7DE; shadow = 0x240C2642;
            warn = 0xFF884000; warnBg = 0xFFFFE6D6; heat = 0xFFA33308; fogFront = battery;
        } else if (cockpit) {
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
        } else if (day) {
            bg = 0xFFD7DFEB; panel = 0xFFFFFFFF; text = 0xFF142239; sub = 0xFF41536E; track = 0xFFBBCBDD;
            chip = 0xFFE4EBF4; battery = 0xFF1E9E5A; overlay = 0xEBFFFFFF; map = 0xFFEEF0F2; road = 0xFFFFFFFF;
            roadMinor = 0xFFE2E5E9; glow = 0xFFC9D3E0; shadow = 0x1A000000;
            warn = 0xFFB45309; warnBg = 0xFFFFF4DC; heat = 0xFFE1621F; fogFront = 0xFF15803D;
        } else {
            bg = 0xFF070E19; panel = 0xFF142034; text = 0xFFE2EBF6; sub = 0xFFA0B3C9; track = 0xFF314159;
            chip = 0xFF223248; battery = 0xFF34C77B; overlay = 0xEB142034; map = 0xFF1A1D22; road = 0xFF2A2E35;
            roadMinor = 0xFF22252B; glow = 0xFF1F2A3A; shadow = 0x8C000000;
            warn = 0xFFFFB020; warnBg = 0xFF2E2A1F; heat = 0xFFFF7A3D; fogFront = 0xFF34C77B;
        }
        accent = cockpit ? (day ? 0xFF005E68 : 0xFF72C9C4) : text;
        onAccent = luminance(accent) > 0.6 ? 0xFF142239 : 0xFFFFFFFF;
    }

    /**
     * 0.4.2 (point 1): manual Day/Night choice, otherwise the automatic theme from {@link com.mg4.launcher.svc.DayNight}
     * (uiMode if it really changes, the car's NIGHT_MODE, headlights, sunrise/sunset; switch after 60 s stable).
     */
    public static Theme resolve(Context c, Prefs p) {
        return new Theme(wouldBeDay(c, p));
    }

    /** Theme that would apply right now (to re-check when returning to the launcher). */
    public static boolean wouldBeDay(Context c, Prefs p) {
        String mode = p.themeMode();
        if (Prefs.THEME_DAY.equals(mode)) return true;
        if (Prefs.THEME_NIGHT.equals(mode)) return false;
        return com.mg4.launcher.svc.DayNight.get(c).isDay();
    }

    private static double luminance(int c) {
        return (0.299 * ((c >> 16) & 0xFF) + 0.587 * ((c >> 8) & 0xFF) + 0.114 * (c & 0xFF)) / 255.0;
    }
}
