package com.mg4.launcher.ui;

import com.mg4.launcher.ui.IndicatorPreview.Result;

/** javac -d build/tests app/java/com/mg4/launcher/ui/IndicatorPreview.java tests/IndicatorPreviewTest.java
 *  java -cp build/tests com.mg4.launcher.ui.IndicatorPreviewTest */
public final class IndicatorPreviewTest {
    private static int checks;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    public static void main(String[] args) {
        Object left = new Object(), right = new Object();
        IndicatorPreview first = new IndicatorPreview(16, left, 0);
        IndicatorPreview second = new IndicatorPreview(14, right, 200);
        check(!first.current(first, 14, left, false), "lever changed while attaching");
        check(!first.current(null, 16, left, false), "signal ended while attaching");
        check(second.current(second, 14, right, false), "new request");
        second.frame(right, 400);
        second.attached(500);
        check(second.status(550, true, 10) == Result.WAIT, "frame predating attach");
        second.frame(left, 600);
        check(second.status(620, true, 10) == Result.WAIT, "frame from retired surface");
        second.frame(right, 650);
        check(second.status(660, true, -1) == Result.WAIT, "unknown age");
        check(second.status(670, true, 1800) == Result.WAIT, "stale frame");
        check(second.status(680, true, 5) == Result.SHOW, "first new frame");
        // The delayed response for the left side arrives at 1 s, after the right side is already visible.
        check(!first.current(second, 14, right, false), "out-of-order response");
        check(!second.current(second, 14, new Object(), false), "texture changed");
        check(!second.current(new IndicatorPreview(14, right, 1000), 14, right, false), "new session, same side");
        check(!second.current(second, 14, right, true), "reverse while showing");
        check(second.status(1100, true, 10) == Result.KEEP, "normal service");
        check(second.expired(2150), "texture stalled despite service reply");
        check(second.status(2150, true, 5) == Result.HIDE, "hide stale image");

        IndicatorPreview stalled = new IndicatorPreview(16, left, 0);
        check(stalled.expired(6000), "no attach response");
        IndicatorPreview blank = new IndicatorPreview(16, left, 0);
        blank.attached(100);
        check(blank.status(2600, true, 10) == Result.HIDE, "no first frame");
        IndicatorPreview lost = new IndicatorPreview(14, right, 0);
        lost.attached(100);
        lost.frame(right, 150);
        check(lost.status(200, true, 0) == Result.SHOW, "valid stream");
        lost.frame(right, 950);
        check(lost.status(1000, false, 0) == Result.HIDE, "bridge stopped");
        lost.frame(right, 1600);
        check(lost.expired(1700), "no status response despite texture updates");

        boolean reverse = IndicatorPreview.reverse(false, 2);
        check(reverse, "enter R");
        for (int gear : new int[]{2, -1, 0, 12, Integer.MIN_VALUE, 2}) {
            reverse = IndicatorPreview.reverse(reverse, gear);
            check(reverse, "remain blocked in R or missing gear " + gear);
        }
        check(!IndicatorPreview.reverse(reverse, 1), "leave R in P");
        check(!IndicatorPreview.reverse(reverse, 4), "leave R in D");
        System.out.println(checks + " checks passed");
    }
}
