package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.content.ContentResolver;
import android.content.Context;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.provider.Settings;

/**
 * Controls behind the quick settings panel: screen brightness, the two volumes, Bluetooth and Wi-Fi.
 * <p>
 * Brightness is the SWI69 one (A9 firmware): Settings.System.SCREEN_BRIGHTNESS, 0..255, in manual mode. It is the same
 * route MG4Control (SliDeeN) documents for these firmwares. The pure conversions are kept apart so a plain JVM test can
 * check them.
 */
public final class QuickSystem {
    /** Below this the screen is practically black and the driver cannot find the slider again. */
    public static final int MIN_BRIGHTNESS_PERCENT = 5;
    private static final int NATIVE_MAX = 255;

    public static final int STREAM_MEDIA = AudioManager.STREAM_MUSIC;
    /** The phone (Bluetooth hands-free) volume. */
    public static final int STREAM_PHONE = AudioManager.STREAM_VOICE_CALL;

    private QuickSystem() {
    }

    // ---- pure conversions ---------------------------------------------------------------------------------------

    public static int brightnessToNative(int percent) {
        int p = Math.max(MIN_BRIGHTNESS_PERCENT, Math.min(100, percent));
        return (p * NATIVE_MAX + 50) / 100;
    }

    public static int brightnessToPercent(int nativeValue) {
        int n = Math.max(0, Math.min(NATIVE_MAX, nativeValue));
        return (n * 100 + NATIVE_MAX / 2) / NATIVE_MAX;
    }

    /** Stream index for a percentage. A volume asked for above 0 never rounds down to silence. */
    public static int volumeIndex(int percent, int max) {
        if (max <= 0) return 0;
        int p = Math.max(0, Math.min(100, percent));
        int index = (p * max + 50) / 100;
        return p > 0 ? Math.max(1, index) : 0;
    }

    public static int volumePercent(int index, int max) {
        if (max <= 0) return 0;
        int i = Math.max(0, Math.min(max, index));
        return (i * 100 + max / 2) / max;
    }

    // ---- brightness ---------------------------------------------------------------------------------------------

    /** Current brightness in percent, or -1 if it cannot be read. */
    public static int brightnessPercent(Context c) {
        try {
            return brightnessToPercent(Settings.System.getInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS));
        } catch (Throwable e) {
            Diag.error("quick.brightness.read", e.toString());
            return -1;
        }
    }

    public static boolean setBrightnessPercent(Context c, int percent) {
        try {
            ContentResolver r = c.getContentResolver();
            Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
            Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, brightnessToNative(percent));
            return true;
        } catch (Throwable e) {
            Diag.error("quick.brightness.write", e.toString());
            return false;
        }
    }

    // ---- volumes ------------------------------------------------------------------------------------------------

    /** Volume of a stream in percent, or -1 if it cannot be read. */
    public static int volumePercent(Context c, int stream) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            return am == null ? -1 : volumePercent(am.getStreamVolume(stream), am.getStreamMaxVolume(stream));
        } catch (Throwable e) {
            Diag.error("quick.volume.read", e.toString());
            return -1;
        }
    }

    public static boolean setVolumePercent(Context c, int stream, int percent) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            am.setStreamVolume(stream, volumeIndex(percent, am.getStreamMaxVolume(stream)), 0);
            return true;
        } catch (Throwable e) {
            Diag.error("quick.volume.write", e.toString());
            return false;
        }
    }

    /** What the car really holds after a change, for the saved log: the emulator cannot tell if the car obeys. */
    public static void report(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            ContentResolver r = c.getContentResolver();
            Diag.put("quick.system", "brightness " + Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, -1)
                    + " mode " + Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, -1)
                    + (am == null ? "" : " · media " + am.getStreamVolume(STREAM_MEDIA) + "/" + am.getStreamMaxVolume(STREAM_MEDIA)
                    + " · phone " + am.getStreamVolume(STREAM_PHONE) + "/" + am.getStreamMaxVolume(STREAM_PHONE)
                    + (am.isVolumeFixed() ? " · fixed volume" : "")));
        } catch (Throwable e) {
            Diag.error("quick.system", e.toString());
        }
    }

    // ---- Bluetooth and Wi-Fi ------------------------------------------------------------------------------------

    public static boolean bluetoothOn() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            return a != null && a.isEnabled();
        } catch (Throwable e) {
            Diag.error("quick.bluetooth.read", e.toString());
            return false;
        }
    }

    /**
     * True if Bluetooth is on and connected to a device (a phone, normally): turning it off drops that link.
     * Also true when it cannot be read, so the panel asks first.
     */
    public static boolean bluetoothConnected() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) return false;
            Object st = BluetoothAdapter.class.getMethod("getConnectionState").invoke(a);
            return st instanceof Integer && (Integer) st == BluetoothAdapter.STATE_CONNECTED;
        } catch (Throwable e) {
            Diag.error("quick.bluetooth.link", e.toString());
            return true;
        }
    }

    public static boolean setBluetooth(boolean on) {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) return false;
            return on ? a.enable() : a.disable();
        } catch (Throwable e) {
            Diag.error("quick.bluetooth.write", e.toString());
            return false;
        }
    }

    public static boolean wifiOn(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.isWifiEnabled();
        } catch (Throwable e) {
            Diag.error("quick.wifi.read", e.toString());
            return false;
        }
    }

    /** True if Wi-Fi is connected to a network: turning it off interrupts what is using it (updates, downloads). */
    public static boolean wifiConnected(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm == null ? null : cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
            return ni != null && ni.isConnected();
        } catch (Throwable e) {
            Diag.error("quick.wifi.link", e.toString());
            return false;
        }
    }

    public static boolean setWifi(Context c, boolean on) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            return wm != null && wm.setWifiEnabled(on);
        } catch (Throwable e) {
            Diag.error("quick.wifi.write", e.toString());
            return false;
        }
    }
}
