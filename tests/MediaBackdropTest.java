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

    private static double[] rgb(int c) {
        return new double[]{c >> 16 & 255, c >> 8 & 255, c & 255};
    }

    private static double[] white(double[] bg, int alpha) {
        double a = alpha / 255.0;
        return new double[]{bg[0] + (255 - bg[0]) * a, bg[1] + (255 - bg[1]) * a, bg[2] + (255 - bg[2]) * a};
    }

    private static void check(boolean day, int cover, int text, double contrast, double least) {
        if (contrast < least) throw new AssertionError((day ? "day " : "night ") + Integer.toHexString(cover)
                + " text " + Integer.toHexString(text) + " " + contrast + " < " + least);
    }

    public static void main(String[] args) {
        java.util.Random random = new java.util.Random(4);
        int[] covers = new int[4000];
        for (int i = 0; i < covers.length; i++) covers[i] = 0xFF000000 | random.nextInt(1 << 24);
        int[] hard = {0xFF000000, 0xFFFFFFFF, 0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFF00, 0xFFFF00FF, 0xFF00FFFF, 0xFF808080};
        System.arraycopy(hard, 0, covers, 0, hard.length);
        for (boolean day : new boolean[]{true, false}) {
            Theme t = Theme.cockpit(day);
            int[] texts = day ? new int[]{t.text, t.sub, t.accent} : new int[]{0xFFF2F7FC, 0xFFC1D3E5, 0xFF9DDAE9, t.accent, t.text};
            // the worst cover behind the old, nearly opaque card: the glass must never be harder to read
            double[] old = rgb(MediaBackdrop.mix(day ? 0xFF000000 : 0xFFFFFFFF, day ? MediaBackdrop.DAY_BASE : MediaBackdrop.NIGHT_BASE, .86f));
            for (float from : new float[]{MediaBackdrop.PHONE_TEXT, MediaBackdrop.STANDARD_TEXT})
                for (int cover : covers) for (float x = from; x <= 1; x += .09f) {
                    double[] glass = rgb(MediaBackdrop.tint(cover, x, from, day));
                    double[] lit = white(glass, day ? MediaBackdrop.DAY_LIGHT : MediaBackdrop.NIGHT_LIGHT);
                    for (int text : texts) {
                        check(day, cover, text, contrast(text, glass), contrast(text, old));
                        check(day, cover, text, contrast(text, lit), 4.5);
                    }
                    // names and icons on the frosted controls: with a cover they are all in the lower half, without the light
                    check(day, cover, t.text, contrast(t.text, white(glass, t.glassTop >>> 24)), 4.5);
                    check(day, cover, t.text, contrast(t.text, white(glass, t.glassBottom >>> 24)), 4.5);
                }
        }
        int amber = MediaBackdrop.readable(0xFFFFE23C, false);
        if ((amber >> 16 & 255) < (amber >> 8 & 255) + 8) throw new AssertionError("yellow turns to olive " + Integer.toHexString(amber));
        // the radio has no cover: its FM/DAB control is near the top, over the gradient of the theme and the light
        for (boolean day : new boolean[]{true, false}) {
            Theme t = Theme.cockpit(day);
            for (int color : day ? new int[]{0xFFC6ECEB, 0xFFDCEBF6, 0xFFE1E5FA} : new int[]{0xFF111D33, 0xFF1E3047, 0xFF28263E}) {
                double[] lit = white(rgb(color), day ? MediaBackdrop.DAY_LIGHT : MediaBackdrop.NIGHT_LIGHT);
                check(day, color, t.text, contrast(t.text, white(lit, t.glassTop >>> 24)), 4.5);
                // initials of the station on air, in the lower half
                check(day, color, t.accent, contrast(t.accent, white(rgb(color), t.glassTop >>> 24)), 4.5);
            }
        }
        // the colours of the cover come through: a red cover gives a red glass, even where the text is
        for (boolean day : new boolean[]{true, false}) {
            double[] red = rgb(MediaBackdrop.tint(0xFFC02020, .7f, MediaBackdrop.PHONE_TEXT, day));
            if (red[0] - red[2] < 25) throw new AssertionError("glass without colour " + java.util.Arrays.toString(red));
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
