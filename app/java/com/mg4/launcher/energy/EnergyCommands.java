package com.mg4.launcher.energy;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.R;
import com.mg4.launcher.energy.EnergyCar.Cmd;

/**
 * Commands to the car from the built-in energy screen (from MG4 Energia, Comandi):
 * <ol>
 *   <li>right before sending, the state is read again (car stopped in P, car on, conditions of the command: for
 *       example no charging start during a V2L discharge);</li>
 *   <li>the command is sent;</li>
 *   <li>it is read back up to 4 times (every second) to check that the value is the expected one;</li>
 *   <li>everything goes to the log: command, value before, value sent, value read back, result.</li>
 * </ol>
 * Start and stop of charging and V2L also ask for a confirmation on the screen (as the launcher's home buttons).
 */
final class EnergyCommands {
    interface Done {
        /** On the main thread. ok = command read back as expected; message = text for the screen. */
        void done(boolean ok, String message);
    }

    private static volatile boolean busy;
    /** Result of the last charge limit sent by hand since start (for the check line). */
    private static volatile String lastLimit;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private EnergyCommands() {
    }

    static String lastLimit() {
        return lastLimit;
    }

    static boolean busy() {
        return busy;
    }

    static void run(Context c, Cmd cmd, int a, int b, Done done) {
        if (busy || EnergyCheck.busy()) return;
        busy = true;
        Context ctx = c.getApplicationContext();
        EnergyReader reader = EnergyReader.get(ctx);
        reader.work().post(() -> {
            String msg;
            boolean ok = false;
            String what = cmd + " " + a + (needsB(cmd) ? ":" + b : "");
            try {
                EnergyState before = reader.readNow();
                int why = check(ctx, before, cmd, a, b);
                if (why != 0) {
                    msg = T.s(why);
                    EnergyStore.event(ctx, "command " + what + " · not sent: " + T.en(why) + " · " + value(before, cmd));
                    if (cmd == Cmd.LIMIT) limitLog(ctx, "before " + limitTxt(before.limitCode)
                            + " · chosen " + limitTxt(a) + " · not sent (state checked again)");
                } else {
                    String err = reader.car().send(cmd, a, b);
                    if (err != null) {
                        msg = T.f(R.string.nrg_c_err_send, err);
                        if (cmd == Cmd.LIMIT) limitLog(ctx, "before " + limitTxt(before.limitCode)
                                + " · chosen " + limitTxt(a) + " · send failed");
                        EnergyStore.event(ctx, "command " + what + " · before " + value(before, cmd) + " · send failed: " + err);
                    } else {
                        EnergyState after = null;
                        for (int k = 0; k < 4 && !ok; k++) {
                            SystemClock.sleep(1000);
                            after = reader.readNow();
                            ok = expected(after, cmd, a, b);
                        }
                        msg = !ok ? T.s(R.string.nrg_c_fail_readback)
                                : cmd == Cmd.LIMIT ? T.f(R.string.nrg_c_limit_ok, EnergyState.limitPercent(a)) : T.s(R.string.nrg_c_ok);
                        EnergyStore.event(ctx, "command " + what + " · before " + value(before, cmd) + " · sent " + what
                                + " · read back " + (after == null ? "?" : value(after, cmd)) + " · " + (ok ? "done" : "NOT done"));
                        if (cmd == Cmd.LIMIT) limitLog(ctx, "before " + limitTxt(before.limitCode)
                                + " · chosen " + limitTxt(a) + " · after "
                                + (after == null ? "?" : limitTxt(after.limitCode)) + " · " + (ok ? "done" : "NOT done"));
                    }
                }
            } catch (Throwable e) {
                msg = T.f(R.string.nrg_c_err_send, e.getClass().getSimpleName());
                EnergyStore.event(ctx, "command " + what + " · error " + e);
            }
            busy = false;
            reader.refresh();
            final boolean fOk = ok;
            final String fMsg = msg;
            main.post(() -> done.done(fOk, fMsg));
        });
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

    private static boolean needsB(Cmd cmd) {
        return cmd == Cmd.SCHEDULE_START || cmd == Cmd.SCHEDULE_STOP;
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
        return 0;
    }

    /** Only the car state (also used by the command test, which ignores the results of earlier tests). */
    static int checkCar(EnergyState s, Cmd cmd, int a, int b) {
        if (!s.connected) return R.string.nrg_c_err_service;
        if (s.moving()) return R.string.nrg_c_err_moving;
        if (Float.isNaN(s.speedKmh) && !s.gearKnown) return R.string.nrg_c_err_unknown_state;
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
                if (a == 1) {
                    if (s.discharging()) return R.string.nrg_c_err_discharging;
                    if (!s.plugged()) return R.string.nrg_c_err_not_plugged;
                } else if (a != 2) return R.string.nrg_c_err_value;
                break;
            case SCHEDULE:
                if (a < 1 || a > 3) return R.string.nrg_c_err_value;
                break;
            case SCHEDULE_START:
            case SCHEDULE_STOP:
                if (a < 0 || a > 23 || b < 0 || b > 59) return R.string.nrg_c_err_value;
                // start and end cannot be the same (the original app wants a window within 24 hours)
                if (cmd == Cmd.SCHEDULE_START ? a == s.resSpH && b == s.resSpM : a == s.resStH && b == s.resStM)
                    return R.string.nrg_c_err_same_time;
                break;
            case HEAT:
                if (a != 1 && a != 2) return R.string.nrg_c_err_value;
                break;
            case V2L:
                if (a == 1) {
                    if (s.charging()) return R.string.nrg_c_err_charging;
                    if (s.status != 11) return R.string.nrg_c_err_no_v2l_plug;
                    int lim = EnergyState.v2xPercent(s.v2xLimitCode);
                    if (lim > 0 && !Float.isNaN(s.soc) && s.soc <= lim) return R.string.nrg_c_err_v2l_soc;
                } else if (a != 2) return R.string.nrg_c_err_value;
                break;
            case V2L_LIMIT:
                if (a < 1 || a > 7) return R.string.nrg_c_err_value;
                break;
        }
        return 0;
    }

    /** The value read back matches the command (reading and writing do not always use the same numbers). */
    static boolean expected(EnergyState s, Cmd cmd, int a, int b) {
        switch (cmd) {
            case LIMIT:
                return s.limitCode == a;
            case CURRENT:
                return s.currentCode == a;
            case CHARGE:
                return a == 1 ? s.ctrl == 1 || s.ctrl == 3 || s.charging() : s.ctrl == 2 || !s.charging();
            case SCHEDULE:
                return a == 2 ? s.resCtrl == 2 || s.resCtrl == 0 : s.resCtrl == a;
            case SCHEDULE_START:
                return s.resStH == a && s.resStM == b;
            case SCHEDULE_STOP:
                return s.resSpH == a && s.resSpM == b;
            case HEAT:
                return s.heat == (a == 1 ? 0 : 1);      // write 1 turns on, read 0 = on
            case V2L:
                return a == 1 ? s.v2x == 1 || s.v2x == 3 || s.status == 13 : s.v2x == 2 || s.v2x == 0 || s.status != 13;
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
