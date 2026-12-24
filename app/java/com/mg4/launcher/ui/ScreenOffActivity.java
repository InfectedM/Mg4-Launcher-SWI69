package com.mg4.launcher.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.SelfCheck;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Central screen off, only in P: the car cuts the backlight and this black screen stays on top to take the touch that
 * brings it back. The screen also comes back with any key, when the car leaves P (or the gear cannot be read) and as
 * soon as anything else comes to the front, the reversing camera included. If the launcher dies meanwhile, the next
 * start lights the screen again (see {@link #restoreAfterCrash}).
 */
public final class ScreenOffActivity extends Activity {
    private static final String TAG = "quick.screen", PREF_OFF = "displayOff";
    private static final long GEAR_MS = 500, RETRY_MS = 500;
    private static final int TRIES = 20;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler worker;
    private volatile boolean closing;

    /** The central screen is switched off right now. */
    public static boolean active(Context c) {
        return Prefs.sp(c).getBoolean(PREF_OFF, false);
    }

    static void open(Context c) {
        c.startActivity(new Intent(c, ScreenOffActivity.class).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        View black = new View(this);
        black.setBackgroundColor(Color.BLACK);
        black.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        setContentView(black);
        thread = new HandlerThread("mg4-screen-off");
        thread.start();
        worker = new Handler(thread.getLooper());
        // the finger that touched the tile lifts first
        worker.postDelayed(this::turnOff, 300);
    }

    private void turnOff() {
        VehicleClient v = SelfCheck.vehicle();
        if (closing) return;
        if (v == null || !v.parkedNow()) {
            Diag.put(TAG, "not sent: not in P");
            main.post(this::finish);
            return;
        }
        // written before the command: a crash in between must still light the screen again
        Prefs.sp(this).edit().putBoolean(PREF_OFF, true).commit();
        boolean ok = v.setDisplay(false);
        Diag.put(TAG, ok ? "off" : "off · the car did not accept it");
        if (!ok) {
            main.post(this::finish);
            return;
        }
        worker.postDelayed(this::watchGear, GEAR_MS);
    }

    private void watchGear() {
        if (closing) return;
        VehicleClient v = SelfCheck.vehicle();
        if (v == null || !v.parkedNow()) main.post(this::finish);
        else worker.postDelayed(this::watchGear, GEAR_MS);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) finish();
        return true;
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        finish();
        return super.onKeyDown(code, e);
    }

    /** Every way out passes here: the touch, the gear, the Home key, another app or the camera in front. */
    @Override
    protected void onPause() {
        super.onPause();
        wake();
        if (!isFinishing()) finish();
    }

    @Override
    protected void onDestroy() {
        wake();
        super.onDestroy();
    }

    private void wake() {
        if (closing) return;
        closing = true;
        Context app = getApplicationContext();
        HandlerThread t = thread;
        worker.removeCallbacksAndMessages(null);
        worker.post(() -> {
            lightUp(app, "on");
            t.quit();
        });
    }

    /** Off the main thread. Insists for a few seconds: the screen must not stay dark. */
    private static void lightUp(Context app, String why) {
        if (!Prefs.sp(app).getBoolean(PREF_OFF, false)) return;
        for (int i = 0; i < TRIES; i++) {
            VehicleClient v = SelfCheck.vehicle();
            if (v != null && v.setDisplay(true)) {
                Prefs.sp(app).edit().putBoolean(PREF_OFF, false).commit();
                Diag.put(TAG, why + (i == 0 ? "" : " · try " + (i + 1)));
                return;
            }
            try {
                Thread.sleep(RETRY_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        Diag.error(TAG, why + " · the car did not answer");
    }

    /** At the launcher start: a screen left off by a crash is lit again. */
    public static void restoreAfterCrash(Context c) {
        Context app = c.getApplicationContext();
        if (Prefs.sp(app).getBoolean(PREF_OFF, false))
            new Thread(() -> lightUp(app, "on after a restart"), "mg4-screen-restore").start();
    }
}
