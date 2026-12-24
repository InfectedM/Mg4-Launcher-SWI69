package com.mg4.launcher.svc;

import com.mg4.launcher.svc.WindowLogic.State;

/** javac -d build/tests app/java/com/mg4/launcher/svc/WindowLogic.java tests/WindowLogicTest.java
 *  java -cp build/tests com.mg4.launcher.svc.WindowLogicTest */
public final class WindowLogicTest implements WindowLogic.Events {
    private static final State PARK = new State(0, 1);
    private static int checks;
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private float position;
    private int closed, cancelled;
    private final WindowLogic.Config config = new WindowLogic.Config();
    private final WindowLogic logic = new WindowLogic(this, () -> config, p -> false,
            () -> new float[]{position, -1, -1, -1});

    public void countdown(int seconds) {}
    public void cancelled(String reason) { cancelled++; }
    public void close(int ready, float[] baseline) { closed++; }
    public void log(String msg) {}

    private WindowLogicTest(int delay, float initial) {
        position = initial;
        config.enabled = true;
        config.delaySec = delay;
        logic.tick(new State(1, 4), 35, 0);
        logic.tick(new State(1, 1), 0, 100);
        logic.tick(PARK, 0, 200);
        logic.onDoor(WindowLogic.DOOR_OPEN, 300);
        if (delay > 0) logic.tick(PARK, 0, 300 + delay * 1000L - 500);
        check(logic.counting() && closed == 0, "door callback cannot close, even at delay zero");
    }

    private void expectCancel(State state, float lastPosition, String message) {
        position = lastPosition;
        logic.tick(state, 0, 300 + config.delaySec * 1000L);
        logic.tick(PARK, 0, 10000);
        check(cancelled == 1 && closed == 0 && !logic.counting(), message);
    }

    public static void main(String[] args) {
        for (int delay : new int[]{5, 0}) {
            new WindowLogicTest(delay, 30).expectCancel(PARK, 33, "movement at deadline");
            new WindowLogicTest(delay, 30).expectCancel(PARK, -1, "known position lost");
            new WindowLogicTest(delay, 30).expectCancel(PARK, Float.NaN, "invalid position");
            new WindowLogicTest(delay, 30).expectCancel(null, 30, "service gone");
            new WindowLogicTest(delay, 30).expectCancel(new State(0, -1), 30, "unknown gear");
            new WindowLogicTest(delay, 30).expectCancel(new State(0, 4), 30, "left P");
            new WindowLogicTest(delay, 30).expectCancel(new State(-1, 1), 30, "unknown READY");
            new WindowLogicTest(delay, 30).expectCancel(new State(1, 1), 30, "back to READY");
            WindowLogicTest moving = new WindowLogicTest(delay, 30);
            moving.logic.tick(PARK, 15, 300 + delay * 1000L);
            check(moving.cancelled == 1 && moving.closed == 0, "speed conflicts with Park");
            WindowLogicTest disabled = new WindowLogicTest(delay, 30);
            disabled.config.enabled = false;
            disabled.expectCancel(PARK, 30, "disabled");
            for (float initial : new float[]{-1, 30}) {
                WindowLogicTest ok = new WindowLogicTest(delay, initial);
                ok.logic.tick(PARK, 0, 300 + delay * 1000L);
                ok.logic.tick(PARK, 0, 10000);
                check(ok.closed == 1 && ok.cancelled == 0, "stable reading or no sensor");
            }
        }
        WindowLogicTest late = new WindowLogicTest(5, -1);
        late.position = 30;
        late.logic.tick(PARK, 0, 4900);
        late.expectCancel(PARK, -1, "lost a sensor discovered during the countdown");
        check(PARK.stillParked(1), "switching off in P");
        check(!new State(1, 1).stillParked(0), "back to READY on command thread");
        check(!new State(0, 4).stillParked(0), "gear changed on command thread");
        check(!new State(-1, 1).stillParked(0), "lost READY on command thread");
        System.out.println(checks + " checks passed");
    }
}
