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
    private final RegenFlow regen = new RegenFlow();
    private final RadialGradient mint = gradient(0xff00ffbc);
    private float phase;
    private long lastFrame;

    void onPower(float kw) {
        if (!paused) regen.sample(kw, SystemClock.uptimeMillis());
    }

    void resetRegen() {
        regen.reset();
        lastFrame = 0;
        invalidate();
    }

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
        if (paused) resetRegen();
        else invalidate();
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
        if (state == DRIVE && motion != 0) {
            float level = regen.level(now);
            if (level > 0) drawRegeneration(canvas, now, level);
            else lastFrame = 0;
        }
        canvas.restore();
        if (fraction < 1 || motion != 0 || state == CHARGE) postInvalidateDelayed(40);
    }

    /** Wheel-to-pack trails fit in the gap between the rocker panel and the road. */
    private void drawRegeneration(Canvas c, long now, float level) {
        if (lastFrame != 0) phase = (phase + Math.min(80, now - lastFrame) * (.00055f + .0007f * level)) % 1;
        lastFrame = now;
        float alpha = Math.min(1f, level * 10) * (.56f + .44f * level);
        glow(c, mint, 488, 319, 261, 43, alpha * .65f);
        c.save();
        c.translate(488, 315);
        drawStream(c, level, alpha);
        c.scale(-1, 1);
        drawStream(c, level, alpha);
        c.restore();

        // A fixed lightning glyph avoids implying a second state-of-charge reading.
        c.save();
        c.translate(488, 315);
        glow(c, mint, 0, 0, 85, 43, alpha);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff003f41);
        paint.setAlpha(Math.round(245 * alpha));
        c.drawRoundRect(-42, -20, 42, 20, 8, 8, paint);
        paint.setColor(0xff64ffce);
        paint.setAlpha(Math.round(255 * alpha * (.72f + .28f * brightness)));
        paint.setStrokeWidth(4);
        paint.setStyle(Paint.Style.STROKE);
        c.drawRoundRect(-42, -20, 42, 20, 8, 8, paint);
        paint.setStyle(Paint.Style.FILL);
        c.drawRoundRect(44, -8, 49, 8, 2, 2, paint);
        c.drawPath(bolt, paint);
        c.restore();
    }

    private final android.graphics.Path bolt = new android.graphics.Path();
    {
        bolt.moveTo(6, -15);
        bolt.lineTo(-12, 3);
        bolt.lineTo(-1, 3);
        bolt.lineTo(-6, 15);
        bolt.lineTo(13, -4);
        bolt.lineTo(1, -4);
        bolt.close();
    }

    private void drawStream(Canvas c, float level, float alpha) {
        glow(c, mint, 243, -12, 61, 29, alpha * .86f);
        for (int i = 0; i < 6; i++) {
            float lane = i % 3 - 1;
            float t = (phase + i / 6f) % 1;
            float x = 253 - t * 201;
            float y = lane * (15 - 9 * t) - 13 * (1-t) * (1-t);
            float fade = Math.min(1, Math.min(t, 1-t) * 7);
            float strength = alpha * fade * (lane == 0 ? 1 : .25f + .75f * level);
            float length = 13 + 19 * level;
            glow(c, mint, x + length * .35f, y, length * 1.6f, 10, strength);
            paint.setShader(null);
            paint.setColor(0xff0be6ae);
            paint.setAlpha(Math.round(215 * brightness * strength));
            c.drawRoundRect(x, y-2, x+length, y+2, 2, 2, paint);
            paint.setColor(0xffdbfff7);
            paint.setAlpha(Math.round(255 * brightness * strength));
            c.drawCircle(x, y, 3 + 1.8f * level, paint);
        }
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
        glow(canvas, color, 490, 59, 485, 70, strength * alpha * .38f);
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
