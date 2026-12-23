package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * Horizontal slider for the quick settings: a filled bar with the icon at the start, big enough to hit while sitting in
 * a car. The value is a percentage; {@code min} stops it at a floor (the screen must never go black).
 */
final class QuickSlider extends View {
    interface Listener {
        /** {@code done} is true once, when the finger lifts: the moment to write for real if the drag was throttled. */
        void onValue(int percent, boolean done);
    }

    /** Between two writes while dragging. */
    private static final long DRAG_STEP_MS = 60;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int trackColor, fillColor, iconOnFill, iconOnTrack;
    private final Drawable icon;
    private final int min;
    private final Listener listener;
    private int value;
    private boolean dragging;
    private long lastSent;

    QuickSlider(Context c, Theme t, int iconRes, int min, Listener listener) {
        super(c);
        this.trackColor = t.chip;
        this.fillColor = t.accent;
        this.iconOnFill = t.onAccent;
        this.iconOnTrack = t.text;
        this.min = min;
        this.listener = listener;
        this.icon = c.getDrawable(iconRes).mutate();
        setClickable(true);
    }

    /** Percentage for a touch at {@code x} on a bar {@code width} wide, never below {@code min}. */
    static int percentAt(float x, float width, int min) {
        if (width <= 0) return min;
        int p = Math.round(100f * x / width);
        return Math.max(min, Math.min(100, p));
    }

    /** Value shown. Ignored while a finger is on the slider, so a refresh cannot make the thumb jump. */
    void show(int percent) {
        if (dragging || percent < 0) return;
        int p = Math.max(min, Math.min(100, percent));
        if (p == value) return;
        value = p;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), r = h / 2f;
        paint.setColor(trackColor);
        rect.set(0, 0, w, h);
        canvas.drawRoundRect(rect, r, r, paint);
        float end = Math.max(h, w * value / 100f);
        paint.setColor(fillColor);
        rect.set(0, 0, end, h);
        canvas.drawRoundRect(rect, r, r, paint);
        int s = Math.round(h * 0.5f), left = Math.round(h * 0.28f), top = Math.round((h - s) / 2f);
        icon.setBounds(left, top, left + s, top + s);
        icon.setColorFilter(value > 8 ? iconOnFill : iconOnTrack, PorterDuff.Mode.SRC_IN);
        icon.draw(canvas);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragging = true;
                move(e.getX(), false);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) move(e.getX(), false);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    if (e.getActionMasked() == MotionEvent.ACTION_UP) move(e.getX(), true);
                    dragging = false;
                }
                return true;
            default:
                return true;
        }
    }

    private void move(float x, boolean done) {
        int p = percentAt(x, getWidth(), min);
        boolean changed = p != value;
        value = p;
        if (changed) invalidate();
        long now = SystemClock.uptimeMillis();
        if (done || (changed && now - lastSent >= DRAG_STEP_MS)) {
            lastSent = now;
            listener.onValue(p, done);
        }
    }
}
