package com.mg4.launcher.ui;

import com.mg4.launcher.energy.EnergyCar.Cmd;
import com.mg4.launcher.svc.VehicleClient.State;

public final class CockpitStateTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static State connected() {
        State s = new State();
        s.connected = s.bmsAvailable = true;
        s.hvacPower = 0;
        s.chargeLimitCode = 5;
        s.chargeLock = 1;
        s.schedMode = 1;
        s.bmsStatus = 7;
        s.chargeControl = 2;
        return s;
    }

    public static void main(String[] args) {
        State origin = connected(), now = connected();
        check(CockpitState.climateKnown(now));
        check(CockpitState.sameChoice(Cmd.LIMIT, origin, now));
        check(CockpitState.sameChoice(Cmd.UNLOCK, origin, now));
        check(CockpitState.sameChoice(Cmd.CHARGE, origin, now));
        now.hvacPower = -1;
        check(!CockpitState.climateKnown(now));
        now.chargeLock = -1;
        now.chargeLimitCode = 7;
        now.schedStartH = 10;
        now.bmsStatus = 11;
        for (Cmd cmd : new Cmd[]{Cmd.LIMIT, Cmd.UNLOCK, Cmd.SCHEDULE_WINDOW, Cmd.CHARGE, Cmd.V2L})
            check(!CockpitState.sameChoice(cmd, origin, now));
        now = connected();
        now.bmsAvailable = false;
        check(!CockpitState.sameChoice(Cmd.CHARGE, origin, now) && CockpitState.climateKnown(now));
        now.connected = false;
        check(!CockpitState.climateKnown(now) && !CockpitState.sameChoice(null, origin, now));
        System.out.println("Cockpit disconnect, partial recovery and stale confirmation checks passed");
    }
}
