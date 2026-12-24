package com.mg4.launcher.climate;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.RetroNet;
import com.mg4.launcher.svc.RetroReturn;
import com.mg4.launcher.svc.StartGuard;
import com.mg4.launcher.ui.Ui;

/** Owned by a single foreground projection session. Neither window changes the focused activity. */
final class ProjectionGesture {
    private static final long IDLE_MS = 6000;
    private static final int FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
    private final ClimateGuard guard;
    private final Handler worker;
    private final String projection;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable monitor = () -> check(false);
    private final Runnable timeout = () -> close("idle");
    private View edge;
    private QuickClimateBar bar;
    private int revision;
    private boolean stopped;
    private volatile String status = "waiting";

    ProjectionGesture(ClimateGuard guard, Handler worker, String projection) {
        this.guard = guard;
        this.worker = worker;
        this.projection = projection;
        wm = (WindowManager) guard.getSystemService(Context.WINDOW_SERVICE);
    }

    void start() {
        check(false);
    }

    void stop() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
        suspend("projection left or option changed");
    }

    String stateText() {
        return status;
    }

    /** Also checked on a tap, so a press cannot use a stale enabled state after an audio mode change. */
    private boolean interrupted() {
        if (RetroNet.inReverse() || RetroReturn.cameraActive()) return true;
        try {
            AudioManager audio = (AudioManager) guard.getSystemService(Context.AUDIO_SERVICE);
            return audio == null || audio.getMode() != AudioManager.MODE_NORMAL;
        } catch (RuntimeException unavailable) {
            return true;
        }
    }

    /** Check extra signals before adding either window and while the controls are visible. */
    private void check(boolean open) {
        if (stopped) return;
        main.removeCallbacks(monitor);
        int request = ++revision;
        boolean verify = open || bar != null || edge == null;
        long at = SystemClock.uptimeMillis();
        worker.post(() -> {
            String blocked = blockedBy(verify);
            main.post(() -> {
                if (stopped || request != revision) return;
                if (blocked != null) {
                    if (open) ClimateStore.event(guard, "climate.swipe: blocked (" + blocked + ")");
                    suspend(blocked);
                } else {
                    if (edge == null && !addEdge()) return;
                    if (open && bar == null && SystemClock.uptimeMillis() - at < 1000 && !interrupted()) show();
                }
                main.postDelayed(monitor, bar == null ? 1200 : 400);
            });
        });
    }

    private String blockedBy(boolean verify) {
        try {
            PowerManager power = (PowerManager) guard.getSystemService(Context.POWER_SERVICE);
            if (power == null || !power.isInteractive() || !StartGuard.unlocked(guard)) return "display unavailable";
            if (interrupted()) return "call, camera or reverse";
            MediaClient media = MediaClient.current();
            if (media != null && media.remoteCallActive()) return "projection call";
            if (verify) {
                if (RetroNet.reverseNow()) return "reverse";
                String top = StartGuard.topPackage(guard);
                // A restricted task list may only contain our own launcher. In that case the
                // accessibility window event is the reliable source of foreground changes.
                if (StartGuard.topIsMainDisplay() && top != null && !projection.equals(top)) {
                    return "projection not in front";
                }
            }
            return null;
        } catch (RuntimeException e) {
            return "state unavailable";
        }
    }

    private WindowManager.LayoutParams params(int w, int h, String title) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, FLAGS, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.setTitle(title);
        return lp;
    }

    private DisplayMetrics metrics() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    private boolean addEdge() {
        DisplayMetrics dm = metrics();
        WindowManager.LayoutParams lp = params(dm.widthPixels / 3, Math.round(16 * dm.density), "MG4 climate swipe");
        View strip = new View(guard);
        strip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // A small grip on either a light or a dark map. Only the top 16 dp take input.
        GradientDrawable grip = Ui.round(0xB33A5065, lp.height);
        grip.setStroke(Math.max(1, Math.round(dm.density)), 0xA6FFFFFF);
        int side = (lp.width - Math.round(dm.widthPixels * .058f)) / 2;
        int inset = Math.round(5 * dm.density);
        strip.setBackground(new InsetDrawable(grip, side, inset, side, inset));
        ProjectionSwipe stroke = new ProjectionSwipe(32 * dm.density);
        strip.setOnTouchListener((v, e) -> {
            if (v != edge || e.getPointerCount() != 1) {
                stroke.cancel();
                return true;
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    stroke.begin(e.getRawX(), e.getRawY(), e.getEventTime());
                    break;
                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (stroke.advance(e.getRawX(), e.getRawY(), e.getEventTime()) && bar == null) check(true);
                    break;
                default:
                    stroke.cancel();
            }
            return true;
        });
        if (!add(strip, lp)) return false;
        edge = strip;
        status = "gesture ready";
        return true;
    }

    private void show() {
        DisplayMetrics dm = metrics();
        int width = Math.round(dm.widthPixels * .61f);
        WindowManager.LayoutParams lp = params(width, Math.round(width * .137f), "MG4 climate quick controls");
        lp.flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        // Preserve the driver's side of the map for the next turn.
        lp.x = Math.round(dm.widthPixels * (ClimateStore.rightHand(guard) ? -.08f : .08f));
        lp.y = Math.max(Math.round(18 * dm.density), Math.round(dm.heightPixels * .047f));
        QuickClimateBar panel = new QuickClimateBar(guard, width, this::arm, () -> close("user"),
                () -> !stopped && bar != null && !interrupted());
        if (!add(panel, lp)) return;
        bar = panel;
        edge.setVisibility(View.INVISIBLE);
        status = "quick controls visible";
        panel.start();
        arm();
        ClimateStore.event(guard, "climate.swipe: opened over " + projection);
    }

    private boolean add(View v, WindowManager.LayoutParams lp) {
        try {
            wm.addView(v, lp);
            return true;
        } catch (RuntimeException ex) {
            status = "window refused: " + ex.getClass().getSimpleName();
            ClimateStore.event(guard, "climate.swipe: " + status);
            remove(v);
            return false;
        }
    }

    private void remove(View view) {
        try {
            wm.removeViewImmediate(view);
        } catch (IllegalArgumentException ignored) {
            // The accessibility connection may have already removed its windows.
        }
    }

    private void arm() {
        main.removeCallbacks(timeout);
        if (bar != null) main.postDelayed(timeout, IDLE_MS);
    }

    private void close(String reason) {
        if (bar == null) return;
        main.removeCallbacks(timeout);
        QuickClimateBar old = bar;
        bar = null;
        old.stop();
        remove(old);
        if (edge != null) edge.setVisibility(View.VISIBLE);
        status = "gesture ready";
        ClimateStore.event(guard, "climate.swipe: closed (" + reason + ")");
    }

    private void suspend(String reason) {
        close(reason);
        if (edge != null) remove(edge);
        edge = null;
        status = reason;
    }
}
