package com.mg4.launcher.climate;

/** Recognition uses raw screen coordinates and the original MotionEvent timestamps. */
public final class ProjectionSwipeTest {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) {
        ProjectionSwipe swipe = new ProjectionSwipe(32);
        check(!swipe.advance(960, 120, 10), "no initial down");
        swipe.begin(960, 4, 100);
        check(!swipe.advance(960, 4, 150), "tap");
        swipe.begin(960, 4, 200);
        check(!swipe.advance(957, 7, 240), "jitter");
        check(!swipe.advance(963, 35, 285), "just below threshold");
        check(swipe.advance(963, 36, 290), "downward drag");
        check(!swipe.advance(963, 85, 350), "only one opening per stroke");

        swipe.begin(960, 12, 400);
        check(!swipe.advance(960, 0, 420), "upwards");
        check(!swipe.advance(960, 140, 470), "up then down");
        swipe.begin(960, 8, 500);
        check(!swipe.advance(924, 12, 530), "horizontal");
        check(!swipe.advance(960, 110, 560), "horizontal then vertical");
        swipe.begin(960, 6, 600);
        check(!swipe.advance(1000, 48, 650), "diagonal");
        swipe.cancel();
        check(!swipe.advance(960, 115, 690), "cancel or second finger");

        swipe.begin(960, 5, 700);
        check(!swipe.advance(960, 99, 1601), "long hold");
        swipe.begin(960, 5, 1700);
        check(swipe.advance(928, 93, 1712), "fast swipe ending without a move");

        ProjectionSwipe highDensity = new ProjectionSwipe(64);
        highDensity.begin(1200, 15, 30);
        check(!highDensity.advance(1200, 60, 100), "scaled threshold");
        check(highDensity.advance(1200, 79, 930), "last allowed millisecond");
    }
}
