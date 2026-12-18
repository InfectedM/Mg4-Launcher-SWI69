package com.mg4.launcher.svc;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.mg4.launcher.MainActivity;

/**
 * Phase 4 (ported from the original launcher): CarPlay in the right panel when the phone connects.
 * <p>
 * When the phone connects AllGo opens the projection full screen over the home. With the panel from the launcher
 * chosen and the option "When the phone connects: in the panel" (off by default), the launcher comes back to the front
 * ONCE per connection and the home (HomeView.updateAaWindow) moves the projection onto its virtual display. If the
 * panel does not start within {@link #TILE_TIMEOUT_MS} or is refused, the projection is reopened full screen as before.
 * <p>
 * Never: if the user opened CarPlay himself (bar icon, navigation button, full screen button, return after
 * reversing), in reverse, during a call, or later than {@link #WINDOW_MS} after the connection. Log panel.connect.
 * <p>
 * If the projection is already running in the panel there is nothing to do; if AllGo brought it full screen the old
 * panel (now empty) is released and restarted. While waiting, the home recomputes its decision every 0.5 s.
 */
public final class AaConnect {
    static final long WINDOW_MS = 20_000, USER_MS = 8_000, TILE_TIMEOUT_MS = 6_000;
    static final String CP_PKG = "com.allgo.carplay.service";

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static volatile int lastType;
    private static volatile long connectedAt, projFrontAt, userOpenAt, pendingAt;
    private static volatile boolean handled, pending;
    private static volatile Context app;
    /**
     * The home recomputes the panel (HomeView.updateAaWindow) and returns null if it shows it, otherwise the reason it
     * does not. Set by the attached home.
     */
    public static volatile java.util.concurrent.Callable<String> homeRetry;
    static final long RETRY_MS = 500;
    private static volatile long tileStartAt;
    private static volatile String lastBlock;

    private AaConnect() {}

    /** From MediaClient at every reading of the connected device (0 none, 1 CarPlay, 2 Android Auto). */
    public static void onDevice(Context c, int type) {
        if (c != null) app = c.getApplicationContext();
        // Android Auto always stays on the main display, even with old panel preferences.
        if (type != MediaClient.DEV_CARPLAY) type = 0;
        int before = lastType;
        lastType = type;
        if (type == 0) {
            if (before != 0) {
                connectedAt = 0;
                handled = false;
                pending = false;
                projFrontAt = 0;
                H.removeCallbacks(TIMEOUT);
                H.removeCallbacks(RETRY);
            }
            return;
        }
        if (before == 0) {
            connectedAt = SystemClock.uptimeMillis();
            handled = false;
            maybe();
        }
    }

    /** From the accessibility service: app in front on the main display. */
    public static void onForeground(Context c, String pkg) {
        if (!CP_PKG.equals(pkg)) return;
        if (c != null) app = c.getApplicationContext();
        projFrontAt = SystemClock.uptimeMillis();
        maybe();
    }

    /** The user (or the return after reversing) opens AA/CarPlay full screen: no automatic panel. */
    public static void userOpened() {
        userOpenAt = SystemClock.uptimeMillis();
        pending = false;
    }

    static synchronized void maybe() {
        long now = SystemClock.uptimeMillis();
        if (handled || connectedAt == 0 || projFrontAt == 0) return;
        if (now - connectedAt > WINDOW_MS || Math.abs(projFrontAt - connectedAt) > WINDOW_MS) return;
        if (userOpenAt > 0 && now - userOpenAt < USER_MS) return;
        handled = true;
        Context c = app;
        if (c == null) return;
        com.mg4.launcher.ui.Prefs p = new com.mg4.launcher.ui.Prefs(c);
        String type = "CarPlay";
        if (!p.aaWindow()) {
            Diag.put("panel.connect", type + " on connection: full screen (panel from the launcher not chosen)");
            return;
        }
        if (!p.aaConnectTile()) {
            Diag.put("panel.connect", type + " on connection: full screen (default choice)");
            return;
        }
        if (reverse()) {
            Diag.put("panel.connect", type + " on connection: full screen (reverse)");
            return;
        }
        if (inCall(c)) {
            Diag.put("panel.connect", type + " on connection: full screen (call)");
            return;
        }
        String top = StartGuard.topPackage(c);
        boolean projFront = CP_PKG.equals(top);
        boolean wasRunning = running();
        if (wasRunning && !projFront) {
            Diag.put("panel.connect", type + " on connection: in the panel · already running · in front " + (top == null ? "unknown" : top)
                    + ": nothing to do");
            handled = false;   // if AllGo brings it full screen later, the next event puts it back in the panel
            return;
        }
        final boolean releaseOld = wasRunning;
        pending = true;
        pendingAt = now;
        lastBlock = null;
        Diag.put("panel.connect", type + " on connection: in the panel · launcher brought to the front, panel starting");
        // TODO(gestures): wait while the quick menu / top panel is open (MenuRapido.holdMs upstream)
        H.post(() -> {
            if (lastType != MediaClient.DEV_CARPLAY) return;
            try {
                // AllGo brought the projection that was in the panel full screen: the old panel is empty
                if (releaseOld) com.mg4.launcher.ui.NavWindow.releaseActive("on connection: projection went full screen, restarting in the panel");
                c.startActivity(new Intent(c, MainActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            } catch (Throwable e) {
                pending = false;
                Diag.put("panel.connect", type + " on connection: launcher not brought to the front (" + e.getClass().getSimpleName()
                        + "): stays full screen");
            }
        });
        H.removeCallbacks(TIMEOUT);
        H.postDelayed(TIMEOUT, TILE_TIMEOUT_MS);
        H.removeCallbacks(RETRY);
        H.postDelayed(RETRY, RETRY_MS);
    }

    static boolean reverse() {
        return VehicleClient.gear() == VehicleClient.GEAR_REVERSE;
    }

    static boolean running() {
        try {
            return com.mg4.launcher.ui.NavWindow.projectionRunning();
        } catch (Throwable e) {
            return false;
        }
    }

    /** While waiting, every 0.5 s the home recomputes the panel (at most 11 times, then TIMEOUT decides). */
    private static final Runnable RETRY = new Runnable() {
        @Override
        public void run() {
            if (!pending) return;
            if (running()) {
                tileStarted();
                return;
            }
            java.util.concurrent.Callable<String> r = homeRetry;
            if (r != null) {
                try {
                    String why = r.call();
                    if (why != null) lastBlock = why;
                } catch (Throwable e) {
                    lastBlock = "home recompute failed (" + e.getClass().getSimpleName() + ")";
                }
            }
            if (SystemClock.uptimeMillis() - pendingAt < TILE_TIMEOUT_MS - RETRY_MS) H.postDelayed(this, RETRY_MS);
        }
    };

    private static final Runnable TIMEOUT = () -> {
        if (!pending) return;
        if (running()) {
            tileStarted();
            return;
        }
        if (tileStartAt > 0 && tileStartAt >= pendingAt - 2_000) {
            pending = false;
            Diag.put("panel.connect", "CarPlay" + " on connection: the panel had started and was closed"
                    + " afterwards (Media shown, reverse, etc.): left as the user left it");
            return;
        }
        String b = lastBlock;
        fallback("the panel did not start within " + TILE_TIMEOUT_MS / 1000 + " s" + (b == null ? "" : " (reason: " + b + ")"));
    };

    /** From the panel: the projection started (first frame). */
    public static void tileStarted() {
        tileStartAt = SystemClock.uptimeMillis();
        if (!pending) return;
        pending = false;
        H.removeCallbacks(TIMEOUT);
        H.removeCallbacks(RETRY);
        Diag.put("panel.connect", "CarPlay" + " on connection: in the panel · started after "
                + (SystemClock.uptimeMillis() - pendingAt) + " ms");
    }

    /** From the panel: Android or AllGo refused it. */
    public static void tileFailed(String why) {
        if (!pending) return;
        fallback("panel refused (" + why + ")");
    }

    /** True while the launcher waits for the panel after a connection (the home shows the panel face). */
    public static boolean pending() {
        return pending;
    }

    private static void fallback(String why) {
        pending = false;
        H.removeCallbacks(TIMEOUT);
        H.removeCallbacks(RETRY);
        Context c = app;
        String type = "CarPlay";
        if (c == null || lastType == 0) {
            Diag.put("panel.connect", type + " on connection: " + why + " · phone no longer connected: nothing to reopen");
            return;
        }
        if (reverse() || inCall(c)) {
            Diag.put("panel.connect", type + " on connection: " + why + " · reverse or call: not reopened now");
            return;
        }
        Diag.put("panel.connect", type + " on connection: " + why + " · reopened full screen as before");
        H.post(() -> {
            if (lastType != MediaClient.DEV_CARPLAY) return;
            try {
                com.mg4.launcher.ui.NavWindow.releaseActive("on connection: panel not started");
                c.startActivity(new Intent(Intent.ACTION_MAIN).setComponent(MediaClient.projectionComponent(MediaClient.DEV_CARPLAY)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable e) {
                Diag.error("panel.connect", "reopen full screen: " + e.getClass().getSimpleName());
            }
        });
    }

    static boolean inCall(Context c) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            int mo = am == null ? 0 : am.getMode();
            return mo == android.media.AudioManager.MODE_IN_CALL || mo == android.media.AudioManager.MODE_IN_COMMUNICATION
                    || mo == android.media.AudioManager.MODE_RINGTONE;
        } catch (Throwable e) {
            return false;
        }
    }
}
