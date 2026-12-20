package com.mg4.launcher.energy;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.widget.FrameLayout;

import com.mg4.launcher.R;
import com.mg4.launcher.energy.EnergyCar.Cmd;
import com.mg4.launcher.svc.ChargePack;
import com.mg4.launcher.ui.ChargeAnimView;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.Theme;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Built-in energy screen (1920×720, from MG4 Energia, EnergiaView): side rail with the tabs Charging, Schedule,
 * Consumption, V2L, Statistics, Settings. Drawn by hand on a Canvas; touches go through "zones" registered while
 * drawing. Every command: state check, send with re-check and read-back ({@link EnergyCommands}); start and stop of
 * charging and V2L also ask for a confirmation. Theme, language and car colour come from the launcher settings.
 */
final class EnergyView extends FrameLayout {
    interface Host {
        void openOriginal();

        /** Closes and goes back to the previous app. */
        void close(String how);
    }

    static final int W = 1920, H = 720;
    private static final float CL = 252, CR = 1896, CT = 24, CB = 696;
    static final int TAB_CHARGE = 0, TAB_SCHEDULE = 1, TAB_CONSUMPTION = 2, TAB_V2L = 3, TAB_STATS = 4, TAB_SETTINGS = 5;
    private static final String[] ICONS = {"bolt", "clock", "chart", "plug", "bars", "gear"};
    private static final int[] TAB_NAMES = {R.string.nrg_tab_charge, R.string.nrg_tab_schedule, R.string.nrg_tab_consumption,
            R.string.nrg_tab_v2l, R.string.nrg_tab_stats, R.string.nrg_tab_settings};
    /** Above about 1.4 kW current really flows (as the launcher home): the animation shows the green flow. */
    private static final float FLOW_MIN_KW = 1.4f;

    // touchable zones
    private static final int Z_TAB = 1, Z_LIMIT = 2, Z_CURRENT = 3, Z_CHARGE = 4, Z_SCHED = 5, Z_START_T = 6, Z_STOP_T = 7,
            Z_CONTINUE = 8, Z_HEAT = 10, Z_SINCE = 11, Z_V2L = 12, Z_V2L_LIMIT = 13, Z_REPLACE = 15,
            Z_ORIGINAL = 19, Z_CHECK = 20,
            Z_DLG_OK = 30, Z_DLG_CANCEL = 31, Z_T_UP_H = 32, Z_T_DN_H = 33, Z_T_UP_M = 34, Z_T_DN_M = 35, Z_BLOCK = 36,
            Z_DIAG_TEST = 40, Z_DIAG_CLOSE = 41, Z_SEC = 42, Z_SET_CLOSE = 43, Z_AUTOTEST = 44,
            Z_AT_CANCEL = 46, Z_AT_NOW = 47, Z_CLOSE = 48,
            Z_ST_MODE = 49, Z_ST_PAGE = 50, Z_ST_CURVE = 51, Z_CURVE_CLOSE = 52, Z_ST_EXPORT = 53, Z_ST_CLEAR = 54;

    private static final class Zone {
        final RectF r;
        final int id, arg;
        final float min, max, lo, hi;   // for the sliders: pixels and values

        Zone(float l, float t, float rt, float b, int id, int arg) {
            this(l, t, rt, b, id, arg, 0, 0, 0, 0);
        }

        Zone(float l, float t, float rt, float b, int id, int arg, float lo, float hi, float min, float max) {
            r = new RectF(l, t, rt, b);
            this.id = id;
            this.arg = arg;
            this.lo = lo;
            this.hi = hi;
            this.min = min;
            this.max = max;
        }
    }

    private final Context ctx;
    private final Host host;
    private final Prefs prefs;
    private EnergyUi ui;
    private EnergyState st = new EnergyState();
    private int tab = TAB_CHARGE;
    private final List<Zone> zones = new ArrayList<>();
    private float scale = 1, offX, offY;
    final ChargeAnimView anim;
    private Bitmap still;
    private String stillKey = "";
    private int stillEdge;

    // confirmation dialog
    private String dlgTitle;
    private String dlgText;
    private Runnable dlgOk;
    private Runnable dlgNo;
    private String dlgNoLabel, dlgYesLabel;
    private static final int SCHEDULE_CONFIRM = 3;
    /** 0 normal, 2 red (Delete), 3 schedule confirmation. */
    private int dlgStyle;
    private boolean dlgTall;
    // time editor (0 = closed, 1 = start, 2 = end)
    private int timeEdit, editH, editM, firstTime;
    private EnergyState editOrigin, testOrigin;
    // message
    private String banner;
    private long bannerUntil;
    /** Small notice at the top (result of a command) instead of the band at the bottom. */
    private boolean bannerTop;
    /** Command being sent and value chosen, shown on the control until the car answers. */
    private Cmd pendCmd;
    private int pendA;
    // dragged slider
    private Zone drag;
    private int dragValue = -1;
    private Zone down;
    private boolean sinceStart = true;
    // statistics (days or weeks, page of the list) and curve of a saved DC charge
    private boolean statsWeeks;
    private int statsPage;
    private ChargeLog.Session curveOf;
    private float[][] curveData;
    private boolean curveLoading;
    private final List<ChargeLog.Session> shown = new ArrayList<>();
    static final int DAYS = 14, WEEKS = 12, ROWS = 4;
    // self-check window (0 = self-check, 1 = command test)
    private boolean diagOpen;
    private int diagView;
    // settings: chosen section and tab the X goes back to
    private int setSec, lastTab = TAB_CHARGE;
    // automatic command test: end of the countdown (0 = none)
    private long autoTestAt;

    EnergyView(Context c, Host host) {
        super(c);
        ctx = c;
        this.host = host;
        prefs = new Prefs(c);
        setWillNotDraw(false);
        anim = new ChargeAnimView(c);
        anim.setFitRight(true);
        addView(anim);
        EnergyUi.res = c.getApplicationContext();
        ui = new EnergyUi(Theme.resolve(c, prefs));
    }

    /** Opens the self-check window (first opening or from the settings). */
    void openDiag() {
        diagOpen = true;
        diagView = 0;
        invalidate();
    }

    /** Back: first the dialog, then the self-check window. True if something was closed. */
    boolean closeOverlay() {
        if (curveOf != null && dlgTitle == null && timeEdit == 0 && !diagOpen) {
            curveOf = null;
            curveData = null;
            invalidate();
            return true;
        }
        if (dlgTitle != null || timeEdit != 0) {
            Runnable no = dlgNo;
            closeDialog();
            timeEdit = 0;
            if (no != null) no.run();
            invalidate();
            return true;
        }
        if (diagOpen) {
            if (autoTestAt != 0) {   // back during the countdown = cancel the automatic test
                autoTestAt = 0;
                EnergyStore.setAutoTestDone(ctx, EnergyCheck.installKey(ctx));
            }
            diagOpen = false;
            invalidate();
            return true;
        }
        if (tab == TAB_SETTINGS) {   // as the X of the settings
            tab = lastTab == TAB_SETTINGS ? TAB_CHARGE : lastTab;
            updateAnim();
            invalidate();
            return true;
        }
        return false;
    }

    void setTab(int t) {
        if (t >= TAB_CHARGE && t <= TAB_SETTINGS) tab = t;
        updateAnim();
        requestLayout();
        invalidate();
    }

    /** Launcher theme (Day/Night setting or automatic): checked at every reading. */
    void checkTheme() {
        Theme t = Theme.resolve(ctx, prefs);
        if (ui.day != t.day) {
            ui = new EnergyUi(t);
            stillKey = "";
            updateAnim();
            invalidate();
        }
    }

    void onState(EnergyState s) {
        st = s;
        if (tab == TAB_V2L && !v2lTab()) tab = TAB_CHARGE;
        checkTheme();
        maybeAutoTest();
        updateAnim();
        invalidate();
    }

    // ---- automatic command test ---------------------------------------------------------------------------------------
    // Once per launcher installation, after the self-check passed, with the screen open: car on, stopped in P and
    // unplugged. First a 5-second countdown with "Cancel" (and the test window in front), then the test: every value
    // is set back (EnergyCheck.test). It is turned off in the settings (Checks).

    private static final long AUTOTEST_WAIT_MS = 5000;

    private boolean autoTestReady() {
        return EnergyStore.autoTest(ctx) && EnergyGuard.verified(ctx) && !EnergyCheck.busy() && !EnergyCommands.busy()
                && dlgTitle == null && timeEdit == 0 && EnergyCommands.checkTest(st) == 0
                && (autoTestAt == 0 || testOrigin.sameSession(st))
                && EnergyCheck.installKey(ctx).equals(EnergyStore.diagDone(ctx))
                && !EnergyCheck.installKey(ctx).equals(EnergyStore.autoTestDone(ctx));
    }

    private void maybeAutoTest() {
        if (autoTestAt != 0) {
            if (!autoTestReady()) {   // the car moved, the cable arrived...: retried at the next chance
                autoTestAt = 0;
                EnergyStore.event(ctx, "automatic command test postponed (conditions changed)");
                invalidate();
            }
            return;
        }
        if (!autoTestReady()) return;
        testOrigin = st;
        autoTestAt = SystemClock.uptimeMillis() + AUTOTEST_WAIT_MS;
        diagOpen = true;
        diagView = 1;
        EnergyStore.event(ctx, "automatic command test in 5 seconds");
        EnergyCheck.clearTest();
        post(autoTestTick);
    }

    private final Runnable autoTestTick = new Runnable() {
        @Override
        public void run() {
            if (autoTestAt == 0) return;
            if (SystemClock.uptimeMillis() >= autoTestAt) startAutoTest();
            else {
                invalidate();
                postDelayed(this, 250);
            }
        }
    };

    private void startAutoTest() {
        boolean ok = autoTestAt != 0 && autoTestReady();
        autoTestAt = 0;
        if (!ok) {
            invalidate();
            return;
        }
        EnergyStore.setAutoTestDone(ctx, EnergyCheck.installKey(ctx));
        diagOpen = true;
        diagView = 1;
        EnergyCheck.test(ctx, testOrigin);
        invalidate();
    }

    // ---- charging animation (the launcher's, with its car colour and switch) -------------------------------------------

    private String color() {
        return Prefs.CAR_COLORS[prefs.carColorIndex()];
    }

    private String shownColor;

    /** The car colour may have changed in the launcher settings: get the pack and redraw. */
    void checkColor() {
        String c = color();
        if (c.equals(shownColor)) return;
        shownColor = c;
        if (prefs.chargeAnim()) ChargePack.ensure(ctx, c, false);
        stillKey = "";
        updateAnim();
        invalidate();
    }

    /** Animation only in the Charging tab, with the pack ready and the car stopped. */
    void updateAnim() {
        String color = color();
        ChargeAnimView.Source src = (d, ph) -> ChargePack.clip(ctx, color, d, ph);
        String why = "";
        if (!prefs.chargeAnim()) why = "off in settings";
        else if (tab != TAB_CHARGE) why = "tab closed";
        else if (dcGraph()) why = "DC curve";
        else if (!ChargePack.complete(ctx, color)) why = "pack not available";
        else if (st.moving()) why = "moving: stopped";
        float kw = st.powerKw();
        boolean flowing = st.charging() && !Float.isNaN(kw) && kw >= FLOW_MIN_KW;
        anim.update(src, ui.day, st.plugged(), st.done(), flowing, why);
    }

    void pauseAnim() {
        autoTestAt = 0;
        removeCallbacks(autoTestTick);
        anim.pause();
    }

    // ---- sizes -------------------------------------------------------------------------------------------------------

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        scale = Math.min(w / (float) W, h / (float) H);
        offX = (w - W * scale) / 2;
        offY = (h - H * scale) / 2;
        // animation in the top panel of the Charging tab
        int al = Math.round(offX + 556 * scale), at = Math.round(offY + 32 * scale);
        int ar = Math.round(offX + 1880 * scale), ab = Math.round(offY + 444 * scale);
        anim.layout(al, at, ar, ab);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        super.onMeasure(wSpec, hSpec);
        float k = scaleFor(MeasureSpec.getSize(wSpec), MeasureSpec.getSize(hSpec));
        anim.measure(MeasureSpec.makeMeasureSpec(Math.round(1324 * k), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.round(412 * k), MeasureSpec.EXACTLY));
    }

    private static float scaleFor(int w, int h) {
        return w <= 0 || h <= 0 ? 1 : Math.min(w / (float) W, h / (float) H);
    }

    // ---- drawing -----------------------------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(ui.bg);
        canvas.save();
        canvas.translate(offX, offY);
        canvas.scale(scale, scale);
        ui.c = canvas;
        zones.clear();
        if (tab != TAB_SETTINGS) rail();   // the settings use the whole screen, as in the launcher
        switch (tab) {
            case TAB_CHARGE: charge(); break;
            case TAB_SCHEDULE: schedule(); break;
            case TAB_CONSUMPTION: consumption(); break;
            case TAB_V2L: v2l(); break;
            case TAB_STATS: stats(); break;
            default: settings(); break;
        }
        canvas.restore();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        canvas.save();
        canvas.translate(offX, offY);
        canvas.scale(scale, scale);
        ui.c = canvas;
        overlays();
        canvas.restore();
    }

    /** V2L tab: hidden if the car has no V2L or the self-check could not read it. */
    private boolean v2lTab() {
        return !Boolean.FALSE.equals(st.v2lPresent) && !EnergyProfile.missing(ctx, EnergyProfile.F_V2L);
    }

    private void rail() {
        ui.panel(24, 24, 228, 696);
        int n = 0, count = v2lTab() ? TAB_NAMES.length : TAB_NAMES.length - 1;
        float step = Math.min(128, 640f / count), box = step - 12;
        for (int i = 0; i < TAB_NAMES.length; i++) {
            if (i == TAB_V2L && !v2lTab()) continue;
            float top = 44 + n * step;
            boolean on = i == tab;
            // as the sections of the launcher settings: icon in a rounded square, chosen = light box
            if (on) {
                ui.rect(36, top, 216, top + box, 22, ui.chip);
                ui.rect(32, top + box / 2 - 28, 36, top + box / 2 + 28, 2, ui.accent);
            }
            float ic = box >= 110 ? 14 : 8;
            ui.rect(100, top + ic, 152, top + ic + 52, 14, on ? ui.accent : ui.chip);
            ui.icon(ICONS[i], 126, top + ic + 26, 30, on ? ui.panel : ui.text);
            String name = T.s(TAB_NAMES[i]);
            float size = 22;
            while (size > 16 && ui.width(name, size, EnergyUi.REG) > 176) size -= 1;
            ui.textC(name, 126, top + box - 16, size, on ? ui.accent : ui.sub, EnergyUi.REG);
            zones.add(new Zone(36, top, 216, top + box, Z_TAB, i));
            n++;
        }
    }

    /** Generic reason why the commands cannot be given now (0 = they can): only the car state. */
    private int blocked() {
        return EnergyCommands.checkCar(st, Cmd.SCHEDULE, 1, 0);
    }

    /** Reason why the self-check turns a command off on this car (0 = none). */
    private int prof(Cmd cmd) {
        if (EnergyProfile.missing(ctx, EnergyProfile.featureOf(cmd))) return R.string.nrg_c_err_not_available;
        if (EnergyProfile.cmdFailed(ctx, cmd)) return R.string.nrg_c_err_test_failed;
        return 0;
    }

    // ---- 1. CHARGING -------------------------------------------------------------------------------------------------

    private void charge() {
        boolean graph = dcGraph();   // in DC the curve takes the place of the car
        boolean animShown = anim.getVisibility() == VISIBLE && anim.getAlpha() > 0.99f;
        Bitmap stillB = prefs.chargeAnim() && !graph ? stillBitmap() : null;
        int edge = stillB != null ? stillEdge : 0;
        // Preserve the clip's edge colour when the car artwork is available.
        if (edge != 0 && !graph) ui.panel(CL, CT, CR, 452, edge);
        else ui.highlight(CL, CT, CR, 452);
        if (!graph && !animShown && stillB == null && !Float.isNaN(st.soc)) {
            // A segmented gauge also works offline, before the animation pack arrives.
            ui.rect(902, 148, 1790, 318, 32, ui.bg);
            ui.rect(1798, 201, 1818, 265, 8, ui.track);
            for (int i = 0; i < 20; i++) {
                float x = 920 + i * 43;
                ui.rect(x, 166, x + 35, 300, 9, ui.track);
                float fraction = Math.min(1, st.soc / 5 - i);
                if (fraction > 0) ui.rect(x, 166, x + 35 * fraction, 300, 9, ui.battery);
            }
        }
        if (graph) liveCurve();
        else if (prefs.chargeAnim() && !animShown) {
            Bitmap b = stillB;
            if (b != null) {
                float k = Math.min(1324f / b.getWidth(), 412f / b.getHeight());
                float bw = b.getWidth() * k, bh = b.getHeight() * k;
                ui.bitmap(b, 1880 - bw, 32 + (412 - bh) / 2, bw, bh);
            } else if (ChargePack.busy()) {
                ui.textR(T.s(R.string.nrg_r_anim_loading), 1860, 420, 22, ui.sub, EnergyUi.REG);
            }
        }
        // percentage
        String soc = Float.isNaN(st.soc) ? "--" : String.valueOf(Math.round(st.soc));
        ui.text(soc, 292, 168, 132, ui.text, EnergyUi.BOLD);
        ui.text("%", 292 + ui.width(soc, 132, EnergyUi.BOLD) + 8, 168, 56, ui.text, EnergyUi.BOLD);
        // status
        String status = statusText(st.status);
        float sw = Math.max(210, ui.width(status, 26, EnergyUi.BOLD) + 48);
        boolean active = st.charging();
        ui.rect(292, 196, 292 + sw, 240, 22, active ? ui.battery : ui.chip);
        ui.textC(status, 292 + sw / 2, 227, 26, active ? ui.panel : ui.text, EnergyUi.BOLD);
        // row 2: power while charging, otherwise range
        float kw = st.powerKw();
        if (active && !Float.isNaN(kw)) {
            ui.text(String.format(T.locale(), "%.1f kW", kw), 292, 312, 52, ui.text, EnergyUi.BOLD);
            ui.text(T.s(R.string.nrg_r_power), 292, 348, 24, ui.sub, EnergyUi.REG);
        } else {
            ui.text(st.range >= 0 ? st.range + " " + unit() : "--", 292, 312, 52, ui.text, EnergyUi.BOLD);
            ui.text(T.s(R.string.nrg_r_range), 292, 348, 24, ui.sub, EnergyUi.REG);
        }
        // row 3: expected end / scheduled / stop reason
        if (active && st.remainMin > 0) {
            Calendar c = Calendar.getInstance();
            c.add(Calendar.MINUTE, st.remainMin);
            String hm = String.format(Locale.ROOT, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
            float w = ui.text(hm, 292, 410, 40, ui.text, EnergyUi.BOLD);
            ui.textFit(T.f(R.string.nrg_r_end, duration(st.remainMin)), 292 + w + 18, 410, 24, 520 - w, ui.sub, EnergyUi.REG);
        } else if (st.status == 9 && st.resStH >= 0) {
            ui.textFit(T.f(R.string.nrg_p_next, hm(st.resStH, st.resStM)), 292, 410, 26, 560, ui.sub, EnergyUi.REG);
        } else if ((st.status == 8 || st.status == 4) && st.stopReason > 0) {
            ui.textFit(reasonText(st.stopReason), 292, 410, 26, 560, ui.warm, EnergyUi.MED);
        } else if (!st.plugged() && !st.discharging()) {
            ui.textFit(T.s(R.string.nrg_r_no_cable), 292, 410, 26, 560, ui.sub, EnergyUi.REG);
        }

        int block = blocked();
        boolean can = block == 0;
        // charge limit
        ui.panel(CL, 476, 1150, CB);
        ui.text(T.s(R.string.nrg_r_limit_title), 284, 524, 30, ui.text, EnergyUi.BOLD);
        int limit = drag != null && drag.id == Z_LIMIT ? dragValue
                : EnergyState.limitPercent(shown(Cmd.LIMIT, st.limitCode));
        String sub = (st.range >= 0 ? st.range + " " + unit() : "--") + " · "
                + (st.rangeAtLimit >= 0 ? T.f(R.string.nrg_r_at_limit, st.rangeAtLimit + " " + unit()) : "");
        ui.textFit(limit > 0 ? sub : T.s(R.string.nrg_r_limit_unknown), 284, 560, 24, 830, ui.sub, EnergyUi.REG);
        int limitWhy = block != 0 ? block : Boolean.FALSE.equals(st.limitSettable) ? R.string.nrg_c_err_limit_battery : prof(Cmd.LIMIT);
        boolean limitOk = limitWhy == 0;
        ui.slider(300, 612, 1100, 40, 100, st.soc, limit, ui.battery, 10, limit + " %", limitOk);
        zones.add(new Zone(276, 560, 1124, 680, Z_LIMIT, limitWhy, 300, 1100, 40, 100));

        // AC current and start/stop
        ui.panel(1174, 476, CR, CB);
        ui.text(T.s(R.string.nrg_r_current_title), 1206, 524, 30, ui.text, EnergyUi.BOLD);
        String[] cur = {"6 A", "8 A", "16 A", T.s(R.string.nrg_r_current_max)};
        for (int i = 0; i < 4; i++) {
            ui.chip(cur[i], 1206 + i * 166, 548, 150, 56, shown(Cmd.CURRENT, st.currentCode) == i + 1, can && prof(Cmd.CURRENT) == 0);
            zones.add(new Zone(1206 + i * 166, 548, 1356 + i * 166, 604, Z_CURRENT, i + 1));
        }
        Transfer action = st.action();
        boolean stop = action == Transfer.STOP && !st.discharging();
        boolean btn = can && prof(Cmd.CHARGE) == 0 && EnergyCommands.checkCar(st, Cmd.CHARGE, stop ? 2 : 1, 0) == 0;
        String label = action == Transfer.UNKNOWN ? T.s(R.string.nrg_st_unknown)
                : action == Transfer.PREPARING ? T.s(R.string.cb_preparing)
                : T.s(stop ? R.string.nrg_r_stop : R.string.nrg_r_start);
        ui.button(label, 1206, 624, 660, 56, true, btn);
        zones.add(new Zone(1206, 624, 1866, 680, Z_CHARGE, stop ? 2 : 1));
    }

    // ---- DC charging curve -------------------------------------------------------------------------------------------

    /** Live DC curve: only in DC and only if the car really gives voltage, current and percentage. */
    private boolean dcGraph() {
        return st.dcCharging() && !Float.isNaN(st.powerKw()) && st.soc >= 0 && st.soc <= 100
                && !EnergyProfile.missing(ctx, EnergyProfile.F_KW);
    }

    private void liveCurve() {
        ui.text(T.s(R.string.nrg_r_dc_curve), 780, 88, 28, ui.text, EnergyUi.BOLD);
        float[][] c = ChargeLog.liveCurve();
        float now = st.powerKw(), max = ChargeLog.liveMax();
        if (!Float.isNaN(now) && (Float.isNaN(max) || now > max)) max = now;
        curveChart(c, 840, 130, 1470, 390, Float.isNaN(max) ? now : max, T.s(R.string.nrg_r_curve_wait));
        sideValue(1530, 170, T.s(R.string.nrg_r_now), now);
        sideValue(1530, 300, T.s(R.string.nrg_r_max), max);
    }

    private void sideValue(float l, float y, String label, float kw) {
        ui.text(label, l, y, 24, ui.sub, EnergyUi.REG);
        ui.text(Float.isNaN(kw) ? "--" : String.format(T.locale(), "%.1f kW", kw), l, y + 62, 52, ui.text, EnergyUi.BOLD);
    }

    /** Power (kW, vertical) against battery percentage (horizontal, 0–100 %): the classic curve. */
    private void curveChart(float[][] c, float gl, float gt, float gr, float gb, float maxKw, String empty) {
        float top = Float.isNaN(maxKw) || maxKw < 20 ? 25 : maxKw * 1.1f;
        float stepKw = top <= 50 ? 10 : top <= 125 ? 25 : 50;
        top = (float) Math.ceil(top / stepKw) * stepKw;
        for (float v = 0; v <= top + 0.1f; v += stepKw) {
            float y = gb - (gb - gt) * v / top;
            ui.line(gl, y, gr, ui.track);
            ui.textR(String.format(T.locale(), "%.0f", v), gl - 12, y + 7, 18, ui.sub, EnergyUi.REG);
        }
        for (int p = 0; p <= 100; p += 20) {
            float x = gl + (gr - gl) * p / 100f;
            ui.textC(p + " %", x, gb + 30, 18, ui.sub, EnergyUi.REG);
        }
        ui.textR("kW", gl - 12, gt - 18, 18, ui.sub, EnergyUi.REG);
        if (c == null || c[0].length < 2) {
            ui.textC(empty, (gl + gr) / 2, (gt + gb) / 2, 22, ui.sub, EnergyUi.REG);
            return;
        }
        int n = c[0].length;
        float[] xs = new float[n], ys = new float[n];
        for (int k = 0; k < n; k++) {
            xs[k] = gl + (gr - gl) * Math.max(0, Math.min(100, c[0][k])) / 100f;
            ys[k] = gb - (gb - gt) * Math.max(0, Math.min(top, c[1][k])) / top;
        }
        ui.polyline(xs, ys, ui.battery, 4);
        ui.circle(xs[n - 1], ys[n - 1], 8, ui.battery);
    }

    private Bitmap stillBitmap() {
        String color = color();
        String key = color + (ui.day ? "d" : "n") + ChargePack.generation;
        if (!key.equals(stillKey)) {
            stillKey = key;
            still = ChargeAnimView.still((d, ph) -> ChargePack.clip(ctx, color, d, ph), ui.day);
            stillEdge = still == null ? 0 : ChargeAnimView.edgeOf(still);
        }
        return still;
    }

    // ---- 2. SCHEDULE -------------------------------------------------------------------------------------------------

    private void schedule() {
        boolean can = blocked() == 0;
        boolean on = st.resCtrl == 1 || st.resCtrl == 3;
        boolean cont = st.resCtrl == 3;
        boolean editable = can && (on || st.scheduleOff()) && prof(Cmd.SCHEDULE) == 0;
        ui.highlight(CL, CT, 1180, CB);
        ui.textFit(T.s(R.string.nrg_p_title), 284, 84, 34, 740, ui.text, EnergyUi.BOLD);
        ui.textFit(T.s(R.string.nrg_p_sub), 284, 122, 24, 740, ui.sub, EnergyUi.REG);
        ui.toggle(1060, 54, on, can && st.resCtrl >= 0 && prof(Cmd.SCHEDULE) == 0);
        zones.add(new Zone(1040, 40, 1164, 116, Z_SCHED, on ? 2 : 1));

        timeBox(284, 160, T.s(R.string.nrg_p_start), hm(st.resStH, st.resStM), editable);
        zones.add(new Zone(284, 160, 664, 356, Z_START_T, 0));
        ui.textC("→", 716, 270, 56, ui.sub, EnergyUi.REG);
        timeBox(776, 160, T.s(R.string.nrg_p_end), cont ? T.s(R.string.nrg_p_until_limit) : hm(st.resSpH, st.resSpM), editable && !cont);
        zones.add(new Zone(776, 160, 1156, 356, Z_STOP_T, 0));

        ui.textFit(T.s(R.string.nrg_p_continue), 284, 410, 28, 740, on ? ui.text : ui.sub, EnergyUi.MED);
        ui.textFit(T.s(R.string.nrg_p_continue_sub), 284, 446, 22, 740, ui.sub, EnergyUi.REG);
        ui.toggle(1060, 394, cont, can && on && prof(Cmd.SCHEDULE) == 0);
        zones.add(new Zone(1040, 380, 1164, 456, Z_CONTINUE, cont ? 1 : 3));

        // chargers: read only (the original app never changes it)
        ui.text(T.s(R.string.nrg_p_piles), 284, 528, 28, on ? ui.text : ui.sub, EnergyUi.MED);
        ui.textFit(st.resPile == 2 ? T.s(R.string.nrg_p_mg) : st.resPile == 1 ? T.s(R.string.nrg_p_all) : "--", 284, 576, 28, 840, ui.sub, EnergyUi.REG);
        if (st.status == 9 && st.resStH >= 0) ui.textFit(T.f(R.string.nrg_p_next, hm(st.resStH, st.resStM)), 284, 664, 22, 860, ui.sub, EnergyUi.REG);

        // smart battery heating
        boolean heatOn = st.heat == 0;   // read: 0 = on
        ui.panel(1204, CT, CR, CB);
        // the box starts below the close X (top right)
        ui.rect(1236, 128, 1864, 360, 24, ui.warmBg);
        ui.icon("heat", 1290, 188, ui.warm);
        ui.wrap(T.s(R.string.nrg_h_title), 1340, 176, 30, 380, 36, ui.text, EnergyUi.BOLD);
        ui.toggle(1748, 160, heatOn, can && st.heat >= 0 && prof(Cmd.HEAT) == 0);
        zones.add(new Zone(1728, 144, 1852, 224, Z_HEAT, heatOn ? 2 : 1));
        ui.wrap(T.s(R.string.nrg_h_desc), 1268, 270, 23, 570, 30, ui.sub, EnergyUi.REG);
        ui.text(T.s(R.string.nrg_h_outside), 1268, 420, 24, ui.sub, EnergyUi.REG);
        ui.text(Float.isNaN(st.outside) ? "--" : String.format(T.locale(), "%.0f °C", st.outside), 1268, 474, 48, ui.text, EnergyUi.BOLD);
        ui.text(T.s(R.string.nrg_h_state), 1560, 420, 24, ui.sub, EnergyUi.REG);
        ui.text(st.heat < 0 ? "--" : T.s(heatOn ? R.string.nrg_h_on : R.string.nrg_h_off), 1560, 474, 48, heatOn ? ui.warm : ui.text, EnergyUi.BOLD);
        ui.wrap(T.s(R.string.nrg_note_commands), 1268, 600, 22, 580, 32, ui.sub, EnergyUi.REG);
    }

    private void timeBox(float l, float tp, String label, String time, boolean enabled) {
        ui.rect(l, tp, l + 380, tp + 196, 24, ui.chip);
        ui.text(label, l + 32, tp + 48, 24, ui.sub, EnergyUi.REG);
        float size = time.length() > 5 ? 44 : 96;
        ui.textFit(time, l + 32, tp + 158, size, 320, enabled ? ui.text : ui.sub, EnergyUi.BOLD);
    }

    // ---- 3. CONSUMPTION ----------------------------------------------------------------------------------------------

    private void consumption() {
        ui.highlight(CL, CT, CR, 300);
        ui.chip(T.s(R.string.nrg_c_since_start), 284, 52, 300, 56, sinceStart, true);
        ui.chip(T.s(R.string.nrg_c_since_charge), 596, 52, 320, 56, !sinceStart, true);
        zones.add(new Zone(284, 52, 584, 108, Z_SINCE, 1));
        zones.add(new Zone(596, 52, 916, 108, Z_SINCE, 0));
        float tot = sinceStart ? st.totStart : st.totCharge;
        float acc = sinceStart ? st.accStart : st.accCharge;
        float regen = sinceStart ? st.regenStart : st.regenCharge;
        float regenKm = sinceStart ? st.regenKmStart : st.regenKmCharge;
        stat(284, T.s(R.string.nrg_c_avg), num(st.perKm), T.s(R.string.nrg_c_unit_per100));
        stat(680, T.s(R.string.nrg_c_total), num(tot), "kWh");
        stat(1060, T.s(R.string.nrg_c_acc), num(acc), "kWh");
        stat(1440, T.s(R.string.nrg_c_regen), num(regen), "kWh" + (Float.isNaN(regenKm) || regenKm <= 0 ? "" : " · +" + Math.round(regenKm) + " " + unit()));

        ui.panel(CL, 324, CR, CB);
        ui.text(T.s(R.string.nrg_c_trend), 284, 372, 30, ui.text, EnergyUi.BOLD);
        ui.textR(T.s(R.string.nrg_c_unit_per100), 1852, 372, 22, ui.sub, EnergyUi.REG);
        float[] v = st.history;
        if (v == null || v.length < 2) {
            ui.textC(T.s(R.string.nrg_c_none), (CL + CR) / 2, 530, 26, ui.sub, EnergyUi.REG);
            return;
        }
        float gl = 300, gr = 1850, gt = 410, gb = 650;
        float mn = Float.MAX_VALUE, mx = 0, sum = 0;
        for (float x : v) {
            mn = Math.min(mn, x);
            mx = Math.max(mx, x);
            sum += x;
        }
        float lo = (float) Math.floor(Math.max(0, mn - 2) / 2) * 2, hi = (float) Math.ceil((mx + 2) / 2) * 2;
        if (hi - lo < 4) hi = lo + 4;
        for (int g = 0; g <= 3; g++) {
            float val = lo + (hi - lo) * g / 3f;
            float yy = gb - (gb - gt) * g / 3f;
            ui.line(gl, yy, gr, ui.track);
            ui.textR(String.format(T.locale(), "%.0f", val), gl - 12, yy + 8, 20, ui.sub, EnergyUi.REG);
        }
        float[] xs = new float[v.length], ys = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            xs[i] = gl + (gr - gl) * i / (v.length - 1);
            ys[i] = gb - (gb - gt) * (v[i] - lo) / (hi - lo);
        }
        ui.polyline(xs, ys, ui.text, 5);
        float avg = sum / v.length;
        float ya = gb - (gb - gt) * (avg - lo) / (hi - lo);
        ui.dashed(gl, ya, gr, ya, ui.battery);
        ui.textR(T.f(R.string.nrg_c_avg_line, String.format(T.locale(), "%.1f", avg)), gr, ya + 34, 22, ui.battery, EnergyUi.BOLD);
        ui.text(T.s(R.string.nrg_c_old), gl - 40, 684, 20, ui.sub, EnergyUi.REG);
        ui.textR(T.s(R.string.nrg_c_new), gr + 14, 684, 20, ui.sub, EnergyUi.REG);
    }

    private void stat(float l, String label, String value, String unit) {
        ui.textFit(label, l, 162, 24, 360, ui.sub, EnergyUi.REG);
        float w = ui.text(value, l, 228, 60, ui.text, EnergyUi.BOLD);
        ui.textFit(unit, l + w + 10, 228, 24, 340 - w, ui.sub, EnergyUi.REG);
    }

    // ---- 5. STATISTICS -----------------------------------------------------------------------------------------------

    private void stats() {
        List<ChargeLog.Session> all = ChargeLog.list(ctx);
        long now = System.currentTimeMillis();
        int n = statsWeeks ? WEEKS : DAYS;
        float[][] b = ChargeLog.buckets(all, statsWeeks, n, now);
        long[] starts = ChargeLog.bucketStarts(statsWeeks, n, now);
        // ---- bars: kWh AC (green) and DC (orange) per day or week
        ui.highlight(CL, CT, CR, 360);
        float lx = 284 + ui.text(T.s(R.string.nrg_t_energy), 284, 82, 30, ui.text, EnergyUi.BOLD) + 40;
        ui.rect(lx, 64, lx + 20, 84, 6, ui.battery);
        ui.text("AC", lx + 30, 82, 20, ui.sub, EnergyUi.REG);
        ui.rect(lx + 86, 64, lx + 106, 84, 6, ui.warm);
        ui.text("DC", lx + 116, 82, 20, ui.sub, EnergyUi.REG);
        ui.chip(T.s(R.string.nrg_t_days), 1336, 44, 200, 56, !statsWeeks, true);
        ui.chip(T.s(R.string.nrg_t_weeks), 1548, 44, 232, 56, statsWeeks, true);
        zones.add(new Zone(1336, 44, 1536, 100, Z_ST_MODE, 0));
        zones.add(new Zone(1548, 44, 1780, 100, Z_ST_MODE, 1));
        float gl = 340, gr = 1860, gt = 140, gb = 290;
        float mx = 0, ac = 0, dc = 0;
        for (int k = 0; k < n; k++) {
            mx = Math.max(mx, b[0][k] + b[1][k]);
            ac += b[0][k];
            dc += b[1][k];
        }
        float top = mx < 10 ? 10 : (float) Math.ceil(mx * 1.1f / 10f) * 10f;
        for (int g = 0; g <= 2; g++) {
            float y = gb - (gb - gt) * g / 2f;
            ui.line(gl, y, gr, ui.track);
            ui.textR(String.format(T.locale(), "%.0f", top * g / 2f), gl - 12, y + 7, 18, ui.sub, EnergyUi.REG);
        }
        ui.textR("kWh", gl - 12, gt - 16, 18, ui.sub, EnergyUi.REG);
        float slot = (gr - gl) / n, bw = Math.min(56, slot * 0.6f);
        java.text.SimpleDateFormat lab = new java.text.SimpleDateFormat(statsWeeks ? "dd/MM" : "d", T.locale());
        for (int k = 0; k < n; k++) {
            float cx = gl + slot * (k + 0.5f);
            float hAc = (gb - gt) * b[0][k] / top, hDc = (gb - gt) * b[1][k] / top;
            if (hAc > 0.5f) ui.rect(cx - bw / 2, gb - hAc, cx + bw / 2, gb, 6, ui.battery);
            if (hDc > 0.5f) ui.rect(cx - bw / 2, gb - hAc - hDc, cx + bw / 2, gb - hAc, 6, ui.warm);
            ui.textC(lab.format(new java.util.Date(starts[k])), cx, gb + 28, 18, k == n - 1 ? ui.text : ui.sub, EnergyUi.REG);
        }
        String per = statsWeeks ? T.f(R.string.nrg_t_period_weeks, WEEKS) : T.f(R.string.nrg_t_period_days, DAYS);
        ui.textFit(T.f(R.string.nrg_t_totals, kwh(ac), kwh(dc), kwh(ac + dc)) + " · " + per, 284, 346, 22, 1560, ui.text, EnergyUi.MED);

        // ---- list of the last charges
        ui.panel(CL, 384, CR, CB);
        ui.text(T.s(R.string.nrg_t_last), 284, 432, 28, ui.text, EnergyUi.BOLD);
        shown.clear();
        if (all == null) {
            ui.textC(T.s(R.string.nrg_t_loading), (CL + CR) / 2, 560, 24, ui.sub, EnergyUi.REG);
            return;
        }
        if (all.isEmpty()) {
            ui.wrap(T.s(R.string.nrg_t_none), 284, 520, 24, 1500, 34, ui.sub, EnergyUi.REG);
            return;
        }
        int pages = (all.size() + ROWS - 1) / ROWS;
        statsPage = Math.max(0, Math.min(statsPage, pages - 1));
        if (pages > 1) {
            ui.textR((statsPage + 1) + " / " + pages, 1700, 432, 22, ui.sub, EnergyUi.REG);
            ui.chip("‹", 1716, 396, 64, 52, false, statsPage > 0);
            ui.chip("›", 1792, 396, 64, 52, false, statsPage < pages - 1);
            zones.add(new Zone(1716, 392, 1780, 452, Z_ST_PAGE, -1));
            zones.add(new Zone(1792, 392, 1856, 452, Z_ST_PAGE, 1));
        }
        java.text.SimpleDateFormat when = new java.text.SimpleDateFormat("dd/MM HH:mm", T.locale());
        for (int i = 0; i < ROWS; i++) {
            int k = statsPage * ROWS + i;
            if (k >= all.size()) break;
            ChargeLog.Session x = all.get(k);
            shown.add(x);
            float y = 452 + i * 60;
            if (i > 0) ui.rect(284, y - 1, 1864, y + 1, 0, ui.bg);
            float base = y + 40;
            ui.text(when.format(new java.util.Date(x.start)), 284, base, 22, ui.sub, EnergyUi.REG);
            ui.rect(470, y + 14, 540, y + 48, 17, x.dc ? ui.warm : ui.battery);
            ui.textC(x.dc ? "DC" : "AC", 505, y + 39, 20, ui.panel, EnergyUi.BOLD);
            ui.text(duration(x.minutes()), 570, base, 22, ui.text, EnergyUi.REG);
            ui.text(kwh(x.kwh) + " kWh", 760, base, 22, ui.text, EnergyUi.MED);
            ui.text(ChargeLog.pct(x.socFrom).replace(" %", "") + " → " + ChargeLog.pct(x.socTo), 960, base, 22, ui.text, EnergyUi.REG);
            ui.text(T.f(R.string.nrg_t_max_kw, String.format(T.locale(), "%.1f", x.maxKw)), 1180, base, 22, ui.sub, EnergyUi.REG);
            if (x.partial) ui.text(T.s(R.string.nrg_t_partial), 1420, base, 22, ui.warm, EnergyUi.REG);
            if (x.dc && x.points >= 2) {
                ui.chip(T.s(R.string.nrg_t_curve_btn), 1700, y + 6, 156, 48, false, true);
                zones.add(new Zone(1700, y, 1856, y + 60, Z_ST_CURVE, i));
            }
        }
    }

    /**
     * Exports the statistics as CSV to the car's Download folder (write permission granted by itself, platform
     * signature); if that fails, to the launcher folder in /sdcard/Android/data. Worker thread. Nothing leaves the car.
     */
    private void exportStats() {
        EnergyReader.get(ctx).work().post(() -> {
            String name = "MG4Launcher-energy-stats-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new java.util.Date()) + ".csv";
            java.io.File dir = null;
            try {
                String perm = "android.permission.WRITE_EXTERNAL_STORAGE";
                if (ctx.checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    android.content.pm.PackageManager pm = ctx.getPackageManager();
                    pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                            .invoke(pm, ctx.getPackageName(), perm, android.os.Process.myUserHandle());
                }
                if (ctx.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
                    if (!dir.isDirectory() && !dir.mkdirs()) dir = null;
                }
            } catch (Throwable ignored) {
                dir = null;
            }
            if (dir == null) dir = ctx.getExternalFilesDir(null);
            int n = dir == null ? -1 : ChargeLog.export(ctx, new java.io.File(dir, name));
            String where = dir == null ? "-" : dir.getAbsolutePath();
            EnergyStore.event(ctx, n >= 0 ? "statistics: exported " + n + " charges to " + where : "statistics: export failed (" + where + ")");
            String msg = n >= 0 ? T.f(R.string.nrg_u_exported, where + "/" + name) : T.s(R.string.nrg_u_export_failed);
            post(() -> showBanner(msg));
        });
    }

    private static String kwh(float v) {
        return String.format(T.locale(), v >= 100 ? "%.0f" : "%.1f", v);
    }

    /** Opens the curve of a saved DC charge (read by the worker thread). */
    private void openCurve(ChargeLog.Session x) {
        curveOf = x;
        curveData = null;
        curveLoading = true;
        EnergyReader.get(ctx).work().post(() -> {
            float[][] d = ChargeLog.readCurve(ctx, x.start);
            post(() -> {
                if (curveOf == x) {
                    curveData = d;
                    curveLoading = false;
                    invalidate();
                }
            });
        });
        invalidate();
    }

    /** Saved curve, over the screen, with an X like the main one. */
    private void savedCurve() {
        ChargeLog.Session x = curveOf;
        ui.panel(140, 60, 1780, 660);
        java.text.SimpleDateFormat when = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", T.locale());
        ui.text(T.s(R.string.nrg_r_dc_curve), 196, 124, 30, ui.text, EnergyUi.BOLD);
        ui.text(when.format(new java.util.Date(x.start)) + " · " + ChargeLog.pct(x.socFrom).replace(" %", "") + " → "
                + ChargeLog.pct(x.socTo) + (x.partial ? " · " + T.s(R.string.nrg_t_partial) : ""), 196, 164, 22, ui.sub, EnergyUi.REG);
        float xl = 1780 - 40 - 72, xt = 84;
        ui.rect(xl, xt, xl + 72, xt + 72, 22, ui.chip);
        ui.iconBox("x", xl + 9, xt + 16, 54, 40, ui.sub);
        zones.add(new Zone(140, 60, 1780, 660, Z_BLOCK, 0));
        zones.add(new Zone(xl, xt, xl + 72, xt + 72, Z_CURVE_CLOSE, 0));
        String empty = T.s(curveLoading ? R.string.nrg_t_loading : R.string.nrg_t_curve_missing);
        curveChart(curveLoading ? null : curveData, 260, 220, 1360, 570, x.maxKw, empty);
        sideValue(1430, 260, T.s(R.string.nrg_r_max), x.maxKw);
        ui.text(T.s(R.string.nrg_t_energy_short), 1430, 390, 24, ui.sub, EnergyUi.REG);
        ui.text(kwh(x.kwh) + " kWh", 1430, 452, 52, ui.text, EnergyUi.BOLD);
        ui.text(T.s(R.string.nrg_t_duration), 1430, 520, 24, ui.sub, EnergyUi.REG);
        ui.text(duration(x.minutes()), 1430, 582, 52, ui.text, EnergyUi.BOLD);
    }

    // ---- 4. V2L ------------------------------------------------------------------------------------------------------

    private void v2l() {
        boolean can = blocked() == 0;
        ui.highlight(CL, CT, 1040, CB);
        String status = st.discharging() ? statusText(st.status) : T.s(R.string.nrg_st_v2l_unplugged);
        float sw = Math.max(290, ui.width(status, 26, EnergyUi.BOLD) + 48);
        boolean active = st.status == 13;
        ui.rect(284, 56, 284 + sw, 100, 22, active ? ui.battery : ui.chip);
        ui.textC(status, 284 + sw / 2, 87, 26, active ? ui.panel : ui.text, EnergyUi.BOLD);
        String soc = Float.isNaN(st.soc) ? "--" : String.valueOf(Math.round(st.soc));
        ui.text(soc, 284, 270, 150, ui.text, EnergyUi.BOLD);
        ui.text("%", 284 + ui.width(soc, 150, EnergyUi.BOLD) + 8, 270, 60, ui.text, EnergyUi.BOLD);
        ui.text(T.s(R.string.nrg_v_battery), 284, 316, 26, ui.sub, EnergyUi.REG);
        ui.text(st.dischMin > 0 ? duration(st.dischMin) : "--", 284, 430, 48, ui.text, EnergyUi.BOLD);
        ui.textFit(T.s(R.string.nrg_v_time), 284, 466, 24, 380, ui.sub, EnergyUi.REG);
        ui.text(st.dischRange > 0 ? st.dischRange + " " + unit() : "--", 680, 430, 48, ui.text, EnergyUi.BOLD);
        ui.textFit(T.s(R.string.nrg_v_range), 680, 466, 24, 340, ui.sub, EnergyUi.REG);
        Transfer action = st.action();
        boolean stop = action == Transfer.STOP && st.discharging();
        boolean btn = can && prof(Cmd.V2L) == 0 && EnergyCommands.checkCar(st, Cmd.V2L, stop ? 2 : 1, 0) == 0;
        String label = action == Transfer.UNKNOWN ? T.s(R.string.nrg_st_unknown)
                : action == Transfer.PREPARING ? T.s(R.string.cb_preparing)
                : action == Transfer.LOW_CHARGE ? T.s(R.string.nrg_c_err_v2l_soc)
                : T.s(stop ? R.string.nrg_v_stop : R.string.nrg_v_start);
        ui.button(label, 284, 584, 724, 72, true, btn);
        zones.add(new Zone(284, 584, 1008, 656, Z_V2L, stop ? 2 : 1));

        ui.panel(1064, CT, CR, CB);
        ui.textFit(T.s(R.string.nrg_v_title), 1096, 84, 30, 680, ui.text, EnergyUi.BOLD);   // room for the X
        ui.textFit(T.s(R.string.nrg_v_sub), 1096, 122, 23, 680, ui.sub, EnergyUi.REG);
        int lim = drag != null && drag.id == Z_V2L_LIMIT ? dragValue : EnergyState.v2xPercent(shown(Cmd.V2L_LIMIT, st.v2xLimitCode));
        int limWhy = can ? prof(Cmd.V2L_LIMIT) : blocked();
        ui.slider(1120, 260, 1840, 20, 80, st.soc, lim, ui.battery, 10, lim + " %", limWhy == 0);
        zones.add(new Zone(1096, 200, 1864, 330, Z_V2L_LIMIT, limWhy, 1120, 1840, 20, 80));
        ui.rect(1096, 380, 1864, 664, 24, ui.chip);
        ui.text(T.s(R.string.nrg_v_how), 1128, 428, 26, ui.text, EnergyUi.BOLD);
        ui.textFit(T.s(R.string.nrg_v_how1), 1128, 476, 23, 710, ui.sub, EnergyUi.REG);
        ui.textFit(T.s(R.string.nrg_v_how2), 1128, 516, 23, 710, ui.sub, EnergyUi.REG);
        ui.textFit(T.s(R.string.nrg_v_how3), 1128, 556, 23, 710, ui.sub, EnergyUi.REG);
        ui.textFit(T.s(R.string.nrg_note_commands), 1128, 620, 22, 710, ui.sub, EnergyUi.REG);
    }

    // ---- 6. SETTINGS (launcher settings model) -----------------------------------------------------------------------
    // Menu on the left with the sections (name + one line); on the right items grouped in boxes, switches on the
    // right, X to close. Theme, language, car colour and animation are the launcher's own settings.

    private static final int SEC_ORIG = 0, SEC_CHECKS = 1, SEC_STATS = 2;
    private static final String[] SEC_ICONS = {"swap", "check", "bars"};
    private static final int[] SEC_NAMES = {R.string.nrg_sec_orig, R.string.nrg_sec_checks, R.string.nrg_g_stats};
    private static final int[] SEC_SUBS = {R.string.nrg_sec_orig_sub, R.string.nrg_sec_checks_sub, R.string.nrg_sec_stats_sub};
    private static final float RL = 505, RR = 1856;   // right column

    private void settings() {
        ui.panel(20, 20, 1900, 700);
        ui.rect(460, 20, 462, 700, 0, ui.track);
        ui.text(T.s(R.string.nrg_set_title), 56, 86, 34, ui.text, EnergyUi.REG);
        for (int i = 0; i < SEC_NAMES.length; i++) {
            float top = 116 + i * 96;
            boolean on = i == setSec;
            if (on) {
                ui.rect(44, top, 436, top + 86, 20, ui.chip);
                ui.rect(40, top + 22, 44, top + 64, 2, ui.text);
            }
            ui.rect(64, top + 17, 116, top + 69, 14, on ? ui.accent : ui.chip);
            ui.icon(SEC_ICONS[i], 90, top + 43, 30, on ? ui.panel : ui.text);
            ui.textFit(T.s(SEC_NAMES[i]), 134, top + 40, 26, 290, ui.text, EnergyUi.REG);
            ui.textFit(T.s(SEC_SUBS[i]), 134, top + 68, 18, 290, ui.sub, EnergyUi.REG);
            zones.add(new Zone(44, top, 436, top + 86, Z_SEC, i));
        }

        ui.text(T.s(SEC_NAMES[setSec]), RL, 100, 38, ui.text, EnergyUi.REG);
        ui.circle(1824, 86, 32, ui.chip);
        ui.icon("close", 1824, 86, 30, ui.text);
        zones.add(new Zone(1784, 46, 1864, 126, Z_SET_CLOSE, 0));
        switch (setSec) {
            case SEC_ORIG: secOriginal(); break;
            case SEC_CHECKS: secChecks(); break;
            default: secStats(); break;
        }
    }

    /** Group header (small capitals) and box of n rows h high; returns the y of the first row. */
    private float group(float y, int title, int rows, float h) {
        ui.text(T.s(title).toUpperCase(T.locale()), RL, y + 22, 19, ui.sub, EnergyUi.MED);
        float top = y + 40;
        ui.rect(RL, top, RR, top + rows * h, 22, ui.chip);
        for (int i = 1; i < rows; i++) ui.rect(RL + 28, top + i * h - 1, RR - 28, top + i * h + 1, 0, ui.bg);
        return top;
    }

    /** Row: title and subtitle on the left (room up to maxW), the caller draws the control on the right. */
    private void line2(float top, float h, String title, String sub, float maxW) {
        boolean two = sub != null && !sub.isEmpty();
        ui.textFit(title, RL + 28, top + (two ? h / 2 - 4 : h / 2 + 9), 26, maxW, ui.text, EnergyUi.REG);
        if (two) ui.textFit(sub, RL + 28, top + h / 2 + 26, 20, maxW, ui.sub, EnergyUi.REG);
    }

    private void toggleRow(float top, float h, String title, String sub, boolean on, int zone, int arg, boolean enabled) {
        line2(top, h, title, sub, 1150);
        ui.toggle(RR - 28 - 88, top + h / 2 - 24, on, enabled);
        zones.add(new Zone(RR - 260, top, RR, top + h, zone, arg));
    }

    /** Button on the right of the row. */
    private void rowButton(float top, float h, String label, int zone, int arg, boolean enabled, boolean danger) {
        float w = Math.max(170, ui.width(label, 24, EnergyUi.REG) + 56);
        ui.choice(label, RR - 28 - w, top + (h - 60) / 2, w, 60, false, enabled, danger);
        zones.add(new Zone(RR - 28 - w, top, RR, top + h, zone, arg));
    }

    private void secOriginal() {
        boolean ver = EnergyGuard.verified(ctx), has = EnergyGuard.hasOriginal(ctx);
        float top = group(130, R.string.nrg_g_orig, 2, 96);
        toggleRow(top, 96, T.s(R.string.nrg_s_replace), ver ? T.f(R.string.nrg_s_replace_ok, EnergyGuard.originalVersion(ctx))
                : T.s(R.string.nrg_s_replace_no), EnergyStore.replace(ctx), Z_REPLACE, 0, true);
        line2(top + 96, 96, T.s(R.string.nrg_s_orig_app), has ? EnergyGuard.originalVersion(ctx) : T.s(R.string.nrg_s_absent), 1100);
        rowButton(top + 96, 96, T.s(R.string.nrg_s_open), Z_ORIGINAL, 0, has, false);
    }

    private void secChecks() {
        boolean busy = EnergyCheck.busy();
        float top = group(122, R.string.nrg_g_checks, 3, 84);
        long at = EnergyStore.diagAt(ctx);
        String when = at == 0 ? T.s(R.string.nrg_dg_never) : T.f(R.string.nrg_dg_last,
                new java.text.SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new java.util.Date(at)))
                + " · " + T.s(EnergyGuard.verified(ctx) ? R.string.nrg_dg_d_verified : R.string.nrg_dg_d_not_verified);
        line2(top, 84, T.s(R.string.nrg_dg_title), when, 1000);
        rowButton(top, 84, T.s(EnergyCheck.running() ? R.string.nrg_dg_running : R.string.nrg_dg_b_rerun), Z_CHECK, 0, !busy, false);
        toggleRow(top + 84, 84, T.s(R.string.nrg_s_autotest), T.s(R.string.nrg_s_autotest_sub), EnergyStore.autoTest(ctx), Z_AUTOTEST, 0, true);
        Map<String, String> pr = EnergyProfile.all(ctx);
        int ok = 0, no = 0;
        for (Map.Entry<String, String> e : pr.entrySet())
            if (e.getKey().startsWith("test.")) {
                if (EnergyProfile.OK.equals(e.getValue())) ok++;
                else if (EnergyProfile.NO.equals(e.getValue()) || EnergyProfile.NO_ONCE.equals(e.getValue())) no++;
            }
        line2(top + 168, 84, T.s(R.string.nrg_dg_group_test), ok + no == 0 ? T.s(R.string.nrg_s_test_never)
                : T.f(R.string.nrg_s_test_result, ok, no), 1000);
        rowButton(top + 168, 84, T.s(R.string.nrg_dg_b_test), Z_DIAG_TEST, 0, !busy, false);

        // result on this car: two columns
        float t2 = group(top + 252 + 14, R.string.nrg_g_result, 5, 40);
        String[] keys = {EnergyProfile.F_STATUS, EnergyProfile.F_SOC, EnergyProfile.F_LIMIT, EnergyProfile.F_CURRENT, EnergyProfile.F_CTRL,
                EnergyProfile.F_SCHED, EnergyProfile.F_HEAT, EnergyProfile.F_V2L, EnergyProfile.F_CONS, EnergyProfile.F_GEAR};
        int[] rowNames = {R.string.nrg_k_status, R.string.nrg_k_soc, R.string.nrg_k_limit, R.string.nrg_k_current, R.string.nrg_k_charge,
                R.string.nrg_k_schedule, R.string.nrg_k_heat, R.string.nrg_k_v2l, R.string.nrg_k_consumption, R.string.nrg_dg_gear};
        Cmd[] cmds = {null, null, Cmd.LIMIT, Cmd.CURRENT, null, Cmd.SCHEDULE_START, Cmd.HEAT, Cmd.V2L_LIMIT, null, null};
        float colW = (RR - RL) / 2;
        for (int i = 0; i < keys.length; i++) {
            float x = RL + (i < 5 ? 0 : colW), y = t2 + (i % 5) * 40 + 28;
            ui.textFit(T.s(rowNames[i]), x + 28, y, 21, colW - 300, ui.text, EnergyUi.REG);
            String v = pr.get(keys[i]);
            String t = cmds[i] == null ? null : pr.get(EnergyProfile.cmdKey(cmds[i]));
            boolean bad = EnergyProfile.MISSING.equals(v) || EnergyProfile.NO.equals(t);
            String val = v == null ? T.s(R.string.nrg_dg_e_unknown) : EnergyProfile.OK.equals(v) ? T.s(R.string.nrg_s_ok)
                    : EnergyProfile.ABSENT.equals(v) ? T.s(R.string.nrg_s_absent) : T.s(R.string.nrg_dg_e_missing);
            if (EnergyProfile.OK.equals(t)) val += " · " + T.s(R.string.nrg_dg_e_tested);
            else if (EnergyProfile.NO.equals(t)) val += " · " + T.s(R.string.nrg_dg_e_failed);
            else if (EnergyProfile.NO_ONCE.equals(t)) val += " · " + T.s(R.string.nrg_dg_e_retry);   // one failure: stays on
            ui.textR(val, x + colW - 28, y, 21, bad ? ui.warm : EnergyProfile.OK.equals(v) ? ui.battery : ui.sub, EnergyUi.MED);
        }
    }

    private void secStats() {
        final float h = 84;
        float ts = group(122, R.string.nrg_g_stats, 1, h);
        List<ChargeLog.Session> l = ChargeLog.list(ctx);
        line2(ts, h, T.f(R.string.nrg_s_stats_row, l == null ? 0 : l.size()), T.s(R.string.nrg_s_stats_sub), 820);
        float wc = Math.max(170, ui.width(T.s(R.string.nrg_s_clear_btn), 24, EnergyUi.REG) + 56);
        float we = Math.max(170, ui.width(T.s(R.string.nrg_s_export_btn), 24, EnergyUi.REG) + 56);
        boolean any = l != null && !l.isEmpty();
        float by = ts + (h - 60) / 2;
        ui.choice(T.s(R.string.nrg_s_clear_btn), RR - 28 - wc, by, wc, 60, false, any, true);
        ui.choice(T.s(R.string.nrg_s_export_btn), RR - 28 - wc - 16 - we, by, we, 60, false, any, false);
        if (any) {
            zones.add(new Zone(RR - 28 - wc, ts, RR, ts + h, Z_ST_CLEAR, 0));
            zones.add(new Zone(RR - 28 - wc - 16 - we, ts, RR - 28 - wc - 8, ts + h, Z_ST_EXPORT, 0));
        }
    }

    // ---- dialogs and messages ----------------------------------------------------------------------------------------

    /**
     * X to close, as on the climate screen (same size, position and palette): 72×72 box in the top right corner, far
     * from the bottom edge. Drawn over the charging animation; in the settings their own X goes back to the tabs.
     */
    static final float X_L = W - 40 - 72, X_T = 40, X_S = 72;

    private void closeButton() {
        ui.rect(X_L, X_T, X_L + X_S, X_T + X_S, 22, ui.chip);
        ui.iconBox("x", X_L + 9, X_T + 16, 54, 40, ui.sub);
        zones.add(new Zone(X_L, X_T, X_L + X_S, X_T + X_S, Z_CLOSE, 0));
    }

    private void overlays() {
        if (tab != TAB_SETTINGS) closeButton();
        if (tab != TAB_STATS) curveOf = null;
        boolean modal = diagOpen || dlgTitle != null || timeEdit != 0 || curveOf != null;
        if (modal) dim();
        if (curveOf != null && !diagOpen) savedCurve();
        if (diagOpen) diagnosis();
        if (timeEdit != 0) {
            timeEditor();
        } else if (dlgTitle != null) {
            if (diagOpen) dim();
            if (dlgTall) {
                ui.panel(470, 110, 1450, 620);
                float y = ui.wrap(dlgTitle, 520, 180, 34, 880, 44, ui.text, EnergyUi.BOLD);
                if (dlgText != null) ui.wrap(dlgText, 520, y + 10, 24, 880, 34, ui.sub, EnergyUi.REG);
            } else {
                card(dlgTitle, dlgText);
            }
            float by = dlgTall ? 516 : 420;
            String no = dlgNoLabel != null ? dlgNoLabel : T.s(R.string.nrg_d_cancel), yes = dlgYesLabel != null ? dlgYesLabel : T.s(R.string.nrg_d_confirm);
            ui.button(no, 560, by, 380, 72, false, true);
            if (dlgStyle == 2) ui.dangerButton(yes, 980, by, 380, 72);
            else ui.button(yes, 980, by, 380, 72, true, true);
            zones.add(new Zone(560, by, 940, by + 72, Z_DLG_CANCEL, 0));
            zones.add(new Zone(980, by, 1360, by + 72, Z_DLG_OK, 0));
        }
        if (banner != null && SystemClock.uptimeMillis() < bannerUntil) {
            if (bannerTop) {   // small notice at the top, like a popup
                float bw = Math.min(1100, ui.width(banner, 24, EnergyUi.MED) + 64);
                ui.rect((W - bw) / 2, 28, (W + bw) / 2, 84, 28, ui.text);
                ui.textC(banner, W / 2f, 65, 24, ui.panel, EnergyUi.MED);
            } else {
                float bw = Math.min(1500, ui.width(banner, 26, EnergyUi.MED) + 80);
                ui.rect((W - bw) / 2, 612, (W + bw) / 2, 680, 34, ui.text);
                ui.textC(banner, W / 2f, 655, 26, ui.panel, EnergyUi.MED);
            }
        } else {
            banner = null;
        }
    }

    private void dim() {
        zones.clear();
        ui.rect(0, 0, W, H, 0, ui.overlay);
        zones.add(new Zone(0, 0, W, H, Z_BLOCK, 0));
    }

    /** Self-check window: lines in two columns with the result of each check, then the buttons. */
    private void diagnosis() {
        ui.panel(24, 24, 1896, 696);
        boolean test = diagView == 1;
        ui.text(T.s(test ? R.string.nrg_dg_group_test : R.string.nrg_dg_title), 64, 92, 36, ui.text, EnergyUi.BOLD);
        String sub;
        long left = autoTestAt == 0 ? 0 : Math.max(1, (autoTestAt - SystemClock.uptimeMillis() + 999) / 1000);
        if (test) sub = left > 0 ? T.f(R.string.nrg_at_text, (int) left) : EnergyCheck.testing() ? T.s(R.string.nrg_dg_sub_testing)
                : EnergyCheck.testSummary() != null ? EnergyCheck.testSummary() : "";
        else sub = EnergyCheck.running() || !EnergyCheck.diagDone() ? T.s(R.string.nrg_dg_sub_running)
                : T.s(EnergyCheck.passed() ? R.string.nrg_s_check_passed : R.string.nrg_s_check_failed);
        ui.textFit(sub, 64, 132, 24, 1790, ui.sub, EnergyUi.REG);

        List<EnergyCheck.Step> steps = test ? EnergyCheck.testSteps() : EnergyCheck.diagSteps();
        // lines: group header when it changes, then the checks
        List<Object> lines = new ArrayList<>();
        int g = -1;
        for (EnergyCheck.Step p : steps) {
            if (p.group != g && !test) {
                g = p.group;
                lines.add(g == EnergyCheck.G_SYSTEM ? R.string.nrg_dg_group_system : g == EnergyCheck.G_DATA ? R.string.nrg_dg_group_data
                        : R.string.nrg_dg_group_test);
            }
            lines.add(p);
        }
        int perCol = test ? lines.size() : (lines.size() + 1) / 2;
        int[] txt = {R.string.nrg_dg_e_wait, R.string.nrg_s_ok, R.string.nrg_dg_e_fixed, R.string.nrg_dg_e_missing, R.string.nrg_s_absent,
                R.string.nrg_dg_e_warn, R.string.nrg_dg_e_skipped, R.string.nrg_dg_e_failed};
        for (int i = 0; i < lines.size(); i++) {
            float x = i < perCol ? 64 : 992, y = 190 + (i % Math.max(1, perCol)) * 34;
            Object o = lines.get(i);
            if (o instanceof Integer) {
                ui.text(T.s((Integer) o), x, y, 22, ui.sub, EnergyUi.BOLD);
                continue;
            }
            EnergyCheck.Step p = (EnergyCheck.Step) o;
            ui.textFit(T.s(p.name), x, y, 23, 330, ui.text, EnergyUi.REG);
            ui.textFit(p.detail, x + 344, y, 20, 330, ui.sub, EnergyUi.REG);
            int col = p.result == EnergyCheck.OK || p.result == EnergyCheck.FIXED ? ui.battery
                    : p.result == EnergyCheck.MISSING || p.result == EnergyCheck.FAILED ? ui.warm : ui.sub;
            ui.textR(T.s(txt[p.result]), x + 860, y, 22, col, EnergyUi.BOLD);
        }
        if (test) ui.wrap(T.s(R.string.nrg_dg_q_test_text), 992, 190, 23, 860, 34, ui.sub, EnergyUi.REG);

        boolean busy = EnergyCheck.busy();
        if (left > 0) {   // countdown of the automatic test
            ui.button(T.s(R.string.nrg_d_cancel), 64, 616, 440, 64, false, true);
            zones.add(new Zone(64, 616, 504, 680, Z_AT_CANCEL, 0));
            ui.button(T.s(R.string.nrg_at_now), 1416, 616, 440, 64, true, true);
            zones.add(new Zone(1416, 616, 1856, 680, Z_AT_NOW, 0));
            return;
        }
        if (busy) {
            ui.button(T.s(test ? R.string.nrg_dg_sub_testing : R.string.nrg_dg_running), 64, 616, 900, 64, false, false);
        } else if (!test) {
            ui.button(T.s(R.string.nrg_dg_b_test), 64, 616, 440, 64, false, EnergyCheck.passed());
            zones.add(new Zone(64, 616, 504, 680, Z_DIAG_TEST, 0));
        }
        ui.button(T.s(busy ? R.string.nrg_dg_b_hide : R.string.nrg_dg_b_done), 1416, 616, 440, 64, true, true);
        zones.add(new Zone(1416, 616, 1856, 680, Z_DIAG_CLOSE, 0));
    }

    private void card(String title, String text) {
        ui.panel(520, 200, 1400, 530);
        if (dlgStyle == SCHEDULE_CONFIRM) {
            ui.textFit(title, 560, 264, 32, 800, ui.sub, EnergyUi.MED);
            ui.textC(text, 960, 367, 64, ui.text, EnergyUi.BOLD);
            return;
        }
        float y = ui.wrap(title, 560, 270, 34, 800, 44, ui.text, EnergyUi.BOLD);
        if (text != null) ui.wrap(text, 560, y + 10, 24, 800, 34, ui.sub, EnergyUi.REG);
    }

    private void beginTimeEdit(int which) {
        int why = blocked();
        if (why == 0) why = prof(Cmd.SCHEDULE);
        if (why == 0 && (st.resCtrl < 0 || st.resCtrl > 3)) why = R.string.nrg_c_err_changed;
        if (why != 0) {
            showBanner(T.s(why));
            return;
        }
        editOrigin = st;
        firstTime = -1;
        editTime(which);
    }

    private void editTime(int which) {
        timeEdit = which;
        editH = Math.max(0, which == 1 ? editOrigin.resStH : editOrigin.resSpH);
        editM = Math.max(0, which == 1 ? editOrigin.resStM : editOrigin.resSpM);
        invalidate();
    }

    private void saveTime() {
        int which = timeEdit;
        timeEdit = 0;
        EnergyState origin = editOrigin;
        if (!EnergyCommands.matchesChoice(origin, st, Cmd.SCHEDULE_WINDOW)) {
            topBanner(T.s(R.string.nrg_c_err_changed));
            return;
        }
        if (!origin.scheduleOff()) {
            quiet(which == 1 ? Cmd.SCHEDULE_START : Cmd.SCHEDULE_STOP, editH, editM, origin);
            return;
        }
        // While disabled, keep both edits local until the driver confirms the complete window.
        int selected = editH * 60 + editM;
        if (firstTime < 0) {
            firstTime = selected;
            editTime(3 - which);
            return;
        }
        int start = which == 1 ? selected : firstTime;
        int end = which == 2 ? selected : firstTime;
        int why = EnergyCommands.check(ctx, st, Cmd.SCHEDULE_WINDOW, start, end);
        if (why != 0) {
            topBanner(T.s(why));
            return;
        }
        String hours = hm(start / 60, start % 60) + " – " + hm(end / 60, end % 60);
        dialog(T.s(R.string.nrg_p_title), hours, null, T.s(R.string.btn_activate), SCHEDULE_CONFIRM,
                () -> quiet(Cmd.SCHEDULE_WINDOW, start, end, origin), null);
    }

    private void timeEditor() {
        ui.panel(520, 110, 1400, 610);
        ui.textFit(T.s(timeEdit == 1 ? R.string.nrg_t_start : R.string.nrg_t_end), 560, 170, 32, 800, ui.text, EnergyUi.BOLD);
        float hx = 760, mx = 1160;
        ui.textC(String.format(Locale.ROOT, "%02d", editH), hx, 380, 120, ui.text, EnergyUi.BOLD);
        ui.textC(":", 960, 370, 100, ui.sub, EnergyUi.BOLD);
        ui.textC(String.format(Locale.ROOT, "%02d", editM), mx, 380, 120, ui.text, EnergyUi.BOLD);
        ui.button("+", hx - 90, 200, 180, 64, false, true);
        ui.button("−", hx - 90, 410, 180, 64, false, true);
        ui.button("+", mx - 90, 200, 180, 64, false, true);
        ui.button("−", mx - 90, 410, 180, 64, false, true);
        zones.add(new Zone(hx - 90, 200, hx + 90, 264, Z_T_UP_H, 0));
        zones.add(new Zone(hx - 90, 410, hx + 90, 474, Z_T_DN_H, 0));
        zones.add(new Zone(mx - 90, 200, mx + 90, 264, Z_T_UP_M, 0));
        zones.add(new Zone(mx - 90, 410, mx + 90, 474, Z_T_DN_M, 0));
        ui.button(T.s(R.string.nrg_d_cancel), 560, 510, 380, 72, false, true);
        ui.button(T.s(editOrigin.scheduleOff() ? R.string.nrg_p_next_step : R.string.nrg_d_save), 980, 510, 380, 72, true, true);
        zones.add(new Zone(560, 510, 940, 582, Z_DLG_CANCEL, 0));
        zones.add(new Zone(980, 510, 1360, 582, Z_DLG_OK, 0));
    }

    void showBanner(String text) {
        bannerTop = false;
        banner = text;
        bannerUntil = SystemClock.uptimeMillis() + 4500;
        invalidate();
        postDelayed(this::invalidate, 4600);
    }

    private void confirm(String title, String text, String yes, Runnable ok) {
        dialog(title, text, null, yes, 0, ok, null);
    }

    /** Window with chosen labels and style; no = what to do with the left button or with Back. */
    private void dialog(String title, String text, String noLabel, String yesLabel, int style, Runnable ok, Runnable no) {
        dlgTall = false;
        dlgTitle = title;
        dlgText = text;
        dlgOk = ok;
        dlgNo = no;
        dlgNoLabel = noLabel;
        dlgYesLabel = yesLabel;
        dlgStyle = style;
        invalidate();
    }

    private void closeDialog() {
        dlgTitle = null;
        dlgOk = null;
        dlgNo = null;
        dlgNoLabel = null;
        dlgYesLabel = null;
        dlgStyle = 0;
    }

    /**
     * Sends a command: the state is checked now for an immediate message, then {@link EnergyCommands} checks it again
     * right before sending and reads it back after; the result comes as a small notice at the top. If the car does
     * not accept, the control goes back to the value read.
     */
    private void quiet(Cmd cmd, int a, int b) {
        quiet(cmd, a, b, st);
    }

    private void quiet(Cmd cmd, int a, int b, EnergyState origin) {
        int why = !EnergyCommands.matchesChoice(origin, st, cmd) ? R.string.nrg_c_err_changed
                : EnergyCheck.busy() ? R.string.nrg_dg_busy : EnergyCommands.busy() ? R.string.nrg_d_sending
                : EnergyCommands.check(ctx, st, cmd, a, b);
        if (why != 0) {
            if (cmd == Cmd.LIMIT) EnergyCommands.limitLog(ctx, "before " + EnergyCommands.limitTxt(st.limitCode) + " · chosen "
                    + EnergyCommands.limitTxt(a) + " · not sent: " + T.en(why));
            else EnergyStore.event(ctx, "command " + cmd + " " + a + " · not sent: " + T.en(why));
            topBanner(T.s(why));
            return;
        }
        pendCmd = cmd;
        pendA = a;
        EnergyCar car = EnergyReader.get(ctx).car();
        EnergyCommands.run(ctx, cmd, a, b, origin, () -> car.current(origin), (ok, msg) -> {
            pendCmd = null;
            topBanner(msg);
        });
        invalidate();
    }

    /**
     * Start/stop of charging and V2L: a confirmation first (as the launcher home buttons), with the state checked
     * before showing it.
     */
    private void confirmed(Cmd cmd, int a) {
        int why = EnergyCheck.busy() ? R.string.nrg_dg_busy : EnergyCommands.busy() ? R.string.nrg_d_sending
                : EnergyCommands.check(ctx, st, cmd, a, 0);
        if (why != 0) {
            EnergyStore.event(ctx, "command " + cmd + " " + a + " · not sent: " + T.en(why));
            topBanner(T.s(why));
            return;
        }
        boolean start = a == 1, v2l = cmd == Cmd.V2L;
        int title = v2l ? (start ? R.string.cb_v2l_start_title : R.string.cb_v2l_stop_title)
                : (start ? R.string.cb_charge_start_title : R.string.cb_charge_stop_title);
        int msg = v2l ? (start ? R.string.cb_v2l_start_msg : R.string.cb_v2l_stop_msg)
                : (start ? R.string.cb_charge_start_msg : R.string.cb_charge_stop_msg);
        EnergyState origin = st;
        confirm(T.s(title), T.s(msg), T.s(start ? R.string.cb_start : R.string.cb_stop), () -> quiet(cmd, a, 0, origin));
    }

    /** Value being sent, shown on the control until the car answers; otherwise the one read. */
    private int shown(Cmd cmd, int read) {
        return pendCmd == cmd && EnergyCommands.busy() ? pendA : read;
    }

    /** Small notice at the top, for 3 seconds. */
    private void topBanner(String text) {
        banner = text;
        bannerTop = true;
        bannerUntil = SystemClock.uptimeMillis() + 3000;
        invalidate();
        postDelayed(this::invalidate, 3100);
    }

    // ---- touches -----------------------------------------------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = (e.getX() - offX) / scale, y = (e.getY() - offY) / scale;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = find(x, y);
                if (down != null && (down.id == Z_LIMIT || down.id == Z_V2L_LIMIT)) {
                    if (down.arg != 0) {
                        showBanner(T.s(down.arg));
                        down = null;
                        return true;
                    }
                    drag = down;
                    dragValue = sliderValue(drag, x);
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (drag != null) {
                    int v = sliderValue(drag, x);
                    if (v != dragValue) {
                        dragValue = v;
                        invalidate();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (drag != null) {
                    Zone z = drag;
                    int v = dragValue;
                    drag = null;
                    sliderDone(z, v);
                    invalidate();
                } else {
                    Zone z = find(x, y);
                    if (z != null && down != null && z.id == down.id && z.arg == down.arg) click(z);
                }
                down = null;
                return true;
            case MotionEvent.ACTION_CANCEL:
                drag = null;
                down = null;
                invalidate();
                return true;
        }
        return true;
    }

    private Zone find(float x, float y) {
        for (int i = zones.size() - 1; i >= 0; i--) if (zones.get(i).r.contains(x, y)) return zones.get(i);
        return null;
    }

    private static int sliderValue(Zone z, float x) {
        float f = Math.max(0, Math.min(1, (x - z.lo) / (z.hi - z.lo)));
        float v = z.min + f * (z.max - z.min);
        return Math.round(v / 10f) * 10;
    }

    private void sliderDone(Zone z, int v) {
        if (z.id == Z_LIMIT) {
            int code = EnergyState.limitCode(v);
            if (code > 0 && code != st.limitCode) quiet(Cmd.LIMIT, code, 0);
        } else if (z.id == Z_V2L_LIMIT) {
            int code = EnergyState.v2xCode(v);
            if (code > 0 && code != st.v2xLimitCode) quiet(Cmd.V2L_LIMIT, code, 0);
        }
    }

    private void click(Zone z) {
        switch (z.id) {
            case Z_TAB:
                if (z.arg == TAB_SETTINGS && tab != TAB_SETTINGS) lastTab = tab;
                tab = z.arg;
                updateAnim();
                invalidate();
                break;
            case Z_CURRENT:
                if (z.arg != st.currentCode) quiet(Cmd.CURRENT, z.arg, 0);
                break;
            case Z_CHARGE:
                confirmed(Cmd.CHARGE, z.arg);
                break;
            case Z_SCHED:
                if (st.scheduleOff() && !st.validWindow() && z.arg == 1) {
                    beginTimeEdit(1);
                } else quiet(Cmd.SCHEDULE, z.arg, 0);
                break;
            case Z_CONTINUE:
                if (st.resCtrl == 1 || st.resCtrl == 3) quiet(Cmd.SCHEDULE, z.arg, 0);
                break;
            case Z_START_T:
            case Z_STOP_T:
                if (z.id != Z_STOP_T || st.resCtrl != 3) beginTimeEdit(z.id == Z_START_T ? 1 : 2);
                break;
            case Z_HEAT:
                if (st.heat >= 0) quiet(Cmd.HEAT, z.arg, 0);
                break;
            case Z_SINCE:
                sinceStart = z.arg == 1;
                invalidate();
                break;
            case Z_V2L:
                confirmed(Cmd.V2L, z.arg);
                break;
            case Z_REPLACE:
                EnergyStore.setReplace(ctx, !EnergyStore.replace(ctx));
                EnergyStore.event(ctx, "replacement " + (EnergyStore.replace(ctx) ? "on" : "off") + " from the settings");
                invalidate();
                break;
            case Z_ORIGINAL:
                if (host != null) host.openOriginal();
                break;
            case Z_CHECK:
                if (EnergyCheck.busy()) break;
                openDiag();
                EnergyCheck.run(ctx, "by hand");
                break;
            case Z_DIAG_TEST: {
                if (EnergyCheck.busy()) break;
                EnergyState origin = st;
                int w = EnergyCommands.checkTest(origin);
                if (w != 0) {
                    showBanner(T.s(w));
                    break;
                }
                confirm(T.s(R.string.nrg_dg_q_test), T.s(R.string.nrg_dg_q_test_text), null, () -> {
                    diagOpen = true;
                    diagView = 1;
                    if (origin.sameSession(st) && EnergyCommands.checkTest(st) == 0) EnergyCheck.test(ctx, origin);
                    else topBanner(T.s(R.string.nrg_c_err_changed));
                });
                dlgTall = true;
                break;
            }
            case Z_SEC:
                setSec = z.arg;
                invalidate();
                break;
            case Z_CLOSE:
                if (host != null) host.close("X at the top right");
                break;
            case Z_ST_MODE:
                statsWeeks = z.arg == 1;
                invalidate();
                break;
            case Z_ST_PAGE:
                statsPage += z.arg;
                invalidate();
                break;
            case Z_ST_CURVE:
                if (z.arg >= 0 && z.arg < shown.size()) openCurve(shown.get(z.arg));
                break;
            case Z_CURVE_CLOSE:
                curveOf = null;
                curveData = null;
                invalidate();
                break;
            case Z_ST_EXPORT:
                exportStats();
                break;
            case Z_ST_CLEAR:
                dialog(T.s(R.string.nrg_q_clear), T.s(R.string.nrg_q_clear_sub), null, T.s(R.string.nrg_s_clear_btn), 2,
                        () -> EnergyReader.get(ctx).work().post(() -> {
                            int n = ChargeLog.clear(ctx);
                            EnergyStore.event(ctx, "statistics: deleted from the settings (" + n + " files)");
                            post(() -> showBanner(T.s(R.string.nrg_u_cleared)));
                        }), null);
                break;
            case Z_SET_CLOSE:
                tab = lastTab == TAB_SETTINGS ? TAB_CHARGE : lastTab;
                updateAnim();
                invalidate();
                break;
            case Z_AUTOTEST:
                EnergyStore.setAutoTest(ctx, !EnergyStore.autoTest(ctx));
                EnergyStore.event(ctx, "automatic command test " + (EnergyStore.autoTest(ctx) ? "on" : "off"));
                invalidate();
                break;
            case Z_AT_CANCEL:
                autoTestAt = 0;
                EnergyStore.setAutoTestDone(ctx, EnergyCheck.installKey(ctx));
                EnergyStore.event(ctx, "automatic command test cancelled");
                diagOpen = false;
                invalidate();
                break;
            case Z_AT_NOW:
                startAutoTest();
                break;
            case Z_DIAG_CLOSE:
                if (autoTestAt != 0) {   // closing during the countdown = cancel
                    autoTestAt = 0;
                    EnergyStore.setAutoTestDone(ctx, EnergyCheck.installKey(ctx));
                }
                diagOpen = false;
                invalidate();
                break;
            case Z_DLG_CANCEL: {
                Runnable no = dlgNo;
                closeDialog();
                timeEdit = 0;
                if (no != null) no.run();
                invalidate();
                break;
            }
            case Z_DLG_OK:
                if (timeEdit != 0) {
                    saveTime();
                } else {
                    Runnable r = dlgOk;
                    closeDialog();
                    if (r != null) r.run();
                }
                invalidate();
                break;
            case Z_T_UP_H:
                editH = (editH + 1) % 24;
                invalidate();
                break;
            case Z_T_DN_H:
                editH = (editH + 23) % 24;
                invalidate();
                break;
            case Z_T_UP_M:
                editM = (editM / 5 * 5 + 5) % 60;
                invalidate();
                break;
            case Z_T_DN_M:
                editM = ((editM + 4) / 5 * 5 + 55) % 60;
                invalidate();
                break;
            default:
                break;
        }
    }

    // ---- texts -------------------------------------------------------------------------------------------------------

    private String unit() {
        return st.distUnit == 1 ? "mi" : "km";
    }

    private static String hm(int h, int m) {
        if (h < 0 || h > 23) return "--:--";
        return String.format(Locale.ROOT, "%02d:%02d", h, Math.max(0, Math.min(59, m)));
    }

    static String duration(int min) {
        return min >= 60 ? T.f(R.string.nrg_dur_hm, min / 60, min % 60) : T.f(R.string.nrg_dur_m, min);
    }

    private static String num(float v) {
        return Float.isNaN(v) ? "--" : String.format(T.locale(), "%.1f", v);
    }

    private static final int[] STATUS = {R.string.nrg_st_0, R.string.nrg_st_1, R.string.nrg_st_2, R.string.nrg_st_3, R.string.nrg_st_4,
            R.string.nrg_st_5, R.string.nrg_st_6, R.string.nrg_st_7, R.string.nrg_st_8, R.string.nrg_st_9, R.string.nrg_st_10,
            R.string.nrg_st_11, R.string.nrg_st_12, R.string.nrg_st_13, R.string.nrg_st_14, R.string.nrg_st_15, R.string.nrg_st_16};

    static String statusText(int s) {
        return s >= 0 && s < STATUS.length ? T.s(STATUS[s]) : T.s(R.string.nrg_st_unknown);
    }

    static String reasonText(int r) {
        switch (r) {
            case 1: return T.s(R.string.nrg_reason_1);
            case 2: return T.s(R.string.nrg_reason_2);
            case 3: return T.s(R.string.nrg_reason_3);
            case 4: return T.s(R.string.nrg_reason_4);
            case 9: return T.s(R.string.nrg_reason_9);
            default: return T.f(R.string.nrg_reason_other, r);
        }
    }
}
