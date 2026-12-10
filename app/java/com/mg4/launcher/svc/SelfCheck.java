package com.mg4.launcher.svc;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.mg4.launcher.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.4.3 (point 10, from SWI68 0.4.3 adapted to SWI69 R45): Function check, like the climate screen's AutoTest (from MG4 Clima) and MG4 Voice's check.
 * <p>
 * Everything is READ ONLY: it looks at the connected services and the values already read, no command is sent to the car
 * (no climate, radio, play, calls). Each test gives ✓ (works), ✗ (does not work) or — (not present on this car,
 * or skipped). In the log: selfcheck.&lt;name&gt; = ✓/✗/— detail, plus selfcheck.summary.
 * <p>
 * After every update the check starts by itself, silently, 60 s after startup: log only, without the steering wheel
 * keys test (which asks to press a key).
 */
public final class SelfCheck {
    public static final int OK = 1, FAIL = 0, ABSENT = -1, SKIPPED = -2, WAITING = -3;
    /**
     * Phase 5 (upstream 0.4.7, from SWI68 1.0.7): tests that depend on the network or the car services. Right after
     * power-on they are not ready yet: instead of ✗ the row shows "waiting" and is retried every 3 s until 120 s from the
     * launcher start (or the screen wake-up). Only after that, ✗.
     */
    private static final java.util.Set<String> WAIT_KEYS = new java.util.HashSet<>(java.util.Arrays.asList(
            "vehicle", "climate", "radio", "media", "bms", "carplayAA", "tempOutside", "tempInside", "lights", "ready",
            "stations", "update", "notices"));
    private static final long READY_WAIT_MS = 120_000, RETRY_MS = 3000;
    /** Phase 5 (upstream 0.4.9): tests that, if still unreadable after the wait, become "not available", not ✗. */
    private static final java.util.Set<String> SOFT_KEYS = new java.util.HashSet<>(java.util.Arrays.asList("tempInside", "lights"));

    public static final class Item {
        public final String key;
        public final int label;
        public int status = SKIPPED;
        /** Detail in Italian for the log. */
        public String detail = "";
        /** Word-free detail (numbers, °C, ports) shown on screen next to the translated sentence. */
        public String shown = "";
        /** Phase 5 (upstream 0.4.8): on-screen phrase instead of the status one (0 = the status one), e.g. "Not tested". */
        public int phrase;

        Item(String key, int label) {
            this.key = key;
            this.label = label;
        }

        public String mark() {
            return status == OK ? "✓" : status == FAIL ? "✗" : status == WAITING ? "…" : "—";
        }
    }

    public interface Progress {
        /** A row changed (on the main thread). */
        void onItem(Item it);

        /** Keys test: seconds remaining (on the main thread); 0 = finished. */
        void onKeysCountdown(int seconds);

        /** 1.0.4: lights test: seconds remaining (on the main thread); 0 = finished. */
        default void onLightsCountdown(int seconds) {
        }

        void onDone(List<Item> items, int ok, int fail, int absent);
    }

    private static VehicleClient vehicle;
    private static MediaClient media;
    private static volatile boolean running;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private SelfCheck() {}

    /** Called by MainActivity: the already connected clients (the check does not open new ones). */
    public static void bind(VehicleClient v, MediaClient m) {
        vehicle = v;
        media = m;
    }

    public static boolean running() {
        return running;
    }

    /** Phase 5: the clients already connected by MainActivity (full diagnostics, read only). */
    public static VehicleClient vehicle() {
        return vehicle;
    }

    static MediaClient media() {
        return media;
    }

    /** List of tests, in the order they appear on screen. */
    public static List<Item> items() {
        List<Item> l = new ArrayList<>();
        l.add(new Item("vehicle", R.string.chk_vehicle));
        l.add(new Item("climate", R.string.chk_climate));
        l.add(new Item("radio", R.string.chk_radio));
        l.add(new Item("media", R.string.chk_media));
        l.add(new Item("bms", R.string.chk_bms));
        l.add(new Item("carplayAA", R.string.chk_projection));
        l.add(new Item("tempOutside", R.string.chk_out_temp));
        l.add(new Item("tempInside", R.string.chk_in_temp));
        l.add(new Item("theme", R.string.chk_theme));
        l.add(new Item("themeSystem", R.string.chk_theme_system));
        l.add(new Item("lights", R.string.chk_lights));
        l.add(new Item("usb", R.string.chk_usb));
        l.add(new Item("bluetooth", R.string.chk_bt));
        l.add(new Item("stations", R.string.chk_stations));
        l.add(new Item("radioApp", R.string.chk_radio_app));          // upstream 0.6.3
        l.add(new Item("sharedFolder", R.string.chk_shared_folder));  // upstream 0.6.3
        l.add(new Item("wheelKeys", R.string.chk_keys));
        l.add(new Item("climateButton", R.string.chk_sys_button));
        l.add(new Item("energyScreen", R.string.nrg_chk));          // built-in energy screen (from MG4 Energia)
        l.add(new Item("fogIndicator", R.string.chk_fog_window));
        l.add(new Item("seatsWheel", R.string.chk_comfort));
        l.add(new Item("update", R.string.chk_update));
        l.add(new Item("notices", R.string.chk_notices));
        l.add(new Item("chargeAnim", R.string.chk_charge_anim));
        l.add(new Item("ready", R.string.chk_ready));
        l.add(new Item("weather", R.string.chk_weather));
        l.add(new Item("wirelessCharge", R.string.chk_wireless));
        l.add(new Item("reverse", R.string.chk_reverse));
        l.add(new Item("powerOff", R.string.chk_power));
        // phase 5 (upstream 0.5.4-0.7.0): start before unlock, black box, permissions, ADB debugging with MG4 ADB
        l.add(new Item("unlockBoot", R.string.chk_unlock_boot));
        l.add(new Item("blackBox", R.string.chk_black_box));
        l.add(new Item("permissions", R.string.chk_permissions));
        l.add(new Item("debugAdb", R.string.chk_debug_adb));
        return l;
    }

    /**
     * Starts the check on a separate thread. interactive = true: with the steering wheel keys test (10 s).
     * Progress can be null (silent check after an update).
     */
    public static void run(Context ctx, boolean interactive, Progress p) {
        run(ctx, interactive, p, null);
    }

    /** why: where the check starts from, for the log (null = from the settings / after the update). */
    public static void run(Context ctx, boolean interactive, Progress p, String why) {
        if (running) return;
        running = true;
        Context c = ctx.getApplicationContext();
        List<Item> items = items();
        new Thread(() -> {
            try {
                Diag.put("selfcheck.start", (why != null ? why : interactive ? "from settings" : "automatic after update") + " · "
                        + new java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ITALY).format(new java.util.Date()));
                // phase 5: 120 s from the launcher start or from the last power-on (screen wake-up), the most recent
                long deadline = Math.max(android.os.Process.getStartElapsedRealtime(), BootLog.powerOnAt()) + READY_WAIT_MS;
                for (Item it : items) {
                    long t0 = android.os.SystemClock.elapsedRealtime();
                    boolean waited = false;
                    while (true) {
                        try {
                            check(c, it, interactive, p);
                        } catch (InterruptedException e) {
                            throw e;
                        } catch (Throwable e) {
                            it.status = FAIL;
                            it.detail = "error " + e.getClass().getSimpleName();
                        }
                        boolean canWait = it.status == FAIL && WAIT_KEYS.contains(it.key)
                                && android.os.SystemClock.elapsedRealtime() + RETRY_MS < deadline;
                        if (!canWait) break;
                        waited = true;
                        String last = it.detail;
                        set(it, WAITING, "waiting (" + last + ")", "");
                        if (p != null) main.post(() -> p.onItem(it));
                        Thread.sleep(RETRY_MS);
                    }
                    long sec = (android.os.SystemClock.elapsedRealtime() - t0) / 1000;
                    if (waited) it.detail += it.status == FAIL ? " · still so after " + sec + " s of waiting (120 s from the start)"
                            : " · ready after " + sec + " s of waiting";
                    // upstream 0.4.9: inside temperature and lights still unreadable after the wait: the car does not
                    // expose them (or not here). "Not available", not an error: they do not count in the summary
                    if (it.status == FAIL && SOFT_KEYS.contains(it.key)) {
                        it.status = ABSENT;
                        it.detail = "not available on this car · " + it.detail;
                    }
                    Diag.put("selfcheck." + it.key, it.mark() + " " + it.detail);
                    if (p != null) main.post(() -> p.onItem(it));
                }
                int ok = 0, fail = 0, absent = 0;
                for (Item it : items) {
                    if (it.status == OK) ok++;
                    else if (it.status == FAIL) fail++;
                    else absent++;
                }
                Diag.put("selfcheck.summary", ok + " ok · " + fail + " errors · " + absent + " absent");
                int o = ok, f = fail, a = absent;
                if (p != null) main.post(() -> p.onDone(items, o, f, a));
            } catch (InterruptedException e) {
                Diag.put("selfcheck.summary", "interrupted");
            } finally {
                running = false;
            }
        }, "mg4-selfcheck").start();
    }

    private static void set(Item it, int status, String detail, String shown) {
        it.status = status;
        it.detail = detail;
        it.shown = shown == null ? "" : shown;
    }

    private static void check(Context c, Item it, boolean interactive, Progress p) throws InterruptedException {
        VehicleClient v = vehicle;
        MediaClient m = media;
        VehicleClient.State s = v == null ? null : v.last();
        switch (it.key) {
            case "vehicle": {
                CarProps cp = VehicleClient.carProps();
                boolean hub = s != null && s.connected;
                boolean props = cp != null && cp.ready();
                set(it, hub ? OK : FAIL, "vehicle service " + (hub ? "connected" : "not connected") + " · CarService "
                        + (props ? "ready" : "not ready"), "");
                break;
            }
            case "climate": {
                boolean read = s != null && (s.hvacPower >= 0 || s.acTemp > 0 || s.fanLevel >= 0);
                boolean app = installed(c, com.mg4.launcher.apps.MgApps.HVAC_PKG);
                if (read) set(it, OK, "state read (power " + s.hvacPower + ", temperature " + s.acTemp + ", fan " + s.fanLevel + ")",
                        s.acTemp > 0 ? s.acTemp + "°" : "");
                else set(it, FAIL, "climate state not read" + (app ? "" : " · Climate app absent"), "");
                break;
            }
            case "radio": {
                if (!installed(c, "com.saicmotor.radio")) {
                    set(it, ABSENT, "radio service not installed", "");
                    break;
                }
                boolean ok = m != null && m.radioLinked();
                set(it, ok ? OK : FAIL, "radio service " + (ok ? "connected" : "not connected") + " · callback " + Diag.value("radio.callback"), "");
                break;
            }
            case "media": {
                boolean ok = m != null && m.mediaLinked();
                set(it, ok ? OK : FAIL, "media service (USB session 1) " + (ok ? "connected" : "not connected"), "");
                break;
            }
            case "bms": {
                boolean ok = s != null && s.bmsAvailable && s.soc >= 0;
                set(it, ok ? OK : FAIL, ok ? "charge read " + Math.round(s.soc) + "%" : "battery charge not read",
                        ok ? Math.round(s.soc) + "%" : "");
                break;
            }
            case "carplayAA": {
                Boolean l = m == null ? Boolean.FALSE : m.projectionLinked();
                if (l == null) set(it, ABSENT, "Allgo (CarPlay/Android Auto) not installed", "");
                else set(it, l ? OK : FAIL, "Allgo service " + (l ? "connected" : "not connected")
                        + (m != null && m.last().deviceType != 0 ? " · phone connected" : " · no phone"), "");
                break;
            }
            case "tempOutside": {
                boolean ok = s != null && s.outsideTemp > -60 && s.outsideTemp < 70;
                set(it, ok ? OK : FAIL, ok ? "read " + s.outsideTemp + " °C" : "not read", ok ? Math.round(s.outsideTemp) + "°C" : "");
                break;
            }
            case "tempInside": {
                CarProps cp = VehicleClient.carProps();
                if (cp != null && cp.ready() && !cp.has(CarProps.HVAC_TEMPERATURE_CURRENT)) {
                    set(it, ABSENT, "property absent (the option hides itself)", "");
                    // the "Automatico" option hides itself, as the normal reading also does
                    com.mg4.launcher.ui.Prefs.sp(c).edit().putBoolean("insideTempMissing", true).apply();
                    break;
                }
                boolean ok = s != null && !Float.isNaN(s.insideTemp) && !s.insideSource.isEmpty();
                set(it, ok ? OK : FAIL, ok ? "read " + s.insideTemp + " °C from " + s.insideSource : "no valid value · " + Diag.value("climate.tempInside"),
                        ok ? Math.round(s.insideTemp) + "°C" : "");
                break;
            }
            case "theme": {
                DayNight dn = DayNight.get(c);
                Boolean day = dn.applied();
                double sun = dn.sunElevation();
                String mode = com.mg4.launcher.ui.Prefs.sp(c).getString("theme", "auto");
                String base = "source " + dn.source() + " · applied " + (day == null ? "—" : day ? "day" : "night")
                        + (Double.isNaN(sun) ? "" : " · sun at " + Math.round(sun) + "°") + (dn.uiStuck() ? " · uiMode stuck: ignored" : "");
                if (!"auto".equals(mode)) {
                    set(it, OK, "manual choice " + mode + " · " + base, "");
                } else if (day == null || Double.isNaN(sun)) {
                    set(it, FAIL, "theme not decided yet · " + base, "");
                } else {
                    // upstream 0.4.9: same rule as the theme: sun high = day (except tunnels), below the horizon = night
                    boolean wrong = !day && sun > DayNight.SUN_HIGH && !dn.tunnelNow() || day && sun < DayNight.HORIZON;
                    set(it, wrong ? FAIL : OK, (wrong ? "inconsistent with the sun · " : "consistent with the sun · ") + base + " · " + dn.reason(), "");
                }
                break;
            }
            case "radioApp": {
                // what the Radio key opens: the built-in radio screen; the replacement of the original radio app and its check
                Object[] r = RadioApp.check(c);
                int k = (Integer) r[0];
                set(it, k < 0 ? ABSENT : OK, (String) r[1], "");
                break;
            }
            case "sharedFolder": {
                // upstream 0.6.3: shared MG4 folder (logos, favourites, DAB list): read and write
                String[] r = SharedMg4.permissionCheck(c);
                set(it, "ok".equals(r[0]) ? OK : FAIL, r[1], "");
                break;
            }
            case "themeSystem": {
                // 0.4.4: the theme written by the launcher into the system, read back from Settings.System SKIN_THEME_CONFIG
                Boolean[] r = DayNight.get(c).systemCheck();
                // upstream 0.4.6: a car without SKIN_THEME_CONFIG is not an error
                if (DayNight.get(c).skinAbsent()) set(it, ABSENT, "no system theme on this car (broadcast and UiModeManager only) · "
                        + DayNight.get(c).systemTxt(), "");
                else if (r[0] == null) set(it, FAIL, "theme not decided yet · " + DayNight.get(c).systemTxt(), "");
                else if (r[1] == null) set(it, FAIL, "SKIN_THEME_CONFIG unreadable · " + DayNight.get(c).systemTxt(), "");
                else set(it, r[0].equals(r[1]) && DayNight.get(c).systemApplied() ? OK : FAIL, "wanted " + (r[0] ? "day" : "night") + " · system " + (r[1] ? "day" : "night")
                        + (DayNight.get(c).systemApplied() ? "" : " · configuration differs")
                        + " · " + DayNight.get(c).systemTxt(), r[1] ? "☀" : "☾");
                break;
            }
            case "lights": {
                // 1.0.4 (point B): the interactive test asks to turn on the position lights within 10 s
                // phase 5 (upstream 0.4.9): the lights service may not be ready yet: re-read for 10 s before saying
                // anything; still unreadable = FAIL (the common wait retries up to 120 s), then "not available"
                for (int sec = 0; sec < 10 && VehicleClient.lights() < 0; sec++) {
                    if (v != null) v.refreshLightsNow();
                    if (VehicleClient.lights() >= 0) break;
                    Thread.sleep(1000);
                }
                if (VehicleClient.lights() < 0) {
                    set(it, FAIL, "headlights unreadable · " + VehicleClient.lightsDescription(), "");
                    break;
                }
                if (!interactive) {
                    set(it, OK, "readable · " + VehicleClient.lightsDescription(), "");
                    break;
                }
                boolean seenOn = VehicleClient.lights() == 1;
                for (int sec = 10; sec > 0 && !seenOn; sec--) {
                    int left = sec;
                    if (p != null) main.post(() -> p.onLightsCountdown(left));
                    Thread.sleep(1000);
                    if (v != null) v.refreshLightsNow();
                    seenOn = VehicleClient.lights() == 1;
                }
                if (p != null) main.post(() -> p.onLightsCountdown(0));
                // phase 5 (upstream 0.4.8): lights not turned on within 10 s = test not done, not an error
                if (!seenOn) it.phrase = R.string.chk_lights_not_tested;
                set(it, seenOn ? OK : SKIPPED, (seenOn ? "switch-on seen" : "not tested (lights not turned on in 10 s)") + " · "
                        + VehicleClient.lightsDescription(), "");
                break;
            }
            case "chargeAnim": {
                String color = com.mg4.launcher.ui.Prefs.CAR_COLORS[Math.max(0, Math.min(7,
                        com.mg4.launcher.ui.Prefs.sp(c).getInt("carColor", 5)))];
                boolean on = com.mg4.launcher.ui.Prefs.sp(c).getBoolean("chargeAnim", true);
                if (com.mg4.launcher.ui.ChargeAnimView.errors > 0) set(it, FAIL, "playback errors: " + com.mg4.launcher.ui.ChargeAnimView.errors
                        + " · " + ChargePack.state(), "");
                else if (ChargePack.complete(c, color)) set(it, OK, "pack " + color + " present" + (on ? "" : " (animation off)"), "");
                else if (ChargePack.failed()) set(it, FAIL, ChargePack.state(), "");
                else set(it, ABSENT, "not available yet · " + ChargePack.state(), "");
                break;
            }
            case "usb": {
                List<String> ports = m == null ? null : m.usbPortsSeen();
                if (ports == null) {
                    set(it, FAIL, "media service not responding", "");
                    break;
                }
                boolean u1 = m.mediaLinked(), u2 = m.usb2Linked();
                String txt = android.text.TextUtils.join(" · ", ports);
                if (!u1 && !u2) set(it, FAIL, "USB sessions not connected · " + txt, "");
                else set(it, OK, "USB 1 " + (u1 ? "yes" : "no") + " · USB 2 " + (u2 ? "yes" : "no") + " (separate sources) · " + txt,
                        "USB 1" + (u2 ? " · USB 2" : ""));
                break;
            }
            case "bluetooth": {
                if (m == null || !m.btLinked()) {
                    set(it, FAIL, "Bluetooth music service not connected", "");
                    break;
                }
                int st = m.btState();
                if (st != 2) set(it, ABSENT, "no phone connected via Bluetooth (state " + st + ")", "");
                else set(it, OK, "phone connected · titles from " + (MediaClient.btMetaSource.isEmpty() ? "— (open the Bluetooth source)"
                        : MediaClient.btMetaSource) + " · " + Diag.value("media.bt.wait"), "");
                break;
            }
            case "stations": {
                if (m == null || !m.radioLinked()) {
                    set(it, FAIL, "radio service not connected yet", "");   // waited for (WAIT_KEYS) up to 120 s
                    break;
                }
                // 1.0.4 (point C2): the list may arrive after the check starts: wait up to 30 s
                MediaClient.State ms = m.last();
                long until = android.os.SystemClock.uptimeMillis() + 30_000;
                while ((ms.stations == null || ms.stations.isEmpty()) && (ms.favorites == null || ms.favorites.isEmpty())
                        && android.os.SystemClock.uptimeMillis() < until) {
                    Thread.sleep(1000);
                    ms = m.last();
                }
                int n = ms.stations == null ? 0 : ms.stations.size();
                int f = ms.favorites == null ? 0 : ms.favorites.size();
                String listing = Diag.value("radio.list");
                if (n > 0 || f > 0) set(it, OK, n + " stations · " + f + " favorites · " + listing, String.valueOf(Math.max(n, f)));
                // phase 5 (upstream 0.4.7): empty list = no saved station (or radio not fully started): never ✗
                else set(it, SKIPPED, "no saved station (or list not arrived yet: open the Radio and run a scan) · " + listing, "0");
                break;
            }
            case "wheelKeys": {
                if (!interactive) {
                    set(it, SKIPPED, "skipped (automatic check: a key press is needed)", "");
                    break;
                }
                final int[] seen = {-1};
                Object lock = new Object();
                WheelKeys.setProbe((code, down, lp) -> {
                    if (WheelKeys.isSkip(code)) synchronized (lock) {
                        seen[0] = code;
                        lock.notifyAll();
                    }
                });
                try {
                    for (int sec = 10; sec > 0 && seen[0] < 0; sec--) {
                        int left = sec;
                        if (p != null) main.post(() -> p.onKeysCountdown(left));
                        synchronized (lock) {
                            if (seen[0] < 0) lock.wait(1000);
                        }
                    }
                } finally {
                    WheelKeys.setProbe(null);
                    if (p != null) main.post(() -> p.onKeysCountdown(0));
                }
                if (seen[0] > 0) set(it, OK, "seen code " + seen[0] + " (" + WheelKeys.name(seen[0]) + ")", "#" + seen[0]);
                else set(it, FAIL, "no next/previous key seen in 10 s · " + Diag.value("media.wheelKeys"), "");
                break;
            }
            case "powerOff": {
                // upstream 0.4.6: READ ONLY, nothing is turned off: is the method there?
                String av = v == null ? null : v.powerOffAvailable();
                if (av == null) set(it, ABSENT, "turning off available: no (CarAdapterService comfort service not reachable)", "");
                else set(it, OK, "turning off available: yes · " + av + " · gear " + (s == null ? "?" : VehicleClient.gearName(s.gear))
                        + " (turns off only in P and stopped)", "");
                break;
            }
            case "ready": {
                // 0.4.5: READY read from SENSOR_EPTRDY (read only); ignition does not count as READY
                if (s == null) {
                    set(it, FAIL, "vehicle service not connected", "");
                    break;
                }
                String txt = "ready " + s.ready + " (" + s.readySource + ") · gear " + VehicleClient.gearName(s.gear);
                if (s.ready == 1) set(it, OK, txt, "READY");
                else if (s.ready == 0) set(it, OK, txt, "—");
                else set(it, FAIL, txt + " · READY unknown: the animation is not blocked", "");
                break;
            }
            case "weather": {
                // upstream 0.6.0: never the position, only where it came from
                if (!new com.mg4.launcher.ui.Prefs(c).weather()) set(it, ABSENT, "off in the settings", "");
                else set(it, Weather.available() ? OK : ABSENT, Weather.checkText(), "");
                break;
            }
            case "reverse": {
                // upstream 0.6.9: reverse gear safety net, read only
                Object[] r = RetroNet.check(c);
                set(it, (Boolean) r[0] ? OK : FAIL, (String) r[1], "");
                break;
            }
            case "wirelessCharge": {
                Object[] r = WirelessCharge.check();
                set(it, (Boolean) r[0] ? OK : ABSENT, (String) r[1], "");
                break;
            }
            case "climateButton": {
                boolean app = installed(c, com.mg4.launcher.apps.MgApps.HVAC_PKG);
                boolean builtIn = com.mg4.launcher.climate.ClimateStore.replace(c);
                if (app) set(it, OK, "opens " + (builtIn ? "the built-in climate screen" : "the original Climate app")
                        + " · climate accessibility " + com.mg4.launcher.climate.ClimateGuard.enabledState(c), "");
                else set(it, ABSENT, "Climate app not installed", "");
                break;
            }
            case "energyScreen": {
                // built-in energy screen: what the energy buttons open and whether it replaces the original Energy app
                boolean orig = installed(c, com.mg4.launcher.apps.MgApps.ENERGY_PKG);
                boolean repl = com.mg4.launcher.energy.EnergyStore.replace(c);
                boolean ver = com.mg4.launcher.energy.EnergyGuard.verified(c);
                set(it, OK, "energy buttons open the built-in energy screen · replacement of the original "
                        + (!orig ? "not needed (Energy app absent)" : !repl ? "off in the settings"
                        : ver ? "on (version verified)" : "waiting for the energy self-check")
                        + " · " + com.mg4.launcher.energy.EnergyGuard.originalLine(c)
                        + " · accessibility " + com.mg4.launcher.climate.ClimateGuard.enabledState(c), "");
                break;
            }
            case "fogIndicator": {
                // SystemUI window (type 2021) in the top left: the home leaves the corner free
                boolean on = CarFeatures.hasSystemLightIndicator(c);
                int inset = CarFeatures.systemLightInset(c);
                if (!on) set(it, ABSENT, "configuration: no system light indicator · " + Diag.value("car.config.lightIndicator"), "");
                else set(it, OK, "corner left free " + inset + " dp · " + Diag.value("lights.systemButton"), inset + " dp");
                break;
            }
            case "seatsWheel": {
                if (s == null) {
                    set(it, FAIL, "vehicle service not connected", "");
                    break;
                }
                String cfg = "EH32 configuration · left seat " + (s.seatLeft >= 0 ? "yes" : "no") + " · right seat " + (s.seatRight >= 0 ? "yes" : "no")
                        + " · steering wheel " + (s.wheelHeat >= 0 ? "yes" : "no");
                boolean any = s.seatLeft >= 0 || s.seatRight >= 0 || s.wheelHeat >= 0;
                set(it, any ? OK : ABSENT, cfg, "");
                break;
            }
            case "update":
            case "notices": {
                String[] r = remote();
                // phase 5 (upstream 0.4.9): without internet it is not a launcher fault → "—"; ✗ only with internet
                boolean net = online(c);
                if ("update".equals(it.key)) {
                    if (r[0] != null) set(it, OK, "latest.json read: version " + r[0], r[0]);
                    else set(it, net ? FAIL : ABSENT, net ? "latest.json not read with internet available" : "no internet: latest.json not read", "");
                } else {
                    if (r[1] != null) set(it, OK, "notices.json read: " + r[1] + " notices", r[1]);
                    else set(it, net ? FAIL : ABSENT, net ? "notices.json not read with internet available" : "no internet: notices.json not read", "");
                }
                break;
            }
            case "unlockBoot": {
                // phase 5 (upstream 0.5.4/0.6.0): no launcher crash before unlock (preferences read too early). Only
                // crashes AFTER the installation of the current version count; lines with the clock not set (start of
                // this boot) count only if this version was already installed before this Android start
                long inst = installTime(c);
                boolean before = inst > 0 && inst < CrashLog.bootWall();
                int n = 0, old = 0;
                boolean inLauncher = false;
                for (CrashLog.Line ln : CrashLog.since(CrashLog.bootWall() - 60_000)) {
                    boolean mine = ln.unsetClock() ? before : inst <= 0 || ln.at >= inst;
                    if (ln.text.contains("FATAL EXCEPTION")) inLauncher = false;
                    else if (ln.text.contains("Process: " + c.getPackageName() + ",")) inLauncher = true;
                    else if (inLauncher && ln.text.contains("credential encrypted storage")) {
                        if (mine) n++;
                        else old++;
                        inLauncher = false;
                    }
                }
                String oldTxt = old > 0 ? " · " + old + " crashes of the previous version (not counted)" : "";
                set(it, n == 0 ? OK : FAIL, (n == 0 ? "no crash before unlock with this version"
                        : n + " crashes before unlock with this version (preferences read too early)") + oldTxt, String.valueOf(n));
                break;
            }
            case "permissions": {
                // phase 5 (upstream 0.5.4): same rule as the full diagnostics: missing app or optional permission is not an error
                String miss = DeepCheck.missingRequired(c);
                set(it, miss.isEmpty() ? OK : FAIL, miss.isEmpty() ? "all the needed ones granted (optional ones and those of missing apps do not count)"
                        : "missing: " + miss, "");
                break;
            }
            case "blackBox": {
                String err = BlackBox.writeError();
                String prev = "previous run: " + BlackBox.prevEnd() + (BlackBox.prevWhen().isEmpty() ? "" : " (" + BlackBox.prevWhen() + ")");
                if (err != null) {
                    set(it, FAIL, "cannot write: " + err + " · " + prev, "");
                    break;
                }
                // upstream 0.6.1: hint rule (car moving yes, in P and stopped or data not valid no)
                String rule = BlackBox.ruleCheck();
                if (rule != null) {
                    set(it, FAIL, "wrong hint rule: " + rule + " · " + prev, "");
                    break;
                }
                prev += " · hint rule ok (in P and stopped or data not valid: no alarm)";
                // upstream 0.6.8: also whether the causes saved by Android (DropBox, last_kmsg, pstore) are readable
                set(it, OK, "writing (local only) · " + (BlackBox.size() / 1024) + " kB of 128 · " + prev
                        + (BlackBox.END_CRASH.equals(BlackBox.prevEnd()) ? " ⚠" : "") + " · Android causes: " + AndroidCause.check(c),
                        BlackBox.size() / 1024 + " kB");
                break;
            }
            case "debugAdb": {
                // phase 5 (upstream 0.7.0): read only, state() only, never usb/wifi; absent if MG4 ADB missing or item off
                Object[] r = AdbClient.check(c, AdbClient.itemOn(c));
                set(it, r[0] == null ? ABSENT : (Boolean) r[0] ? OK : FAIL, (String) r[1], "");
                break;
            }
            default:
                set(it, SKIPPED, "", "");
        }
    }

    /** Phase 5: time of the installation or last update of the launcher (0 if unreadable). */
    static long installTime(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Phase 5: network with internet validated by the system. */
    static boolean online(Context c) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            android.net.Network n = cm == null ? null : cm.getActiveNetwork();
            android.net.NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (Throwable e) {
            return true;   // when in doubt a real error is not hidden
        }
    }

    private static String[] remoteCache;
    private static long remoteAt;

    /** latest.json and notices.json read once per check (read only). */
    private static synchronized String[] remote() {
        long now = android.os.SystemClock.uptimeMillis();
        // phase 5: a failed read is retried (the waiting loop calls this again every 3 s)
        boolean failed = remoteCache != null && (remoteCache[0] == null || remoteCache[1] == null);
        if (remoteCache == null || failed || now - remoteAt > 30_000) {
            remoteCache = Updater.probeRemote();
            remoteAt = now;
        }
        return remoteCache;
    }

    private static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- automatic check after an update ------------------------------------------------------

    private static final String K_DONE_FOR = "checkDoneFor";

    /** If this version has not been checked yet, the silent check starts 60 s later. */
    public static void scheduleAfterUpdate(Context ctx, String version) {
        Context c = ctx.getApplicationContext();
        android.content.SharedPreferences sp = com.mg4.launcher.ui.Prefs.sp(c);
        if (version.equals(sp.getString(K_DONE_FOR, ""))) return;
        main.postDelayed(() -> {
            if (version.equals(sp.getString(K_DONE_FOR, "")) || running) return;
            sp.edit().putString(K_DONE_FOR, version).apply();
            run(c, false, null);
        }, 60_000);
    }
}
