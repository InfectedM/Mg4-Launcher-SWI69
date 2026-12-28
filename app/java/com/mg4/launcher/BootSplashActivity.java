package com.mg4.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

/**
 * Screen for the first seconds after power-on (direct boot): until the Android user is unlocked, Android only opens
 * "directBootAware" homes. This one (priority −1: above Android's waiting screen, below the real launcher) reads
 * nothing from encrypted storage: it waits for the unlock and opens the launcher.
 */
public final class BootSplashActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean done;

    private final BroadcastReceiver unlocked = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            openHome();
        }
    };

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (isUnlocked()) openHome();
            else h.postDelayed(this, 500);
        }
    };

    private boolean isUnlocked() {
        try {
            return ((UserManager) getSystemService(Context.USER_SERVICE)).isUserUnlocked();
        } catch (Throwable e) {
            return true;
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        com.mg4.launcher.svc.CrashGuard.install(this);
        super.onCreate(b);
        if (isUnlocked()) {
            openHome();
            return;
        }
        TextView tv = new TextView(this);
        tv.setText("MG4 Launcher");
        tv.setTextColor(0x66FFFFFF);
        tv.setTextSize(28);
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundColor(Color.BLACK);
        setContentView(tv);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        try {
            registerReceiver(unlocked, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        } catch (Throwable ignored) {
        }
        h.postDelayed(poll, 500);
    }

    private void openHome() {
        if (done) return;
        done = true;
        h.removeCallbacks(poll);
        // home switched off, Service mode or safeguard after repeated crashes: the MG home, not the launcher
        boolean mg = !com.mg4.launcher.svc.HomeMode.mayOpen(this) && com.mg4.launcher.svc.HomeLock.mgExists(this)
                && !com.mg4.launcher.svc.HomeLock.mgDisabled(this);
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(mg ? com.mg4.launcher.svc.HomeDefault.MG : new ComponentName(this, MainActivity.class))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Throwable ignored) {
        }
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        h.removeCallbacks(poll);
        try {
            unregisterReceiver(unlocked);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onBackPressed() {
    }
}
