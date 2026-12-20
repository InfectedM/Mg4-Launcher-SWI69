package com.mg4.launcher.energy;

import com.mg4.launcher.energy.EnergyCar.Cmd;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Interleave the same changes that can occur between UI confirmation and BMS acknowledgement. */
public final class EnergySessionTest {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static EnergyState idle(Object session) {
        EnergyState s = new EnergyState();
        s.bmsSession = session;
        s.connected = s.parked = s.gearKnown = true;
        s.canCommand = true;
        s.speedKmh = 0;
        s.plug = 1;
        s.status = 0;
        s.ctrl = s.v2x = 2;
        s.resCtrl = 2;
        s.resStH = 23;
        s.resSpH = 7;
        s.resStM = s.resSpM = 0;
        return s;
    }

    private static void diagnostics() {
        Object session = new Object();
        EnergyState s = idle(session);
        check(EnergyCommands.checkTest(s) == 0, "stationary, unplugged and idle");
        for (int status = -1; status <= 16; status++) {
            s.status = status;
            for (int plug : new int[]{-1, 0, 1}) {
                s.plug = plug;
                check((EnergyCommands.checkTest(s) == 0) == (plug == 1 && status == 0), "status and socket must agree");
            }
        }
        for (int control : new int[]{-1, 0, 1, 3, 5}) {
            s = idle(session);
            s.ctrl = control;
            check(EnergyCommands.checkTest(s) != 0, "unconfirmed charge control");
            s.ctrl = 2;
            s.v2x = control;
            check((EnergyCommands.checkTest(s) == 0) == (control == 0), "discharge inactive");
        }
        s = idle(session);
        s.v2x = -1;
        s.v2lPresent = false;
        check(EnergyCommands.checkTest(s) == 0, "no V2L hardware");
        s.canCommand = null;
        check(EnergyCommands.checkTest(s) != 0, "ignition unknown");
        s = idle(session);
        s.speedKmh = Float.NaN;
        check(EnergyCommands.checkTest(s) != 0, "speed unknown");
        s = idle(null);
        check(EnergyCommands.checkTest(s) != 0, "no battery session");
    }

    private static void schedule() {
        Object session = new Object();
        EnergyState shown = idle(session);
        EnergyState read = idle(session);
        check(EnergyCommands.matchesChoice(shown, read, Cmd.SCHEDULE), "unchanged choice");
        read.resStH = 8;
        read.resSpH = 18;
        check(!EnergyCommands.matchesChoice(shown, read, Cmd.SCHEDULE), "replaced while queued");
        read.resCtrl = 1;
        check(!EnergyCommands.confirmed(shown, read, Cmd.SCHEDULE, 1, 0), "wrong interval at readback");
        read = idle(session);
        read.resSpM = 1;
        check(!EnergyCommands.matchesChoice(shown, read, Cmd.SCHEDULE_WINDOW), "end minute changed");
        read = idle(session);
        read.resCtrl = 3;
        check(!EnergyCommands.matchesChoice(shown, read, Cmd.SCHEDULE_START), "mode changed");
        read = idle(new Object());
        for (Cmd cmd : Cmd.values()) check(!EnergyCommands.matchesChoice(shown, read, cmd), "reconnected " + cmd);
        read.resCtrl = 1;
        check(!EnergyCommands.confirmed(shown, read, Cmd.SCHEDULE, 1, 0), "old and new session cannot combine");
        for (int off : new int[]{0, 2}) {
            shown.resCtrl = off;
            shown.resStH = shown.resSpH = 0;
            check(shown.scheduleOff() && !shown.validWindow(), "empty interval opens editor");
            check(EnergyCommands.checkCar(shown, Cmd.SCHEDULE_WINDOW, 1385, 425) == 0, "overnight edit while off");
            read = idle(session);
            read.resCtrl = off;
            read.resStM = 5;
            check(!EnergyCommands.confirmed(shown, read, Cmd.SCHEDULE_WINDOW, 1385, 425), "partial window");
            read.resSpM = 5;
            check(EnergyCommands.confirmed(shown, read, Cmd.SCHEDULE_WINDOW, 1385, 425), "both times confirmed");
            read.resCtrl = 1;
            check(!EnergyCommands.confirmed(shown, read, Cmd.SCHEDULE_WINDOW, 1385, 425), "unexpected activation");
        }
    }

    private static void interruptedWrites() {
        for (int disconnect = 1; disconnect <= 5; disconnect++) {
            final int drop = disconnect;
            final List<Integer> values = new ArrayList<>();
            boolean sent = EnergyCar.write((id, value) -> {
                values.add(value);
                return values.size() != drop;
            }, 2, Cmd.SCHEDULE_WINDOW, 1385, 425);
            check(sent == (drop == 5), "success only for complete interval");
            check(values.equals(Arrays.asList(23, 5, 7, 5).subList(0, Math.min(4, drop))), "stop on failed property");
        }
    }

    public static void main(String[] args) {
        diagnostics();
        schedule();
        interruptedWrites();
        System.out.println("EnergySessionTest: " + checks + " checks passed");
    }
}
