package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * Upstream 0.6.0/0.6.1: weather icon and word next to the outside temperature on the home.
 * <p>
 * Sources, in order:
 * <ol>
 *   <li>the firmware's own weather app (com.saicmotor.weathers), if installed: when it refreshes it broadcasts
 *   "com.saicmotor.weather" with a JSON (temperature, AccuWeather icon code, description, city). Only the icon code is
 *   read; the city is never read or stored;</li>
 *   <li>otherwise Open-Meteo (free, no API key, no account): the request carries ONLY the approximate position rounded to
 *   0.1° (about 10 km) and the fields wanted. No device id, no user data. Every 30 minutes and when the screen turns on,
 *   only with internet and the screen on. The answer is a few hundred bytes, so it does not go through {@link NetGate}
 *   (which is for large downloads on mobile data).</li>
 * </ol>
 * Position: last fix of the system if younger than 30 minutes, otherwise ONE single request to the system (network
 * provider, or GPS if there is no network provider), at most 30 s, then the listener is removed. If nothing arrives, the
 * position the launcher keeps for the sun-based theme ({@link DayNight#savedPosition}). The weather never stores the
 * position and never logs it, not even rounded: the log has only where it came from.
 * <p>
 * Without recent data (older than 2 hours) the icon goes away and the thermometer comes back. Frost (below 3 °C) and heat
 * (above 32 °C) come from the car's outside temperature, so they work without internet too.
 * <p>
 * Diag key "weather": source, result, icon.
 */
public final class Weather {
    /** Icons (same order as {@link com.mg4.launcher.ui.WeatherIcon} and the words of the home). */
    public static final int NONE = -1, CLEAR = 0, CLEAR_NIGHT = 1, PARTLY = 2, CLOUDY = 3, RAIN = 4, STORM = 5, SNOW = 6,
            FOG = 7, WIND = 8, FROST = 9, HOT = 10;
    static final String[] NAMES = {"clear", "clear (night)", "partly cloudy", "cloudy", "rain", "thunderstorm",
            "snow", "fog", "strong wind", "frost", "hot"};
    static final long STALE_MS = 2 * 3600_000L, EVERY_MS = 30 * 60_000L, FIX_TIMEOUT_MS = 30_000, FIX_MAX_AGE_MS = 30 * 60_000L;
    public static final float FROST_BELOW = 3f, HOT_ABOVE = 32f;
    static final String SAIC_ACTION = "com.saicmotor.weather";
    static final String SRC_SAIC = "stock weather app", SRC_OPEN_METEO = "Open-Meteo";

    public interface Listener {
        void onWeather();
    }

    private static volatile int base = NONE;
    private static volatile int cloudCover = -1;   // percent, Open-Meteo only
    private static volatile long at;          // elapsedRealtime of the last good data (0 = none)
    private static volatile String source = "", lastResult = "not fetched yet";
    /** Where the position of the last request came from (never the position itself). */
    private static volatile String posSource = "—";
    private static volatile String providers = "—";
    private static volatile Listener listener;
    private static Handler bg;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static String lastLog = "";

    private Weather() {}

    // ---- icon choice ----------------------------------------------------------------------------------------

    /** Icon to show now: recent data (or NONE), then frost/heat from the car's outside temperature. */
    public static int icon(float outsideTemp) {
        return decide(fresh() ? base : NONE, outsideTemp, SRC_SAIC.equals(source));
    }

    /**
     * The stock app's broadcast (com.saicmotor.weather) has no sender permission and on Android 9 its sender cannot
     * be checked, so any installed app could send it: a value from it never hides the frost warning computed from the
     * car's own outside temperature.
     */
    static int decide(int b, float out, boolean fromBroadcast) {
        boolean known = !Float.isNaN(out) && out > -60 && out < 70;
        if (known && out < FROST_BELOW && (fromBroadcast || b != SNOW && b != STORM)) return FROST;
        if (known && out > HOT_ABOVE && (b == NONE || b == CLEAR || b == CLEAR_NIGHT || b == PARTLY)) return HOT;
        return b;
    }

    /** Clouds, 0 to 100, for the automatic brightness; -1 without recent data. */
    static int clouds() {
        return !fresh() ? -1 : cloudCover >= 0 ? cloudCover : AutoBrightness.cloudsOf(base);
    }

    static boolean fresh() {
        return at > 0 && SystemClock.elapsedRealtime() - at <= STALE_MS;
    }

    /** Open-Meteo WMO weather codes → icon. */
    static int fromWmo(int code, boolean day, double windKmh) {
        int i;
        if (code == 0 || code == 1) i = day ? CLEAR : CLEAR_NIGHT;
        else if (code == 2) i = PARTLY;
        else if (code == 3) i = CLOUDY;
        else if (code == 45 || code == 48) i = FOG;
        else if (code >= 51 && code <= 67 || code >= 80 && code <= 82) i = RAIN;
        else if (code >= 71 && code <= 77 || code == 85 || code == 86) i = SNOW;
        else if (code >= 95) i = STORM;
        else i = CLOUDY;
        // strong wind only if the sky does not already say something more important
        if (windKmh >= 50 && (i == CLEAR || i == CLEAR_NIGHT || i == PARTLY || i == CLOUDY)) i = WIND;
        return i;
    }

    /** AccuWeather icon codes (those of the stock weather app) → icon. */
    static int fromAccu(int code) {
        if (code >= 1 && code <= 2) return CLEAR;
        if (code >= 3 && code <= 5) return PARTLY;
        if (code >= 6 && code <= 8) return CLOUDY;
        if (code == 11) return FOG;
        if (code >= 12 && code <= 14 || code == 18 || code == 39 || code == 40) return RAIN;
        if (code >= 15 && code <= 17 || code == 41 || code == 42) return STORM;
        if (code >= 19 && code <= 29 || code == 43 || code == 44) return SNOW;
        if (code == 30) return HOT;
        if (code == 31) return FROST;
        if (code == 32) return WIND;
        if (code == 33 || code == 34) return CLEAR_NIGHT;
        if (code >= 35 && code <= 38) return PARTLY;
        return NONE;
    }

    // ---- state for the home and the feature check -----------------------------------------------------------

    public static void setListener(Listener l) {
        listener = l;
    }

    /** Removes the listener only if it is still this one (a rebuilt home may already have set its own). */
    public static void clearListener(Listener l) {
        if (listener == l) listener = null;
    }

    public static boolean available() {
        return fresh();
    }

    /** Feature check line. */
    public static String checkText() {
        long age = at == 0 ? -1 : (SystemClock.elapsedRealtime() - at) / 60_000L;
        String pos = " · position: " + posSource + " · providers: " + providers;
        if (fresh()) return "source " + source + " · updated " + age + " min ago · " + lastResult + pos;
        return "no recent data: " + lastResult + pos + " (the temperature stays; frost/heat from the car)";
    }

    // ---- start and refresh ----------------------------------------------------------------------------------

    /** Once per process (MainActivity). */
    public static synchronized void start(Context c) {
        if (bg != null) return;
        app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("mg4-weather");
        t.start();
        bg = new Handler(t.getLooper());
        IntentFilter f = new IntentFilter(SAIC_ACTION);
        f.addAction(Intent.ACTION_SCREEN_ON);
        try {
            app.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context x, Intent i) {
                    if (SAIC_ACTION.equals(i.getAction())) onSaic(i.getStringExtra("weather"));
                    else refreshSoon("screen on", 15_000);
                }
            }, f, null, bg);
        } catch (Throwable e) {
            Diag.error("weather", "receiver: " + e.getClass().getSimpleName());
        }
        refreshSoon("start", 20_000);
    }

    /** Option turned on in the settings: fetch soon instead of waiting for the next round. */
    public static void settingChanged(boolean on) {
        Diag.put("weather.setting", on ? "on" : "off");
        if (on) refreshSoon("turned on", 1_000);
    }

    private static final Runnable PERIODIC = () -> fetch("every 30 minutes");

    private static void refreshSoon(String why, long delay) {
        Handler h = bg;
        if (h == null) return;
        // on screen on, refresh only if the data is older than 10 minutes
        if (at > 0 && SystemClock.elapsedRealtime() - at < 10 * 60_000L && "screen on".equals(why)) return;
        h.removeCallbacks(PERIODIC);
        h.postDelayed(() -> fetch(why), delay);
    }

    /** Broadcast of the stock weather app: only the icon code is kept. */
    private static void onSaic(String json) {
        try {
            if (json == null) return;
            int icon = fromAccu(Integer.parseInt(new org.json.JSONObject(json).optString("type", "-1").trim()));
            if (icon == NONE) {
                result("stock weather app: unknown icon code");
                return;
            }
            cloudCover = -1;
            set(icon, SRC_SAIC, "ok");
        } catch (Throwable e) {
            result("stock weather app: data not readable (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static void fetch(String why) {
        Handler h = bg;
        try {
            if (!new com.mg4.launcher.ui.Prefs(app).weather()) {
                result("off in the settings");
                return;
            }
            // the stock app gave data less than 30 minutes ago: that is enough
            if (SRC_SAIC.equals(source) && at > 0 && SystemClock.elapsedRealtime() - at < EVERY_MS) return;
            if (!screenOn(app)) {
                result("screen off (" + why + ")");
                return;
            }
            if (!online(app)) {
                result("no internet (" + why + ")");
                return;
            }
            double[] p = position(app);
            if (p == null) {
                result("position: none (" + why + ")");
                return;
            }
            String url = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.1f&longitude=%.1f"
                    + "&current=weather_code,is_day,wind_speed_10m,cloud_cover&timezone=auto", p[0], p[1]);
            p[0] = 0;
            p[1] = 0;
            org.json.JSONObject cur = new org.json.JSONObject(get(url)).getJSONObject("current");
            int icon = fromWmo(cur.getInt("weather_code"), cur.optInt("is_day", 1) == 1, cur.optDouble("wind_speed_10m", 0));
            cloudCover = cur.optInt("cloud_cover", -1);
            set(icon, SRC_OPEN_METEO, "ok · position: " + posSource + " (" + why + ")");
        } catch (Throwable e) {
            result("Open-Meteo failed: " + e.getClass().getSimpleName() + " (" + why + ")");
        } finally {
            if (h != null) {
                h.removeCallbacks(PERIODIC);
                h.postDelayed(PERIODIC, EVERY_MS);
            }
        }
    }

    private static void set(int icon, String src, String res) {
        base = icon;
        at = SystemClock.elapsedRealtime();
        source = src;
        result(res);
        Listener l = listener;
        if (l != null) MAIN.post(l::onWeather);
    }

    private static void result(String r) {
        lastResult = r;
        String line = "source " + (source.isEmpty() ? "—" : source) + " · result " + r + " · icon "
                + (fresh() && base >= 0 ? NAMES[base] : "none");
        if (line.equals(lastLog)) return;   // no repeated line on every round
        lastLog = line;
        Diag.put("weather", line);
    }

    // ---- network and position -------------------------------------------------------------------------------

    private static boolean screenOn(Context c) {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable e) {
            return true;
        }
    }

    private static boolean online(Context c) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network n = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Position rounded to 0.1° (about 10 km): system fix first, then the one kept for the sun-based theme. */
    static double[] position(Context c) {
        android.location.Location l = systemFix(c);
        if (l != null && (l.getLatitude() != 0 || l.getLongitude() != 0)) {
            posSource = "system";
            return round(l.getLatitude(), l.getLongitude());
        }
        double[] d = DayNight.savedPosition(c);
        if (d != null) {
            posSource = "day/night theme";
            return round(d[0], d[1]);
        }
        posSource = "none";
        return null;
    }

    static double[] round(double lat, double lon) {
        return new double[]{Math.round(lat * 10) / 10.0, Math.round(lon * 10) / 10.0};
    }

    private static android.location.Location systemFix(Context c) {
        try {
            boolean coarse = c.checkSelfPermission("android.permission.ACCESS_COARSE_LOCATION") == android.content.pm.PackageManager.PERMISSION_GRANTED;
            boolean fine = c.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (!coarse && !fine) {
                providers = "no location permission";
                return null;
            }
            android.location.LocationManager lm = (android.location.LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            java.util.List<String> on = lm.getProviders(true);
            providers = on == null || on.isEmpty() ? "none enabled" : android.text.TextUtils.join(", ", on);
            // last fix already there, if recent
            android.location.Location best = null;
            for (String prov : lm.getProviders(false)) {
                try {
                    android.location.Location x = lm.getLastKnownLocation(prov);
                    if (x != null && (best == null || x.getTime() > best.getTime())) best = x;
                } catch (Throwable ignored) {
                }
            }
            if (best != null && System.currentTimeMillis() - best.getTime() < FIX_MAX_AGE_MS) return best;
            // one single request: network provider (approximate); GPS only if there is no network provider and the
            // precise permission is there. At most 30 s, then the listener is removed in any case.
            String prov = on != null && on.contains(android.location.LocationManager.NETWORK_PROVIDER) ? android.location.LocationManager.NETWORK_PROVIDER
                    : on != null && fine && on.contains(android.location.LocationManager.GPS_PROVIDER) ? android.location.LocationManager.GPS_PROVIDER : null;
            if (prov == null) return best;
            final android.location.Location[] got = {null};
            final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
            android.location.LocationListener ll = new android.location.LocationListener() {
                @Override
                public void onLocationChanged(android.location.Location loc) {
                    got[0] = loc;
                    done.countDown();
                }

                @Override
                public void onStatusChanged(String p, int st, android.os.Bundle b) {
                }

                @Override
                public void onProviderEnabled(String p) {
                }

                @Override
                public void onProviderDisabled(String p) {
                }
            };
            try {
                lm.requestSingleUpdate(prov, ll, Looper.getMainLooper());
                done.await(FIX_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            } finally {
                lm.removeUpdates(ll);
            }
            return got[0] != null ? got[0] : best;
        } catch (Throwable e) {
            return null;
        }
    }

    private static String get(String u) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(10_000);
        h.setReadTimeout(10_000);
        h.setRequestProperty("User-Agent", "MG4Launcher");
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[4096];
                int n;
                while ((n = in.read(b)) > 0 && o.size() < 64_000) o.write(b, 0, n);
                return o.toString("UTF-8");
            }
        } finally {
            h.disconnect();
        }
    }
}
