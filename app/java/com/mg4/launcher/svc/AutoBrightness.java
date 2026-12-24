package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.SystemClock;

import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.ScreenOffActivity;

import java.util.Locale;

/**
 * Automatic screen brightness, off by default. The light sensor of the SWI69 gives no useful reading, so the light
 * outside is estimated from the height of the sun, the clouds of the weather already fetched for the home and the
 * position lights. A curve turns that light into a brightness; moving the slider corrects the curve around the light of
 * that moment. The idea comes from MG4Dash (Skittle6938); the code and the numbers here are the launcher's own.
 * <p>
 * It works with Android Auto or another app in front (the process owns it, not the home) and without internet (sun and
 * lights only). It never writes while it is off, while the screen is off or when the clock is not set yet. A brightness
 * changed from elsewhere is left alone until the light outside changes.
 */
public final class AutoBrightness {
    private static final String TAG = "brightness.auto";
    private static final String K_ON = "autoBrightness", K_CURVE = "autoBrightnessCurve", K_LIGHTS_OK = "autoBrightnessLightsOffByDay";
    private static final long TICK_MS = 2_000, SUN_MS = 30_000, LIGHTS_OFF_MS = 10_000, OFF_BY_DAY_MS = 60_000, TOUCH_MS = 5_000, STEP_MS = 100;
    private static final long RAMP_MS = 3_000, RAMP_FAST_MS = 1_000;
    /** A smaller change of brightness (percent) or of light is not worth a write. */
    private static final int MIN_CHANGE = 2;
    private static final double SAME_LIGHT = 0.04;

    /** Light at each point of the curve: night, dusk, grey day, full sun. */
    static final double[] LIGHTS = {0, 0.35, 0.65, 1};
    static final int[] DEFAULT_CURVE = {15, 35, 70, 100};
    private static final double[] SUN_DEG = {-6, 0, 6, 15, 30}, SUN_LIGHT = {0, 0.3, 0.55, 0.8, 1};

    private static AutoBrightness instance;

    private final Context app;
    private final SharedPreferences sp;
    private final Handler bg;
    private final Runnable tick = this::tick;
    private Runnable ramp;

    // only on the worker thread
    private double elevation = Double.NaN, light = Double.NaN, heldLight = Double.NaN;
    private long sunAt, lightsSeenAt, offByDaySince, touchedAt = -TOUCH_MS;
    private boolean lightsOn;
    private int lightsRaw = Integer.MIN_VALUE;
    private int goal = -1;

    private AutoBrightness(Context c) {
        app = c.getApplicationContext();
        sp = Prefs.sp(app);
        HandlerThread t = new HandlerThread("mg4-brightness");
        t.start();
        bg = new Handler(t.getLooper());
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context x, Intent i) {
                restart();
            }
        }, f, null, bg);
        bg.post(this::restart);
    }

    /** Once per process. */
    public static synchronized AutoBrightness get(Context c) {
        if (instance == null) instance = new AutoBrightness(c);
        return instance;
    }

    public boolean on() {
        return sp.getBoolean(K_ON, false);
    }

    public void set(boolean on) {
        sp.edit().putBoolean(K_ON, on).apply();
        Diag.put(TAG, on ? "turned on" : "turned off");
        bg.post(this::restart);
    }

    /** The slider moved with the automatic mode on: that is the brightness wanted with the light of now. */
    public void corrected(int percent, boolean done) {
        bg.post(() -> {
            stopRamp();
            touchedAt = SystemClock.elapsedRealtime();
            QuickSystem.setBrightnessPercent(app, percent);
            if (!done || Double.isNaN(light)) return;
            int[] curve = learn(curve(), light, percent);
            sp.edit().putString(K_CURVE, text(curve)).apply();
            heldLight = light;
            goal = percent;
            Diag.put(TAG, String.format(Locale.US, "corrected to %d %% at light %.2f · curve %s", percent, light, text(curve)));
        });
    }

    // ---- worker -------------------------------------------------------------------------------------------------

    private void restart() {
        bg.removeCallbacks(tick);
        stopRamp();
        goal = -1;
        sunAt = 0;
        offByDaySince = 0;
        heldLight = Double.NaN;
        if (on() && screenOn()) tick();
    }

    private boolean screenOn() {
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        return pm == null || pm.isInteractive();
    }

    private void tick() {
        bg.removeCallbacks(tick);
        if (!on()) return;
        bg.postDelayed(tick, TICK_MS);
        try {
            update();
        } catch (Throwable e) {
            Diag.error(TAG, e.toString());
        }
    }

    private void update() {
        long now = SystemClock.elapsedRealtime();
        if (sunAt == 0 || now - sunAt >= SUN_MS) {
            sunAt = now;
            elevation = DayNight.elevationNow(app);
        }
        boolean lightsBefore = lightsOn;
        readLights(now);
        int clouds = Weather.clouds();
        light = light(elevation, clouds, lightsOn);
        // never while the central screen is switched off: a write could light it again
        if (Double.isNaN(light) || now - touchedAt < TOUCH_MS || ScreenOffActivity.active(app)) return;
        if (!Double.isNaN(heldLight) && Math.abs(light - heldLight) < SAME_LIGHT) return;
        heldLight = Double.NaN;
        int target = percent(curve(), light);
        if (goal >= 0 && Math.abs(target - goal) < MIN_CHANGE) return;
        boolean fast = goal < 0 || lightsBefore != lightsOn;
        goal = target;
        Diag.put(TAG, String.format(Locale.US, "%d %% · light %.2f · sun %.0f° · clouds %s · position lights %s", target, light, elevation,
                clouds < 0 ? "unknown" : clouds + " %", lightsOn ? "on" : sp.getBoolean(K_LIGHTS_OK, false) ? "off" : "not used yet"));
        ramp(target, fast ? RAMP_FAST_MS : RAMP_MS);
    }

    /**
     * Position lights (3 = on). With the headlights on automatic they may be on all day, so they count only on a car that
     * has shown them off for a whole minute with the sun up; a passing 0 at power-on proves nothing. On at once (tunnel),
     * off after a few seconds.
     */
    private void readLights(long now) {
        CarProps p = VehicleClient.carProps();
        int v = p != null && p.ready() ? p.getIntQuiet(CarProps.VEH_SIDE_LGHT) : Integer.MIN_VALUE;
        boolean trusted = sp.getBoolean(K_LIGHTS_OK, false);
        if (v != lightsRaw) {
            lightsRaw = v;
            Diag.put(TAG + ".lights", "position lights " + (v < 0 ? "not read" : v) + String.format(Locale.US, " · sun %.0f°", elevation)
                    + (trusted ? "" : " · not used yet"));
        }
        if (!trusted) {
            if (!offByDay(v, elevation)) offByDaySince = 0;
            else if (offByDaySince == 0) offByDaySince = now;
            else if (now - offByDaySince >= OFF_BY_DAY_MS) sp.edit().putBoolean(K_LIGHTS_OK, trusted = true).apply();
        }
        if (v == 3 && trusted) {
            lightsOn = true;
            lightsSeenAt = now;
        } else if (now - lightsSeenAt >= LIGHTS_OFF_MS) lightsOn = false;
    }

    private void stopRamp() {
        if (ramp != null) bg.removeCallbacks(ramp);
        ramp = null;
    }

    private void ramp(int to, long duration) {
        stopRamp();
        int read = QuickSystem.brightnessPercent(app), from = read < 0 ? to : read;
        long start = SystemClock.elapsedRealtime();
        ramp = new Runnable() {
            private int written = -1;

            @Override
            public void run() {
                int now = step(from, to, SystemClock.elapsedRealtime() - start, duration);
                if (now != written) QuickSystem.setBrightnessPercent(app, written = now);
                if (now != to) bg.postDelayed(this, STEP_MS);
            }
        };
        ramp.run();
    }

    private int[] curve() {
        return parse(sp.getString(K_CURVE, null));
    }

    // ---- pure rules ---------------------------------------------------------------------------------------------

    /** Light outside, 0 night to 1 full sun; NaN if the height of the sun is not known. clouds 0..100, -1 unknown. */
    static double light(double sunDegrees, int clouds, boolean lightsOn) {
        if (Double.isNaN(sunDegrees)) return Double.NaN;
        double l = at(SUN_DEG, SUN_LIGHT, sunDegrees);
        // thin clouds change little, a covered sky takes about a third
        double c = Math.max(0, Math.min(100, clouds)) / 100.0;
        l *= 1 - 0.35 * c * c;
        // with the sun high it may be a tunnel, but also a driver who always has the lights on: only halfway down
        if (lightsOn) l = Math.min(l, sunDegrees > DayNight.SUN_HIGH ? 0.5 : 0.35);
        return l;
    }

    /** Clouds behind a weather icon, for the sources that give no percentage; -1 if it says nothing about them. */
    static int cloudsOf(int icon) {
        switch (icon) {
            case Weather.CLEAR:
            case Weather.CLEAR_NIGHT:
                return 0;
            case Weather.PARTLY:
                return 50;
            case Weather.CLOUDY:
                return 90;
            case Weather.RAIN:
            case Weather.STORM:
            case Weather.SNOW:
            case Weather.FOG:
                return 100;
            default:
                return -1;
        }
    }

    static int percent(int[] curve, double light) {
        double[] y = new double[curve.length];
        for (int i = 0; i < y.length; i++) y[i] = curve[i];
        return clamp((int) Math.round(at(LIGHTS, y, light)));
    }

    /** Moves the two points around this light so the curve passes by the chosen value, and keeps it rising. */
    static int[] learn(int[] curve, double light, int wanted) {
        int[] out = curve.clone();
        double l = Math.max(0, Math.min(1, light));
        int hi = 1;
        while (hi < LIGHTS.length - 1 && l > LIGHTS[hi]) hi++;
        double b = (l - LIGHTS[hi - 1]) / (LIGHTS[hi] - LIGHTS[hi - 1]), a = 1 - b;
        double delta = (wanted - (a * curve[hi - 1] + b * curve[hi])) / (a * a + b * b);
        out[hi - 1] = clamp((int) Math.round(curve[hi - 1] + a * delta));
        out[hi] = clamp((int) Math.round(curve[hi] + b * delta));
        if (out[hi - 1] > out[hi]) out[hi - 1] = out[hi] = clamp(wanted);
        for (int i = hi - 2; i >= 0; i--) out[i] = Math.min(out[i], out[i + 1]);
        for (int i = hi + 1; i < out.length; i++) out[i] = Math.max(out[i], out[i - 1]);
        return out;
    }

    static boolean offByDay(int positionLights, double sunDegrees) {
        return positionLights >= 0 && positionLights != 3 && sunDegrees > DayNight.SUN_HIGH;
    }

    static int step(int from, int to, long elapsed, long duration) {
        if (elapsed >= duration || from == to) return to;
        return from + (int) Math.round((to - from) * (double) Math.max(0, elapsed) / duration);
    }

    /** A stored curve that is missing, broken or not rising gives the default one. */
    static int[] parse(String s) {
        try {
            String[] p = s.split(",");
            int[] out = new int[LIGHTS.length];
            if (p.length != out.length) return DEFAULT_CURVE.clone();
            for (int i = 0; i < out.length; i++) {
                out[i] = Integer.parseInt(p[i]);
                if (out[i] != clamp(out[i]) || i > 0 && out[i] < out[i - 1]) return DEFAULT_CURVE.clone();
            }
            return out;
        } catch (RuntimeException e) {
            return DEFAULT_CURVE.clone();
        }
    }

    static String text(int[] curve) {
        StringBuilder sb = new StringBuilder();
        for (int v : curve) sb.append(sb.length() == 0 ? "" : ",").append(v);
        return sb.toString();
    }

    private static int clamp(int percent) {
        return Math.max(QuickSystem.MIN_BRIGHTNESS_PERCENT, Math.min(100, percent));
    }

    private static double at(double[] x, double[] y, double v) {
        if (v <= x[0]) return y[0];
        for (int i = 1; i < x.length; i++)
            if (v <= x[i]) return y[i - 1] + (y[i] - y[i - 1]) * (v - x[i - 1]) / (x[i] - x[i - 1]);
        return y[y.length - 1];
    }
}
