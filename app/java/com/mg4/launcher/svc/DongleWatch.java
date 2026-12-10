package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.media.AudioManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Automatic restart of wireless CarPlay / Android Auto dongles that sometimes do not start until unplugged and
 * plugged back (e.g. "AutoKit-TBox Plus", "SmartBox").
 * <ul>
 *   <li>acts only with a recognized dongle: USB vendor of the dongles (Carlinkit 1314) or the USB device
 *   whose serial number already gave a session with a dongle name (the launcher learns it by itself). An iPhone or
 *   an Android phone connected by cable and music sticks are never touched;</li>
 *   <li>only if N seconds after power-on (20 by default) no CarPlay/AA session has started;</li>
 *   <li>at most 2 attempts per power-on: reset of the dongle's USB port (like unplugging and replugging it), then
 *   restart of the CarPlay/AA service (Allgo);</li>
 *   <li>0.9.8 (like the SWI68): no more "automatic" detection of any Apple/Android: wireless dongles show up on USB
 *   as an iPhone (05ac:12a8) or in Android accessory mode (18d1:2d00), just like phones on a cable, which were being
 *   reset. Now only these count as dongles: dongle vendor (Carlinkit), dongle USB name (e.g. "smartlinkBox",
 *   "OKBox") or a serial number that already gave a session with a dongle name. Apple, Android accessory mode
 *   and devices presenting themselves as a phone (name, class) are excluded in all other cases, and so are serial
 *   numbers that gave a session with a phone name. With an excluded phone connected nothing on USB is
 *   touched. The reason for each exclusion goes into the diagnostics (dongle.escluso);</li>
 *   <li>never during a call.</li>
 *   <li>phase 5 (upstream 0.4.6-0.4.7, from SWI68 1.0.6, issue #43, "more careful dongle restart"): acts only with a
 *   dongle already recognized in a past session (VID:PID stored) and connected now; with no dongle visible it does
 *   nothing; the dongle USB reset is skipped if a USB stick is (or was) seen, also on USB 2, and never before 40 s
 *   from power-on; the second attempt restarts ALL the AllGo services and checks they come back; never with a phone
 *   connected (cable or Bluetooth) or in a call. The SWI69 never powers the ports off.</li>
 * </ul>
 * Every step goes into the diagnostics (dongle.* keys).
 */
public final class DongleWatch {
    private static final String PREFS = PrefsMigration.DONGLE;
    /** USB vendors of dongles (not of phones): Carlinkit / "Magic Communication Tec.". */
    private static final int[] DONGLE_VIDS = {0x1314};
    private static final int APPLE_VID = 0x05AC, GOOGLE_AOAP_VID = 0x18D1;
    /** Names the dongles present to CarPlay/AA with (lowercase, no spaces). */
    private static final String[] DONGLE_NAMES = {"autokit", "carlinkit", "cpc200", "tbox", "smartbox", "ottocast",
            "u2w", "u2aw", "aawireless", "ma1", "carsifi", "cplay2air", "magicbox", "aibox", "wireless", "dongle", "adapter",
            "carplaybox", "playbox", "bmbox", "okbox", "smartlink", "carlink", "cpbox", "aabox", "linkbox", "aiplay",
            "vehiconn", "play2video", "carbox"};
    /** Phone names (lowercase, no spaces): USB or session with these names = phone, never reset. */
    private static final String[] PHONE_NAMES = {"iphone", "ipad", "pixel", "redmi", "xiaomi", "poco", "galaxy", "samsung",
            "oneplus", "huawei", "honor", "oppo", "vivo", "realme", "motorola", "moto", "nokia", "xperia", "sony", "nothing",
            "phone", "android"};
    private static final String[] ALLGO_PACKAGES = {"com.allgo.carplay.service", "com.allgo.app.androidauto", "com.allgo.rui"};

    private static DongleWatch instance;

    public static synchronized DongleWatch get(Context c, MediaClient media) {
        if (instance == null) instance = new DongleWatch(c.getApplicationContext(), media);
        return instance;
    }

    /** Instance already created by the launcher (null before the services start). */
    public static synchronized DongleWatch peek() {
        return instance;
    }

    private final Context ctx;
    private final MediaClient media;
    private final SharedPreferences sp;
    private final Handler bg;
    private boolean started;

    private DongleWatch(Context c, MediaClient media) {
        ctx = c;
        this.media = media;
        sp = PrefsMigration.open(c, PREFS);
        HandlerThread th = new HandlerThread("mg4-dongle");
        th.start();
        bg = new Handler(th.getLooper());
    }

    // ---- settings --------------------------------------------------------------------------

    public boolean enabled() {
        return sp.getBoolean("enabled", true);
    }

    public void setEnabled(boolean on) {
        sp.edit().putBoolean("enabled", on).apply();
        Diag.put("dongle.auto", on ? "on" : "off");
    }

    /** Seconds after power-on before acting. */
    public int delaySeconds() {
        return sp.getInt("seconds", 20);
    }

    public void setDelaySeconds(int s) {
        sp.edit().putInt("seconds", s).apply();
    }

    // ---- start -----------------------------------------------------------------------------

    public synchronized void start() {
        if (started) return;
        started = true;
        bg.post(this::logUsb);
        long wait = delaySeconds() * 1000L - SystemClock.elapsedRealtime();
        bg.postDelayed(this::check, Math.max(3000, wait));
        bg.postDelayed(watch, 3_000);   // phase 5 (upstream 0.4.6): early, for the boot timeline (USB stick, AllGo services)
    }

    /** The dongle USB reset is never done before these seconds from power-on (the dongle needs time to start). */
    private static final int RESET_MIN_S = 40;
    private int watchTick;
    /** Phase 5: USB stick seen after the start (the dongle is no longer reset until next power-on); AllGo services seen running. */
    private volatile boolean storageSeen, allgoSeen;

    /**
     * Phase 5 (upstream 0.4.6): every 5 s for the first 10 minutes (then every 20 s): USB stick and AllGo services for
     * the boot timeline; every 20 s it learns the dongle during sessions (also those that start late).
     */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            boolean early = SystemClock.elapsedRealtime() < 10 * 60_000L;
            try {
                if (!storageSeen && (storagePresent() || usb2Music())) {
                    storageSeen = true;
                    Diag.put("dongle.usbStick", "USB stick seen: the dongle is not reset again in this power-on");
                    BootLog.mark("usbStick", null);
                }
                if (!allgoSeen && early) {
                    String run = allgoRunning();
                    if (run.contains("RemoteUIService") && (run.contains("CarPlayService") || run.contains("AndroidAuto"))) {
                        allgoSeen = true;
                        BootLog.mark("allgo", null);
                    }
                }
                if (watchTick++ % 4 == 0) {
                    learn();
                    logUsb();
                }
            } catch (Throwable e) {
                Diag.error("dongle.watch", e.toString());
            }
            bg.postDelayed(this, early ? 5_000 : 20_000);
        }
    };

    /** A USB stick or disk (mass storage class) is connected. */
    private boolean storagePresent() {
        for (UsbDevice d : devices()) {
            if (systemDevice(d)) continue;
            if (d.getDeviceClass() == 8) return true;
            try {
                for (int i = 0; i < d.getInterfaceCount(); i++) if (d.getInterface(i).getInterfaceClass() == 8) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /** Music on the second port (state written by the SWI69 Media app). */
    private boolean usb2Music() {
        try {
            return Settings.System.getInt(ctx.getContentResolver(), "usb2AvailableStatus", 0) == 1;
        } catch (Throwable e) {
            return false;
        }
    }

    private int bootCount() {
        try {
            return Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        } catch (Throwable e) {
            return 0;
        }
    }

    /** Attempts already made in this power-on (stays correct even if the launcher restarts). */
    private int attempts() {
        return sp.getInt("boot", -1) == bootCount() ? sp.getInt("attempts", 0) : 0;
    }

    private void setAttempts(int n) {
        sp.edit().putInt("boot", bootCount()).putInt("attempts", n).apply();
    }

    private boolean sessionActive() {
        return media.last().deviceType != 0;
    }

    /**
     * Phase 5 (upstream 0.4.6): acts ONLY if a dongle already recognized (seen in a past session, VID:PID stored) is
     * connected NOW and the session does not start. "Dongle not visible" = nothing. Whoever never had a recognized
     * dongle: the function stays off by itself. Never the USB reset with a USB stick (even only seen after the start);
     * never stopping the services with a phone connected (cable or Bluetooth) or in a call. Every decision goes into
     * dongle.result with the reason.
     */
    private void check() {
        if (sessionActive()) {
            Diag.put("dongle.result", attempts() == 0 ? "session started on its own" : "session started after " + attempts() + " attempts");
            learn();
            return;
        }
        if (!enabled()) {
            Diag.put("dongle.result", "no session, automatic restart off");
            return;
        }
        if (knownIds().isEmpty() && learned().isEmpty()) {
            Diag.put("dongle.result", "no session · never seen a recognized dongle in a session: function off by itself, doing nothing");
            return;
        }
        int n = attempts();
        if (n >= 2) {
            Diag.put("dongle.result", "no session after 2 attempts: nothing more this power-on");
            return;
        }
        if (inCall()) {
            Diag.put("dongle.result", "call in progress: postponing 15 s");
            bg.postDelayed(this::check, 15_000);
            return;
        }
        UsbDevice d = findDongle();
        if (d == null) {
            String excl = excluded();
            Diag.put("dongle.result", "no session, but no recognized dongle connected now"
                    + (excl.isEmpty() ? "" : " (only " + excl + " connected)") + ": doing nothing");
            return;
        }
        long again = Math.max(delaySeconds(), 30) * 1000L;
        if (n == 0) {
            String excl = excluded();
            if (!excl.isEmpty()) {
                Diag.put("dongle.result", "dongle " + describe(d) + " connected, but a phone is also on a cable (" + excl + "): touching nothing");
                return;
            }
            long left = RESET_MIN_S * 1000L - SystemClock.elapsedRealtime();
            if (left > 0) {
                Diag.put("dongle.result", "dongle " + describe(d) + " connected, no session: waiting " + (left / 1000) + " s more");
                bg.postDelayed(this::check, left);
                return;
            }
            setAttempts(1);
            String why = storagePresent() ? "USB stick connected" : storageSeen || usb2Music() ? "USB stick seen after the start" : null;
            StringBuilder sb = new StringBuilder("dongle " + describe(d) + " connected and no session · ");
            if (why == null) sb.append("USB reset of the dongle only: ").append(resetUsb(d) ? "done" : "failed");
            else sb.append("USB not touched (").append(why).append(")");
            Diag.put("dongle.attempt1", sb.toString());
            Diag.put("dongle.result", "attempt 1 done: checking again in " + again / 1000 + " s");
            BootLog.mark("dongle", "attempt 1");
            if (why == null) checkReappear("dongle.afterReset", d.getVendorId(), d.getProductId());
            bg.postDelayed(this::check, again);
            return;
        }
        String phone = phoneConnected();   // only before attempt 2: opens the phone service for a few seconds
        if (phone != null) {
            Diag.put("dongle.result", "dongle " + describe(d) + " connected, no session after attempt 1, but a phone is connected ("
                    + phone + "): the CarPlay/Android Auto services are not stopped");
            return;
        }
        if (sessionActive() || inCall()) {   // the phone check takes a few seconds: check again
            Diag.put("dongle.result", sessionActive() ? "session started during the check: no attempt 2" : "call in progress: postponing 15 s");
            if (!sessionActive()) bg.postDelayed(this::check, 15_000);
            return;
        }
        setAttempts(2);
        Diag.put("dongle.attempt2", "restart of all the CarPlay/Android Auto services: " + restartAllgo());
        BootLog.mark("dongle", "attempt 2");
        bg.postDelayed(this::check, again);
    }

    /** Phone connected: on a cable (excluded from the restart) or via Bluetooth. null if none. */
    private String phoneConnected() {
        if (!excluded().isEmpty()) return "USB cable";
        PhoneClient pc = null;
        try {
            pc = PhoneClient.get(ctx);
            pc.start(null);
            for (int i = 0; i < 20 && !pc.serviceConnected(); i++) SystemClock.sleep(250);
            SystemClock.sleep(800);   // state read after the connection
            if (pc.phoneConnected()) return "Bluetooth";
            if (!pc.serviceConnected()) Diag.put("dongle.phone", "phone service not reachable: Bluetooth not checked");
        } catch (Throwable e) {
            Diag.put("dongle.phone", "Bluetooth check failed: " + e.getClass().getSimpleName());
        } finally {
            if (pc != null) try {
                pc.stop(null);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /** "Riavvia CarPlay/AA" button: dongle reset if recognized, then service restart. */
    public void restartNow(Runnable onDone) {
        bg.post(() -> {
            String res;
            if (inCall()) {
                res = "call in progress: not restarted";
            } else {
                UsbDevice d = findDongle();
                StringBuilder sb = new StringBuilder();
                String excl = excluded();
                if (d == null && !excl.isEmpty()) sb.append("only ").append(excl).append(" connected: USB not touched; ");
                if (d != null && (storagePresent() || storageSeen || usb2Music())) sb.append("USB stick present or seen: USB not touched; ");
                else if (d != null) sb.append("reset USB ").append(describe(d)).append(": ").append(resetUsb(d) ? "done" : "failed").append("; ");
                sb.append("service: ").append(restartAllgo());
                res = sb.toString();
            }
            Diag.put("dongle.manual", res);
            if (onDone != null) new Handler(android.os.Looper.getMainLooper()).post(onDone);
        });
    }

    public boolean inCall() {
        try {
            AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            int m = am == null ? 0 : am.getMode();
            if (m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE) return true;
        } catch (Throwable ignored) {
        }
        return media.remoteCallActive();
    }

    // ---- detection -------------------------------------------------------------------------

    private static boolean dongleName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (n.isEmpty() || n.contains("iphone") || n.contains("ipad")) return false;
        for (String d : DONGLE_NAMES) if (n.contains(d)) return true;
        return false;
    }

    private Set<String> learned() {
        return new HashSet<>(sp.getStringSet("serials", new HashSet<>()));
    }

    private Set<String> phones() {
        return new HashSet<>(sp.getStringSet("phones", new HashSet<>()));
    }

    /**
     * Active session: with a dongle name, the serial numbers of the connected Apple/AOAP/dongle USB devices are remembered;
     * with a phone name (e.g. "iPhone 16 Pro max", "REDMI Note…") that serial number becomes a phone, which is
     * never reset. The last session seen counts.
     */
    private void learn() {
        MediaClient.State m = media.last();
        if (m.deviceType == 0) return;
        boolean dongle = dongleName(m.deviceName);
        Set<String> s = learned(), ph = phones(), ids = knownIds();
        boolean changed = false;
        for (UsbDevice d : devices()) {
            int vid = d.getVendorId();
            if (vid != APPLE_VID && vid != GOOGLE_AOAP_VID && !isDongleVid(vid) && !dongleName(product(d))) continue;
            String serial = serial(d);
            if (serial.isEmpty()) {
                Diag.putQuiet("dongle.serial", describe(d) + ": serial number not readable");
                if (dongle && !generic(d)) changed |= ids.add(idOf(d));   // VID:PID of the dongles only: that is enough
                continue;
            }
            if (dongle) changed |= s.add(serial) | ph.remove(serial);
            else changed |= ph.add(serial) | s.remove(serial);
            if (dongle) changed |= ids.add(idOf(d));
        }
        if (changed) {
            sp.edit().putStringSet("serials", s).putStringSet("phones", ph).putStringSet(K_IDS, ids).apply();
            if (dongle) Diag.put("dongle.detected", m.deviceName + " (" + s.size() + " serial numbers stored)");
            // 1.0.4: no phone name in the log (personal data)
            else Diag.put("dongle.phoneDetected", "session with a phone: the USB device is a phone, it will never be reset");
        }
    }

    private static boolean isDongleVid(int vid) {
        for (int v : DONGLE_VIDS) if (v == vid) return true;
        return false;
    }

    /** Phase 5 (new pref key): VID:PID of the dongles seen in a session with a dongle name (upstream 0.4.6). */
    private static final String K_IDS = "dongleIds";

    private Set<String> knownIds() {
        return new HashSet<>(sp.getStringSet(K_IDS, new HashSet<>()));
    }

    private static String idOf(UsbDevice d) {
        return String.format(Locale.US, "%04x:%04x", d.getVendorId(), d.getProductId());
    }

    /** VID:PID also used by phones (Apple, Android accessory mode): alone they do not say "dongle". */
    private static boolean generic(UsbDevice d) {
        return d.getVendorId() == APPLE_VID || d.getVendorId() == GOOGLE_AOAP_VID;
    }

    /**
     * Phase 5 (upstream 0.4.6, issue #43): only a dongle ALREADY RECOGNIZED in a past session and connected now. The
     * stored VID:PID counts; for Apple and Android accessory mode (the same as phones) the stored serial number is
     * needed too. A serial number already seen in a session with a dongle name (earlier versions) counts as recognized,
     * and its VID:PID is stored. A serial number seen with a phone name is never a dongle. Dongle name or vendor alone
     * are no longer enough.
     */
    private UsbDevice findDongle() {
        Set<String> s = learned(), ph = phones(), ids = knownIds();
        for (UsbDevice d : devices()) {
            if (systemDevice(d)) continue;
            String serial = serial(d);
            if (!serial.isEmpty() && ph.contains(serial)) continue;
            boolean serialKnown = !serial.isEmpty() && s.contains(serial);
            boolean idKnown = ids.contains(idOf(d));
            if (generic(d) ? serialKnown : idKnown || serialKnown) {
                if (!idKnown) {
                    ids.add(idOf(d));
                    sp.edit().putStringSet(K_IDS, ids).apply();
                    Diag.put("dongle.detected", describe(d) + ": serial number already seen in a session with a dongle, VID:PID stored");
                }
                return d;
            }
        }
        return null;
    }

    private static boolean phoneName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (n.isEmpty()) return false;
        for (String p : PHONE_NAMES) if (n.contains(p)) return true;
        return n.matches("sm[a-z]?\\d{3}[a-z0-9]{0,3}");   // Samsung models, e.g. "SM-S918B"
    }

    /** The device presents itself as a phone: name (product or manufacturer) or class (communications, photo/MTP). */
    private static String phoneLike(UsbDevice d) {
        String p = product(d), m = "";
        try {
            m = d.getManufacturerName();
        } catch (Throwable ignored) {
        }
        if (phoneName(p)) return "name \"" + p + "\"";
        if (phoneName(m)) return "manufacturer \"" + m + "\"";
        if (d.getDeviceClass() == 2) return "class 2 (communications)";
        try {
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                int c = d.getInterface(i).getInterfaceClass();
                if (c == 6) return "interface class 6 (photo/MTP)";
                if (c == 2) return "interface class 2 (communications)";
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Devices excluded from the restart, with the reason (written in dongle.escluso): Apple, Android accessory mode
     * (18d1:2d00–2d05), devices presenting themselves as a phone or already seen as a phone. "" if none.
     */
    private String excluded() {
        Set<String> s = learned(), ph = phones();
        StringBuilder sb = new StringBuilder();
        for (UsbDevice d : devices()) {
            if (systemDevice(d) || isDongleVid(d.getVendorId()) || dongleName(product(d))) continue;
            String serial = serial(d);
            if (!serial.isEmpty() && s.contains(serial) && !ph.contains(serial)) continue;   // dongle already recognized
            int vid = d.getVendorId(), pid = d.getProductId();
            String why = null;
            if (!serial.isEmpty() && ph.contains(serial)) why = "already seen in a session with a phone name";
            else if (vid == APPLE_VID) why = "Apple (05ac), not recognized as a dongle";
            else if (vid == GOOGLE_AOAP_VID && pid >= 0x2D00 && pid <= 0x2D05)
                why = "Android accessory mode (18d1:" + Integer.toHexString(pid) + "), not recognized as a dongle";
            else {
                String ph2 = phoneLike(d);
                if (ph2 != null) why = "presents itself as a phone (" + ph2 + ")";
            }
            if (why == null) continue;
            sb.append(sb.length() == 0 ? "" : "; ").append(describe(d)).append(" excluded: ").append(why);
        }
        String v = sb.toString();
        if (!v.isEmpty()) Diag.put("dongle.excluded", v);
        return v;
    }

    private static String product(UsbDevice d) {
        try {
            String p = d.getProductName();
            return p == null ? "" : p;
        } catch (Throwable e) {
            return "";
        }
    }

    /** Always-connected system devices (root hub, modem, STM32) or hubs: never dongles nor phones. */
    private static boolean systemDevice(UsbDevice d) {
        int v = d.getVendorId();
        return d.getDeviceClass() == 9 || v == 0x1D6B || v == 0x05C6 || v == 0x0483;
    }

    private Iterable<UsbDevice> devices() {
        try {
            UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            if (um != null) return um.getDeviceList().values();
        } catch (Throwable e) {
            Diag.error("dongle.usb", e.toString());
        }
        return new java.util.ArrayList<>();
    }

    private String serial(UsbDevice d) {
        try {
            grant(d);
            String s = d.getSerialNumber();
            return s == null ? "" : s;
        } catch (Throwable e) {
            return "";
        }
    }

    private static String describe(UsbDevice d) {
        String p = "";
        try {
            p = d.getProductName();
        } catch (Throwable ignored) {
        }
        return String.format(Locale.ROOT, "%04x:%04x %s", d.getVendorId(), d.getProductId(), p == null ? "" : p).trim();
    }

    private void logUsb() {
        StringBuilder sb = new StringBuilder();
        for (UsbDevice d : devices()) {
            String m = "";
            try {
                m = d.getManufacturerName();
            } catch (Throwable ignored) {
            }
            sb.append(sb.length() == 0 ? "" : " | ").append(describe(d)).append(m == null || m.isEmpty() ? "" : " (" + m + ")")
                    .append(" class ").append(d.getDeviceClass());
        }
        Diag.put("usb.devices", sb.length() == 0 ? "none" : sb.toString());
    }

    // ---- actions ---------------------------------------------------------------------------

    /** USB permission granted by the launcher itself (MANAGE_USB, system signature), without a confirmation dialog. */
    private void grant(UsbDevice d) {
        try {
            UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            if (um == null || um.hasPermission(d)) return;
            UsbManager.class.getMethod("grantPermission", UsbDevice.class).invoke(um, d);
        } catch (Throwable ignored) {
        }
    }

    /** After a port reset or power cycle: records whether the dongle reappears on the bus (1.x). */
    private void checkReappear(String tag, int vid, int pid) {
        bg.postDelayed(() -> {
            try {
                UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
                boolean found = false, any = false;
                for (UsbDevice x : um.getDeviceList().values()) {
                    if (isDongleVid(x.getVendorId())) any = true;
                    if (vid != 0 && x.getVendorId() == vid && x.getProductId() == pid) found = true;
                }
                String outcome = vid != 0 ? (found ? "reappeared" : "did NOT reappear") : (any ? "a dongle is visible" : "no dongle visible");
                Diag.put(tag, outcome + " 8 s after the reset");
            } catch (Throwable e) {
                Diag.error(tag, e.toString());
            }
        }, 8000);
    }

    /** USB port reset (like unplugging and replugging), the same one the Allgo service uses. */
    private boolean resetUsb(UsbDevice d) {
        UsbDeviceConnection c = null;
        try {
            grant(d);
            UsbManager um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            c = um.openDevice(d);
            if (c == null) {
                Diag.error("dongle.reset", "openDevice failed (permission?)");
                return false;
            }
            Object r = UsbDeviceConnection.class.getMethod("resetDevice").invoke(c);
            return !(r instanceof Boolean) || (Boolean) r;
        } catch (Throwable e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            Diag.error("dongle.reset", t.toString());
            return false;
        } finally {
            if (c != null) try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Phase 5 (upstream 0.4.6, issue #43): the services that are stopped and ALL restarted (before only one came back and
     * Android Auto stayed off until the next power-on). Components from the manifests of the AllGo APKs; a service that
     * does not exist on this firmware shows as "not found" in the log and is not counted among those that must return.
     */
    private static final String[][] ALLGO_SERVICES = {
            {"com.allgo.rui", "com.allgo.rui.RemoteUIService", "com.allgo.rui.RemoteUIService"},
            {"com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayService", "com.allgo.app.carplay.CarPlayService"},
            {"com.allgo.app.androidauto", "com.allgo.app.androidauto.AndroidAutoService", "com.allgo.app.androidauto.AndroidAutoService"},
            {"com.allgo.app.androidauto", "com.allgo.app.androidauto.AndroidAutoMainService", "com.allgo.app.androidauto.AndroidAutoMainService"}};

    private static String shortName(String cls) {
        return cls.substring(cls.lastIndexOf('.') + 1);
    }

    /** AllGo services running now (getRunningServices; with REAL_GET_TASKS those of other apps are visible too). */
    private String allgoRunning() {
        StringBuilder sb = new StringBuilder();
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            @SuppressWarnings("deprecation")
            java.util.List<android.app.ActivityManager.RunningServiceInfo> l = am.getRunningServices(300);
            for (android.app.ActivityManager.RunningServiceInfo i : l) {
                if (i.service == null || !i.service.getPackageName().startsWith("com.allgo.")) continue;
                for (String[] sv : ALLGO_SERVICES) {
                    if (sv[1].equals(i.service.getClassName()) && sb.indexOf(shortName(sv[1])) < 0)
                        sb.append(sb.length() == 0 ? "" : ",").append(shortName(sv[1]));
                }
            }
        } catch (Throwable e) {
            return "?";
        }
        return sb.toString();
    }

    private boolean installed(String pkg) {
        try {
            ctx.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Stops the CarPlay/AA packages and restarts ALL their services (RemoteUIService, CarPlayService, AndroidAutoService,
     * AndroidAutoMainService); after 5 s it checks they really came back. If one does not: log only, nothing else.
     */
    private String restartAllgo() {
        StringBuilder sb = new StringBuilder();
        sb.append("running before [").append(allgoRunning()).append("] · ");
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            java.lang.reflect.Method fs = android.app.ActivityManager.class.getMethod("forceStopPackage", String.class);
            for (String p : ALLGO_PACKAGES) {
                if (!installed(p)) continue;
                fs.invoke(am, p);
                sb.append(p.substring(p.lastIndexOf('.') + 1)).append(" stopped; ");
            }
        } catch (Throwable e) {
            Throwable t = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            return sb + "stop failed: " + t + " (nothing restarted)";
        }
        SystemClock.sleep(1500);
        java.util.List<String> started = new java.util.ArrayList<>();
        for (String[] sv : ALLGO_SERVICES) {
            if (!installed(sv[0])) continue;
            try {
                ComponentName cn = ctx.startService(new Intent(sv[2]).setComponent(new ComponentName(sv[0], sv[1])));
                sb.append(shortName(sv[1])).append(cn != null ? " started; " : " not found; ");
                if (cn != null) started.add(shortName(sv[1]));
            } catch (Throwable e) {
                sb.append(shortName(sv[1])).append(" not started (").append(e.getClass().getSimpleName()).append("); ");
            }
        }
        SystemClock.sleep(5000);
        String run = allgoRunning();
        StringBuilder missing = new StringBuilder();
        for (String[] sv : ALLGO_SERVICES) {
            String n = shortName(sv[1]);
            if (!started.contains(n)) continue;   // service not present on this firmware
            if (!run.contains(n)) missing.append(missing.length() == 0 ? "" : ", ").append(n);
        }
        sb.append("running after 5 s [").append(run).append("]");
        if ("?".equals(run)) sb.append(" · check failed");
        else if (missing.length() > 0) {
            sb.append(" · NOT back: ").append(missing).append(" (nothing else)");
            Diag.put("dongle.services", "not back after the restart: " + missing);
        } else sb.append(" · all back");
        return sb.toString();
    }
}
