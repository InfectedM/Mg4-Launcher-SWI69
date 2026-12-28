package com.mg4.launcher.svc;

/**
 * Windows: auto-close logic when leaving the car, with no Android dependencies (testable outside the car).
 * <p>
 * Behavior (adapted from WinClose by Skittle6938):
 * <ul>
 *   <li><b>Arm</b>: on each trip (READY 0 → 1) the closing is armed when the speed exceeds the limit or when the
 *       car has been in READY for longer than the minimum time;</li>
 *   <li><b>Trigger</b>: with the car in P and armed, when it goes out of READY (opening the driver's door in P does that,
 *       and so does switching the car off) the countdown starts; at the end the windows close;</li>
 *   <li><b>Cancel</b>: the car goes back to READY, leaves P, moves, or a window moves during the countdown. After a
 *       trigger there is a 60 s pause.</li>
 * </ul>
 * The "door sensor" of WinClose (callback 6) is really the READY signal, as MG4Control (SliDeeN) found out: 0 = not READY.
 * That is why there is no trigger on closing the door. Here it only makes the reaction faster: READY is also polled.
 * <p>
 * The car services stop answering for a moment when the car switches off. A missing reading is never a reason to forget the
 * trip, but nothing closes without a fresh reading that confirms P.
 * Time comes from outside ({@code now}, in ms) and everything runs on the same thread (the windows service one).
 */
public final class WindowLogic {

    /** Gear from the SAIC state service (ICarStateService / ICarStateCallback): 1 = P. */
    public static final int GEAR_P = 1;
    /** Callback 6 of ICarStateCallback: the car went out of READY (other values = READY). */
    public static final int SIGNAL_OUT = 0;
    public static final long COOLDOWN_MS = 60_000L;
    /** How long the car may stay silent while a closing is pending or running. */
    static final long GRACE_MS = 3000L;
    static final String SILENT = "car state unavailable";
    /** Going out of READY is acted on only if it was noticed within this time, never after a long silence or sleep. */
    static final long LEAVE_MS = 10_000L;

    public interface Events {
        /** Countdown started (seconds until closing). */
        void countdown(int seconds);

        /** Countdown cancelled before closing. */
        void cancelled(String reason);

        /** End of countdown: close the windows now. */
        void close(int ready, float[] baseline);

        /** Line for the logs (diagnostics). */
        void log(String msg);
    }

    /** Configuration read from settings on every event (can change without restarting). */
    public static final class Config {
        public boolean enabled;
        public int speedKmh = 20;
        public int armMinutes = 5;
        public int delaySec = 5;
    }

    public interface ConfigSource {
        Config get();
    }

    /** Tells whether all windows are surely closed (reliable reading); if so, no countdown and no beep. */
    public interface ClosedCheck {
        boolean allSurelyClosed(float[] positions);
    }

    public interface PositionSource {
        /** -1 for a window without a readable position. */
        float[] read();
    }

    /** One successful poll of the SAIC state service. A missing poll is never replaced with cached values. */
    static final class State {
        final int ready, gear;

        State(int ready, int gear) {
            this.ready = ready;
            this.gear = gear;
        }

        boolean valid() {
            return (ready == 0 || ready == 1) && gear >= 0 && gear <= 11;
        }

        boolean stillParked(int previousReady) {
            return valid() && gear == GEAR_P && !(previousReady == 0 && ready == 1);
        }
    }

    private final PositionSource positions;
    private float[] baseline;
    private final Events ev;
    private final ConfigSource cfg;
    private final ClosedCheck closedCheck;

    private int ready = -1;          // -1 unknown, 0 no, 1 READY
    private long readySince;
    private int gear = -1;
    private int signal = -1;
    private boolean armed;
    private long lastValid = -1;     // last good reading, -1 = none yet
    private long leftAt = -1;        // READY just lost and not acted on yet
    private boolean signalBack;      // READY signalled again during the countdown
    private long lastTrigger = Long.MIN_VALUE / 2;
    private long deadline = -1;      // >= 0 while counting down

    public WindowLogic(Events ev, ConfigSource cfg, ClosedCheck closedCheck, PositionSource positions) {
        this.positions = positions;
        this.ev = ev;
        this.cfg = cfg;
        this.closedCheck = closedCheck;
    }

    public boolean armed() {
        return armed;
    }

    public boolean counting() {
        return deadline >= 0;
    }

    /** Seconds left in the countdown (0 if not counting). */
    public int secondsLeft(long now) {
        if (deadline < 0) return 0;
        return (int) Math.max(0, (deadline - now + 999) / 1000);
    }

    public int gear() {
        return gear;
    }

    /** Last value of callback 6, -1 if it never arrived. */
    public int signal() {
        return signal;
    }

    public int ready() {
        return ready;
    }

    /** The feature was switched off: forget everything. */
    void reset(String reason) {
        ready = gear = signal = -1;
        armed = false;
        lastValid = leftAt = -1;
        cancel(reason);
    }

    /** The car did not answer. The trip stays known; a pending closing waits only a moment. */
    private void missing(long now) {
        if (counting() && now - lastValid > GRACE_MS) cancel(SILENT);
    }

    private void onReady(int r, long now, boolean recent) {
        if (r == ready) return;
        int prev = ready;
        ready = r;
        if (r == 1) {
            // new trip: arming is needed again
            if (prev == 0) ev.log("READY: new trip");
            armed = false;
            leftAt = -1;
            readySince = now;
            cancel("car in READY");
        } else if (prev == 1) {
            if (recent) leftAt = now;
            else {
                armed = false;
                ev.log("out of READY noticed too late: ignored");
            }
        }
    }

    /** Gear read from the car. */
    public void onGear(int g, long now) {
        if (g < 0 || g > 11 || g == gear) return;
        gear = g;
        if (g != GEAR_P) cancel("left P");
    }

    /** Callback 6: tells right away that the car went out of READY. */
    public void onSignal(int v, long now) {
        if (v < 0 || v == signal) return;
        signal = v;
        ev.log("signal " + v + " (READY " + ready + ", gear " + gear + ")");
        if (v != SIGNAL_OUT) {
            signalBack = true;       // if it is READY, the next poll cancels the countdown
            return;
        }
        if (counting() && signalBack) cancel("driver came back");
        else if (lastValid < 0 || now - lastValid > LEAVE_MS) {
            // sent while the system slept, or on connecting again: it says nothing about someone leaving now
            armed = false;
            ev.log("out of READY (signal) after a long silence: ignored");
        }
        else maybeTrigger("out of READY (signal)", now);
    }

    /** The speed sensor can switch off with the car. A measured speed must agree with Park. */
    static boolean speedConsistentWithPark(float kmh) {
        return Float.isNaN(kmh) || kmh >= 0f && kmh < 1f;
    }

    /** Only a fresh poll can finish a countdown, including a zero-second one started by a callback. */
    void tick(State state, float speedKmh, long now) {
        Config c = cfg.get();
        if (!c.enabled) {
            reset("auto-close off");
            return;
        }
        if (state == null || !state.valid()) {
            missing(now);
            return;
        }
        boolean recent = lastValid >= 0 && now - lastValid <= LEAVE_MS;
        if (lastValid >= 0 && !recent) {
            // long silence or sleep: whatever happened meanwhile, this trip no longer closes anything by itself
            armed = false;
            leftAt = -1;
            readySince = now;
        }
        lastValid = now;
        onGear(state.gear, now);
        onReady(state.ready, now, recent);
        if (leftAt >= 0) {
            if (gear == GEAR_P) {
                leftAt = -1;
                maybeTrigger("out of READY", now);
            } else if (now - leftAt > LEAVE_MS) {
                // switched off outside P: unexpected state, nothing is kept
                leftAt = -1;
                armed = false;
            }
        }
        if (!armed && ready == 1) {
            if (!Float.isNaN(speedKmh) && speedKmh >= c.speedKmh) {
                armed = true;
                ev.log("armed: " + Math.round(speedKmh) + " km/h ≥ " + c.speedKmh);
            } else if (now - readySince >= c.armMinutes * 60_000L) {
                armed = true;
                ev.log("armed: " + c.armMinutes + " min in READY");
            }
        }
        if (!counting()) return;
        if (signalBack && state.ready == 1) {
            cancel("car in READY");
            return;
        }
        if (!speedConsistentWithPark(speedKmh)) {
            cancel("speed conflicts with Park");
            return;
        }
        String reason = positionChange(baseline, positions.read());
        if (reason != null) {
            cancel(reason);
            return;
        }
        if (now - deadline > LEAVE_MS) {
            cancel("too late, the system was asleep");
            return;
        }
        if (now >= deadline) {
            deadline = -1;
            float[] checked = baseline;
            baseline = null;
            ev.log("countdown finished: close");
            ev.close(ready, checked);
        }
    }

    /** Only a measured movement counts: windows without a sensor and readings lost while switching off say nothing. */
    static String positionChange(float[] initial, float[] current) {
        if (initial == null || current == null || current.length != initial.length) return null;
        for (int i = 0; i < initial.length; i++) {
            float value = current[i];
            if (!(value >= 0f && value <= 255f)) continue;
            if (!(initial[i] >= 0f)) initial[i] = value;
            else if (Math.abs(value - initial[i]) > 2f) return "window moved by hand";
        }
        return null;
    }

    /** Watches the car while the windows are going up: a changed car stops them at once, a silent one after a moment. */
    static final class Hold {
        private int ready;
        private long lastValid;

        Hold(int ready, long now) {
            this.ready = ready;
            lastValid = now;
        }

        /** Null to go on, otherwise why the windows must stop. */
        String check(State s, float speedKmh, long now) {
            if (!speedConsistentWithPark(speedKmh)) return "speed conflicts with Park";
            if (s == null || !s.valid()) return now - lastValid > GRACE_MS ? SILENT : null;
            if (!s.stillParked(ready)) return s.gear != GEAR_P ? "left P" : "car in READY";
            ready = s.ready;
            lastValid = now;
            return null;
        }
    }

    /** Notices that a window with a sensor opens while it is being closed: the switch, or an obstacle. */
    static final class Rising {
        private final float[] lowest;

        Rising(float[] start) {
            lowest = start.clone();
        }

        /** One bit for each window that is opening, 0 if none. */
        int opening(float[] current) {
            int up = 0;
            for (int i = 0; i < lowest.length; i++) {
                float value = current[i];
                if (!(value >= 0f && value <= 255f)) continue;
                if (!(lowest[i] >= 0f) || value < lowest[i]) lowest[i] = value;
                else if (value - lowest[i] > 2f) up |= 1 << i;
            }
            return up;
        }
    }

    /** Cancels the countdown (window moved by hand, button, etc.). */
    public void cancel(String reason) {
        if (deadline < 0) return;
        deadline = -1;
        baseline = null;
        ev.log("cancelled: " + reason);
        ev.cancelled(reason);
    }

    private void maybeTrigger(String why, long now) {
        Config c = cfg.get();
        if (!c.enabled) {
            ev.log(why + ": ignored (auto-close off)");
            return;
        }
        if (gear != GEAR_P) return;
        if (!armed) {
            ev.log(why + ": ignored (not armed)");
            return;
        }
        if (now - lastTrigger < COOLDOWN_MS) {
            ev.log(why + ": ignored (60 s pause)");
            return;
        }
        if (deadline >= 0) return;
        float[] initial = positions.read();
        if (closedCheck != null && closedCheck.allSurelyClosed(initial)) {
            ev.log(why + ": windows already closed, nothing to do");
            armed = false;
            return;
        }
        lastTrigger = now;
        armed = false;
        baseline = initial;
        signalBack = false;
        deadline = now + Math.max(0, c.delaySec) * 1000L;
        ev.log(why + ": countdown of " + c.delaySec + " s");
        ev.countdown(c.delaySec);
    }
}
