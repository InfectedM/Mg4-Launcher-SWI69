package com.mg4.launcher.ui;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Launcher settings. */
public final class Prefs {
    public static final String[] CAR_COLORS = {
            "Arctic White", "Black Pearl", "Camden Grey", "Cosmic Silver",
            "Ealing Green", "Piccadilly Blue", "Dynamic Red", "Volcano Orange"};
    public static final int[] CAR_COLOR_VALUES = {
            0xFFE8E9E6, 0xFF202227, 0xFF5D6166, 0xFFA9ADB2,
            0xFF4C6A5A, 0xFF2E5597, 0xFFA5161E, 0xFFE1621F};
    /** Rims: names, images and size relative to the 17" of the photo. */
    public static final int[] WHEEL_NAMES = {com.mg4.launcher.R.string.wheel_16, com.mg4.launcher.R.string.wheel_17,
            com.mg4.launcher.R.string.wheel_18_lux, com.mg4.launcher.R.string.wheel_18_xpower};
    public static final int[] WHEEL_RES = {com.mg4.launcher.R.drawable.rim_black16, com.mg4.launcher.R.drawable.rim_aero17,
            com.mg4.launcher.R.drawable.rim_luxury18, com.mg4.launcher.R.drawable.rim_xpower18};
    public static final float[] WHEEL_SCALE = {0.95f, 1f, 1.06f, 1.06f};
    /** The rims of the car photo (stock): not redrawn. */
    public static final int WHEEL_PHOTO = 1;
    public static final String THEME_AUTO = "auto", THEME_NIGHT = "night", THEME_DAY = "day";

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = sp(c);
    }

    /**
     * The main preference file ("mg4launcher"), with the one-time key migration done first
     * ({@link com.mg4.launcher.svc.PrefsMigration}). Every reader of this file must go through here.
     */
    public static SharedPreferences sp(Context c) {
        return com.mg4.launcher.svc.PrefsMigration.open(c, com.mg4.launcher.svc.PrefsMigration.MAIN);
    }

    public int carColorIndex() {
        return Math.max(0, Math.min(CAR_COLORS.length - 1, sp.getInt("carColor", 5)));
    }

    public void setCarColorIndex(int i) {
        sp.edit().putInt("carColor", i).apply();
    }

    public int wheelIndex() {
        return Math.max(0, Math.min(WHEEL_RES.length - 1, sp.getInt("wheels", WHEEL_PHOTO)));
    }

    public void setWheelIndex(int i) {
        sp.edit().putInt("wheels", i).apply();
    }

    // --- Windows: automatic closing when leaving the car ---
    /** Mode of each window: AUTO = car's automatic closing, PULSE = held "up" command, OFF = never. */
    public static final int WIN_AUTO = 0, WIN_PULSE = 1, WIN_OFF = 2;
    public static final int[] WIN_SPEEDS = {5, 10, 20, 30, 40};
    public static final int[] WIN_MINUTES = {1, 3, 5, 10, 15};
    public static final int[] WIN_DELAYS = {0, 3, 5, 10, 20, 30};
    public static final int[] WIN_VOLUMES = {25, 50, 75, 100};

    // ---- 0.4.14: settings applied when the car starts (StartProfile) ----------------------------
    /** "Leave as it is" for every choice of the start profile. */
    public static final int KEEP = -1;

    public boolean startEnabled() {
        return sp.getBoolean("startEnabled", false);
    }

    public void setStartEnabled(boolean on) {
        sp.edit().putBoolean("startEnabled", on).apply();
    }

    /** Integer setting of the start profile ("startMode", "startRegen", "startPower", "startTemp", "startAuto",
     *  "startFan", "startAir", "startEco", "startRecirc"); KEEP if not set. */
    public int startInt(String key) {
        return sp.getInt(key, KEEP);
    }

    public void setStartInt(String key, int v) {
        if (v == startInt(key)) return;
        sp.edit().putInt(key, v).apply();
        if (com.mg4.launcher.svc.StartProfile.MODE.equals(key) || com.mg4.launcher.svc.StartProfile.REGEN.equals(key))
            com.mg4.launcher.svc.DriveProfiles.drivingChanged();
    }

    /** Last moment (wall clock) the car was seen in READY, to tell a new start from a short stop. */
    public long lastReadyAt() {
        return sp.getLong("lastReadyAt", 0);
    }

    public void setLastReadyAt(long t) {
        sp.edit().putLong("lastReadyAt", t).apply();
    }

    public String startLast() {
        return sp.getString("startLast", "");
    }

    public void setStartLast(String s) {
        sp.edit().putString("startLast", s).apply();
    }

    public boolean winAuto() {
        return sp.getBoolean("winAuto", false);
    }

    public void setWinAuto(boolean on) {
        sp.edit().putBoolean("winAuto", on).apply();
    }

    public int winSpeed() {
        return sp.getInt("winSpeed", 20);
    }

    public void setWinSpeed(int kmh) {
        sp.edit().putInt("winSpeed", kmh).apply();
    }

    public int winMinutes() {
        return sp.getInt("winMinutes", 5);
    }

    public void setWinMinutes(int m) {
        sp.edit().putInt("winMinutes", m).apply();
    }

    public int winDelay() {
        return sp.getInt("winDelay", 5);
    }

    public void setWinDelay(int s) {
        sp.edit().putInt("winDelay", s).apply();
    }

    public boolean winBeep() {
        return sp.getBoolean("winBeep", false);
    }

    public void setWinBeep(boolean on) {
        sp.edit().putBoolean("winBeep", on).apply();
    }

    public int winBeepVolume() {
        return sp.getInt("winBeepVolume", 50);
    }

    public void setWinBeepVolume(int v) {
        sp.edit().putInt("winBeepVolume", v).apply();
    }

    /** area: 0 front left, 1 front right, 2 rear left, 3 rear right. */
    public int winMode(int area) {
        int m = sp.getInt("winMode" + area, WIN_PULSE);
        return m < WIN_AUTO || m > WIN_OFF ? WIN_PULSE : m;
    }

    public void setWinMode(int area, int mode) {
        sp.edit().putInt("winMode" + area, mode).apply();
    }

    public boolean blackRoof() {
        return sp.getBoolean("blackRoof", true);
    }

    public void setBlackRoof(boolean b) {
        sp.edit().putBoolean("blackRoof", b).apply();
    }

    public String themeMode() {
        return sp.getString("theme", THEME_AUTO);
    }

    public void setThemeMode(String m) {
        sp.edit().putString("theme", m).apply();
    }

    // --- installed apps hidden from the grid ---

    public Set<String> hiddenApps() {
        return new HashSet<>(sp.getStringSet("hiddenApps", new HashSet<>()));
    }

    public void setAppHidden(String key, boolean hide) {
        Set<String> s = hiddenApps();
        if (hide) s.add(key);
        else s.remove(key);
        sp.edit().putStringSet("hiddenApps", s).apply();
    }

    // --- updates from GitHub ---
    public static final String DEFAULT_REPO = "InfectedM/Mg4-Launcher-SWI69";
    /** Previous repository names (renamed): switched to the new one automatically. */
    // fork: anyone coming from the original version with the repository saved moves to the fork's one
    private static final String[] OLD_REPOS = {"ernestomicco2026-cell/Mg4-Launcher-SW169", "ernestomicco2026-cell/Mg4-Launcher-SWI69"};

    public String updateRepo() {
        String r = sp.getString("ghRepo", DEFAULT_REPO);
        for (String old : OLD_REPOS) {
            if (old.equalsIgnoreCase(r)) {
                sp.edit().putString("ghRepo", DEFAULT_REPO).apply();
                return DEFAULT_REPO;
            }
        }
        return r;
    }

    public void setUpdateRepo(String r) {
        sp.edit().putString("ghRepo", r == null || r.trim().isEmpty() ? DEFAULT_REPO : r.trim()).apply();
    }

    /** Installing a beta by hand never opts the driver into subsequent beta downloads. */
    public boolean betaUpdates() {
        return sp.getBoolean("betaUpdates", false);
    }

    public void setBetaUpdates(boolean on) {
        sp.edit().putBoolean("betaUpdates", on).apply();
    }

    /** Read-only GitHub token: needed because the repository is private. */
    public String githubToken() {
        return sp.getString("ghToken", "");
    }

    public void setGithubToken(String tok) {
        sp.edit().putString("ghToken", tok == null ? "" : tok.trim()).apply();
    }

    // --- default navigator: "auto" (phone if connected, otherwise MG), "mg", "phone" or package name ---
    public static final String NAV_AUTO = "auto", NAV_MG = "mg", NAV_PHONE = "phone";

    public String navApp() {
        // 0.4.4: the SWI69 has no MG navigator: default Automatic (also for an old "mg" value)
        String v = sp.getString("navApp", NAV_AUTO);
        return NAV_MG.equals(v) ? NAV_AUTO : v;
    }

    public void setNavApp(String v) {
        sp.edit().putString("navApp", v).apply();
    }

    // --- language: "auto" (system language) or code (it, en, es, de, pt, fr, tr) ---
    public String language() {
        return sp.getString("language", com.mg4.launcher.L.AUTO);
    }

    public void setLanguage(String code) {
        sp.edit().putString("language", code).apply();
    }

    // --- display ---
    public boolean socDecimals() {
        return sp.getBoolean("socDecimals", false);
    }

    public void setSocDecimals(boolean b) {
        sp.edit().putBoolean("socDecimals", b).apply();
    }

    /** 0.3.4: battery percentage large and range next to the bar (km and % swapped). */
    public boolean socBig() {
        return sp.getBoolean("socBig", false);
    }

    public void setSocBig(boolean b) {
        sp.edit().putBoolean("socBig", b).apply();
    }

    public boolean showTpms() {
        return sp.getBoolean("showTpms", true);
    }

    public void setShowTpms(boolean b) {
        sp.edit().putBoolean("showTpms", b).apply();
    }

    /** Discreet popup when a new version is on GitHub. */
    public boolean updatePopup() {
        return sp.getBoolean("updatePopup", true);
    }

    /** Last version for which "Più tardi" was pressed: for that one the popup does not reappear. */
    public String dismissedUpdate() {
        return sp.getString("dismissedUpdate", "");
    }

    public void setDismissedUpdate(String tag) {
        sp.edit().putString("dismissedUpdate", tag == null ? "" : tag).apply();
    }

    /** Control size: 0 Normal, 1 Large, 2 Very large. */
    public static final float[] UI_SCALES = {1f, 1.15f, 1.3f};

    public int uiScale() {
        return Math.max(0, Math.min(2, sp.getInt("uiScale", 0)));
    }

    public void setUiScale(int i) {
        sp.edit().putInt("uiScale", i).apply();
    }

    /** Size of the App screen (icons and text): 0 Normal, 1 Large, 2 Very large (1.x). */
    public static final float[] APPS_SCALES = {1f, 1.25f, 1.5f};

    public int appsScale() {
        return Math.max(0, Math.min(2, sp.getInt("appsScale", 0)));
    }

    public void setAppsScale(int i) {
        sp.edit().putInt("appsScale", i).apply();
    }

    public float appsScaleFactor() {
        return APPS_SCALES[appsScale()];
    }

    public float uiScaleFactor() {
        return UI_SCALES[uiScale()];
    }

    /** Driving position: "auto" (as the car), "left", "right". */
    public static final String DRIVE_AUTO = "auto", DRIVE_LEFT = "left", DRIVE_RIGHT = "right";

    public String driveSide() {
        String v = sp.getString("driveSide", DRIVE_AUTO);
        return DRIVE_LEFT.equals(v) || DRIVE_RIGHT.equals(v) ? v : DRIVE_AUTO;
    }

    public void setDriveSide(String v) {
        sp.edit().putString("driveSide", v).apply();
    }

    /** Inside temperature under the outside one (off by default: many cars do not provide it). */
    public boolean showInsideTemp() {
        return sp.getBoolean("showInsideTemp", false);
    }

    public void setShowInsideTemp(boolean b) {
        sp.edit().putBoolean("showInsideTemp", b).apply();
    }

    /** True if the car does not provide the inside temperature (the option is then hidden). */
    public boolean insideTempMissing() {
        return sp.getBoolean("insideTempMissing", false);
    }

    /**
     * 0.4.3: inside temperature Automatic (only if the car provides it) / Show (even "--") / Hide.
     * Those who had turned on the 1.0.2 switch move to Automatic, those who had not touched it stay on Hide.
     */
    public String insideTempMode() {
        String v = sp.getString("insideTempMode", null);
        if (SHOW_AUTO.equals(v) || SHOW_ON.equals(v) || SHOW_OFF.equals(v)) return v;
        return sp.getBoolean("showInsideTemp", false) ? SHOW_AUTO : SHOW_OFF;
    }

    public void setInsideTempMode(String v) {
        sp.edit().putString("insideTempMode", v).apply();
    }

    // --- new in 0.8.0 ---

    /** Date between the range and the time (off by default). */
    public boolean showDate() {
        return sp.getBoolean("showDate", false);
    }

    public void setShowDate(boolean b) {
        sp.edit().putBoolean("showDate", b).apply();
    }

    /** Tyre pressure unit: "auto" (as the cluster), "bar", "kpa", "psi". */
    public static final String TYRE_AUTO = "auto", TYRE_BAR = "bar", TYRE_KPA = "kpa", TYRE_PSI = "psi";

    public String tyreUnit() {
        String v = sp.getString("tyreUnit", TYRE_AUTO);
        return TYRE_BAR.equals(v) || TYRE_KPA.equals(v) || TYRE_PSI.equals(v) ? v : TYRE_AUTO;
    }

    public void setTyreUnit(String v) {
        sp.edit().putString("tyreUnit", v).apply();
    }

    /** Charging buttons under the car (off by default: the space goes to the car). */
    public boolean chargeButtons() {
        return sp.getBoolean("chargeButtons", false);
    }

    public void setChargeButtons(boolean b) {
        sp.edit().putBoolean("chargeButtons", b).apply();
    }

    /**
     * Rear fog button in the bar, shown unless hidden by choice. "auto" is what older versions stored by default: it hid
     * the button because the system bar has one, but that bar is not on screen over the launcher.
     */
    public static final String FOG_AUTO = "auto", FOG_SHOW = "show", FOG_HIDE = "hide";

    public String rearFogMode() {
        String v = sp.getString("rearFog", FOG_AUTO);
        return FOG_SHOW.equals(v) || FOG_HIDE.equals(v) ? v : FOG_AUTO;
    }

    public void setRearFogMode(String v) {
        sp.edit().putString("rearFog", v).apply();
    }

    public boolean showRearFog() {
        return !FOG_HIDE.equals(rearFogMode());
    }

    /** Leave room for climate, lights and playback even with the large bar. */
    static final int BAR_MAX = 5;

    java.util.List<String> barShortcuts() {
        String defaults = bigBar() ? "projection,phone,camera" : "projection,phone,radio,camera,settings";
        java.util.List<String> ids = new java.util.ArrayList<>();
        for (String id : sp.getString("barShortcuts", defaults).split(",")) {
            if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
            if (ids.size() == BAR_MAX) break;
        }
        return ids;
    }

    void setBarShortcuts(java.util.List<String> ids) {
        sp.edit().putString("barShortcuts", android.text.TextUtils.join(",", ids)).apply();
    }

    int barShortcutSize() {
        return sp.getInt("barShortcutSize", 0);
    }

    void setBarShortcutSize(int size) {
        sp.edit().putInt("barShortcutSize", size).apply();
    }

    public boolean bigBar() {
        return sp.getBoolean("bigBar", false);
    }

    public void setBigBar(boolean b) {
        sp.edit().putBoolean("bigBar", b).apply();
    }

    /** 0.8.2: A/C, AUTO and recirculation in "Clima", seats and wheel in "Comfort" (one button per group). */
    public boolean groupedButtons() {
        return sp.getBoolean("groupedButtons", true);
    }

    public void setGroupedButtons(boolean b) {
        sp.edit().putBoolean("groupedButtons", b).apply();
    }

    /** 0.8.2: LKA and OPD buttons in the bar (if the car has them). */
    public boolean showAssist() {
        return sp.getBoolean("showAssist", true);
    }

    public void setShowAssist(boolean b) {
        sp.edit().putBoolean("showAssist", b).apply();
    }

    // --- Driving group items and turn-signal camera (upstream 0.5.3 / 0.6.0 / 0.6.4) ---
    /** Items of the Driving group, in their order; ids match the group tiles. */
    public static final String DRV_LKA = "lka", DRV_OPD = "opd", DRV_ACC = "acc", DRV_PEDAL = "pedal", DRV_MODE = "mode",
            DRV_REGEN = "regen", DRV_BAT_HEAT = "bheat";
    /** Phase 5: Custom mode items (power, steering) and the drive profiles button. */
    public static final String DRV_CUSTOM = "custom", DRV_PROFILES = "profiles";
    public static final String[] DRV_ALL = {DRV_LKA, DRV_OPD, DRV_ACC, DRV_PEDAL, DRV_MODE, DRV_REGEN, DRV_BAT_HEAT, DRV_CUSTOM, DRV_PROFILES};

    /** Driving group items the user hid (all shown by default; an item added later appears by itself). */
    public Set<String> driveItemsHidden() {
        Set<String> out = new HashSet<>();
        for (String p : sp.getString("driveItemsHidden", "").split(",")) if (!p.trim().isEmpty()) out.add(p.trim());
        return out;
    }

    public boolean driveItemShown(String id) {
        return !driveItemsHidden().contains(id);
    }

    public void setDriveItemShown(String id, boolean shown) {
        Set<String> h = driveItemsHidden();
        if (shown) h.remove(id);
        else h.add(id);
        sp.edit().putString("driveItemsHidden", android.text.TextUtils.join(",", h)).apply();
    }

    /** Side camera of a 360 app in the car panel while the turn signal is on (off by default, as upstream). */
    public boolean indicatorCam() {
        return sp.getBoolean("indicatorCam", false);
    }

    public void setIndicatorCam(boolean b) {
        sp.edit().putBoolean("indicatorCam", b).apply();
    }

    /** Source of the indicator camera when both MG4 Vista and MG4 360 are installed. */
    public static final String IND_AUTO = "auto", IND_VISTA = "vista", IND_OTHER = "other";

    public String indicatorSource() {
        return sp.getString("indicatorSource", IND_AUTO);
    }

    public void setIndicatorSource(String v) {
        sp.edit().putString("indicatorSource", v).apply();
    }

    /** Seconds after power-on to press Home automatically: 0 = off, 5/10/15/20/30. */
    public static final int[] AUTO_HOME_SECONDS = {0, 5, 10, 15, 20, 30};

    public int autoHomeSeconds() {
        return autoHomeSeconds(sp);
    }

    public static int autoHomeSeconds(SharedPreferences sp) {
        int v = sp.getInt("autoHomeSeconds", 0);
        for (int s : AUTO_HOME_SECONDS) if (s == v) return v;
        return 0;
    }

    public void setAutoHomeSeconds(int s) {
        sp.edit().putInt("autoHomeSeconds", s).apply();
    }

    /** Last version for which the "Novità" popup was shown. */
    public String newsShownFor() {
        return sp.getString("newsShownFor", "");
    }

    public void setNewsShownFor(String v) {
        sp.edit().putString("newsShownFor", v).apply();
    }

    // --- 0.4.0 ---

    /** Distance unit: "auto" (as the cluster), "km", "mi". */
    public static final String DIST_AUTO = "auto", DIST_KM = "km", DIST_MI = "mi";

    public String distUnit() {
        String v = sp.getString("distUnit", DIST_AUTO);
        return DIST_KM.equals(v) || DIST_MI.equals(v) ? v : DIST_AUTO;
    }

    public void setDistUnit(String v) {
        sp.edit().putString("distUnit", v).apply();
    }

    /** 360 key of the bar: "" default, "orig", "mg4", "app:<package>", "hidden". */
    public static final String CAM_ORIGINAL = "orig", CAM_MG4 = "mg4", CAM_APP = "app:", CAM_HIDDEN = "hidden";
    /** Upstream 0.6.8: "Automatic" = the installed substitute 360 app (MG4 Vista if more than one), otherwise the original. */
    public static final String CAM_AUTO = "auto";

    public String cam360() {
        return sp.getString("cam360", "");
    }

    public void setCam360(String v) {
        sp.edit().putString("cam360", v == null ? "" : v).apply();
    }

    // --- 0.4.2 ---

    /** Three-way choices: "auto" (as the car), "show" (always show), "hide" (always hide). */
    public static final String SHOW_AUTO = "auto", SHOW_ON = "show", SHOW_OFF = "hide";

    // --- 0.4.3 ---

    /**
     * 1.0.4 (issue #28): audio sources to show. The HIDDEN ones are saved (so new sources appear by
     * themselves); default: none hidden. CarPlay and Android Auto cannot be hidden.
     */
    public boolean sourceShown(int src) {
        // 0.4.4 (SWI69): the second USB port follows the "USB" choice
        if (src == com.mg4.launcher.svc.MediaClient.SRC_USB2) src = com.mg4.launcher.svc.MediaClient.SRC_USB;
        return !("," + sp.getString("hiddenSources", "") + ",").contains("," + src + ",");
    }

    public void setSourceShown(int src, boolean shown) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        for (String x : sp.getString("hiddenSources", "").split(",")) if (!x.trim().isEmpty()) set.add(x.trim());
        if (shown) set.remove(String.valueOf(src));
        else set.add(String.valueOf(src));
        sp.edit().putString("hiddenSources", android.text.TextUtils.join(",", set)).apply();
    }

    /** 1.0.4 (point F): charging animation (default: on). */
    public boolean chargeAnim() {
        return sp.getBoolean("chargeAnim", true);
    }

    public void setChargeAnim(boolean on) {
        sp.edit().putBoolean("chargeAnim", on).apply();
    }

    /** Order at the top of the right panel: false = sources then Map/Media (current, default), true = swapped. */

    /** Bottom panel next to the climate: "media" (as before, default), "phone" (favourites), "app" (shortcuts). */
    public static final String TILE_MEDIA = "media", TILE_PHONE = "phone", TILE_APPS = "app";
    public static final int TILE_MAX = 6;

    public String tileMode() {
        String v = sp.getString("tileMode", TILE_MEDIA);
        return TILE_PHONE.equals(v) || TILE_APPS.equals(v) ? v : TILE_MEDIA;
    }

    public void setTileMode(String v) {
        sp.edit().putString("tileMode", v).apply();
    }

    /** Phone favourites chosen by the user (name, number), at most 6. They stay only on the car, never in the logs. */
    public java.util.List<String[]> tileContacts() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        for (String line : sp.getString("tileContacts", "").split("\n")) {
            int tab = line.indexOf('\t');
            if (tab <= 0 || tab == line.length() - 1) continue;
            out.add(new String[]{line.substring(0, tab), line.substring(tab + 1)});
            if (out.size() == TILE_MAX) break;
        }
        return out;
    }

    public void setTileContacts(java.util.List<String[]> list) {
        StringBuilder sb = new StringBuilder();
        for (String[] c : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(c[0].replace('\t', ' ').replace('\n', ' ')).append('\t').append(c[1]);
        }
        sp.edit().putString("tileContacts", sb.toString()).apply();
    }

    /** App shortcuts of the panel (packages), at most 6. */
    public java.util.List<String> tileApps() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String p : sp.getString("tileApps", "").split(",")) if (!p.trim().isEmpty() && out.size() < TILE_MAX) out.add(p.trim());
        return out;
    }

    public void setTileApps(java.util.List<String> pkgs) {
        sp.edit().putString("tileApps", android.text.TextUtils.join(",", pkgs)).apply();
    }

    private String tri(String key) {
        String v = sp.getString(key, SHOW_AUTO);
        return SHOW_ON.equals(v) || SHOW_OFF.equals(v) ? v : SHOW_AUTO;
    }

    /** Point 7d: charge limit (Automatic = only if the car supports the command). */
    public String chargeLimitMode() {
        return tri("chargeLimitMode");
    }

    public void setChargeLimitMode(String v) {
        sp.edit().putString("chargeLimitMode", v).apply();
    }

    /** Point 9: seat and wheel heating (Automatic = according to the car configuration). */
    public String heatMode() {
        return tri("heatMode");
    }

    public void setHeatMode(String v) {
        sp.edit().putString("heatMode", v).apply();
    }

    /** Point 6: after reversing, return to the previous app (CarPlay, Android Auto, navigator…). */
    public boolean retroReturn() {
        return sp.getBoolean("retroReturn", true);
    }

    public void setRetroReturn(boolean b) {
        sp.edit().putBoolean("retroReturn", b).apply();
    }

    /** Full screen during phone calls: the MG bars stay hidden (svc/CallBars). */
    public boolean callFullscreen() {
        return callFullscreen(sp);
    }

    public void setCallFullscreen(boolean b) {
        sp.edit().putBoolean("callFullscreen", b).apply();
    }

    public static boolean callFullscreen(SharedPreferences sp) {
        return sp.getBoolean("callFullscreen", true);
    }

    public static boolean retroReturn(SharedPreferences sp) {
        return sp.getBoolean("retroReturn", true);
    }

    /** Point 8b: top-right button: "proj" (CarPlay / Android Auto), "app:<package>", "none". */
    /**
     * Button next to Map/Media (from SWI68 1.0.4): none or an app. CarPlay/Android Auto are in the bottom
     * bar. 0.4.4: the "an app" choice of the old top-right button of 0.4.2–0.4.3 is carried over.
     */
    public static final String TOP_PROJECTION = "projection", TOP_APP = "app:", TOP_NONE = "none";

    public String topButton() {
        // the 0.4.2–0.4.3 quick button is carried over by PrefsMigration
        String v = sp.getString("topButton", TOP_PROJECTION);
        return TOP_NONE.equals(v) || v.startsWith(TOP_APP) ? v : TOP_PROJECTION;
    }

    public void setTopButton(String v) {
        sp.edit().putString("topButton", v == null ? TOP_PROJECTION : v).apply();
    }

    /** Upstream 0.5.0 (issue #53): quick apps next to the navigation button, from 0 to 3. */
    public static final int QUICK_MAX = 3;

    /**
     * Packages of the chosen quick apps (at most 3, in order). Without a choice yet, the app of the old single button
     * ("topButton" = app:package) is carried over.
     */
    public java.util.List<String> quickApps() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (sp.contains("quickApps")) {
            for (String p : sp.getString("quickApps", "").split(","))
                if (!p.trim().isEmpty() && !out.contains(p.trim()) && out.size() < QUICK_MAX) out.add(p.trim());
        } else {
            String top = topButton();
            if (top.startsWith(TOP_APP) && top.length() > TOP_APP.length()) out.add(top.substring(TOP_APP.length()));
        }
        return out;
    }

    public void setQuickApps(java.util.List<String> pkgs) {
        sp.edit().putString("quickApps", android.text.TextUtils.join(",", pkgs)).apply();
    }

    /** How many quick apps to show (0–3). Without a choice: as many as the old single button had (0 or 1). */
    public int quickCount() {
        int n = sp.getInt("quickAppCount", -1);
        if (n < 0) n = quickApps().size();
        return Math.max(0, Math.min(QUICK_MAX, n));
    }

    public void setQuickCount(int n) {
        sp.edit().putInt("quickAppCount", Math.max(0, Math.min(QUICK_MAX, n))).apply();
    }

    // ---- car panel and charging (ported from upstream 0.4.6-0.6.5) -------------------------------------------------

    /** Car panel on the left of the home (shown by default); hidden = {@link #sideWidget()} takes its place. */
    public boolean carPanel() {
        return sp.getBoolean("carPanel", true);
    }

    public void setCarPanel(boolean b) {
        sp.edit().putBoolean("carPanel", b).apply();
    }

    public static final String SIDE_CLOCK = "clock", SIDE_MAP = "map", SIDE_MEDIA = "media", SIDE_PHONE = "phone";
    public static final String[] SIDE_ALL = {SIDE_CLOCK, SIDE_MAP, SIDE_MEDIA, SIDE_PHONE};

    /** What replaces the car when the car panel is hidden. */
    public String sideWidget() {
        String v = sp.getString("sideWidget", SIDE_CLOCK);
        return java.util.Arrays.asList(SIDE_ALL).contains(v) ? v : SIDE_CLOCK;
    }

    public void setSideWidget(String v) {
        sp.edit().putString("sideWidget", v).apply();
    }

    /** What sits next to the battery bar: the battery (default), the instant consumption or both. */
    public static final String BESIDE_BATTERY = "battery", BESIDE_POWER = "power", BESIDE_BOTH = "both";

    public String besideBattery() {
        String v = sp.getString("besideBattery", BESIDE_BATTERY);
        return BESIDE_POWER.equals(v) || BESIDE_BOTH.equals(v) ? v : BESIDE_BATTERY;
    }

    public void setBesideBattery(String v) {
        sp.edit().putString("besideBattery", v).apply();
    }

    /** Lights, turn signals and tyre temperature on the car picture (off by default, as upstream). */
    public boolean carFigure() {
        return sp.getBoolean("carFigure", false);
    }

    public void setCarFigure(boolean b) {
        sp.edit().putBoolean("carFigure", b).apply();
    }

    /** "Turn off the car" button in the bottom bar (off by default). */
    public boolean powerButton() {
        return sp.getBoolean("powerButton", false);
    }

    public void setPowerButton(boolean b) {
        sp.edit().putBoolean("powerButton", b).apply();
    }

    /** Buttons of the charging bar under the car: at most {@link #CB_MAX}, in the chosen order. */
    public static final String CB_LIMIT = "limit", CB_CURRENT = "current", CB_START = "start", CB_SCHED = "schedule",
            CB_UNLOCK = "unlock", CB_HEAT = "heat";
    public static final String[] CB_ALL = {CB_LIMIT, CB_CURRENT, CB_START, CB_SCHED, CB_UNLOCK, CB_HEAT};
    public static final int CB_MAX = 5;
    /** Default = the bar as it was before the choice existed, in the same order. */
    public static final String[] CB_DEFAULT = {CB_LIMIT, CB_CURRENT, CB_SCHED, CB_START, CB_UNLOCK};

    public java.util.List<String> chargeBar() {
        java.util.List<String> out = new java.util.ArrayList<>();
        String v = sp.getString("chargeBarButtons", null);
        if (v == null) return new java.util.ArrayList<>(java.util.Arrays.asList(CB_DEFAULT));
        for (String p : v.split(",")) {
            p = p.trim();
            if (java.util.Arrays.asList(CB_ALL).contains(p) && !out.contains(p) && out.size() < CB_MAX) out.add(p);
        }
        return out;
    }

    public void setChargeBar(java.util.List<String> ids) {
        sp.edit().putString("chargeBarButtons", android.text.TextUtils.join(",", ids)).apply();
    }

    // ---- phase 4: embedded panel (Android Auto / CarPlay or a navigator inside the right panel) -------------------

    /** CarPlay only. Old MG4Link selections fall back to full screen. */
    public static final String AA_PANEL_OFF = "off", AA_PANEL_LAUNCHER = "launcher";

    public String aaPanel() {
        String v = sp.getString("aaPanel", AA_PANEL_LAUNCHER);
        return AA_PANEL_LAUNCHER.equals(v) ? v : AA_PANEL_OFF;
    }

    public void setAaPanel(String v) {
        sp.edit().putString("aaPanel", v).apply();
    }

    /** CarPlay in the panel from the launcher (virtual display). */
    public boolean aaWindow() {
        return AA_PANEL_LAUNCHER.equals(aaPanel());
    }

    /** Open CarPlay in the panel when connected. */
    public boolean aaConnectTile() {
        return sp.getBoolean("aaConnectPanel", false);
    }

    public void setAaConnectTile(boolean b) {
        sp.edit().putBoolean("aaConnectPanel", b).apply();
    }

    /** The chosen navigation app (if resizable) in the right panel. Off by default. */
    public boolean mapPanelWindow() {
        return sp.getBoolean("navInPanel", false);
    }

    public void setMapPanelWindow(boolean b) {
        sp.edit().putBoolean("navInPanel", b).apply();
    }

    /** Touch in the panel: true = controls the app (default), false = opens it full screen. */
    public boolean pipTouchControl() {
        return sp.getBoolean("panelTouchControl", true);
    }

    public void setPipTouchControl(boolean b) {
        sp.edit().putBoolean("panelTouchControl", b).apply();
    }

    /** Only the map in the panel (CarPlay shortcut column cut off). Off by default. */
    public boolean projBarCrop() {
        return sp.getBoolean("panelHideCarPlayBar", false);
    }

    public void setProjBarCrop(boolean b) {
        sp.edit().putBoolean("panelHideCarPlayBar", b).apply();
    }

    /** Android refused this app in the panel (or it jumped to full screen twice): it is not offered any more. */
    public boolean pipRefused(String pkg) {
        return pkg != null && sp.getBoolean("panelRefused:" + pkg, false);
    }

    public void setPipRefused(String pkg) {
        sp.edit().putBoolean("panelRefused:" + pkg, true).apply();
    }

    /** Width of the CarPlay shortcut column last measured for a projection app (virtual display px), 0 if none. */
    public int projBarWidth(String pkg) {
        return sp.getInt("panelBarWidth:" + pkg, 0);
    }

    public void setProjBarWidth(String pkg, int w) {
        sp.edit().putInt("panelBarWidth:" + pkg, w).apply();
    }

    public SharedPreferences raw() {
        return sp;
    }

    // --- phase 2 (weather, temperature arrows) ---

    /** Upstream 0.6.0: weather icon and word next to the outside temperature (on by default, like upstream). */
    public boolean weather() {
        return sp.getBoolean("showWeather", true);
    }

    public void setWeather(boolean b) {
        sp.edit().putBoolean("showWeather", b).apply();
    }

    /** Upstream 0.4.8: temperature arrows coloured (raise = warm, lower = cold), on by default like upstream. */
    public boolean tempArrowsColored() {
        return sp.getBoolean("tempArrowsColored", true);
    }

    public void setTempArrowsColored(boolean b) {
        sp.edit().putBoolean("tempArrowsColored", b).apply();
    }
}
