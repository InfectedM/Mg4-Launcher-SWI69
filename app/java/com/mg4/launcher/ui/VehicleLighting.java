package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import com.mg4.launcher.svc.VehicleClient;

/** Visual effects only. Uses the same 958 x 360 coordinates as CarView. */
final class VehicleLighting extends View {
    private static final long FADE_MS = 750;
    private static final int CYAN = 0xFF42DAFF, GREEN = 0xFF43F7A4;
    private static final int ICE = 0xFFD8F4FF;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float brightness;
    private final RadialGradient white = gradient(ICE);
    private final RadialGradient green = gradient(GREEN);
    private final RadialGradient cyan = gradient(CYAN);
    private final RadialGradient red = gradient(0xFFFF342C);
    private static final int IDLE = 0, READY = 1, DRIVE = 2, REVERSE = 3, WAIT = 4, CHARGE = 5, FULL = 6;
    private int state, previous, motion;
    private long changedAt;
    private boolean paused;

    VehicleLighting(Context context, boolean day) {
        super(context);
        brightness = day ? 1f : .58f;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private static RadialGradient gradient(int color) {
        return new RadialGradient(0, 0, 1, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    void update(VehicleClient.State s, boolean plugged, boolean flowing, boolean done) {
        int next = IDLE;
        boolean moving = Math.abs(s.speedKmh) >= 1f;
        if (s.connected || plugged) {
            if (s.gear == VehicleClient.GEAR_REVERSE) next = REVERSE;
            else if (s.ready == 1) next = s.gear >= 4 ? DRIVE : READY;
            else if (plugged && !moving && (s.gear < 0 || s.gear == VehicleClient.GEAR_P))
                next = done ? FULL : flowing ? CHARGE : WAIT;
        }
        int direction = moving && next == DRIVE ? -1 : moving && next == REVERSE ? 1 : 0;
        if (next == state && motion == direction) return;
        motion = direction;
        if (next != state) {
            previous = state;
            state = next;
            changedAt = SystemClock.uptimeMillis();
        }
        invalidate();
    }

    void setPaused(boolean value) {
        paused = value;
        if (!paused) invalidate();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (paused || !isShown()) return;
        long now = SystemClock.uptimeMillis();
        float fraction = Math.min(1f, (now - changedAt) / (float) FADE_MS);
        float mix = fraction * fraction * (3 - 2 * fraction);
        int w = getWidth(), h = getHeight() - getPaddingTop();
        float scale = CarView.photoScale(w, h);
        canvas.save();
        canvas.translate((w - 958 * scale) / 2f, getPaddingTop() + (h - 360 * scale) / 2f - .02f * h);
        canvas.scale(scale, scale);
        if (mix < 1f) drawScene(canvas, previous, 1 - mix);
        drawScene(canvas, state, mix);
        if (fraction < 1 && (state == READY || state == DRIVE) && previous == IDLE) {
            // A short welcome sweep, independent of the actual headlamp indicators.
            glow(canvas, white, 41 + mix * 75, 181 - mix * 25, 68, 23, 4 * mix * (1 - mix));
        }
        if (motion != 0) {
            float angle = motion * (now % 2400) * .15f;
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            paint.setColor(ICE);
            paint.setAlpha((int) (125 * brightness));
            CarView.drawWheelHighlights(canvas, paint, angle);
            paint.setStyle(Paint.Style.FILL);
        }
        canvas.restore();
        if (fraction < 1 || motion != 0 || state == CHARGE) postInvalidateDelayed(40);
    }

    private void drawScene(Canvas canvas, int scene, float alpha) {
        if (scene == IDLE) return;
        if (scene == REVERSE) {
            glow(canvas, red, 904, 111, 84, 55, .9f * alpha);
            glow(canvas, white, 930, 253, 49, 32, alpha);
            glow(canvas, white, 900, 351, 170, 22, .65f * alpha);
            return;
        }
        boolean charging = scene == CHARGE || scene == FULL || scene == WAIT;
        RadialGradient color = charging ? green : cyan;
        float strength = scene == WAIT ? .22f : scene == READY ? .45f : .9f;
        if (scene != READY) glow(canvas, color, 479, 350, 468, 33, strength * alpha);
        glow(canvas, color, 490, 0, 570, 163, strength * alpha * .56f);
        if (scene == CHARGE) {
            float phase = SystemClock.uptimeMillis() % 2800 / 2800f;
            float pulse = (float) Math.sin(Math.PI * phase);
            glow(canvas, green, 930 - phase * 900, 348, 148, 18, pulse * alpha);
            glow(canvas, green, 930 - phase * 900, 348, 62, 4, pulse * alpha);
        }
    }

    private void glow(Canvas canvas, RadialGradient shader, float x, float y, float rx, float ry, float alpha) {
        paint.setShader(shader);
        paint.setAlpha(Math.round(255 * brightness * alpha));
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(rx, ry);
        canvas.drawCircle(0, 0, 1, paint);
        canvas.restore();
    }
}
