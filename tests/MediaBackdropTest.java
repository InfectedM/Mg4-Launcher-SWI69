package com.mg4.launcher.ui;

/** The text over any cover stays readable, and the blur keeps flat colours. */
public final class MediaBackdropTest {
    private static double channel(double value) {
        double v = value / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static double contrast(int text, double[] bg) {
        double a = .2126 * channel(text >> 16 & 255) + .7152 * channel(text >> 8 & 255) + .0722 * channel(text & 255);
        double b = .2126 * channel(bg[0]) + .7152 * channel(bg[1]) + .0722 * channel(bg[2]);
        return (Math.max(a, b) + .05) / (Math.min(a, b) + .05);
    }

    public static void main(String[] args) {
        int[] covers = {0xFF000000, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFF808080};
        for (boolean day : new boolean[]{true, false}) {
            Theme t = Theme.cockpit(day);
            int base = day ? MediaBackdrop.DAY_BASE : MediaBackdrop.NIGHT_BASE;
            int[] texts = day ? new int[]{t.text, t.sub, t.accent} : new int[]{0xFFF2F7FC, 0xFFC1D3E5, 0xFF9DDAE9};
            for (int cover : covers) for (int text : texts) {
                int mixed = MediaBackdrop.mix(cover, base, MediaBackdrop.VEIL_TEXT);
                double[] bg = {mixed >> 16 & 255, mixed >> 8 & 255, mixed & 255};
                double c = contrast(text, bg);
                if (c < 4.5) throw new AssertionError((day ? "day " : "night ") + Integer.toHexString(cover) + " text " + Integer.toHexString(text) + " " + c);
            }
        }
        for (float from : new float[]{MediaBackdrop.PHONE_TEXT, MediaBackdrop.STANDARD_TEXT}) {
            float before = 0;
            for (int i = 0; i <= 100; i++) {
                float x = i / 100f, v = MediaBackdrop.veil(x, from);
                if (v < before || v > 1 || x >= from && v < MediaBackdrop.VEIL_TEXT || v - before > .31f)
                    throw new AssertionError("veil at " + x + " " + v);
                before = v;
            }
        }
        int[] flat = new int[64], half = new int[64];
        java.util.Arrays.fill(flat, 0xFF336699);
        for (int i = 0; i < 64; i++) half[i] = i % 8 < 4 ? 0xFF000000 : 0xFFFFFFFF;
        if (!java.util.Arrays.equals(MediaBackdrop.blur(flat, 8, 3, true), flat)) throw new AssertionError("flat colour changed");
        int[] soft = MediaBackdrop.blur(half, 8, 1, true);
        if (soft[3] == half[3] || soft[4] == half[4] || soft[0] != half[0]) throw new AssertionError("edge not blurred");
        if (!java.util.Arrays.equals(MediaBackdrop.blur(half, 8, 1, false), half)) throw new AssertionError("columns mixed the rows");
        System.out.println("Media backdrop contrast and blur checks passed");
    }
}
