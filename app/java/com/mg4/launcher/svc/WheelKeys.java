package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

/**
 * 0.4.3 (point 5): steering wheel keys. On the SWI69 R45 they arrive as broadcast com.saic.keyevent.hardkey.report (the
 * stock SystemUI listens to it, HardKeyManager) with the extras android.intent.extra.hardkey.keycode (Android KeyEvent
 * codes: 87 next, 88 previous, 24/25 volume…), android.intent.extra.hardkey.down and android.intent.extra.hardkey.longpress.
 * Listened to here: for the media.tastiVolante log, for the Function check test and for USB 2 (next/previous
 * go to the USB 2 session only if the system has not already done it, see MediaClient.onWheelSkip).
 * <p>
 * upstream 0.4.6 (point 15): in the original EH32 home (SwcManager → ModeManager) 297/298 are volume + / volume −,
 * 299/300 previous/next (skipToPrevious/skipToNext to the media session), 301 play/pause. 299/300 are skips for the
 * launcher too (MediaClient runs them only if the system/MG home did not). upstream 0.6.6: system keys (Home, Back,
 * volume, call…) are never a skip.
 */
public final class WheelKeys {
    public static final String ACTION = "com.saic.keyevent.hardkey.report";
    private static final String EX_CODE = "android.intent.extra.hardkey.keycode", EX_DOWN = "android.intent.extra.hardkey.down",
            EX_LONG = "android.intent.extra.hardkey.longpress";
    public static final int NEXT = 87, PREV = 88;
    /** Codes of the original EH32 home (SwcManager): 299 previous, 300 next. */
    public static final int EH32_PREV = 299, EH32_NEXT = 300;

    /**
     * upstream 0.6.6: codes that can never be NEXT or PREVIOUS. They are system and navigation keys, or codes Android
     * already uses for something else (upstream had a learned "previous" = 3 on some cars: Home changed the station).
     */
    private static final android.util.SparseArray<String> EXCLUDED = new android.util.SparseArray<>();

    static {
        EXCLUDED.put(3, "Home");                 // KEYCODE_HOME
        EXCLUDED.put(4, "Back");                 // KEYCODE_BACK
        EXCLUDED.put(5, "Call");                 // KEYCODE_CALL
        EXCLUDED.put(6, "Hang up");              // KEYCODE_ENDCALL
        EXCLUDED.put(24, "Volume +");            // KEYCODE_VOLUME_UP
        EXCLUDED.put(25, "Volume −");            // KEYCODE_VOLUME_DOWN
        EXCLUDED.put(26, "Power");               // KEYCODE_POWER
        EXCLUDED.put(82, "Menu");                // KEYCODE_MENU
        EXCLUDED.put(84, "Search");              // KEYCODE_SEARCH
        EXCLUDED.put(85, "Play/pause");          // KEYCODE_MEDIA_PLAY_PAUSE
        EXCLUDED.put(86, "Stop");                // KEYCODE_MEDIA_STOP
        EXCLUDED.put(91, "Mic mute");            // KEYCODE_MUTE
        EXCLUDED.put(126, "Play");               // KEYCODE_MEDIA_PLAY
        EXCLUDED.put(127, "Pause");              // KEYCODE_MEDIA_PAUSE
        EXCLUDED.put(164, "Mute");               // KEYCODE_VOLUME_MUTE
        EXCLUDED.put(187, "Recent apps");        // KEYCODE_APP_SWITCH
        EXCLUDED.put(219, "Assistant");          // KEYCODE_ASSIST
        EXCLUDED.put(220, "Brightness −");       // KEYCODE_BRIGHTNESS_DOWN
        EXCLUDED.put(221, "Brightness +");       // KEYCODE_BRIGHTNESS_UP
        EXCLUDED.put(223, "Screen off");         // KEYCODE_SLEEP
        EXCLUDED.put(224, "Screen on");          // KEYCODE_WAKEUP
        EXCLUDED.put(231, "Voice assistant");    // KEYCODE_VOICE_ASSIST
    }

    /** upstream 0.6.6: name of the excluded key (Home, Back, …) or null if the code can be next/previous. */
    public static String excluded(int code) {
        return code < 0 ? null : EXCLUDED.get(code);
    }

    public interface Listener {
        void onKey(int code, boolean down, boolean longPress);
    }

    private static boolean registered;
    private static volatile Listener probe, media;
    private static int count;
    private static final java.util.TreeMap<Integer, Integer> perCode = new java.util.TreeMap<>();

    private WheelKeys() {}

    public static synchronized void start(Context c) {
        if (registered) return;
        try {
            c.getApplicationContext().registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent i) {
                    int code = i.getIntExtra(EX_CODE, -1);
                    boolean down = i.getBooleanExtra(EX_DOWN, false), lp = i.getBooleanExtra(EX_LONG, false);
                    note(code, down, lp);
                    Listener l = probe;
                    if (l != null) l.onKey(code, down, lp);
                    Listener m = media;
                    if (m != null) m.onKey(code, down, lp);
                }
            }, new IntentFilter(ACTION));
            registered = true;
            Diag.put("media.wheelKeys", "listening (" + ACTION + ") · no key seen so far");
        } catch (Throwable e) {
            Diag.error("media.wheelKeys", e.toString());
        }
    }

    /** Function check test: receives the keys until set back to null. */
    public static void setProbe(Listener l) {
        probe = l;
    }

    /** MediaClient: next/previous for USB 2. */
    static void setMedia(Listener l) {
        media = l;
    }

    public static boolean isSkip(int code) {
        return direction(code) != 0;
    }

    /** 1 next, -1 previous, 0 neither: Android codes and those of the EH32 home. */
    public static int direction(int code) {
        // upstream 0.6.6: Home, Back, Menu… are never a skip
        if (code < 0 || excluded(code) != null) return 0;
        if (code == NEXT || code == EH32_NEXT) return 1;
        if (code == PREV || code == EH32_PREV) return -1;
        return 0;
    }

    /** true for the codes the system already runs by itself (Android 87/88): the launcher does not repeat them. */
    public static boolean standard(int code) {
        return code == NEXT || code == PREV;
    }

    public static String name(int code) {
        switch (code) {
            case 24: return "volume +";
            case 25: return "volume −";
            case 164: return "mute";
            case 85: return "play/pause";
            case PREV: return "previous";
            case NEXT: return "next";
            case 297: return "volume + (EH32 home)";
            case 298: return "volume − (EH32 home)";
            case EH32_PREV: return "previous (EH32 home)";
            case EH32_NEXT: return "next (EH32 home)";
            case 301: return "play/pause (EH32 home)";
            case 3: return "home";
            case 5: return "call";
            case 6: return "hang up";
            case 220: case 221: return "brightness";
            default: return "code " + code;
        }
    }

    private static synchronized void note(int code, boolean down, boolean lp) {
        count++;
        Integer n = perCode.get(code);
        perCode.put(code, n == null ? 1 : n + 1);
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<Integer, Integer> e : perCode.entrySet()) {
            sb.append(sb.length() == 0 ? "" : ", ").append(e.getKey()).append(" ").append(name(e.getKey())).append(" ×").append(e.getValue());
        }
        Diag.put("media.wheelKeys", "last code " + code + " (" + name(code) + ") down " + down + " long " + lp
                + " · source " + MediaClient.currentSourceName() + " · seen " + count + " events: " + sb);
    }
}
