package com.mg4.launcher.svc;

import com.mg4.launcher.svc.WindowLogic.State;

/** Leaving the car: when the windows close, when they must not, and what a silent car may and may not change. */
public final class WindowLogicTest implements WindowLogic.Events {
    private static final State DRIVE = new State(1, 4), READY_P = new State(1, 1), OFF_P = new State(0, 1);
    private static final State BAD_GEAR = new State(0, -1), BAD_READY = new State(-1, 1);
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private float position = 30;
    private int closed, cancelled, started;
    private long now;
    private final WindowLogic.Config config = new WindowLogic.Config();
    private final WindowLogic logic = new WindowLogic(this, () -> config, p -> false,
            () -> new float[]{position, -1, -1, -1});

    public void countdown(int seconds) { started++; }
    public void cancelled(String reason) { cancelled++; }
    public void close(int ready, float[] baseline) { closed++; }
    public void log(String msg) {}

    /** A trip that arms the closing and ends in P, still READY. */
    private WindowLogicTest(int delay) {
        config.enabled = true;
        config.delaySec = delay;
        poll(DRIVE, 35, 0);
        poll(READY_P, 0, 2000);
        check(logic.armed() && !logic.counting(), "armed after the trip");
    }

    private void poll(State s, float speed, long after) {
        now += after;
        logic.tick(s, speed, now);
    }

    private WindowLogicTest polls(State s, int times) {
        for (int i = 0; i < times; i++) poll(s, Float.NaN, 500);
        return this;
    }

    private void expect(int closed, int cancelled, String name) {
        check(this.closed == closed && this.cancelled == cancelled && !logic.counting(),
                name + ": closed " + this.closed + ", cancelled " + this.cancelled);
    }

    private static WindowLogicTest leaving(int delay) {
        WindowLogicTest t = new WindowLogicTest(delay);
        t.now += 300;
        t.logic.onSignal(WindowLogic.SIGNAL_OUT, t.now);
        check(t.logic.counting() && t.closed == 0, "the signal starts the countdown and never closes by itself");
        return t;
    }

    public static void main(String[] args) {
        // leaving: by the signal, by polling only, and by both
        leaving(5).polls(OFF_P, 20).expect(1, 0, "signal then polls");
        leaving(0).polls(OFF_P, 20).expect(1, 0, "no delay");
        new WindowLogicTest(5).polls(OFF_P, 20).expect(1, 0, "no signal at all");
        WindowLogicTest late = new WindowLogicTest(5).polls(OFF_P, 1);
        late.logic.onSignal(WindowLogic.SIGNAL_OUT, late.now + 5);
        late.polls(OFF_P, 20).expect(1, 0, "signal just after the poll must not cancel");
        check(late.started == 1, "one countdown only");

        // readings that fail while the car switches off (this used to disarm the closing)
        for (State bad : new State[]{null, BAD_GEAR, BAD_READY}) {
            new WindowLogicTest(5).polls(bad, 1).polls(OFF_P, 20).expect(1, 0, "one failed reading before leaving");
            new WindowLogicTest(5).polls(bad, 10).polls(OFF_P, 20).expect(1, 0, "5 s of silence before leaving");
            leaving(5).polls(OFF_P, 2).polls(bad, 4).polls(OFF_P, 20).expect(1, 0, "short silence in the countdown");
            WindowLogicTest silent = leaving(5).polls(OFF_P, 8);
            silent.polls(bad, 4);
            check(silent.closed == 0, "never closes without a fresh reading");
            silent.polls(OFF_P, 2).expect(1, 0, "closes when the car answers again");
            leaving(5).polls(OFF_P, 2).polls(bad, 8).polls(OFF_P, 20).expect(0, 1, "long silence gives up");
        }
        WindowLogicTest asleep = new WindowLogicTest(5);
        asleep.now += 3_600_000;
        asleep.polls(OFF_P, 20).expect(0, 0, "noticed an hour later: nothing moves");
        WindowLogicTest slept = leaving(5).polls(OFF_P, 2);
        slept.now += 3_600_000;
        slept.polls(OFF_P, 20).expect(0, 1, "system slept during the countdown");

        // reasons to stop
        leaving(5).polls(OFF_P, 2).polls(READY_P, 20).expect(0, 1, "back to READY");
        leaving(5).polls(OFF_P, 2).polls(new State(0, 4), 20).expect(0, 1, "left P");
        WindowLogicTest moved = leaving(5).polls(OFF_P, 2);
        moved.position = 33;
        moved.polls(OFF_P, 20).expect(0, 1, "window moved by hand");
        WindowLogicTest lost = leaving(5).polls(OFF_P, 2);
        lost.position = -1;
        lost.polls(OFF_P, 20).expect(1, 0, "position no longer readable with the car off");
        WindowLogicTest moving = leaving(5);
        moving.poll(OFF_P, 15, 500);
        moving.expect(0, 1, "speed conflicts with Park");
        WindowLogicTest disabled = leaving(5);
        disabled.config.enabled = false;
        disabled.polls(OFF_P, 1);
        disabled.config.enabled = true;
        disabled.polls(OFF_P, 20).expect(0, 1, "switched off in the settings");
        WindowLogicTest back = leaving(5).polls(OFF_P, 1);
        back.logic.onSignal(1, back.now);
        back.logic.onSignal(WindowLogic.SIGNAL_OUT, back.now + 100);
        back.polls(OFF_P, 20).expect(0, 1, "driver came back");

        // no trip, no closing; and never outside P
        WindowLogicTest parked = new WindowLogicTest(5).polls(OFF_P, 20);
        parked.now += 120_000;
        parked.polls(OFF_P, 1).polls(READY_P, 2).polls(OFF_P, 20).expect(1, 0, "a new READY without a drive does not close");
        new WindowLogicTest(5).polls(DRIVE, 2).polls(new State(0, 4), 40).polls(OFF_P, 20).expect(0, 0, "switched off outside P");
        new WindowLogicTest(5).polls(DRIVE, 2).polls(new State(0, 4), 2).polls(OFF_P, 20).expect(1, 0, "P arrives just after READY is lost");
        check(!new WindowLogicTest(5).polls(null, 40).polls(READY_P, 2).logic.counting(), "silence alone starts nothing");

        // a signal kept from before a long sleep says nothing about someone leaving now, in either order
        for (boolean pollFirst : new boolean[]{true, false}) {
            WindowLogicTest stale = new WindowLogicTest(5);
            stale.now += 8 * 3_600_000L;
            if (pollFirst) stale.polls(OFF_P, 1);
            stale.logic.onSignal(WindowLogic.SIGNAL_OUT, stale.now + 100);
            stale.polls(OFF_P, 20).expect(0, 0, "late signal, poll first " + pollFirst);
        }
        WindowLogicTest old = new WindowLogicTest(5);
        old.now += 8 * 3_600_000L;
        old.polls(READY_P, 1);   // the car still answers with its state from before the sleep
        old.logic.onSignal(WindowLogic.SIGNAL_OUT, old.now + 100);
        old.polls(OFF_P, 20).expect(0, 0, "old READY after the sleep, then the signal");
        WindowLogicTest again = new WindowLogicTest(5);
        again.now += 8 * 3_600_000L;
        again.polls(READY_P, 2).polls(DRIVE, 1);
        again.poll(DRIVE, 40, 500);
        again.polls(READY_P, 2).polls(OFF_P, 20).expect(1, 0, "driving again arms it again");
        WindowLogicTest blip = leaving(5);
        blip.logic.onSignal(1, blip.now + 100);
        blip.polls(READY_P, 20).expect(0, 1, "READY again before any poll saw it off");

        // while the windows go up
        WindowLogic.Rising rising = new WindowLogic.Rising(new float[]{60, -1, 255, -1});
        check(0 == rising.opening(new float[]{61, -1, 255, -1}) && 0 == rising.opening(new float[]{20, -1, 255, -1})
                && 0 == rising.opening(new float[]{-1, -1, 255, -1}), "closing normally");
        check(rising.opening(new float[]{24, -1, 255, -1}) == 1, "opening again stops the closing");
        WindowLogic.Hold hold = new WindowLogic.Hold(1, 0);
        check(hold.check(READY_P, 0, 100) == null && hold.check(OFF_P, Float.NaN, 200) == null, "switching off in P goes on");
        check(hold.check(null, Float.NaN, 3000) == null, "a silent car goes on for a moment");
        check(hold.check(null, Float.NaN, 3300) != null, "and then stops");
        check(new WindowLogic.Hold(0, 0).check(READY_P, 0, 100) != null, "back to READY stops at once");
        check(new WindowLogic.Hold(0, 0).check(new State(0, 4), 0, 100) != null, "left P stops at once");
        check(new WindowLogic.Hold(0, 0).check(null, 5, 100) != null, "moving stops at once, even without a state");
        System.out.println(checks + " checks passed");
    }
}
