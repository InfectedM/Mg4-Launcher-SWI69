package com.mg4.launcher.svc;

/** Light estimate, brightness curve, corrections and ramp of the automatic brightness. */
public class AutoBrightnessTest {
    private static int checks;

    public static void main(String[] args) {
        int[] d = AutoBrightness.DEFAULT_CURVE;
        // light
        check(AutoBrightness.light(-20, 0, false) == 0, "night is dark");
        check(AutoBrightness.light(60, 0, false) == 1, "full sun");
        check(Double.isNaN(AutoBrightness.light(Double.NaN, 0, false)), "sun unknown");
        double before = -1;
        for (double e = -90; e <= 90; e += 0.5) {
            double l = AutoBrightness.light(e, 0, false);
            check(l >= before && l >= 0 && l <= 1, "rises with the sun at " + e);
            check(AutoBrightness.light(e, 100, false) <= l && AutoBrightness.light(e, 100, true) <= AutoBrightness.light(e, 100, false), "clouds and lights only darken " + e);
            before = l;
        }
        check(AutoBrightness.light(40, -1, false) == AutoBrightness.light(40, 0, false), "unknown clouds do not dim");
        check(AutoBrightness.light(40, 0, true) == 0.5, "lights with the sun high: halfway");
        check(AutoBrightness.light(3, 0, true) == 0.35, "lights at dusk");
        check(AutoBrightness.light(-20, 0, true) == 0, "lights at night change nothing");
        // default curve
        check(AutoBrightness.percent(d, 0) == 15 && AutoBrightness.percent(d, 1) == 100, "ends of the curve");
        int grey = AutoBrightness.percent(d, AutoBrightness.light(40, 100, false));
        check(grey == 70, "grey day " + grey);
        // corrections: pass by the chosen value, stay rising and within the limits
        for (double l = 0; l <= 1.0001; l += 0.05)
            for (int want = 5; want <= 100; want += 5) {
                int[] c = AutoBrightness.learn(d, l, want);
                for (int i = 0; i < c.length; i++) check(c[i] >= 5 && c[i] <= 100 && (i == 0 || c[i] >= c[i - 1]), "rising after " + l + "/" + want);
                int got = AutoBrightness.percent(c, l), old = AutoBrightness.percent(d, l);
                check(Math.abs(got - want) <= Math.abs(old - want), "closer to the choice " + l + "/" + want + " got " + got);
                check(java.util.Arrays.equals(AutoBrightness.parse(AutoBrightness.text(c)), c), "stored curve");
            }
        check(AutoBrightness.percent(AutoBrightness.learn(d, 0, 30), 0) == 30, "night correction is exact");
        check(AutoBrightness.percent(AutoBrightness.learn(d, 0, 30), 1) == 100, "night correction leaves the day alone");
        check(d[0] == 15, "the default is not modified");
        // broken storage
        for (String s : new String[]{null, "", "1,2", "a,b,c,d", "15,35,70,200", "50,40,70,100", "0,35,70,100"})
            check(java.util.Arrays.equals(AutoBrightness.parse(s), d), "broken curve " + s);
        // position lights: evidence that they go off by day
        check(AutoBrightness.offByDay(0, 20) && !AutoBrightness.offByDay(3, 20), "off with the sun up");
        check(!AutoBrightness.offByDay(0, 2) && !AutoBrightness.offByDay(Integer.MIN_VALUE, 20) && !AutoBrightness.offByDay(0, Double.NaN), "dusk, no reading, no sun");
        // ramp
        check(AutoBrightness.step(20, 80, 0, 3000) == 20 && AutoBrightness.step(20, 80, 1500, 3000) == 50
                && AutoBrightness.step(20, 80, 3000, 3000) == 80 && AutoBrightness.step(80, 20, 1500, 3000) == 50, "ramp");
        // clouds from the weather icon when there is no percentage
        check(AutoBrightness.cloudsOf(Weather.CLEAR) == 0 && AutoBrightness.cloudsOf(Weather.RAIN) == 100 && AutoBrightness.cloudsOf(Weather.FROST) == -1, "clouds of an icon");
        System.out.println("Automatic brightness: " + checks + " checks passed");
    }

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError(what);
    }
}
