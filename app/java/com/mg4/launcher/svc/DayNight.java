package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 1.0.2: automatic day/night theme, the same for all versions.
 * 1.0.4: the system (uiMode) is no longer a source: the launcher decides the theme and writes it to the system (syncSystem).
 * <p>
 * Upstream 0.4.9: THE SUN DECIDES (in Italy low beams are mandatory by day outside towns, so "lights on = night" went to
 * night with the sun high). The sun is computed offline from the last known position (if missing, time zone and Italy).
 * <ol>
 *   <li>sun above 6°: DAY, even with the lights on; the only exception is a tunnel (light sensor, below);</li>
 *   <li>sun between the horizon and 6° (dawn, dusk): day, but NIGHT with the lights on (night comes earlier);</li>
 *   <li>sun below the horizon: NIGHT.</li>
 * </ol>
 * Tunnel: with the sun high the theme goes to night only if the light sensor reads dark for at least 10 s, and back to day
 * after 10 s of light. The sensor counts only once it has measured daylight on this car (in the logs of 30 cars almost all
 * sensors read 0-1 lux even with the sun high: there a "dark" reading means nothing and is not used).
 * A change is applied only if it stays the same for 60 s and never more than once a minute (except in a tunnel). The
 * manual Day/Night choice in the settings always takes precedence (Theme checks it).
 * <p>
 * Upstream 0.4.8: the theme is decided by the launcher and followed by the system: the SAIC "automatic theme" is set to
 * manual (restored on uninstall), UiModeManager follows too, and if another app changes the system theme it is put back
 * (at most 3 times in 10 minutes).
 */
public final class DayNight {
    public interface Listener {
        void onThemeChange(boolean day);
    }

    private static final long CONFIRM_MS = 60_000, TICK_MS = 20_000, CANDIDATES_EVERY_MS = 10 * 60_000L;
    private static final String K_LAT = "themeLastLat", K_LON = "themeLastLon";
    /** Sun thresholds (degrees): above SUN_HIGH day; below the horizon (refraction included) night. */
    static final double SUN_HIGH = 6, HORIZON = -0.833;
    /** Hysteresis: no more than one change a minute (except tunnels); tunnel: 10 s of dark or light. */
    private static final long MIN_GAP_MS = 60_000, TUNNEL_MS = 10_000;
    /** Light sensor: dark below LUX_DARK, light above LUX_LIGHT; reliable after seeing at least LUX_DAY with the sun high. */
    static final float LUX_DARK = 30, LUX_LIGHT = 100, LUX_DAY = 300;
    private static final String K_LUX_OK = "themeLuxReliable";
    /** Central Italy: reference if there is no position at all. */
    private static final double ITALY_LAT = 42.5, ITALY_LON = 12.5;

    private static DayNight instance;

    private final Context ctx;
    private final SharedPreferences sp;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** Readings (CarService, position) are done on this thread, never on the main thread. */
    private final Handler work;
    private volatile Listener listener;
    private Boolean applied;            // automatic theme applied (true = day)
    private Boolean pending;
    private long pendingSince;
    /** When the last change was applied (one-minute hysteresis). */
    private long appliedAt;
    /** The current decision comes from the tunnel rule (applied after 10 s, not 60). */
    private volatile boolean tunnel;
    private String reason = "—", lastDecision = "";
    private String lastChange = "—", source = "—", detail = "";
    private long candidatesAt;

    private DayNight(Context c) {
        ctx = c.getApplicationContext();
        sp = com.mg4.launcher.ui.Prefs.sp(ctx);
        android.os.HandlerThread t = new android.os.HandlerThread("mg4-theme");
        t.start();
        work = new Handler(t.getLooper());
        tick = new PollLoop(work, () -> evaluate(false), TICK_MS);
        // uiMode change also with the launcher in the background (the activity only hears it in front)
        try {
            ctx.registerComponentCallbacks(new android.content.ComponentCallbacks() {
                @Override
                public void onConfigurationChanged(Configuration cfg) {
                    work.postDelayed(() -> checkDrift("configuration change"), 1500);
                }

                @Override
                public void onLowMemory() {
                }
            });
        } catch (Throwable ignored) {
        }
        // upstream 0.4.8: the SAIC theme (SKIN_THEME_CONFIG) changed by another app does not go through uiMode: listened here
        try {
            ctx.getContentResolver().registerContentObserver(android.provider.Settings.System.getUriFor(SKIN_KEY), false,
                    new android.database.ContentObserver(work) {
                        @Override
                        public void onChange(boolean self) {
                            work.removeCallbacks(skinDrift);
                            work.postDelayed(skinDrift, 1500);
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    private final Runnable skinDrift = () -> checkDrift(SKIN_KEY + " change");

    public static synchronized DayNight get(Context c) {
        if (instance == null) instance = new DayNight(c);
        return instance;
    }

    public void start(Listener l) {
        boolean active = listener != null;
        listener = l;
        if (active) return; // the existing sensor and poll loop now report to the new home
        tick.restart(0);
        work.post(this::startLightSensor);
        // another app (or the SAIC system) may put its theme back a few seconds after ours
        work.postDelayed(() -> checkDrift("check 30 s after start"), 30_000);
        work.postDelayed(() -> checkDrift("check 120 s after start"), 120_000);
        new Thread(this::ensureLocationPermission, "mg4-location").start();
    }

    public void stop() {
        tick.stop();
        work.removeCallbacksAndMessages(null);
        stopLightSensor();
        listener = null;
    }

    private final PollLoop tick;

    /** The system changed uiMode: re-evaluate right away and again after the confirmation time. */
    public void onConfigurationChanged() {
        work.post(() -> evaluate(false));
        work.postDelayed(() -> checkDrift("configuration change"), 1500);
        work.postDelayed(() -> evaluate(false), CONFIRM_MS + 1000);
    }

    /**
     * The headlights became readable (CarService ready) or the source changed: re-read and decide RIGHT AWAY, without
     * the 60 s confirmation; the home is rebuilt if the theme changes.
     */
    public static void redecideNow(String why) {
        DayNight d = instance;
        if (d == null) return;
        d.work.post(() -> d.redecide(why));
    }

    private synchronized void redecide(String why) {
        boolean target;
        try {
            target = compute();
        } catch (Throwable e) {
            Diag.error("theme.state", e.toString());
            return;
        }
        pending = null;
        Diag.put("theme.redecision", why + " · source " + source + " → " + (target ? "day" : "night")
                + (applied != null && applied == target ? " (already)" : ""));
        if (applied != null && applied == target) {
            writeDiag();
            return;
        }
        applyNow(target, "immediate: " + why);
        notifyThemeChange(target);
    }

    private void notifyThemeChange(boolean target) {
        Listener current = listener;
        if (current != null) h.post(() -> {
            if (listener == current) current.onThemeChange(target);
        });
    }

    /** Automatic theme to apply now (on the first call it is computed right away, without waiting). */
    public synchronized boolean isDay() {
        if (applied == null) evaluate(true);
        return applied == null || applied;
    }

    /** Evaluates the sources; with immediate = true applies right away (startup), otherwise after 60 s of confirmation. */
    public synchronized void evaluate(boolean immediate) {
        boolean target;
        try {
            target = compute();
        } catch (Throwable e) {
            Diag.error("theme.state", e.toString());
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (applied == null || immediate && applied != target) {
            applyNow(target, applied == null ? "startup" : "immediate");
            return;
        }
        // a tunnel already has its own 10 s of confirmation (sensor); the rest 60 s and no more than one change a minute
        if (applied == target) {
            pending = null;
        } else if (tunnel) {
            pending = null;
            applyNow(target, "tunnel (light sensor, 10 s)");
            notifyThemeChange(target);
        } else if (pending == null || pending != target) {
            pending = target;
            pendingSince = now;
        } else if (now - pendingSince >= CONFIRM_MS && now - appliedAt >= MIN_GAP_MS) {
            pending = null;
            applyNow(target, "confirmed after 60 s");
            notifyThemeChange(target);
        }
        writeDiag();
        if (now - candidatesAt > CANDIDATES_EVERY_MS || candidatesAt == 0) {
            candidatesAt = now;
            new Thread(this::candidates, "mg4-theme-candidates").start();   // slow readings off the main thread
        }
    }

    // ---- 1.0.3: readings for the Function check -------------------------------------------------

    private volatile double lastSunElevation = Double.NaN;

    /** Source used right now (log text). */
    public String source() {
        return source;
    }

    /** Automatic theme applied: true day, false night, null not decided yet. */
    public Boolean applied() {
        return applied;
    }

    public double sunElevation() {
        return lastSunElevation;
    }

    /** The current decision comes from the light sensor (tunnel). */
    public boolean tunnelNow() {
        return tunnel;
    }

    /** Reason of the current decision (Function check). */
    public String reason() {
        return reason;
    }

    public boolean uiStuck() {
        return sp.getBoolean(K_UI_STUCK, false);
    }

    private void applyNow(boolean day, String how) {
        applied = day;
        appliedAt = SystemClock.elapsedRealtime();
        lastChange = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(new Date()) + " (" + how + ")";
        writeDiag();
        syncSystem("launcher decision (" + how + ")");
    }

    // ---- 0.4.4 (SWI69): the theme is written to the system the way the SAIC EH32 apps do it ----------

    /** System setting of the SAIC EH32 apps (SWI69/SWI131/SWI132): 0 = dark (night), 1 = light (day). */
    public static final String SKIN_KEY = "SKIN_THEME_CONFIG";
    /** Broadcast that makes the SAIC launcher, SystemUI, Clima and the other SAIC apps reload the theme. */
    public static final String SKIN_ACTION = "com.saicmotor.changeSkin";
    /** SAIC "automatic theme" (Settings → General): 1 = the system follows the position lights, 0 = manual, -1 absent. */
    public static final String SKIN_MODE_KEY = "screen_skin_mode";
    private static final String K_SKIN_ABSENT = "themeSkinAbsent", K_SKIN_MODE_BEFORE = "themeSaicModeBefore";

    private volatile String sysTxt = "not written yet";

    /** Manual choice (Day/Night) or, in Automatic, the launcher's decision; null if not decided yet. */
    private Boolean wantedDay() {
        String mode = sp.getString("theme", "auto");
        return com.mg4.launcher.ui.Prefs.THEME_DAY.equals(mode) ? Boolean.TRUE : com.mg4.launcher.ui.Prefs.THEME_NIGHT.equals(mode) ? Boolean.FALSE : applied;
    }

    /**
     * Writes the effective theme to the system (manual Day/Night choice, otherwise the automatic one).
     * On SWI69 R45 the system-wide theme does not go through UiModeManager: the CarAdapterService service
     * (AutoSkinObserver) and Settings (GeneralModel) write Settings.System SKIN_THEME_CONFIG (0 dark, 1 light)
     * and send the com.saicmotor.changeSkin broadcast; the SAIC launcher, SystemUI and the other apps read it back.
     * The same is done here, plus UiModeManager. It is written only when the value differs: on launcher decisions, at
     * startup and when the manual choice changes; never on every tick.
     */
    public void syncSystem(String why) {
        work.post(() -> syncNow(why));
    }

    /** true if SKIN_THEME_CONFIG does not exist on this car: no Settings writes, only broadcast and UiModeManager. */
    public boolean skinAbsent() {
        return sp.getBoolean(K_SKIN_ABSENT, false);
    }

    private int readInt(String key) {
        try {
            return android.provider.Settings.System.getInt(ctx.getContentResolver(), key, -1);
        } catch (Throwable e) {
            return -1;
        }
    }

    private void syncNow(String why) {
        driftWrites.clear();   // new launcher decision → the ping-pong protection starts over
        driftStopped = false;
        String mode = sp.getString("theme", "auto");
        boolean manual = com.mg4.launcher.ui.Prefs.THEME_DAY.equals(mode) || com.mg4.launcher.ui.Prefs.THEME_NIGHT.equals(mode);
        android.content.ContentResolver cr = ctx.getContentResolver();
        String at = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        int skinBefore = readInt(SKIN_KEY), modeBefore = readInt(SKIN_MODE_KEY);
        StringBuilder note = new StringBuilder();
        // a) car without SKIN_THEME_CONFIG (read -1 with screen_skin_mode -1): never write to Settings
        if (!skinAbsent() && skinBefore < 0 && modeBefore < 0) {
            sp.edit().putBoolean(K_SKIN_ABSENT, true).apply();
            Diag.put("theme.systemAbsent", "SKIN_THEME_CONFIG and screen_skin_mode do not exist on this car: only the "
                    + SKIN_ACTION + " broadcast and UiModeManager, no Settings writes");
        }
        // b) upstream 0.4.8: SAIC "automatic theme" on → set to manual (also with Automatic), otherwise the system puts its
        //    own theme back after 3 s. The previous value is remembered and restored on uninstall.
        if (!skinAbsent() && modeBefore == 1) {
            try {
                android.provider.Settings.System.putInt(cr, SKIN_MODE_KEY, 0);
                if (sp.getInt(K_SKIN_MODE_BEFORE, -1) < 0) sp.edit().putInt(K_SKIN_MODE_BEFORE, 1).apply();
                note.append(" · SAIC automatic theme set to manual (was 1): the launcher decides the theme");
            } catch (Throwable e) {
                note.append(" · screen_skin_mode not written (").append(e.getClass().getSimpleName()).append(")");
            }
        }
        int modeNow = readInt(SKIN_MODE_KEY);
        String head = "screen_skin_mode " + modeBefore + (modeNow != modeBefore ? " → " + modeNow : "") + " · " + SKIN_KEY + " " + skinBefore;
        Boolean day = wantedDay();
        if (day == null) return;
        int want = day ? 1 : 0;
        String res;
        if (skinAbsent()) {
            res = "broadcast and UiModeManager only (" + uiMode(day) + ")";
            try {
                ctx.sendBroadcast(new android.content.Intent(SKIN_ACTION));
            } catch (Throwable ignored) {
            }
        } else if (skinBefore == want) {
            res = "already " + (day ? "day" : "night");
        } else {
            try {
                boolean ok = android.provider.Settings.System.putInt(cr, SKIN_KEY, want);
                ctx.sendBroadcast(new android.content.Intent(SKIN_ACTION));
                int after = readInt(SKIN_KEY);
                res = "written " + skinBefore + " → " + want + " with broadcast " + SKIN_ACTION + " · result " + (ok && after == want ? "ok" : "error (system says " + after + ")");
            } catch (IllegalArgumentException e) {
                // SKIN_THEME_CONFIG does not exist on this car: one log line, then never write again
                sp.edit().putBoolean(K_SKIN_ABSENT, true).apply();
                Diag.put("theme.systemAbsent", "writing " + SKIN_KEY + " refused (IllegalArgumentException): from now on broadcast and UiModeManager only");
                ctx.sendBroadcast(new android.content.Intent(SKIN_ACTION));
                res = "not written (no system theme) · " + uiMode(day);
            } catch (Throwable e) {
                res = "error " + e.getClass().getSimpleName();
            }
        }
        if (!skinAbsent()) res += " · " + uiMode(day);   // upstream 0.4.8: UiModeManager too, only if different
        sysTxt = (day ? "day" : "night") + (manual ? " (manual choice)" : " (launcher automatic)") + " · " + res + " · before: "
                + head + note + " · at " + at + " · " + why;
        Diag.put("theme.system", sysTxt);
        if (skinAbsent()) {
            appliedOk = true;
            return;
        }
        // read back 3 s later: if the SAIC service rewrote it, it shows in the log (no repeated rewriting here)
        final int wanted = want;
        work.postDelayed(() -> {
            int v = readInt(SKIN_KEY), m = readInt(SKIN_MODE_KEY);
            appliedOk = v == wanted;
            int ui = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            Diag.put("theme.system", sysTxt + " · after 3 s: " + (v == 1 ? "day" : v == 0 ? "night" : "unreadable")
                    + " (screen_skin_mode " + m + ")" + (appliedOk ? "" : " (DIFFERENT from what was written)") + " · uiMode "
                    + (ui == Configuration.UI_MODE_NIGHT_YES ? "night" : ui == Configuration.UI_MODE_NIGHT_NO ? "day" : "undefined"));
        }, 3000);
    }

    /** The theme in UiModeManager too, only when different (platform signature permission). */
    private String uiMode(boolean day) {
        try {
            android.app.UiModeManager um = (android.app.UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            int m = day ? android.app.UiModeManager.MODE_NIGHT_NO : android.app.UiModeManager.MODE_NIGHT_YES;
            if (um.getNightMode() != m) um.setNightMode(m);
            return "UiModeManager " + (um.getNightMode() == m ? "ok" : "not changed");
        } catch (Throwable e) {
            return "UiModeManager error " + e.getClass().getSimpleName();
        }
    }

    /** On uninstall from the launcher: the SAIC "automatic theme" goes back to what it was before our manual choice. */
    public static void restoreSaicMode(Context c) {
        SharedPreferences p = com.mg4.launcher.ui.Prefs.sp(c);
        int saved = p.getInt(K_SKIN_MODE_BEFORE, -1);
        if (saved < 0 || p.getBoolean(K_SKIN_ABSENT, false)) return;
        try {
            android.provider.Settings.System.putInt(c.getContentResolver(), SKIN_MODE_KEY, saved);
            p.edit().remove(K_SKIN_MODE_BEFORE).commit();
            Diag.put("theme.system", "uninstall: SAIC automatic theme set back to " + saved);
        } catch (Throwable e) {
            Diag.put("theme.system", "uninstall: SAIC automatic theme not restored (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** Theme currently written in the system: true day, false night, null unreadable (Function check). */
    public Boolean systemDay() {
        try {
            int v = android.provider.Settings.System.getInt(ctx.getContentResolver(), SKIN_KEY, -1);
            return v == 1 ? Boolean.TRUE : v == 0 ? Boolean.FALSE : null;
        } catch (Throwable e) {
            return null;
        }
    }

    // ---- system theme changed by another app ----------------------------------------------------
    //
    // If the system is no longer on the theme decided by the launcher, it is rewritten. At most 3 rewrites in 10 minutes:
    // then it stops (another app keeps changing it) until the next launcher decision. Only on the "work" thread.
    private static final int DRIFT_MAX = 3;
    private static final long DRIFT_WINDOW_MS = 10 * 60_000L;
    private final java.util.ArrayDeque<Long> driftWrites = new java.util.ArrayDeque<>();
    private boolean driftStopped;

    private void checkDrift(String when) {
        Boolean day = wantedDay();
        if (day == null || driftStopped) return;
        try {
            android.app.UiModeManager um = (android.app.UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            int wantUi = day ? android.app.UiModeManager.MODE_NIGHT_NO : android.app.UiModeManager.MODE_NIGHT_YES;
            int wantSkin = day ? 1 : 0;
            int nowUi = um.getNightMode();
            int nowSkin = skinAbsent() ? wantSkin : readInt(SKIN_KEY);
            if (nowUi == wantUi && (nowSkin == wantSkin || nowSkin < 0)) return;
            long t = SystemClock.elapsedRealtime();
            while (!driftWrites.isEmpty() && t - driftWrites.peekFirst() > DRIFT_WINDOW_MS) driftWrites.removeFirst();
            String was = nowSkin >= 0 && nowSkin != wantSkin ? (nowSkin == 1 ? "day" : "night") + " (" + SKIN_KEY + ")" : nightName(nowUi);
            if (driftWrites.size() >= DRIFT_MAX) {
                driftStopped = true;
                Diag.put("theme.system", "another app keeps changing it (" + DRIFT_MAX + " rewrites in 10 minutes): "
                        + "stopping until the next launcher decision · the system is now " + was);
                return;
            }
            driftWrites.addLast(t);
            String skinRes = "";
            if (nowSkin >= 0 && nowSkin != wantSkin) {
                android.provider.Settings.System.putInt(ctx.getContentResolver(), SKIN_KEY, wantSkin);
                ctx.sendBroadcast(new android.content.Intent(SKIN_ACTION));
                skinRes = " · " + SKIN_KEY + " " + (readInt(SKIN_KEY) == wantSkin ? "ok" : "error");
            }
            if (um.getNightMode() != wantUi) um.setNightMode(wantUi);
            int after = um.getNightMode();
            String at = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
            sysTxt = "realigned: the system had switched to " + was + " by itself · written " + (day ? "day" : "night")
                    + " at " + at + skinRes + " · UiModeManager " + (after == wantUi ? "ok" : "error (still " + nightName(after) + ")") + " · " + when;
            Diag.put("theme.system", sysTxt);
        } catch (Throwable e) {
            Diag.error("theme.system", "realignment: " + e.getClass().getSimpleName());
        }
    }

    private static String nightName(int m) {
        return m == android.app.UiModeManager.MODE_NIGHT_YES ? "night" : m == android.app.UiModeManager.MODE_NIGHT_NO ? "day"
                : m == android.app.UiModeManager.MODE_NIGHT_AUTO ? "auto" : String.valueOf(m);
    }

    private volatile boolean appliedOk = true;

    /** True if the effective theme of the configuration matches the one written (last check). */
    public boolean systemApplied() {
        return appliedOk;
    }

    /** For the Function check: [wanted theme (true day), system theme read back], null if not decided or unreadable. */
    public Boolean[] systemCheck() {
        // 0.4.4 (SWI69): the system theme is SKIN_THEME_CONFIG (0 dark, 1 light)
        return new Boolean[]{wantedDay(), systemDay()};
    }

    public String systemTxt() {
        return sysTxt;
    }

    // ------------------------------------------------------------------------------------------

    private String uiTxt = "?", mgrTxt = "?", nightPropTxt = "?", lightsTxt = "?", sunTxt = "?";

    private boolean compute() {
        // a) system (log only: since 0.4.4 the launcher decides the theme and writes it to SKIN_THEME_CONFIG)
        int ui = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        int uiNight = ui == Configuration.UI_MODE_NIGHT_YES ? 1 : ui == Configuration.UI_MODE_NIGHT_NO ? 0 : -1;
        uiTxt = uiNight == 1 ? "night" : uiNight == 0 ? "day" : "undefined";
        try {
            android.app.UiModeManager um = (android.app.UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
            mgrTxt = nightName(um.getNightMode());
        } catch (Throwable e) {
            mgrTxt = "?";
        }
        int nightProp = Integer.MIN_VALUE;
        CarProps p = VehicleClient.carProps();
        if (p != null && p.ready()) nightProp = p.getBoolQuiet(CarProps.NIGHT_MODE);
        nightPropTxt = nightProp == 1 ? "night" : nightProp == 0 ? "day" : "absent";
        long wall = System.currentTimeMillis();
        trackUiChanges(uiNight, wall);

        // c) sun (always computed, also needed for the headlights and the diagnostics)
        double[] loc = location();
        Sun sun = sun(loc[0], loc[1], wall);
        lastSunElevation = sun.elevation;
        sunTxt = "sunrise " + sun.rise + " · sunset " + sun.set + " · sun at " + Math.round(sun.elevation) + "° (" + (loc[2] == 1 ? "location"
                : loc[2] == 2 ? "last saved location" : "time zone/Italy") + ")";

        // b) headlights
        int lights = VehicleClient.lights();
        lightsTxt = lights == 1 ? "on" : lights == 0 ? "off" : "unreadable";

        // 1.0.4 (point A): the system uiMode is NO longer a source: we decide it and WRITE it to the system
        // (syncSystem). uiMode, UiModeManager and NIGHT_MODE stay in the log only.
        uiStuckTxt = "";
        Decision d = decide(sun.elevation, lights, luxState(sun.elevation));
        tunnel = d.tunnel;
        reason = d.reason;
        source = "sun " + Math.round(sun.elevation) + "° · headlights " + lightsTxt + " · light sensor " + luxTxt();
        String dec = (d.day ? "day" : "night") + " · " + d.reason;
        if (!dec.equals(lastDecision)) {
            // one line only when the choice or the reason changes, not on every tick
            lastDecision = dec;
            Diag.put("theme.decision", "sun " + String.format(Locale.US, "%.1f", sun.elevation) + "° · headlights " + lightsTxt
                    + " · light sensor " + luxTxt() + " → " + dec);
        }
        return d.day;
    }

    /** Result of the sun rule. */
    static final class Decision {
        final boolean day, tunnel;
        final String reason;

        Decision(boolean day, boolean tunnel, String reason) {
            this.day = day;
            this.tunnel = tunnel;
            this.reason = reason;
        }
    }

    /** Light sensor state for tunnels: 1 dark for at least 10 s, 0 light for at least 10 s, -1 not usable / in between. */
    static final int LUX_NONE = -1, LUX_BRIGHT = 0, LUX_TUNNEL = 1;

    /**
     * The rule (pure). elevation: sun degrees; lights: 1 on, 0 off, -1 unreadable; lux: LUX_TUNNEL / LUX_BRIGHT / LUX_NONE.
     */
    static Decision decide(double elevation, int lights, int lux) {
        if (elevation > SUN_HIGH) {
            if (lux == LUX_TUNNEL) return new Decision(false, true, "tunnel: light sensor dark for 10 s with the sun high");
            // with 10 s of measured light (tunnel exit) day comes back right away, without the 60 s
            if (lux == LUX_BRIGHT) return new Decision(true, true, "sun high, light sensor bright for 10 s");
            return new Decision(true, false, lights == 1 ? "sun high: day even with the headlights on" : "sun high");
        }
        if (elevation < HORIZON) return new Decision(false, false, "sun below the horizon");
        if (lights == 1) return new Decision(false, false, "sun low and headlights on: early night");
        return new Decision(true, false, "sun low, headlights " + (lights == 0 ? "off" : "unreadable"));
    }

    // ---- light sensor for tunnels ------------------------------------------------------------------------------

    private android.hardware.SensorManager luxSm;
    private android.hardware.SensorEventListener luxListener;
    private volatile float lux = Float.NaN;
    /** Start of the current dark / light (elapsedRealtime), 0 = not in that state. Only on the "work" thread. */
    private volatile long darkSince, brightSince;
    private boolean luxPosted;

    private void startLightSensor() {
        if (luxListener != null) return;
        try {
            luxSm = (android.hardware.SensorManager) ctx.getSystemService(Context.SENSOR_SERVICE);
            android.hardware.Sensor light = luxSm == null ? null : luxSm.getDefaultSensor(android.hardware.Sensor.TYPE_LIGHT);
            if (light == null) return;
            luxListener = new android.hardware.SensorEventListener() {
                @Override
                public void onSensorChanged(android.hardware.SensorEvent e) {
                    if (e.values == null || e.values.length == 0) return;
                    onLux(e.values[0]);   // already on the "work" thread (registerListener with its Handler)
                }

                @Override
                public void onAccuracyChanged(android.hardware.Sensor s, int a) {
                }
            };
            // one event per second is enough (SENSOR_DELAY_NORMAL is 200 ms): 1 s in microseconds
            luxSm.registerListener(luxListener, light, 1_000_000, work);
        } catch (Throwable e) {
            luxListener = null;
            Diag.error("theme.decision", "light sensor: " + e.getClass().getSimpleName());
        }
    }

    private void stopLightSensor() {
        try {
            if (luxSm != null && luxListener != null) luxSm.unregisterListener(luxListener);
        } catch (Throwable ignored) {
        }
        luxListener = null;
    }

    /** On the "work" thread. Tracks dark/light times and, after 10 s with the sun high, re-evaluates right away. */
    private void onLux(float v) {
        lux = v;
        long now = SystemClock.elapsedRealtime();
        if (v >= LUX_DAY && lastSunElevation > SUN_HIGH && !sp.getBoolean(K_LUX_OK, false)) {
            sp.edit().putBoolean(K_LUX_OK, true).apply();
            Diag.put("theme.decision", "light sensor reliable: " + Math.round(v) + " lux with the sun at " + Math.round(lastSunElevation)
                    + "° (from now on it counts for tunnels)");
        }
        if (v < LUX_DARK) {
            brightSince = 0;
            if (darkSince == 0) darkSince = now;
        } else if (v >= LUX_LIGHT) {
            darkSince = 0;
            if (brightSince == 0) brightSince = now;
        } else {
            darkSince = 0;
            brightSince = 0;
        }
        // re-evaluation when one of the two states reaches 10 s (once, not on every event)
        long since = darkSince != 0 ? darkSince : brightSince;
        if (since != 0 && now - since >= TUNNEL_MS && !luxPosted && sp.getBoolean(K_LUX_OK, false) && lastSunElevation > SUN_HIGH) {
            luxPosted = true;
            evaluate(false);
        }
        if (since == 0 || now - since < TUNNEL_MS) luxPosted = false;
    }

    private int luxState(double elevation) {
        if (!sp.getBoolean(K_LUX_OK, false) || elevation <= SUN_HIGH) return LUX_NONE;
        long now = SystemClock.elapsedRealtime();
        if (darkSince != 0 && now - darkSince >= TUNNEL_MS) return LUX_TUNNEL;
        if (brightSince != 0 && now - brightSince >= TUNNEL_MS) return LUX_BRIGHT;
        return LUX_NONE;
    }

    private String luxTxt() {
        if (luxListener == null) return "absent";
        float v = lux;
        String n = Float.isNaN(v) ? "reading" : Math.round(v) + " lux";
        return n + (sp.getBoolean(K_LUX_OK, false) ? "" : " (not used: never measured daylight)");
    }

    // ---- uiMode stuck (1.0.3) -------------------------------------------------------------------

    /** Power-on time without uiMode changes beyond which, if it contradicts the sun, uiMode is considered stuck. */
    private static final long UI_STUCK_ON_MS = 12L * 60 * 60 * 1000;
    private static final String K_UI_LAST = "themeUiLast", K_UI_CHANGED_AT = "themeUiChangedAt", K_UI_ON_MS = "themeUiOnMs",
            K_UI_STUCK = "themeUiStuck", K_UI_STUCK_WHY = "themeUiStuckWhy";
    private long onTickAt, onPending, onSavedAt;
    private String uiStuckTxt = "";

    /**
     * Counts power-on time since uiMode last changed (day↔night), also across ignition cycles.
     * Time with the car off does not count: between two ticks at most 3 times the check interval is added.
     */
    private void trackUiChanges(int uiNight, long wall) {
        long now = SystemClock.elapsedRealtime();
        if (onTickAt > 0) onPending += Math.max(0, Math.min(now - onTickAt, 3 * TICK_MS));
        onTickAt = now;
        if (uiNight < 0) return;
        int last = sp.getInt(K_UI_LAST, -1);
        SharedPreferences.Editor e = null;
        if (last != uiNight) {
            e = sp.edit().putInt(K_UI_LAST, uiNight);
            if (last >= 0) {
                // real change: reset the count and uiMode is reliable again
                e.putLong(K_UI_CHANGED_AT, wall).putLong(K_UI_ON_MS, 0).putBoolean(K_UI_STUCK, false).remove(K_UI_STUCK_WHY);
                onPending = 0;
                onSavedAt = now;
            }
        }
        if (onPending > 0 && (now - onSavedAt > 5 * 60_000L || e != null)) {
            if (e == null) e = sp.edit();
            e.putLong(K_UI_ON_MS, sp.getLong(K_UI_ON_MS, 0) + onPending);
            onPending = 0;
            onSavedAt = now;
        }
        if (e != null) e.apply();
    }

    private String uiHistoryTxt() {
        long at = sp.getLong(K_UI_CHANGED_AT, 0);
        long onH = (sp.getLong(K_UI_ON_MS, 0) + onPending) / 3_600_000L;
        return "last uiMode change " + (at == 0 ? "never seen" : new SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new Date(at)))
                + " (" + onH + " h powered on since)";
    }

    private void writeDiag() {
        String mode = sp.getString("theme", "auto");
        String manual = com.mg4.launcher.ui.Prefs.THEME_DAY.equals(mode) ? "manual choice Day (takes precedence) · automatic: " : com.mg4.launcher.ui.Prefs.THEME_NIGHT.equals(mode)
                ? "manual choice Night (takes precedence) · automatic: " : "";
        Diag.put("theme.state", manual + "source " + source + (uiStuckTxt.isEmpty() ? "" : " · " + uiStuckTxt) + " · " + uiHistoryTxt()
                + " · uiMode " + uiTxt + " · UiModeManager " + mgrTxt + " · NIGHT_MODE " + nightPropTxt
                + " · headlights " + lightsTxt + " · " + sunTxt + " · applied " + (applied == null ? "—" : applied ? "day" : "night")
                + (pending != null ? " (confirming: " + (pending ? "day" : "night") + ")" : "") + " · last change " + lastChange);
    }

    // ---- position ----------------------------------------------------------------------------

    private void ensureLocationPermission() {
        for (String perm : new String[]{"android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION"}) {
            if (ctx.checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED) continue;
            try {
                android.content.pm.PackageManager pm = ctx.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, ctx.getPackageName(), perm, android.os.Process.myUserHandle());
            } catch (Throwable ignored) {
            }
        }
    }

    /** Upstream 0.6.1: position kept for the sun-based theme, {lat, lon}, null if none (used rounded, only for the weather). */
    public static double[] savedPosition(Context c) {
        try {
            SharedPreferences p = com.mg4.launcher.ui.Prefs.sp(c);
            if (!p.contains(K_LAT)) return null;
            return new double[]{p.getFloat(K_LAT, 0), p.getFloat(K_LON, 0)};
        } catch (Throwable e) {
            return null;
        }
    }

    /** {lat, lon, type}: type 1 = current position, 2 = last saved, 0 = time zone/Italy. */
    private double[] location() {
        try {
            android.location.LocationManager lm = (android.location.LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            android.location.Location best = null;
            if (lm != null) {
                for (String prov : lm.getProviders(false)) {
                    try {
                        android.location.Location l = lm.getLastKnownLocation(prov);
                        if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (best != null && (best.getLatitude() != 0 || best.getLongitude() != 0)) {
                sp.edit().putFloat(K_LAT, (float) best.getLatitude()).putFloat(K_LON, (float) best.getLongitude()).apply();
                return new double[]{best.getLatitude(), best.getLongitude(), 1};
            }
        } catch (Throwable ignored) {
        }
        if (sp.contains(K_LAT)) return new double[]{sp.getFloat(K_LAT, 0), sp.getFloat(K_LON, 0), 2};
        TimeZone tz = TimeZone.getDefault();
        String id = tz.getID();
        if (id == null || id.equals("Europe/Rome") || id.equals("GMT") || id.equals("UTC")) return new double[]{ITALY_LAT, ITALY_LON, 0};
        // longitude from the time zone (15° per hour), latitude of Italy
        double lon = tz.getRawOffset() / 3_600_000.0 * 15.0;
        return new double[]{ITALY_LAT, lon, 0};
    }

    // ---- sun (simplified NOAA formulas, accurate to a few minutes) ----------------------------

    static final class Sun {
        double elevation;
        String rise = "—", set = "—";
    }

    /** Height of the sun now, in degrees; NaN while the clock is not set (power-on before the first sync). */
    static double elevationNow(Context c) {
        long wall = System.currentTimeMillis();
        if (wall < 1_767_225_600_000L) return Double.NaN;   // 2026-01-01
        double[] at = get(c).location();
        return sun(at[0], at[1], wall).elevation;
    }

    static Sun sun(double lat, double lon, long wallMs) {
        Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        u.setTimeInMillis(wallMs);
        int doy = u.get(Calendar.DAY_OF_YEAR);
        double hour = u.get(Calendar.HOUR_OF_DAY) + u.get(Calendar.MINUTE) / 60.0 + u.get(Calendar.SECOND) / 3600.0;
        double g = 2 * Math.PI / 365.0 * (doy - 1 + (hour - 12) / 24.0);
        double eq = 229.18 * (0.000075 + 0.001868 * Math.cos(g) - 0.032077 * Math.sin(g) - 0.014615 * Math.cos(2 * g) - 0.040849 * Math.sin(2 * g));
        double decl = 0.006918 - 0.399912 * Math.cos(g) + 0.070257 * Math.sin(g) - 0.006758 * Math.cos(2 * g) + 0.000907 * Math.sin(2 * g)
                - 0.002697 * Math.cos(3 * g) + 0.00148 * Math.sin(3 * g);
        double tst = hour * 60 + eq + 4 * lon;
        double ha = Math.toRadians(tst / 4.0 - 180);
        double la = Math.toRadians(lat);
        double cosZ = Math.sin(la) * Math.sin(decl) + Math.cos(la) * Math.cos(decl) * Math.cos(ha);
        Sun s = new Sun();
        s.elevation = 90 - Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cosZ))));
        double c = Math.cos(Math.toRadians(90.833)) / (Math.cos(la) * Math.cos(decl)) - Math.tan(la) * Math.tan(decl);
        if (c >= -1 && c <= 1) {
            double ha0 = Math.toDegrees(Math.acos(c));
            s.rise = localTime(u, 720 - 4 * (lon + ha0) - eq);
            s.set = localTime(u, 720 - 4 * (lon - ha0) - eq);
        }
        return s;
    }

    private static String localTime(Calendar utcDay, double minutesUtc) {
        Calendar c = (Calendar) utcDay.clone();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long ms = c.getTimeInMillis() + Math.round(minutesUtc * 60_000);
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(ms));
    }

    // ---- tema.candidati: all day/night signals that can be read ----------------------------------

    private void candidates() {
        StringBuilder sb = new StringBuilder();
        CarProps p = VehicleClient.carProps();
        if (p != null && p.ready()) {
            sb.append("NIGHT_MODE ").append(val(p.getBoolQuiet(CarProps.NIGHT_MODE)));
            sb.append(" · HEADLIGHTS_STATE ").append(val(p.getIntSafe(CarProps.HEADLIGHTS_STATE)));
            sb.append(" · HEADLIGHTS_SWITCH ").append(val(p.getIntSafe(CarProps.HEADLIGHTS_SWITCH)));
            sb.append(" · DISPLAY_BRIGHTNESS ").append(val(p.getIntSafe(CarProps.DISPLAY_BRIGHTNESS)));
        } else {
            sb.append("CarService not ready");
        }
        sb.append(" · headlights (service) ").append(VehicleClient.lightsDescription());
        // light sensor (read continuously for tunnels)
        sb.append(" · light sensor ").append(luxTxt());
        // system settings related to day/night or brightness
        sb.append(" · settings ").append(settingsMatching());
        try {
            sb.append(" · ui_night_mode ").append(android.provider.Settings.Secure.getString(ctx.getContentResolver(), "ui_night_mode"));
        } catch (Throwable ignored) {
        }
        sb.append(" · broadcast: configuration change (uiMode) listened to by the activity");
        Diag.put("theme.candidates", sb.toString());
    }

    private static String val(int v) {
        return v == Integer.MIN_VALUE ? "absent" : String.valueOf(v);
    }

    private String settingsMatching() {
        StringBuilder sb = new StringBuilder();
        for (String table : new String[]{"system", "secure", "global"}) {
            android.database.Cursor c = null;
            try {
                c = ctx.getContentResolver().query(android.net.Uri.parse("content://settings/" + table), new String[]{"name", "value"}, null, null, null);
                if (c == null) continue;
                while (c.moveToNext()) {
                    String n = c.getString(0);
                    if (n == null) continue;
                    String l = n.toLowerCase(Locale.ROOT);
                    if (l.contains("night") || l.contains("day_") || l.contains("dark") || l.contains("brightness") || l.contains("daynight")
                            || l.contains("theme") || l.contains("lamp") || l.contains("headlight")) {
                        if (sb.length() > 0) sb.append(", ");
                        sb.append(table).append('/').append(n).append('=').append(c.getString(1));
                        if (sb.length() > 900) return sb.append("…").toString();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        return sb.length() == 0 ? "none" : sb.toString();
    }
}
