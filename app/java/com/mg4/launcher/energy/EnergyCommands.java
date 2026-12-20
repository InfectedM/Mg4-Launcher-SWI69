package com.mg4.launcher.energy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.R;
import com.mg4.launcher.energy.EnergyCar.Cmd;
import com.mg4.launcher.svc.VehicleClient;

import java.util.function.BooleanSupplier;

/**
 * Commands to the car from the cockpit and built-in energy screen (from MG4 Energia, Comandi):
 * <ol>
 *   <li>right before sending, the state is read again (car stopped in P, car on, conditions of the command: for
 *       example no charging start during a V2L discharge);</li>
 *   <li>the command is sent;</li>
 *   <li>it is read back up to 4 times (every second) to check that the value is the expected one;</li>
 *   <li>everything goes to the log: command, value before, value sent, value read back, result.</li>
 * </ol>
 * Start and stop of charging and V2L also ask for a confirmation on the screen (as the launcher's home buttons).
 */
public final class EnergyCommands {
    public interface Done {
        /** On the main thread. ok = command read back as expected; message = text for the screen. */
        void done(boolean ok, String message);
    }

    private static volatile boolean busy;
    /** Result of the last charge limit sent by hand since start (for the check line). */
    private static volatile String lastLimit;

    private EnergyCommands() {
    }

    static String lastLimit() {
        return lastLimit;
    }

    static boolean busy() {
        return busy;
    }

    /** Copy the schedule that was visible when the driver made the choice. */
    public static void run(Context c, Cmd cmd, int a, int b, VehicleClient client, VehicleClient.State shown, Done done) {
        EnergyState origin = new EnergyState();
        origin.connected = shown.connected;
        origin.bmsSession = shown.batterySession();
        origin.resCtrl = shown.schedMode;
        origin.resStH = shown.schedStartH;
        origin.resStM = shown.schedStartM;
        origin.resSpH = shown.schedEndH;
        origin.resSpM = shown.schedEndM;
        run(c, cmd, a, b, origin, () -> client.sameConnection(shown, true), done);
    }

    static boolean matchesChoice(EnergyState origin, EnergyState current, Cmd cmd) {
        return origin.sameSession(current) && (!(cmd == Cmd.SCHEDULE || writesTimes(cmd))
                || origin.sameSchedule(current));
    }

    static boolean confirmed(EnergyState before, EnergyState after, Cmd cmd, int a, int b) {
        if (!before.sameSession(after) || !expected(after, cmd, a, b)) return false;
        switch (cmd) {
            case SCHEDULE: return a == 2 || before.sameTimes(after);
            case SCHEDULE_START: return before.resCtrl == after.resCtrl
                    && before.resSpH == after.resSpH && before.resSpM == after.resSpM;
            case SCHEDULE_STOP: return before.resCtrl == after.resCtrl
                    && before.resStH == after.resStH && before.resStM == after.resStM;
            case SCHEDULE_WINDOW: return before.resCtrl == after.resCtrl;
            default: return true;
        }
    }

    /** Both UIs call this on the main thread. The same session must survive the entire operation. */
    static void run(Context c, Cmd cmd, int a, int b, EnergyState origin, BooleanSupplier valid, Done done) {
        T.init(c);
        if (busy || EnergyCheck.busy()) {
            done.done(false, T.s(busy ? R.string.nrg_d_sending : R.string.nrg_dg_busy));
            return;
        }
        busy = true;
        Context ctx = c.getApplicationContext();
        EnergyReader reader = EnergyReader.get(ctx);
        reader.work().post(() -> {
            String msg;
            boolean ok = false;
            String what = cmd + " " + a + (writesTimes(cmd) ? ":" + b : "");
            try {
                EnergyState before = reader.car().readForCommand();
                int why = valid.getAsBoolean() && matchesChoice(origin, before, cmd)
                        ? check(ctx, before, cmd, a, b) : R.string.nrg_c_err_changed;
                if (why != 0) {
                    msg = T.s(why);
                    EnergyStore.event(ctx, "command " + what + " · not sent: " + T.en(why) + " · " + value(before, cmd));
                    if (cmd == Cmd.LIMIT) limitLog(ctx, "before " + limitTxt(before.limitCode)
                            + " · chosen " + limitTxt(a) + " · not sent (state checked again)");
                } else if (!valid.getAsBoolean()) {
                    msg = T.s(R.string.nrg_c_err_changed);
                } else {
                    String err = reader.car().send(before, cmd, a, b, valid);
                    if (err != null) {
                        msg = writesTimes(cmd) ? T.s(R.string.nrg_c_window_unconfirmed) : T.f(R.string.nrg_c_err_send, err);
                        if (cmd == Cmd.LIMIT) limitLog(ctx, "before " + limitTxt(before.limitCode)
                                + " · chosen " + limitTxt(a) + " · send failed");
                        EnergyStore.event(ctx, "command " + what + " · before " + value(before, cmd) + " · send failed: " + err);
                    } else {
                        EnergyState after = readBack(reader, before, cmd, a, b);
                        ok = valid.getAsBoolean() && confirmed(before, after, cmd, a, b);
                        // Only the driver-approved complete window may be activated.
                        if (ok && cmd == Cmd.SCHEDULE_WINDOW && before.scheduleOff()) {
                            EnergyState window = after;
                            ok = check(ctx, window, Cmd.SCHEDULE, 1, 0) == 0
                                    && reader.car().send(window, Cmd.SCHEDULE, 1, 0, valid) == null;
                            if (ok) {
                                after = readBack(reader, window, Cmd.SCHEDULE, 1, 0);
                                ok = valid.getAsBoolean() && confirmed(window, after, Cmd.SCHEDULE, 1, 0);
                            }
                        }
                        boolean stop = (cmd == Cmd.CHARGE || cmd == Cmd.V2L) && a == 2;
                        if (ok) {
                            msg = cmd == Cmd.LIMIT ? T.f(R.string.nrg_c_limit_ok, EnergyState.limitPercent(a)) : T.s(R.string.nrg_c_ok);
                        } else {
                            msg = T.s(stop ? R.string.nrg_c_stop_unconfirmed
                                    : writesTimes(cmd) ? R.string.nrg_c_window_unconfirmed : R.string.nrg_c_fail_readback);
                        }
                        EnergyStore.event(ctx, "command " + what + " · before " + value(before, cmd) + " · sent " + what
                                + " · read back " + (after == null ? "?" : value(after, cmd)) + " · " + (ok ? "done" : "NOT done"));
                        if (cmd == Cmd.LIMIT) limitLog(ctx, "before " + limitTxt(before.limitCode)
                                + " · chosen " + limitTxt(a) + " · after "
                                + (after == null ? "?" : limitTxt(after.limitCode)) + " · " + (ok ? "done" : "NOT done"));
                    }
                }
            } catch (Throwable e) {
                ok = false;
                msg = T.f(R.string.nrg_c_err_send, e.getClass().getSimpleName());
                EnergyStore.event(ctx, "command " + what + " · error " + e);
            } finally {
                busy = false;
                reader.refresh();
            }
            final boolean fOk = ok;
            final String fMsg = msg;
            new Handler(Looper.getMainLooper()).post(() -> done.done(fOk, fMsg));
        });
    }

    /** Retries are reads only. A timeout is never a reason to repeat a command. */
    private static EnergyState readBack(EnergyReader reader, EnergyState before, Cmd cmd, int a, int b) {
        EnergyState after;
        int reads = 0;
        do {
            SystemClock.sleep(1000);
            after = reader.car().readForCommand();
        } while (++reads < 4 && before.sameSession(after) && !confirmed(before, after, cmd, a, b));
        return after;
    }

    static void limitLog(Context c, String line) {
        lastLimit = line;
        EnergyStore.event(c, "commands.limit: " + line);
    }

    /** Charge limit for the log: "80 %", or "?" if not read. */
    static String limitTxt(int code) {
        int p = EnergyState.limitPercent(code);
        return p < 0 ? "? (" + code + ")" : p + " %";
    }

    private static boolean writesTimes(Cmd cmd) {
        return cmd == Cmd.SCHEDULE_START || cmd == Cmd.SCHEDULE_STOP || cmd == Cmd.SCHEDULE_WINDOW;
    }

    /**
     * 0 if the command can be sent, otherwise the text of the reason. Besides the car state it looks at the self-check:
     * a command whose value cannot be read on this car, or whose test failed twice, stays off.
     */
    static int check(Context c, EnergyState s, Cmd cmd, int a, int b) {
        int why = checkCar(s, cmd, a, b);
        if (why != 0) return why;
        if (EnergyProfile.missing(c, EnergyProfile.featureOf(cmd))) return R.string.nrg_c_err_not_available;
        if (EnergyProfile.cmdFailed(c, cmd)) return R.string.nrg_c_err_test_failed;
        if (cmd == Cmd.SCHEDULE_WINDOW && (EnergyProfile.cmdFailed(c, Cmd.SCHEDULE_START)
                || EnergyProfile.cmdFailed(c, Cmd.SCHEDULE_STOP)
                || s.scheduleOff() && EnergyProfile.cmdFailed(c, Cmd.SCHEDULE))) return R.string.nrg_c_err_test_failed;
        if (cmd == Cmd.SCHEDULE && a != 2) {
            if (!validTime(s.resStH, s.resStM) || !validTime(s.resSpH, s.resSpM))
                return R.string.nrg_c_err_changed;
            if (s.resStH == s.resSpH && s.resStM == s.resSpM) return R.string.nrg_c_err_same_time;
        }
        return 0;
    }

    private static boolean validTime(int hour, int minute) {
        return hour >= 0 && hour < 24 && minute >= 0 && minute < 60;
    }

    /** Diagnostics deliberately write temporary settings. Require affirmative idle readings. */
    static int checkTest(EnergyState s) {
        int why = checkCar(s, Cmd.SCHEDULE, 1, 0);
        if (why != 0) return why;
        if (s.plug == 0 || s.plugged() || s.discharging()) return R.string.nrg_dg_d_plugged;
        if (s.bmsSession == null || !Boolean.TRUE.equals(s.canCommand) || !Float.isFinite(s.speedKmh)
                || s.status != 0 || s.plug != 1 || s.ctrl != 2
                || !(s.v2x == 0 || s.v2x == 2 || s.v2x == -1 && Boolean.FALSE.equals(s.v2lPresent)))
            return R.string.nrg_c_err_changed;
        return 0;
    }

    /** Only the car state (also used by the command test, which ignores the results of earlier tests). */
    static int checkCar(EnergyState s, Cmd cmd, int a, int b) {
        if (!s.connected) return R.string.nrg_c_err_service;
        if (s.moving()) return R.string.nrg_c_err_moving;
        if (!s.gearKnown) return R.string.nrg_c_err_unknown_state;
        if (!s.stoppedInPark()) return R.string.nrg_c_err_not_park;
        if (Boolean.FALSE.equals(s.canCommand)) return R.string.nrg_c_err_power;
        switch (cmd) {
            case LIMIT:
                if (a < 1 || a > 7) return R.string.nrg_c_err_value;
                if (Boolean.FALSE.equals(s.limitSettable)) return R.string.nrg_c_err_limit_battery;
                break;
            case CURRENT:
                if (a < 1 || a > 4) return R.string.nrg_c_err_value;
                break;
            case CHARGE:
                if (a != 1 && a != 2) return R.string.nrg_c_err_value;
                if (s.discharging()) return R.string.nrg_c_err_discharging;
                if (s.status == 0) return R.string.nrg_c_err_not_plugged;
                if (s.action() != (a == 1 ? Transfer.START : Transfer.STOP)) return R.string.nrg_c_err_changed;
                break;
            case UNLOCK:
                if (a != 2) return R.string.nrg_c_err_value;
                if (s.lock != 1 || s.plug == 1 || s.status == 16 || !(s.plugged() || s.discharging()))
                    return R.string.nrg_c_err_changed;
                break;
            case SCHEDULE_WINDOW:
                if (s.resCtrl < 0 || s.resCtrl > 3) return R.string.nrg_c_err_changed;
                if (a < 0 || a >= 1440 || b < 0 || b >= 1440) return R.string.nrg_c_err_value;
                if (a == b) return R.string.nrg_c_err_same_time;
                break;
            case SCHEDULE:
                if (a < 1 || a > 3) return R.string.nrg_c_err_value;
                break;
            case SCHEDULE_START:
            case SCHEDULE_STOP:
                if (s.resCtrl != 1 && s.resCtrl != 3) return R.string.nrg_c_err_changed;
                if (!validTime(a, b)) return R.string.nrg_c_err_value;
                if (cmd == Cmd.SCHEDULE_START ? !validTime(s.resSpH, s.resSpM) : !validTime(s.resStH, s.resStM))
                    return R.string.nrg_c_err_changed;
                // start and end cannot be the same (the original app wants a window within 24 hours)
                if (cmd == Cmd.SCHEDULE_START ? a == s.resSpH && b == s.resSpM : a == s.resStH && b == s.resStM)
                    return R.string.nrg_c_err_same_time;
                break;
            case HEAT:
                if (a != 1 && a != 2) return R.string.nrg_c_err_value;
                if (s.heat != (a == 1 ? 1 : 0)) return R.string.nrg_c_err_changed;
                break;
            case V2L:
                if (a != 1 && a != 2) return R.string.nrg_c_err_value;
                if (s.charging()) return R.string.nrg_c_err_charging;
                if (!s.discharging() || Boolean.FALSE.equals(s.v2lPresent)) return R.string.nrg_c_err_no_v2l_plug;
                Transfer action = s.action();
                if (a == 1 && action == Transfer.LOW_CHARGE) return R.string.nrg_c_err_v2l_soc;
                if (action != (a == 1 ? Transfer.START : Transfer.STOP)) return R.string.nrg_c_err_changed;
                break;
            case V2L_LIMIT:
                if (a < 1 || a > 7) return R.string.nrg_c_err_value;
                break;
        }
        return 0;
    }

    /** The value read back matches the command (reading and writing do not always use the same numbers). */
    static boolean expected(EnergyState s, Cmd cmd, int a, int b) {
        if (s == null || !s.connected) return false;
        switch (cmd) {
            case LIMIT:
                return s.limitCode == a;
            case CURRENT:
                return s.currentCode == a;
            case CHARGE:
            case V2L:
                return Transfer.confirms(s.connected, cmd == Cmd.V2L, a, s.status, s.ctrl, s.v2x);
            case UNLOCK:
                return s.lock == 2;
            case SCHEDULE_WINDOW:
                return s.resStH == a / 60 && s.resStM == a % 60 && s.resSpH == b / 60 && s.resSpM == b % 60;
            case SCHEDULE:
                return a == 2 ? s.resCtrl == 2 || s.resCtrl == 0 : s.resCtrl == a;
            case SCHEDULE_START:
                return s.resStH == a && s.resStM == b;
            case SCHEDULE_STOP:
                return s.resSpH == a && s.resSpM == b;
            case HEAT:
                return s.heat == (a == 1 ? 0 : 1);      // write 1 turns on, read 0 = on
            case V2L_LIMIT:
                return s.v2xLimitCode == a;
        }
        return false;
    }

    /** Current value of the function touched by the command (for the log). */
    static String value(EnergyState s, Cmd cmd) {
        switch (cmd) {
            case LIMIT:
                return "limit " + s.limitCode;
            case CURRENT:
                return "current " + s.currentCode;
            case CHARGE:
                return "start " + s.ctrl + " status " + s.status;
            case UNLOCK:
                return "lock " + s.lock;
            case SCHEDULE_WINDOW:
                return value(s, Cmd.SCHEDULE) + " " + value(s, Cmd.SCHEDULE_START) + " " + value(s, Cmd.SCHEDULE_STOP);
            case SCHEDULE:
                return "schedule " + s.resCtrl;
            case SCHEDULE_START:
                return "start " + s.resStH + ":" + s.resStM;
            case SCHEDULE_STOP:
                return "end " + s.resSpH + ":" + s.resSpM;
            case HEAT:
                return "heating " + s.heat;
            case V2L:
                return "V2L " + s.v2x + " status " + s.status;
            case V2L_LIMIT:
                return "V2L limit " + s.v2xLimitCode;
        }
        return "?";
    }
}
