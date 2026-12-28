package com.mg4.launcher.svc;

import com.mg4.launcher.climate.HvacClient;

import java.util.HashSet;
import java.util.Set;

/**
 * Quick defrost: what was changed and what has to be put back at the end, with no Android dependencies (testable outside
 * the car). A value the driver changed meanwhile is left alone, and the start profile can replace the state to go back to.
 */
final class DefrostPlan {
    static final String POWER = "power", WINDSCREEN = "windscreen", REAR = "rear window", FAN = "fan", AIR = "air", AC = "A/C";
    /** Same value as Prefs.KEEP: the start profile does not touch this item. */
    static final int KEEP = com.mg4.launcher.ui.Prefs.KEEP;

    /** What to put back. fan, air and autoLevel are -1 when nothing has to be sent. */
    static final class Restore {
        boolean windscreen, rear, ac, auto, powerOff;
        int fan = -1, air = -1, autoLevel = -1;
        /** Fan, direction or AUTO are no longer the ones quick defrost had left. */
        boolean byHand;
    }

    private final Set<String> changed = new HashSet<>();
    private int power = -1, fan = -1, air = -1, auto = -1, ac = -1;   // state to go back to
    private int autoLevel = KEEP;                                     // only from the start profile
    private boolean profileAir;                                       // air chosen in the start profile, wanted with AUTO too
    private int setFan = -1, setAir = -1, setAuto = -1;               // state left by quick defrost

    /** A new quick defrost starts from this state. */
    synchronized void begin(HvacClient.State s) {
        changed.clear();
        power = s.power;
        autoLevel = KEEP;
        profileAir = false;
        switchedOn(s);
    }

    /** The climate was off and is on now: its settings are known only from here (off, the fan reads 0). */
    synchronized void switchedOn(HvacClient.State s) {
        fan = s.fan;
        air = s.blowerMode;
        auto = s.auto;
        ac = s.ac;
        setFan = s.fan;
        setAir = s.blowerMode;
        setAuto = s.auto;
    }

    synchronized void changing(String what) {
        changed.add(what);
    }

    /**
     * State read back after a command: the car may adjust the values asked for. Only what that command can move is taken;
     * anything else that differs was changed by the driver meanwhile.
     */
    synchronized void applied(String what, HvacClient.State s) {
        if (AC.equals(what)) return;
        if (!AIR.equals(what)) setFan = s.fan;
        setAir = s.blowerMode;
        setAuto = s.auto;
    }

    /** The start profile wants this state: quick defrost goes back to it, not to the one it had found. */
    synchronized void adopt(boolean on, int wantAutoLevel, int wantFan, int wantAir) {
        if (!on) {
            power = 0;
            changed.add(POWER);
            return;
        }
        power = 1;
        changed.remove(POWER);
        if (wantAutoLevel != KEEP) {
            auto = 1;
            autoLevel = wantAutoLevel;
            changed.add(FAN);
        } else if (wantFan != KEEP) {
            auto = 0;
            fan = wantFan;
            changed.add(FAN);
        }
        if (wantAir != KEEP) {
            air = wantAir;
            profileAir = true;
            changed.add(AIR);
        }
    }

    /**
     * What to put back, given the state read before sending anything. asked: the driver pressed the button again, so the
     * climate goes off if it was off (last: the car comes back with the settings it had when switched off). Closing the windscreen defrost makes the car itself put back the fan and direction
     * it had: a value chosen by hand is then part of the restore, to be sent again only if the car changed it.
     */
    synchronized Restore restore(HvacClient.State now, boolean asked) {
        Restore r = new Restore();
        // in AUTO the car moves fan and direction by itself: only leaving or entering AUTO tells something
        boolean drift = setAuto == 1 && now.auto == 1, autoPressed = setAuto != 1 && now.auto == 1;
        boolean fanTouched = autoPressed || !drift && now.fan != setFan;
        boolean airTouched = autoPressed || !drift && now.blowerMode != setAir;
        r.byHand = fanTouched || airTouched;
        r.windscreen = changed.contains(WINDSCREEN) && now.frontDefrost == 1;
        r.rear = changed.contains(REAR) && now.rearDefrost == 1;
        r.powerOff = changed.contains(POWER) && power == 0 && (asked || !r.byHand);
        r.ac = changed.contains(AC) && ac == 0 && now.ac == 1;
        if (autoPressed) {
            r.auto = r.windscreen;
            r.ac = false;   // AUTO decides about the A/C
            return r;
        }
        int max = Math.min(11, now.fanMax);
        boolean ours = changed.contains(FAN) || changed.contains(AIR);
        // a fan or direction set by quick defrost leaves AUTO: with AUTO on before, only AUTO goes back on (the car then
        // picks fan and direction). In AUTO the car gives no fan level: with nothing to go back to, AUTO also when only the
        // direction was changed by hand (sent again after it), so the fan never stays at the maximum.
        boolean fanKnown = fan >= 1 && fan <= max;
        r.auto = ours && !fanTouched && (auto == 1 && !airTouched || changed.contains(FAN) && !fanKnown);
        if (r.auto && auto == 1) r.autoLevel = autoLevel;
        if (fanTouched) r.fan = r.windscreen && now.fan >= 1 && now.fan <= max ? now.fan : -1;
        else if (!r.auto && changed.contains(FAN) && fanKnown) r.fan = fan;
        if (airTouched) r.air = r.windscreen || r.auto ? now.blowerMode : -1;
        else if ((!r.auto || profileAir) && changed.contains(AIR)) r.air = air;
        return r;
    }

    synchronized void clear() {
        changed.clear();
    }
}
