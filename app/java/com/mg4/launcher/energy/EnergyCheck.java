package com.mg4.launcher.energy;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.R;
import com.mg4.launcher.climate.ClimateGuard;
import com.mg4.launcher.energy.EnergyCar.Cmd;
import com.mg4.launcher.svc.ChargePack;
import com.mg4.launcher.ui.Prefs;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-check of the built-in energy screen (from MG4 Energia, Autodiagnosi and Verifiche). It starts by itself at the
 * first opening of each launcher installation (and from the energy settings) and does three things:
 * <ol>
 *   <li><b>system</b>: software, system permission, accessibility service (shared with the climate screen), car
 *       permissions (the missing ones are granted when possible), original Energy app, charging animation, return on
 *       closing;</li>
 *   <li><b>car data</b>, read only: each value is read three times and it is noted what is there, what is missing and
 *       what the car does not have. If the main readings work the version of the original Energy app is "verified"
 *       and the built-in screen may open instead of it;</li>
 *   <li><b>command test</b>, only after the confirmation and with the car stopped in P: it changes one value at a
 *       time, checks that the car reads it back and sets it straight back. Charging and V2L start/stop are not tested.</li>
 * </ol>
 * Everything goes into {@link EnergyProfile} (used by the screen and the commands) and the launcher log. Nothing is
 * uploaded.
 */
final class EnergyCheck {
    static final int WAIT = 0, OK = 1, FIXED = 2, MISSING = 3, ABSENT = 4, WARN = 5, SKIPPED = 6, FAILED = 7;
    static final int G_SYSTEM = 0, G_DATA = 1, G_TEST = 2;

    /** One line of the window: group, name (resource), detail and result. */
    static final class Step {
        final int group, name;
        volatile String detail = "", detailLog = "";
        volatile int result = WAIT;

        Step(int group, int name) {
            this.group = group;
            this.name = name;
        }
    }

    interface Listener {
        /** On the main thread. */
        void changed();
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile List<Step> diag = Collections.emptyList(), test = Collections.emptyList();
    private static volatile boolean running, testing, diagDone, passed;
    private static volatile String testSummary;
    static volatile Listener listener;

    private EnergyCheck() {
    }

    static boolean busy() {
        return running || testing;
    }

    static boolean running() {
        return running;
    }

    static boolean testing() {
        return testing;
    }

    static List<Step> diagSteps() {
        return diag;
    }

    /** Before a new automatic test: no old lines in the window. */
    static void clearTest() {
        if (!testing) {
            test = Collections.emptyList();
            testSummary = null;
        }
    }

    static List<Step> testSteps() {
        return test;
    }

    static boolean diagDone() {
        return diagDone;
    }

    static boolean passed() {
        return passed;
    }

    static String testSummary() {
        return testSummary;
    }

    private static void changed() {
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.changed();
        });
    }

    /** Installation key: changes at every installation or update of the launcher. */
    @SuppressWarnings("deprecation")
    static String installKey(Context c) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return p.versionCode + "|" + p.lastUpdateTime;
        } catch (Throwable e) {
            return EnergyStore.appVersion(c);
        }
    }

    /** First opening of this installation: the self-check has not been done yet. */
    static boolean firstRun(Context c) {
        return !installKey(c).equals(EnergyStore.diagDone(c));
    }

    // =================================================================================================================
    // 1 + 2: system and car data (read only)
    // =================================================================================================================

    static synchronized void run(Context c, String why) {
        if (busy()) return;
        Context ctx = c.getApplicationContext();
        running = true;
        diagDone = false;
        List<Step> s = new ArrayList<>();
        Step model = add(s, G_SYSTEM, R.string.nrg_dg_model), secure = add(s, G_SYSTEM, R.string.nrg_dg_secure),
                access = add(s, G_SYSTEM, R.string.nrg_dg_access), perms = add(s, G_SYSTEM, R.string.nrg_dg_car_perm),
                original = add(s, G_SYSTEM, R.string.nrg_dg_original), anim = add(s, G_SYSTEM, R.string.nrg_dg_anim),
                close = add(s, G_SYSTEM, R.string.nrg_dg_close);
        Step source = add(s, G_DATA, R.string.nrg_dg_source), status = add(s, G_DATA, R.string.nrg_k_status),
                soc = add(s, G_DATA, R.string.nrg_k_soc), limit = add(s, G_DATA, R.string.nrg_k_limit),
                current = add(s, G_DATA, R.string.nrg_k_current), kw = add(s, G_DATA, R.string.nrg_dg_kw),
                ctrl = add(s, G_DATA, R.string.nrg_k_charge),
                sched = add(s, G_DATA, R.string.nrg_k_schedule), pile = add(s, G_DATA, R.string.nrg_p_piles),
                heat = add(s, G_DATA, R.string.nrg_k_heat), v2l = add(s, G_DATA, R.string.nrg_k_v2l),
                cons = add(s, G_DATA, R.string.nrg_k_consumption), hist = add(s, G_DATA, R.string.nrg_dg_history),
                out = add(s, G_DATA, R.string.nrg_dg_outside), speed = add(s, G_DATA, R.string.nrg_dg_speed),
                gear = add(s, G_DATA, R.string.nrg_dg_gear), power = add(s, G_DATA, R.string.nrg_dg_power);
        diag = s;
        changed();
        EnergyStore.event(ctx, "self-check started (" + why + ")");
        EnergyReader reader = EnergyReader.get(ctx);
        reader.start();
        reader.work().post(() -> {
            StringBuilder lg = new StringBuilder("self-check (" + why + ") · ");
            try {
                // ---- system
                String sw = EnergyStore.software();
                set(model, sw.isEmpty() ? WARN : OK, () -> sw.isEmpty() ? "SWI69" : sw);

                boolean sec = ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
                set(secure, sec ? OK : MISSING, () -> "");

                String before = ClimateGuard.enabledState(ctx);
                ClimateGuard.ensureEnabled(ctx);
                String after = ClimateGuard.enabledState(ctx);
                boolean on = after.startsWith("enabled");
                set(access, on ? (before.startsWith("enabled") ? OK : FIXED) : MISSING, () -> after);

                carPermissions(ctx, perms);

                boolean has = EnergyGuard.hasOriginal(ctx);
                set(original, has ? WAIT : ABSENT, () -> has ? EnergyGuard.originalVersion(ctx) : "");

                Prefs prefs = new Prefs(ctx);
                if (!prefs.chargeAnim()) set(anim, SKIPPED, () -> T.s(R.string.nrg_dg_d_off));
                else {
                    String col = Prefs.CAR_COLORS[prefs.carColorIndex()];
                    if (ChargePack.complete(ctx, col)) set(anim, OK, () -> col);
                    else {
                        ChargePack.ensure(ctx, col, false);
                        set(anim, FIXED, () -> T.f(R.string.nrg_dg_d_downloading, col));
                    }
                }
                boolean full = EnergyReturn.full(ctx);
                set(close, full ? OK : WARN, () -> T.s(full ? R.string.nrg_dg_d_close_full : R.string.nrg_dg_d_close_basic));
                for (Step p : s) if (p.group == G_SYSTEM && p.result != WAIT) lg.append(line(p)).append(" · ");

                // ---- data source: the CarService
                set(source, WAIT, () -> "CarService");
                EnergyState st = waitConnected(reader, 12);
                Map<String, String> prof = new LinkedHashMap<>();
                if (!st.connected) {
                    set(source, MISSING, () -> "CarService");
                    for (Step p : s) if (p.group == G_DATA && p.result == WAIT) set(p, MISSING, () -> "");
                    lg.append("source NONE (").append(st.errors).append(") · ");
                } else {
                    set(source, OK, () -> "CarService");
                    // three readings one second apart: the best of each value counts
                    EnergyState[] r = new EnergyState[3];
                    r[0] = st;
                    for (int k = 1; k < 3; k++) {
                        SystemClock.sleep(1000);
                        r[k] = reader.readNow();
                    }
                    data(ctx, r, prof, status, soc, limit, current, kw, ctrl, sched, pile, heat, v2l, cons, hist, out, speed, gear, power);
                }
                for (Step p : s) if (p.group == G_DATA) lg.append(line(p)).append(" · ");

                // ---- verification: readings needed to open the built-in screen instead of the original
                passed = st.connected && status.result == OK && soc.result == OK && limit.result == OK && current.result == OK
                        && ctrl.result == OK && (gear.result == OK || speed.result == OK);
                String orig = EnergyGuard.originalVersion(ctx);
                if (passed && has) EnergyStore.addVerified(ctx, orig);
                if (has) set(original, passed ? OK : WARN, () -> orig + " · "
                        + T.s(passed ? R.string.nrg_dg_d_verified : R.string.nrg_dg_d_not_verified));
                String when = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(new Date());
                EnergyStore.setVerifyResult(ctx, (passed ? "passed" : "not passed") + " on " + when + " · original " + orig);
                lg.append("original ").append(orig).append(" · check ").append(passed ? "PASSED" : "not passed")
                        .append(" · ").append(reader.backendName());
                EnergyProfile.putAll(ctx, prof);
                EnergyStore.setDiagDone(ctx, installKey(ctx));
                EnergyStore.setDiagAt(ctx, System.currentTimeMillis());
            } catch (Throwable e) {
                lg.append("error ").append(e);
            }
            EnergyStore.event(ctx, lg.toString());
            EnergyStore.event(ctx, checksLine(ctx));
            running = false;
            diagDone = true;
            changed();
        });
    }

    private static Step add(List<Step> l, int g, int name) {
        Step p = new Step(g, name);
        l.add(p);
        return p;
    }

    /** Result of a line. The detail is written twice: in the screen language and in English for the log. */
    private static void set(Step p, int result, T.Txt detail) {
        String[] t = T.both(detail);
        p.detail = t[0];
        p.detailLog = t[1];
        p.result = result;
        changed();
    }

    private static String line(Step p) {
        String[] e = {"…", "ok", "fixed", "MISSING", "absent", "to check", "skipped", "FAILED"};
        return T.en(p.name) + " " + e[p.result] + (p.detailLog.isEmpty() ? "" : " (" + p.detailLog + ")");
    }

    private static EnergyState waitConnected(EnergyReader reader, int seconds) {
        EnergyState s = reader.readNow();
        for (int k = 0; k < seconds && !s.connected; k++) {
            SystemClock.sleep(1000);
            s = reader.readNow();
        }
        return s;
    }

    /** Car permissions: the missing ones are granted with the platform key, when possible. */
    private static void carPermissions(Context ctx, Step p) {
        int missing = 0, granted = 0;
        try {
            PackageManager pm = ctx.getPackageManager();
            String[] req = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_PERMISSIONS).requestedPermissions;
            if (req != null) for (String perm : req) {
                if (!perm.startsWith("android.car.permission.")) continue;
                if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) continue;
                try {
                    pm.getPermissionInfo(perm, 0);
                } catch (PackageManager.NameNotFoundException notOnThisCar) {
                    continue;   // permission this firmware does not have: not needed
                }
                try {
                    pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                            .invoke(pm, ctx.getPackageName(), perm, android.os.Process.myUserHandle());
                } catch (Throwable ignored) {
                }
                if (ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) granted++;
                else {
                    missing++;
                    EnergyStore.event(ctx, "self-check: permission " + perm + " not granted");
                }
            }
        } catch (Throwable e) {
            set(p, WARN, () -> e.getClass().getSimpleName());
            return;
        }
        final int miss = missing;
        if (missing > 0) set(p, WARN, () -> T.f(R.string.nrg_dg_d_perm_missing, miss));
        else set(p, granted > 0 ? FIXED : OK, () -> "");
    }

    private interface Test {
        boolean ok(EnergyState s);
    }

    /** The last reading in which the value is valid (null if none). */
    private static EnergyState best(EnergyState[] r, Test t) {
        for (int k = r.length - 1; k >= 0; k--) if (t.ok(r[k])) return r[k];
        return null;
    }

    private static void read(Map<String, String> prof, String key, Step p, boolean ok, T.Txt detail) {
        set(p, ok ? OK : MISSING, ok ? detail : () -> "");
        prof.put(key, ok ? EnergyProfile.OK : EnergyProfile.MISSING);
    }

    /** Evaluates the values read (the best of the three readings counts) and prepares the profile. */
    private static void data(Context ctx, EnergyState[] r, Map<String, String> prof, Step status, Step soc, Step limit,
                             Step current, Step kw, Step ctrl, Step sched, Step pile, Step heat, Step v2l, Step cons,
                             Step hist, Step out, Step speed, Step gear, Step power) {
        EnergyState b = r[r.length - 1];
        EnergyState st = best(r, x -> x.status >= 0 && x.status <= 16);
        read(prof, EnergyProfile.F_STATUS, status, st != null, () -> st == null ? "" : EnergyView.statusText(st.status));
        EnergyState so = best(r, x -> !Float.isNaN(x.soc));
        read(prof, EnergyProfile.F_SOC, soc, so != null, () -> so == null ? "" : String.format(T.locale(), "%.0f %%", so.soc));
        EnergyState li = best(r, x -> x.limitCode >= 1 && x.limitCode <= 7);
        read(prof, EnergyProfile.F_LIMIT, limit, li != null, () -> li == null ? "" : EnergyState.limitPercent(li.limitCode) + " %"
                + (Boolean.FALSE.equals(li.limitSettable) ? " · " + T.s(R.string.nrg_dg_d_read_only) : ""));
        EnergyState cu = best(r, x -> x.currentCode >= 0 && x.currentCode <= 4);
        read(prof, EnergyProfile.F_CURRENT, current, cu != null, () -> cu == null ? ""
                : new String[]{"0", "6 A", "8 A", "16 A", T.s(R.string.nrg_r_current_max)}[cu.currentCode]);
        // pack voltage and current (power, DC curve and kWh of the statistics)
        EnergyState pw = best(r, x -> !Float.isNaN(x.packV) && !Float.isNaN(x.packA));
        read(prof, EnergyProfile.F_KW, kw, pw != null, () -> pw == null ? "" : String.format(T.locale(), "%.0f V · %.1f A", pw.packV, pw.packA));
        EnergyState ct = best(r, x -> x.ctrl >= 0);
        read(prof, EnergyProfile.F_CTRL, ctrl, ct != null, () -> "");
        EnergyState sc = best(r, x -> x.resCtrl >= 0 && x.resStH >= 0 && x.resStM >= 0 && x.resSpH >= 0 && x.resSpM >= 0);
        read(prof, EnergyProfile.F_SCHED, sched, sc != null, () -> sc == null ? ""
                : T.s(sc.resCtrl == 1 || sc.resCtrl == 3 ? R.string.nrg_h_on : R.string.nrg_h_off)
                + String.format(Locale.ROOT, " · %02d:%02d-%02d:%02d", sc.resStH, sc.resStM, sc.resSpH, sc.resSpM));
        EnergyState pi = best(r, x -> x.resPile == 1 || x.resPile == 2);
        read(prof, EnergyProfile.F_PILE, pile, pi != null, () -> pi == null ? ""
                : T.s(pi.resPile == 2 ? R.string.nrg_p_mg : R.string.nrg_p_all) + " · " + T.s(R.string.nrg_dg_d_read_only));
        EnergyState he = best(r, x -> x.heat == 0 || x.heat == 1);
        read(prof, EnergyProfile.F_HEAT, heat, he != null, () -> he == null ? "" : T.s(he.heat == 0 ? R.string.nrg_h_on : R.string.nrg_h_off));
        // V2L: the car configuration says whether it is fitted; otherwise the reading counts
        boolean noV2l = false;
        for (EnergyState x : r) if (Boolean.FALSE.equals(x.v2lPresent)) noV2l = true;
        EnergyState vv = best(r, x -> x.v2x >= 0 && x.v2xLimitCode >= 1 && x.v2xLimitCode <= 7);
        if (noV2l) {
            set(v2l, ABSENT, () -> "");
            prof.put(EnergyProfile.F_V2L, EnergyProfile.ABSENT);
        } else {
            read(prof, EnergyProfile.F_V2L, v2l, vv != null, () -> vv == null ? "" : T.f(R.string.nrg_dg_d_v2l_limit, EnergyState.v2xPercent(vv.v2xLimitCode)));
        }
        EnergyState co = best(r, x -> !Float.isNaN(x.totStart) || !Float.isNaN(x.totCharge));
        read(prof, EnergyProfile.F_CONS, cons, co != null, () -> co == null ? "" : String.format(T.locale(), "%.1f kWh",
                Float.isNaN(co.totStart) ? co.totCharge : co.totStart));
        // history: empty is not an error (it fills while driving)
        int n = b.history == null ? 0 : b.history.length;
        set(hist, n > 0 ? OK : WARN, () -> n > 0 ? T.f(R.string.nrg_dg_d_values, n) : T.s(R.string.nrg_dg_d_empty));
        prof.put(EnergyProfile.F_HIST, n > 0 ? EnergyProfile.OK : EnergyProfile.MISSING);
        EnergyState ou = best(r, x -> !Float.isNaN(x.outside));
        read(prof, EnergyProfile.F_OUT, out, ou != null, () -> ou == null ? "" : String.format(T.locale(), "%.0f °C", ou.outside));
        EnergyState sp = best(r, x -> !Float.isNaN(x.speedKmh));
        read(prof, EnergyProfile.F_SPEED, speed, sp != null, () -> sp == null ? "" : String.format(T.locale(), "%.0f km/h", sp.speedKmh));
        EnergyState ge = best(r, x -> x.gearKnown);
        read(prof, EnergyProfile.F_GEAR, gear, ge != null, () -> ge == null ? "" : ge.parked ? "P" : "≠ P");
        EnergyState po = best(r, x -> x.canCommand != null);
        if (po != null) read(prof, EnergyProfile.F_POWER, power, true, () -> "");
        else {   // no ignition source: not an error and it does not block the commands
            set(power, ABSENT, () -> T.s(R.string.nrg_dg_d_not_available));
            prof.put(EnergyProfile.F_POWER, EnergyProfile.ABSENT);
        }
        if (!b.errors.isEmpty()) EnergyStore.event(ctx, "self-check: readings failed " + b.errors);
    }

    // =================================================================================================================
    // 3: command test (after the confirmation, car stopped in P): every value changed is set back
    // =================================================================================================================

    static synchronized void test(Context c, EnergyState origin) {
        if (busy() || EnergyCommands.busy() || EnergyCommands.checkTest(origin) != 0) return;
        Context ctx = c.getApplicationContext();
        testing = true;
        testSummary = null;
        List<Step> t = new ArrayList<>();
        Step limit = add(t, G_TEST, R.string.nrg_k_limit), current = add(t, G_TEST, R.string.nrg_k_current),
                start = add(t, G_TEST, R.string.nrg_dg_t_start), stop = add(t, G_TEST, R.string.nrg_dg_t_end),
                sched = add(t, G_TEST, R.string.nrg_dg_sched_mode), heat = add(t, G_TEST, R.string.nrg_k_heat),
                v2lLimit = add(t, G_TEST, R.string.nrg_dg_v2l_limit), charge = add(t, G_TEST, R.string.nrg_k_charge),
                v2l = add(t, G_TEST, R.string.nrg_dg_v2l_onoff);
        test = t;
        changed();
        EnergyStore.event(ctx, "command test started");
        EnergyReader source = EnergyReader.get(ctx);
        source.start();
        Trial reader = new Trial(source.car(), origin);
        source.work().post(() -> {
            Map<String, String> prof = new LinkedHashMap<>();
            T.Txt stopped = null;
            try {
                set(charge, SKIPPED, () -> T.s(R.string.nrg_dg_d_manual));
                set(v2l, SKIPPED, () -> T.s(R.string.nrg_dg_d_manual));
                // charge limit: one step up or down
                EnergyState s = reader.readNow();
                if (Boolean.FALSE.equals(s.limitSettable)) set(limit, SKIPPED, () -> T.s(R.string.nrg_dg_d_read_only));
                else if (s.limitCode < 1 || s.limitCode > 7) set(limit, SKIPPED, () -> T.s(R.string.nrg_s_no));
                else {
                    int o = s.limitCode;
                    probe(ctx, reader, limit, prof, Cmd.LIMIT, o < 7 ? o + 1 : o - 1, 0, o, 0);
                }
                // AC current
                s = reader.readNow();
                if (s.currentCode < 1 || s.currentCode > 4) set(current, SKIPPED, () -> T.s(R.string.nrg_s_no));
                else {
                    int o = s.currentCode;
                    probe(ctx, reader, current, prof, Cmd.CURRENT, o < 4 ? o + 1 : o - 1, 0, o, 0);
                }
                // schedule times: 5 minutes later (or earlier) and then back. As in the original app the times only
                // apply with the schedule on: if it is off it is turned on for the test (only without cable, because
                // with the cable it could stop the charge) and turned off again at the end.
                s = reader.readNow();
                if (!s.validWindow() || s.resCtrl < 0 || s.resCtrl > 3) {
                    set(start, SKIPPED, () -> T.s(R.string.nrg_s_no));
                    set(stop, SKIPPED, () -> T.s(R.string.nrg_s_no));
                } else {
                    boolean wasOff = s.scheduleOff();
                    try {
                        if (wasOff) set(start, WAIT, () -> T.s(R.string.nrg_dg_d_sched_on));
                        if (wasOff && !sendAndCheck(ctx, reader, Cmd.SCHEDULE, 1, 0)) {
                            set(start, FAILED, () -> T.s(R.string.nrg_dg_d_sched_failed));
                            set(stop, FAILED, () -> T.s(R.string.nrg_dg_d_sched_failed));
                            EnergyProfile.testResult(ctx, prof, Cmd.SCHEDULE_START, false);
                            EnergyProfile.testResult(ctx, prof, Cmd.SCHEDULE_STOP, false);
                        } else {
                            s = reader.readNow();
                            int[] ns = shift(s.resStH, s.resStM, s.resSpH, s.resSpM);
                            probe(ctx, reader, start, prof, Cmd.SCHEDULE_START, ns[0], ns[1], s.resStH, s.resStM);
                            s = reader.readNow();
                            int[] ne = shift(s.resSpH, s.resSpM, s.resStH, s.resStM);
                            probe(ctx, reader, stop, prof, Cmd.SCHEDULE_STOP, ne[0], ne[1], s.resSpH, s.resSpM);
                        }
                    } finally {
                        if (wasOff) restoreSchedule(ctx, reader, sched);
                    }
                }
                // schedule on/off: only without cable (with the cable it could stop or start the charge)
                s = reader.readNow();
                if (!s.validWindow() || s.resCtrl < 0 || s.resCtrl > 3) set(sched, SKIPPED, () -> T.s(R.string.nrg_s_no));
                else {
                    int o = s.resCtrl == 0 ? 2 : s.resCtrl;
                    probe(ctx, reader, sched, prof, Cmd.SCHEDULE, o == 1 ? 2 : 1, 0, o, 0);
                }
                // battery heating: read 0 = on; write 1 turns on, 2 turns off
                s = reader.readNow();
                if (s.heat != 0 && s.heat != 1) set(heat, SKIPPED, () -> T.s(R.string.nrg_s_no));
                else {
                    boolean wasOn = s.heat == 0;
                    probe(ctx, reader, heat, prof, Cmd.HEAT, wasOn ? 2 : 1, 0, wasOn ? 1 : 2, 0);
                }
                // V2L limit
                s = reader.readNow();
                if (Boolean.FALSE.equals(s.v2lPresent) || EnergyProfile.missing(ctx, EnergyProfile.F_V2L))
                    set(v2lLimit, SKIPPED, () -> T.s(R.string.nrg_s_absent));
                else if (s.v2xLimitCode < 1 || s.v2xLimitCode > 7) set(v2lLimit, SKIPPED, () -> T.s(R.string.nrg_s_no));
                else {
                    int o = s.v2xLimitCode;
                    probe(ctx, reader, v2lLimit, prof, Cmd.V2L_LIMIT, o < 7 ? o + 1 : o - 1, 0, o, 0);
                }
            } catch (Stop e) {
                stopped = () -> T.s(e.why);
                EnergyStore.event(ctx, "command test interrupted: " + T.en(e.why));
                for (Step p : t) if (p.result == WAIT) set(p, SKIPPED, stopped);
            } catch (Throwable e) {
                String err = e.getClass().getSimpleName();
                stopped = () -> err;
                for (Step p : t) if (p.result == WAIT) set(p, SKIPPED, stopped);
                EnergyStore.event(ctx, "command test: error " + e);
            }
            int ok = 0, bad = 0, skip = 0;
            StringBuilder lg = new StringBuilder("command test · ");
            for (Step p : t) {
                if (p.result == OK) ok++;
                else if (p.result == FAILED) bad++;
                else skip++;
                lg.append(line(p)).append(" · ");
            }
            EnergyProfile.putAll(ctx, prof);
            testSummary = reader.unrestored ? T.s(R.string.nrg_dg_d_not_restored)
                    : stopped != null ? T.f(R.string.nrg_dg_sum_stopped, stopped.get())
                    : T.f(R.string.nrg_dg_sum_test, ok, bad, skip);
            lg.append(ok).append(" passed, ").append(bad).append(" failed, ").append(skip).append(" skipped");
            EnergyStore.event(ctx, lg.toString());
            EnergyStore.event(ctx, checksLine(ctx));
            testing = false;
            source.refresh();
            changed();
        });
    }

    private static final class Stop extends RuntimeException {
        private static final long serialVersionUID = 1L;

        /** Reason (resource): written in the screen language and in English in the log. */
        final int why;

        Stop(int why) {
            super("stop " + why);
            this.why = why;
        }
    }

    /** Once conditions change, no retry or finally block may resume this diagnostic. */
    private static final class Trial {
        final EnergyCar car;
        final EnergyState origin;
        int stopped;
        boolean unrestored;

        Trial(EnergyCar car, EnergyState origin) {
            this.car = car;
            this.origin = origin;
        }

        EnergyState readNow() {
            if (stopped != 0) throw new Stop(stopped);
            EnergyState s = car.readForCommand();
            stopped = origin.sameSession(s) ? EnergyCommands.checkTest(s) : R.string.nrg_c_err_changed;
            if (stopped != 0) throw new Stop(stopped);
            return s;
        }

        String send(EnergyState before, Cmd cmd, int a, int b) {
            if (cmd == Cmd.SCHEDULE && a != 2 && !before.validWindow()) throw new Stop(R.string.nrg_c_err_same_time);
            return car.send(before, cmd, a, b, () -> {
                readNow(); // also guards the individual hour, minute and mode writes
                return true;
            });
        }
    }

    /** Restoration is a separate operation. Never resume writes after an unsafe reading,
     * even when a temporary activation failed to acknowledge. Flag anything still in doubt. */
    private static void restoreSchedule(Context ctx, Trial reader, Step sched) {
        try {
            EnergyState current = reader.readNow();
            if (current.scheduleOff()) return;
            if (current.resCtrl == 1 && sendAndCheck(ctx, reader, Cmd.SCHEDULE, 2, 0)) return;
            throw new Stop(R.string.nrg_dg_d_not_restored);
        } catch (Stop stop) {
            EnergyState current = reader.car.readForCommand();
            if (!reader.origin.sameSession(current) || !current.scheduleOff()) {
                reader.unrestored = true;
                set(sched, FAILED, () -> T.s(R.string.nrg_dg_d_not_restored));
                EnergyStore.event(ctx, "WARNING times test: schedule off not confirmed");
            }
            throw stop;
        }
    }

    /** Time moved by 5 minutes (back if going forward it would equal the other time). */
    private static int[] shift(int h, int m, int otherH, int otherM) {
        int t = (h * 60 + m + 5) % 1440;
        if (t == otherH * 60 + otherM) t = (h * 60 + m + 1435) % 1440;
        return new int[]{t / 60, t % 60};
    }

    /**
     * Sends the test value, checks the read-back and sets the previous one back (up to 2 attempts, each with a second
     * send). If the car moves meanwhile nothing more is sent, not even the restore: the line and the log say what
     * stayed changed.
     */
    private static void probe(Context ctx, Trial reader, Step p, Map<String, String> prof, Cmd cmd, int a, int b, int oa, int ob) {
        set(p, WAIT, () -> "");
        boolean ok = false, back = false;
        try {
            ok = sendAndCheck(ctx, reader, cmd, a, b);
            for (int k = 0; k < 2 && !back; k++) {
                EnergyState current = reader.readNow();
                if (EnergyCommands.expected(current, cmd, oa, ob)) {
                    back = true;
                    break;
                }
                // Do not overwrite a third value chosen externally while testing.
                if (!EnergyCommands.expected(current, cmd, a, b)) throw new Stop(R.string.nrg_c_err_changed);
                back = sendAndCheck(ctx, reader, cmd, oa, ob);
            }
        } catch (Stop e) {
            // Report the last value without restoring through an unsafe or replacement connection.
            EnergyState current = reader.car.readForCommand();
            boolean same = reader.origin.sameSession(current) && EnergyCommands.expected(current, cmd, oa, ob);
            set(p, same ? SKIPPED : FAILED, () -> T.s(same ? e.why : R.string.nrg_dg_d_not_restored));
            if (!same) reader.unrestored = true;
            if (!same) EnergyStore.event(ctx, "WARNING test " + cmd + " interrupted: previous value not confirmed, "
                    + EnergyCommands.value(current, cmd));
            throw e;
        }
        if (ok && back) set(p, OK, () -> T.s(R.string.nrg_dg_d_restored));
        else if (!back) set(p, FAILED, () -> T.s(R.string.nrg_dg_d_not_restored));
        else set(p, FAILED, () -> T.s(R.string.nrg_dg_d_no_answer));
        EnergyProfile.testResult(ctx, prof, cmd, ok && back);
        if (!back) EnergyStore.event(ctx, "WARNING test " + cmd + ": previous value (" + oa + (cmd == Cmd.SCHEDULE_START
                || cmd == Cmd.SCHEDULE_STOP ? ":" + ob : "") + ") NOT set back, " + EnergyCommands.value(reader.readNow(), cmd));
        if (!back) {
            reader.unrestored = true;
            throw new Stop(R.string.nrg_dg_d_not_restored);
        }
    }

    private static boolean sendAndCheck(Context ctx, Trial reader, Cmd cmd, int a, int b) {
        EnergyState before = reader.readNow();
        String err = reader.send(before, cmd, a, b);
        if (err != null) {
            EnergyStore.event(ctx, "test " + cmd + " " + a + ":" + b + " · send failed: " + err);
            return false;
        }
        EnergyState after = waitValue(reader, cmd, a, b);
        boolean ok = EnergyCommands.expected(after, cmd, a, b);
        if (!ok) {
            // sometimes the car answers late: read again and send a second time
            EnergyStore.event(ctx, "test " + cmd + " " + a + (b != 0 ? ":" + b : "") + " · no answer in 7 s ("
                    + EnergyCommands.value(after, cmd) + "), sending it a second time");
            EnergyState retry = reader.readNow();
            if (EnergyCommands.expected(retry, cmd, a, b)) return true;
            if (!EnergyCommands.matchesChoice(before, retry, cmd)) throw new Stop(R.string.nrg_c_err_changed);
            err = reader.send(retry, cmd, a, b);
            if (err == null) {
                after = waitValue(reader, cmd, a, b);
                ok = EnergyCommands.expected(after, cmd, a, b);
            }
        }
        EnergyStore.event(ctx, "test " + cmd + " " + a + (b != 0 ? ":" + b : "") + " · before " + EnergyCommands.value(before, cmd)
                + " · read back " + EnergyCommands.value(after, cmd) + " · " + (ok ? "ok" : "NOT done"));
        return ok;
    }

    /** Read-back for up to 5 s, then once more after another 2 s. */
    private static EnergyState waitValue(Trial reader, Cmd cmd, int a, int b) {
        EnergyState after = reader.readNow();
        for (int k = 0; k < 5; k++) {
            SystemClock.sleep(1000);
            after = reader.readNow();
            if (EnergyCommands.expected(after, cmd, a, b)) return after;
        }
        SystemClock.sleep(2000);
        return reader.readNow();
    }

    // =================================================================================================================
    // checks of the features (from MG4 Energia, Verifiche): ✓ / ✗ / "not available on this car", always in the log
    // =================================================================================================================

    static final String YES = "✓", NO = "✗", NA = "not available on this car";

    /** Profile entry read straight from the settings, without the EnergyProfile lock (called while the log is written). */
    private static String prof(Context c, String key) {
        for (String p : EnergyStore.profile(c).split(";")) {
            int k = p.indexOf('=');
            if (k > 0 && p.substring(0, k).equals(key)) return p.substring(k + 1);
        }
        return "";
    }

    /** Charge limit sent straight from the slider: does the command work on this car, and the last one sent by hand. */
    private static String limitCheck(Context c) {
        String feature = prof(c, EnergyProfile.F_LIMIT), test = prof(c, EnergyProfile.cmdKey(Cmd.LIMIT));
        if (EnergyProfile.MISSING.equals(feature) || EnergyProfile.ABSENT.equals(feature)) return NA + " (limit not readable)";
        EnergyReader r = EnergyReader.peek();
        if (r != null && Boolean.FALSE.equals(r.last().limitSettable)) return NA + " (the battery does not allow it)";
        String manual = EnergyCommands.lastLimit();
        String hand = manual == null ? "" : " · last sent by hand: " + manual;
        if (EnergyProfile.OK.equals(test)) return YES + " direct send, command test passed" + hand;
        if (EnergyProfile.NO.equals(test)) return NO + " command test failed twice: command off" + hand;
        if (!test.isEmpty()) return NO + " command test failed once (to retry)" + hand;
        return "… waiting for the command test" + hand;
    }

    /** X to close and return to the previous app: task permissions; the X is at the top, far from the bottom edge. */
    private static String closeCheck(Context c) {
        boolean edge = EnergyView.H - (EnergyView.X_T + EnergyView.X_S) >= 200;
        if (!edge) return NO + " the X is too close to the bottom edge";
        if (!EnergyReturn.full(c)) return NO + " task permissions missing: plain close only · " + EnergyReturn.last();
        return YES + " X at the top right, bottom edge free, back to the previous app · " + EnergyReturn.last();
    }

    /** DC curve: pack voltage and current (power) and percentage are needed. */
    private static String curveCheck(Context c) {
        String kw = prof(c, EnergyProfile.F_KW), soc = prof(c, EnergyProfile.F_SOC), status = prof(c, EnergyProfile.F_STATUS);
        if (EnergyProfile.MISSING.equals(kw) || EnergyProfile.ABSENT.equals(kw)) return NA + " (pack voltage or current not read)";
        if (EnergyProfile.MISSING.equals(soc)) return NA + " (percentage not read)";
        if (EnergyProfile.MISSING.equals(status)) return NA + " (charging status not read: DC not recognised)";
        if (kw.isEmpty()) return "… waiting for the self-check";
        int live = ChargeLog.livePoints();
        return YES + " voltage, current and percentage read" + (live > 0 ? " · DC in progress: " + live + " points" : "");
    }

    /** Single line for the log. */
    static String checksLine(Context c) {
        return "checks · dc.curve: " + curveCheck(c) + " · statistics: " + ChargeLog.verify()
                + " · limit.direct: " + limitCheck(c) + " · close.x: " + closeCheck(c);
    }
}
