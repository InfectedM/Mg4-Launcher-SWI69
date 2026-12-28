package com.mg4.launcher.svc;

import com.mg4.launcher.climate.HvacClient.State;

/** End of quick defrost: what goes back, what the driver changed, and what the start profile wanted instead. */
public final class DefrostPlanTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static State state(int power, int fan, int air, int auto, int ac, int front) {
        State s = new State();
        s.power = power;
        s.fan = fan;
        s.blowerMode = air;
        s.auto = auto;
        s.ac = ac;
        s.frontDefrost = front;
        s.rearDefrost = 0;
        s.fanMax = 11;
        return s;
    }

    private static final State ON = state(1, 11, 4, 0, 1, 1);

    /** Quick defrost started from this state and left the car in {@link #ON}. */
    private static DefrostPlan started(State before) {
        DefrostPlan p = new DefrostPlan();
        p.begin(before);
        if (before.power != 1) {   // off, the fan reads 0: the real settings show up after switching on
            p.changing(DefrostPlan.POWER);
            before = state(1, before.auto == 1 ? 15 : 3, before.blowerMode, before.auto, before.ac, 0);
            p.switchedOn(before);
        }
        p.changing(DefrostPlan.WINDSCREEN);
        p.applied(DefrostPlan.WINDSCREEN, before);
        if (before.fan != 11) p.changing(DefrostPlan.FAN);
        if (before.blowerMode != 4) p.changing(DefrostPlan.AIR);
        if (before.ac == 0) p.changing(DefrostPlan.AC);
        p.applied(DefrostPlan.FAN, ON);
        p.applied(DefrostPlan.AIR, ON);
        p.applied(DefrostPlan.AC, ON);
        return p;
    }

    public static void main(String[] args) {
        State manual = state(1, 3, 1, 0, 0, 0), auto = state(1, 15, 1, 1, 0, 0), off = state(0, 0, 1, 0, 0, 0);

        DefrostPlan.Restore r = started(manual).restore(ON, false);
        check(r.windscreen && !r.rear && r.fan == 3 && r.air == 1 && r.ac && !r.auto && !r.powerOff && !r.byHand, "manual before");
        r = started(auto).restore(ON, false);
        check(r.auto && r.fan == -1 && r.air == -1 && r.ac, "AUTO before: only AUTO goes back");
        r = started(off).restore(ON, false);
        check(r.powerOff && r.fan == 3 && r.air == 1 && r.ac, "off before: off again, with its own settings for the next time");
        check(started(state(0, 0, 1, 1, 0, 0)).restore(ON, false).powerOff, "off before, last used in AUTO");

        // the driver changed something meanwhile
        State fan6 = state(1, 6, 4, 0, 1, 1), face = state(1, 11, 0, 0, 1, 1);
        r = started(manual).restore(fan6, false);
        check(r.byHand && r.fan == 6 && r.air == 1, "fan by hand stays (sent again if closing the defrost changes it), air goes back");
        check(started(manual).restore(state(1, 6, 4, 0, 1, 0), false).fan == -1, "nothing to send when no defrost is closed");
        r = started(manual).restore(face, false);
        check(r.air == 0 && r.fan == 3, "air by hand stays, fan goes back");
        r = started(auto).restore(fan6, false);
        check(!r.auto && r.air == 1, "no AUTO over a fan chosen by hand, but the air leaves the windscreen");
        r = started(auto).restore(face, false);
        check(r.auto && r.air == 0, "air by hand with AUTO before: the fan does not stay at the maximum, the direction is sent again");
        r = started(manual).restore(state(1, 7, 2, 1, 1, 1), false);
        check(r.byHand && r.auto && r.fan == -1 && r.air == -1 && !r.ac, "AUTO pressed by hand stays on");
        State offGlass = state(0, 0, 4, 0, 0, 0), autoGlass = state(1, 15, 4, 1, 0, 0);
        check(!started(offGlass).restore(face, false).powerOff, "air by hand counts even if quick defrost had not set it");
        check(started(autoGlass).restore(face, false).air == 0, "nor does AUTO overwrite it");
        check(!started(off).restore(fan6, false).powerOff, "in use by hand: the timeout does not switch it off");
        check(started(off).restore(fan6, true).powerOff, "the button does");
        check(!started(manual).restore(state(1, 3, 1, 0, 1, 0), false).windscreen, "defrost already closed by hand");
        check(!started(manual).restore(state(1, 11, 4, 0, 0, 1), false).ac, "A/C already off");

        // the car allowed less than the maximum asked for
        DefrostPlan p = started(manual);
        p.applied(DefrostPlan.FAN, state(1, 9, 4, 0, 1, 1));
        check(p.restore(state(1, 9, 4, 0, 1, 1), false).fan == 3, "a limited fan is not a change by hand");

        // changed by hand while the last steps were still being sent
        p = new DefrostPlan();
        p.begin(manual);
        p.changing(DefrostPlan.FAN);
        p.applied(DefrostPlan.FAN, state(1, 11, 1, 0, 0, 0));
        p.changing(DefrostPlan.AIR);
        p.applied(DefrostPlan.AIR, state(1, 6, 4, 0, 0, 0));
        p.changing(DefrostPlan.AC);
        p.applied(DefrostPlan.AC, state(1, 6, 4, 0, 1, 0));
        r = p.restore(state(1, 6, 4, 0, 1, 0), false);
        check(r.byHand && r.fan == -1 && r.air == 1, "fan by hand during the start");

        // whatever was there before and whatever the driver does, the fan is never left at the maximum by quick defrost
        for (int was = 0; was < 3; was++) for (int air = 0; air <= 6; air++) for (int open = 0; open < 2; open++) {
            r = started(was == 0 ? manual : was == 1 ? auto : off).restore(state(1, 11, air, 0, 1, open), false);
            check(r.fan > 0 || r.auto || r.powerOff, "fan at the maximum: before " + was + ", air " + air);
        }

        // start profile
        p = started(off);
        p.adopt(true, 0, DefrostPlan.KEEP, DefrostPlan.KEEP);
        r = p.restore(ON, false);
        check(!r.powerOff && r.auto && r.autoLevel == 0 && r.air == -1, "profile on with AUTO and its intensity");
        p = started(off);
        p.adopt(true, 2, DefrostPlan.KEEP, 3);
        r = p.restore(ON, false);
        check(r.auto && r.autoLevel == 2 && r.air == 3, "profile with AUTO and a direction");
        p = started(off);
        p.adopt(true, DefrostPlan.KEEP, DefrostPlan.KEEP, DefrostPlan.KEEP);
        r = p.restore(ON, false);
        check(!r.powerOff && r.fan == 3, "profile on that keeps the fan: not left at the maximum");
        p = new DefrostPlan();
        p.begin(state(1, 0, 1, 0, 0, 0));
        p.changing(DefrostPlan.FAN);
        p.applied(DefrostPlan.FAN, ON);
        check(p.restore(ON, false).auto, "fan before not readable: AUTO, never the maximum for good");
        p = started(off);
        p.adopt(true, DefrostPlan.KEEP, 6, 2);
        r = p.restore(ON, false);
        check(!r.powerOff && r.fan == 6 && r.air == 2, "profile on with fan and air");
        p = started(auto);
        p.adopt(true, DefrostPlan.KEEP, 6, DefrostPlan.KEEP);
        r = p.restore(ON, false);
        check(!r.auto && r.fan == 6, "manual fan of the profile replaces AUTO");
        p = started(manual);
        p.adopt(true, DefrostPlan.KEEP, DefrostPlan.KEEP, DefrostPlan.KEEP);
        check(p.restore(ON, false).fan == 3, "a profile that keeps the fan changes nothing");
        p = started(manual);
        p.adopt(false, DefrostPlan.KEEP, DefrostPlan.KEEP, DefrostPlan.KEEP);
        check(p.restore(ON, false).powerOff, "profile off");

        p = started(manual);
        p.clear();
        r = p.restore(ON, true);
        check(!r.windscreen && r.fan == -1 && r.air == -1 && !r.ac && !r.auto && !r.powerOff, "nothing after clear");
        System.out.println(checks + " checks passed");
    }
}
