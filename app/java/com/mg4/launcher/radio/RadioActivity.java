package com.mg4.launcher.radio;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.VehicleClient;
import com.mg4.launcher.ui.Prefs;

/**
 * Built-in radio screen (from MG4 Radio by Ernesto Micco, rewritten for the launcher). It opens from the launcher's
 * Radio key ({@link com.mg4.launcher.svc.RadioApp}) and, through {@link RadioGuard}, instead of the original radio app
 * once the check passed on this car. It is a view over the launcher's own {@link MediaClient}: same radio service,
 * station lists, favourites and logos as the home; the reads run only while the screen is open.
 */
public final class RadioActivity extends Activity implements RadioView.Host {
    static final String EXTRA_FROM_ORIGINAL = "com.mg4.launcher.radio.FROM_ORIGINAL";
    public static final String EXTRA_FROM_LAUNCHER = "com.mg4.launcher.radio.FROM_LAUNCHER";
    private static final int IMMERSIVE = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;

    private static volatile boolean resumed;
    private RadioView view;
    private boolean fromOriginal;
    private volatile boolean moving;
    private HandlerThread workT;
    private Handler work;
    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaClient media;

    /** The radio screen is in front (between onResume and onPause). */
    public static boolean inFront() {
        return resumed;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        overridePendingTransition(0, 0);   // no animation: it covers the original app at once
        L.init(this, new Prefs(this).language());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
        view = new RadioView(this, this, day());
        setContentView(view);
        workT = new HandlerThread("mg4-radio-screen");
        workT.start();
        work = new Handler(workT.getLooper());
        opened(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        opened(i);
    }

    private void opened(Intent i) {
        fromOriginal = i != null && i.getBooleanExtra(EXTRA_FROM_ORIGINAL, false);
        boolean fromLauncher = i != null && i.getBooleanExtra(EXTRA_FROM_LAUNCHER, false);
        RadioReturn.onOpen(this, fromLauncher, fromOriginal);
        MediaClient m = MediaClient.current();
        RadioStore.event(this, "screen opened" + (fromOriginal ? " instead of the original" : fromLauncher ? " from the launcher" : "")
                + " · media client " + (m == null ? "not started" : "ready"));
        // from the launcher's Radio key the radio becomes the source, as the original radio app did when that key opened it
        if (fromLauncher && m != null) {
            MediaClient.State s = m.last();
            if (s.source != MediaClient.SRC_RADIO || !s.playing) {
                m.selectSource(MediaClient.SRC_RADIO);
                Diag.put("radio.screen.source", "radio started by the Radio key (was " + MediaClient.sourceName(this, s.source) + ")");
            }
        }
    }

    private Prefs prefs;

    private boolean day() {
        if (prefs == null) prefs = new Prefs(this);
        return com.mg4.launcher.ui.Theme.wouldBeDay(this, prefs);
    }

    private final Runnable movingCheck = new Runnable() {
        @Override
        public void run() {
            // Preserve the radio's display rule independently of the write guards for driving settings.
            moving = VehicleClient.speedKmh() >= 3f;
            work.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // logo packs on mobile data: the home is paused behind this screen, so the question is asked here
        com.mg4.launcher.svc.NetGate.setAsker((what, bytes, important, now, waitWifi) -> {
            if (isFinishing()) waitWifi.run();
            else view.askDownload(what, bytes, important, now, waitWifi);
        });
        if (L.init(this, new Prefs(this).language())) view.invalidate();
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
        view.setDay(day());
        media = MediaClient.current();
        if (media != null) {
            media.setScreen(s -> {
                view.onState(s);
                if (view.isDay() != day()) view.setDay(day());
            });
        } else {
            view.onState(null);
            Diag.put("radio.screen", "opened without the launcher media client (home not started): radio not available");
        }
        work.removeCallbacks(movingCheck);
        work.post(movingCheck);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
    }

    @Override
    protected void onPause() {
        resumed = false;
        com.mg4.launcher.svc.NetGate.setAsker(null);
        if (media != null) media.setScreen(null);
        media = null;
        work.removeCallbacks(movingCheck);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        resumed = false;
        workT.quitSafely();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (view.closeOverlay()) return;
        close("back key or edge swipe");
    }

    /** Closing with the X or the back key: back to the previous app, never to the original radio below. */
    @Override
    public void close(String how) {
        if (isFinishing()) return;
        RadioStore.event(this, RadioReturn.back(this, how));
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    public void openOriginal() {
        if (RadioGuard.openOriginal(this)) finish();
    }

    @Override
    public boolean moving() {
        return moving;
    }
}
