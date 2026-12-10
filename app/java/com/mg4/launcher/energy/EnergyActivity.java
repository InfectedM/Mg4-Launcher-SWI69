package com.mg4.launcher.energy;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import com.mg4.launcher.L;
import com.mg4.launcher.ui.Prefs;

/**
 * Built-in energy screen (from MG4 Energia): charging, schedule, consumption, V2L, statistics and settings. It opens
 * from the launcher's energy buttons and, through {@link EnergyGuard}, instead of the original SAIC Energy app.
 * The X and the back key go back to the app it was opened from ({@link EnergyReturn}).
 */
public final class EnergyActivity extends Activity {
    /** Tab to open: charge, schedule, consumption, v2l, stats, settings. */
    public static final String EXTRA_TAB = "com.mg4.launcher.energy.TAB";
    /** Opened by the replacement of the original Energy app. */
    static final String EXTRA_FROM_ORIGINAL = "com.mg4.launcher.energy.FROM_ORIGINAL";

    private static final int IMMERSIVE = View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;

    private EnergyView view;
    private boolean closing;
    private static volatile boolean resumed;

    /** The energy screen is in front (same package as the home, but not the home: for the system home button). */
    public static boolean inFront() {
        return resumed;
    }

    /** Intent that opens the built-in screen on a tab (null = Charging). */
    public static Intent intent(android.content.Context c, String tab) {
        Intent i = new Intent(c, EnergyActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (tab != null) i.putExtra(EXTRA_TAB, tab);
        return i;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        overridePendingTransition(0, 0);
        L.init(this, new Prefs(this).language());
        T.init(this);
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
        view = new EnergyView(this, new EnergyView.Host() {
            @Override
            public void openOriginal() {
                if (EnergyGuard.openOriginal(EnergyActivity.this)) finish();
            }

            @Override
            public void close(String how) {
                EnergyActivity.this.close(how);
            }
        });
        setContentView(view);
        EnergyReader.get(this).start();
        handle(getIntent(), "opened");
        if (EnergyCheck.firstRun(this) && !EnergyCheck.busy()) {
            view.openDiag();
            EnergyCheck.run(this, "first opening of this installation");
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        overridePendingTransition(0, 0);
        setIntent(i);
        handle(i, "opened again");
    }

    private void handle(Intent i, String what) {
        closing = false;
        boolean fromOriginal = i != null && i.getBooleanExtra(EXTRA_FROM_ORIGINAL, false);
        String tab = i == null ? null : i.getStringExtra(EXTRA_TAB);
        view.setTab(tabIndex(tab));
        EnergyReturn.onOpen(this, i, fromOriginal);
        EnergyStore.event(this, "screen " + what + (fromOriginal ? " instead of the original Energy app" : "")
                + (tab != null ? " · tab " + tab : ""));
    }

    static int tabIndex(String tab) {
        if (tab == null) return EnergyView.TAB_CHARGE;
        switch (tab) {
            case "schedule": return EnergyView.TAB_SCHEDULE;
            case "consumption": return EnergyView.TAB_CONSUMPTION;
            case "v2l": return EnergyView.TAB_V2L;
            case "stats": return EnergyView.TAB_STATS;
            case "settings": return EnergyView.TAB_SETTINGS;
            default: return EnergyView.TAB_CHARGE;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
        L.init(this, new Prefs(this).language());
        EnergyCheck.listener = view::invalidate;
        EnergyReader.get(this).setListener(view::onState);
        view.checkColor();
        view.checkTheme();
        view.updateAnim();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        EnergyReader.get(this).setListener(null);
        EnergyCheck.listener = null;
        view.pauseAnim();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
    }

    @Override
    public void onBackPressed() {
        if (view.closeOverlay()) return;
        close("back key");
    }

    void close(String how) {
        if (closing) return;
        closing = true;
        EnergyStore.event(this, EnergyReturn.back(this, how));
        finish();
        overridePendingTransition(0, 0);
    }
}
