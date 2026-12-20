package com.mg4.launcher.energy;

import com.mg4.launcher.energy.EnergyCar.Cmd;

/** JVM regression checks. Compile against build/classes and tools/android.jar after ./build.sh. */
public final class TransferTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static EnergyState sample(int status, int ctrl, int v2x) {
        EnergyState s = new EnergyState();
        s.gearKnown = s.parked = s.connected = true;
        s.speedKmh = 0;
        s.status = status;
        s.ctrl = ctrl;
        s.v2x = v2x;
        return s;
    }

    private static boolean allowed(EnergyState s, Cmd cmd, int a) {
        return EnergyCommands.checkCar(s, cmd, a, 0) == 0;
    }

    private static boolean confirmed(EnergyState s, Cmd cmd, int a) {
        return EnergyCommands.expected(s, cmd, a, 0);
    }

    public static void main(String[] args) {
        for (Cmd cmd : new Cmd[]{Cmd.CHARGE, Cmd.V2L}) {
            boolean out = cmd == Cmd.V2L;
            int running = out ? 13 : 1, stopped = out ? 14 : 8;
            check(!confirmed(new EnergyState(), cmd, 2), "BMS gone");
            EnergyState after = sample(stopped, 2, 2);
            after.connected = false;
            check(!confirmed(after, cmd, 2), "stale after disconnect");
            for (int ctl : new int[]{-1, 1, 2, 3}) {
                int charge = out ? 2 : ctl, discharge = out ? ctl : 2;
                check(!confirmed(sample(-1, charge, discharge), cmd, 2), "unknown status");
                check(!confirmed(sample(running, charge, discharge), cmd, 2), "still running");
                check(confirmed(sample(stopped, charge, discharge), cmd, 2) == (ctl == 2), "explicit stop");
                check(confirmed(sample(running, charge, discharge), cmd, 1) == (ctl == 1), "explicit start");
            }
            check(!confirmed(sample(stopped, out ? 1 : 2, out ? 2 : 1), cmd, 2), "opposite transfer active");
            check(!confirmed(sample(out ? 8 : 14, 2, 2), cmd, 2), "wrong transfer");
            EnergyState[] delayed = {new EnergyState(), sample(-1, 2, 2), sample(running, 2, 2), sample(stopped, 2, 2)};
            int tries = 0;
            for (EnergyState s : delayed) {
                tries++;
                if (confirmed(s, cmd, 2)) break;
            }
            check(tries == 4 && confirmed(delayed[3], cmd, 2), "late confirmation");
        }
        check(!confirmed(sample(0, 0, 0), Cmd.V2L, 2), "controller reset is not a stop");
        check(confirmed(sample(14, 2, 0), Cmd.V2L, 2), "explicit V2L termination");
        for (int status : new int[]{1, 3, 10, 12, 16}) {
            EnergyState s = sample(status, 1, 2);
            check(s.action() == Transfer.STOP && allowed(s, Cmd.CHARGE, 2), "charging " + status);
            check(!allowed(s, Cmd.CHARGE, 1) && !allowed(s, Cmd.V2L, 2), "wrong command " + status);
        }
        for (int status : new int[]{-1, 0, 2, 4, 5, 6, 11, 13, 14, 15, 99}) {
            check(!allowed(sample(status, 2, 2), Cmd.CHARGE, 1), "not startable " + status);
        }
        EnergyState s = sample(7, -1, 2);
        check(!s.action().available() && !allowed(s, Cmd.CHARGE, 1), "unknown controller");
        s.ctrl = 3;
        check(s.action() == Transfer.PREPARING && !allowed(s, Cmd.CHARGE, 1), "preparing");
        s.ctrl = 2;
        check(s.action() == Transfer.START && allowed(s, Cmd.CHARGE, 1), "connected");
        s.plug = 1;
        check(!allowed(s, Cmd.CHARGE, 1), "plug removed while confirming, stale status");
        s.status = 0;
        check(!allowed(s, Cmd.CHARGE, 1), "plug removed");
        s = sample(11, 2, 2);
        check(s.discharging() && !s.charging() && !allowed(s, Cmd.V2L, 1), "BMS 11 missing limit");
        s.v2xLimitCode = 4;
        for (float soc : new float[]{Float.NaN, -1, 0, 49.9f, 50, 101}) {
            s.soc = soc;
            check(!allowed(s, Cmd.V2L, 1), "invalid or low V2L charge");
        }
        s.soc = 50;
        check(s.action() == Transfer.LOW_CHARGE && !s.action().available(), "no start at limit in either UI");
        s.soc = 50.1f;
        check(allowed(s, Cmd.V2L, 1), "above limit");
        s.v2x = -1;
        check(!allowed(s, Cmd.V2L, 1), "unknown discharge controller");
        s = sample(13, 2, 1);
        check(allowed(s, Cmd.V2L, 2) && !allowed(s, Cmd.V2L, 1), "already started");
        s.speedKmh = 35;
        check(!allowed(s, Cmd.LIMIT, 3), "moved after dialog");
        s.speedKmh = 0;
        s.gearKnown = false;
        check(!allowed(s, Cmd.LIMIT, 3), "unknown gear");
        s.gearKnown = true;
        s.parked = false;
        check(!allowed(s, Cmd.LIMIT, 3), "left P");
        s.parked = true;
        s.lock = 1;
        check(allowed(s, Cmd.UNLOCK, 2) && !confirmed(s, Cmd.UNLOCK, 2), "socket locked");
        s.plug = 1;
        check(!allowed(s, Cmd.UNLOCK, 2), "socket disconnected");
        s.plug = 0;
        s.lock = 2;
        check(!allowed(s, Cmd.UNLOCK, 2) && confirmed(s, Cmd.UNLOCK, 2), "already unlocked");
        s.heat = 1;
        check(allowed(s, Cmd.HEAT, 1) && !allowed(s, Cmd.HEAT, 2), "heating off");
        s.resCtrl = 2;
        check(EnergyCommands.checkCar(s, Cmd.SCHEDULE_WINDOW, 0, 0) != 0, "empty schedule");
        check(EnergyCommands.checkCar(s, Cmd.SCHEDULE_WINDOW, 1440, 0) != 0, "bad time");
        check(EnergyCommands.checkCar(s, Cmd.SCHEDULE_WINDOW, 1380, 90) == 0, "overnight");
        s.resStH = 23;
        s.resStM = 0;
        s.resSpH = 1;
        check(!EnergyCommands.expected(s, Cmd.SCHEDULE_WINDOW, 1380, 90), "partial window");
        s.resSpM = 30;
        check(EnergyCommands.expected(s, Cmd.SCHEDULE_WINDOW, 1380, 90), "complete window");
        System.out.println("TransferTest: " + checks + " checks passed");
    }
}
