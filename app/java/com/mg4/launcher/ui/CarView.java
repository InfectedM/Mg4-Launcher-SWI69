package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import com.mg4.launcher.R;

/**
 * The MG4 drawn from the 3D render (1.0.4): the same car, in the same pose and with the same colors as the first
 * frame of the charging animation, so the still image → animation switch is not visible.
 * <ul>
 *   <li>One image per color (car_&lt;color&gt;.webp, 958×368: 958×360 box + 8 rows below for the shadow), with
 *       transparent windows and ground shadow already in the render; only the chosen color is loaded.</li>
 *   <li>Optional black roof: car_roof.webp (roof shading in grey + mask), multiplied by 1A1B1E.</li>
 *   <li>Selectable wheels drawn on top (the render has the Aero 17", which is not redrawn): 16" a bit smaller,
 *       18" a bit larger.</li>
 *   <li>Lights on: car_lights_*.webp (head and tail lights on, taken from the night render) plus the soft beam in front.</li>
 * </ul>
 * Geometry: the 958×360 box matches pixels (177, 12)–(1135, 372) of the clip frames (1312×400),
 * so the wheel centers are those of the clips (358 and 973, y 288) minus the offset.
 */
public final class CarView extends View {
    /** File names per color, in the same order as {@link Prefs#CAR_COLORS}. */
    private static final int[] BODY_RES = {R.drawable.car_arctic_white, R.drawable.car_black_pearl, R.drawable.car_camden_grey,
            R.drawable.car_cosmic_silver, R.drawable.car_ealing_green, R.drawable.car_piccadilly_blue,
            R.drawable.car_dynamic_red, R.drawable.car_volcano_orange};
    private static Bitmap body, roof;
    private static Bitmap[] lightParts;
    private static int bodyIdx = -1;
    /**
     * Fork: the roof and the lights were full 958×368 canvases, almost empty (1.35 MB each, always in memory). Now they are
     * lossless crops with a 2 px transparent margin, drawn at the same position on the original canvas (top-left
     * corner of each crop, in px of the body image). Original boxes: roof (406,6)-(864,46); lights
     * (21,146)-(137,200), (847,87)-(945,153), (908,229)-(946,286). If a full-canvas image is generated again,
     * drawPart draws it as before.
     */
    private static final int[] ROOF_OFF = {404, 4};
    private static final int[] LIGHT_RES = {R.drawable.car_lights_front, R.drawable.car_lights_rear, R.drawable.car_lights_rear_low};
    private static final int[][] LIGHT_OFF = {{19, 144}, {845, 85}, {906, 227}};

    private final Paint roofLayer = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint plain = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint floor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final RectF partDst = new RectF();
    private boolean blackRoof;
    private int glow;
    private int color = 5;
    /** Wheels (index into {@link Prefs#WHEEL_RES}); the render's own is not redrawn. */
    private int wheel = Prefs.WHEEL_PHOTO;
    private static final android.util.SparseArray<Bitmap> RIMS = new android.util.SparseArray<>();
    /** Reference box (image px) and wheel centers/radius. */
    private static final float PHOTO_W = 958, PHOTO_H = 360;
    private static final float[][] WHEEL_CENTERS = {{181f, 276f}, {796f, 276f}};
    private static final float RIM_R = 54.7f;
    private final Paint rimPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint rimShade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rimDst = new RectF();
    /** Lights on (dipped beam or position) drawn on the car. */
    private boolean lights;
    private final Paint beamPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /**
     * Upstream 0.6.5 ("Lights and tyres on the car picture" on): separate lights (0 off, 1 position, 2 dipped beam,
     * 3 high beam; -1 = as before, only {@link #setLights}) and turn signals (lever 0 off, 1 left, 2 right, 3 hazard).
     * The blinking is drawn by the launcher at 1 Hz (500 ms on, 500 ms off): the lever does not tell the lamp phase, and
     * 60 flashes a minute is the legal minimum, so it is never faster than the real one. It only redraws while the view
     * is on screen: with the home behind or the screen off the loop stops.
     */
    private int beamLevel = -1, lever;
    private boolean blinkOn;
    private final Paint turnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path arrow = new android.graphics.Path();
    private static final long BLINK_MS = 500;
    private final Runnable blink = new Runnable() {
        @Override
        public void run() {
            if (lever <= 0 || !isShown() || getWindowVisibility() != VISIBLE) {
                blinkOn = false;
                return;
            }
            blinkOn = !blinkOn;
            invalidate();
            postDelayed(this, BLINK_MS);
        }
    };

    public CarView(Context c) {
        super(c);
        roofLayer.setColorFilter(new PorterDuffColorFilter(0xFF1A1B1E, PorterDuff.Mode.MULTIPLY));
    }

    private static Bitmap decode(Context c, int res) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        return BitmapFactory.decodeResource(c.getResources(), res, o);
    }

    /** Black roof: decoded only when needed (stays in memory, ~80 KB). */
    private static synchronized Bitmap roof(Context c) {
        if (roof == null) roof = decode(c, R.drawable.car_roof);
        return roof;
    }

    /** Lights: decoded only the first time the lights turn on (stay in memory, ~65 KB in total). */
    private static synchronized Bitmap[] lightParts(Context c) {
        if (lightParts == null) {
            Bitmap[] p = new Bitmap[LIGHT_RES.length];
            for (int i = 0; i < p.length; i++) p[i] = decode(c, LIGHT_RES[i]);
            lightParts = p;
        }
        return lightParts;
    }

    /** Draws a crop at its position on the original canvas (same scale s as the body). */
    private void drawPart(Canvas c, Bitmap b, int ox, int oy, float s, float left, float top, Paint p) {
        if (b == null) return;
        if (b.getWidth() >= (int) PHOTO_W) {   // full-canvas image (old render): as before
            c.drawBitmap(b, null, dst, p);
            return;
        }
        partDst.set(left + ox * s, top + oy * s, left + (ox + b.getWidth()) * s, top + (oy + b.getHeight()) * s);
        c.drawBitmap(b, null, partDst, p);
    }

    /** Image of the chosen color (only one in memory, shared between CarViews). */
    private static synchronized void load(Context c, int idx) {
        if (body != null && bodyIdx == idx) return;
        body = decode(c, BODY_RES[idx]);
        bodyIdx = idx;
    }

    public void setLook(int bodyColor, boolean blackRoof, int wheel, Theme t) {
        this.wheel = wheel;
        setLook(bodyColor, blackRoof, t);
    }

    private Bitmap rim(int idx) {
        synchronized (RIMS) {
            Bitmap b = RIMS.get(idx);
            if (b == null) {
                b = decode(getContext(), Prefs.WHEEL_RES[idx]);
                if (b != null) RIMS.put(idx, b);
            }
            return b;
        }
    }

    /** bodyColor = one of {@link Prefs#CAR_COLOR_VALUES}: picks the image of that color. */
    public void setLook(int bodyColor, boolean blackRoof, Theme t) {
        int idx = 0;
        for (int i = 0; i < Prefs.CAR_COLOR_VALUES.length; i++) if (Prefs.CAR_COLOR_VALUES[i] == bodyColor) idx = i;
        color = Math.min(idx, BODY_RES.length - 1);
        this.blackRoof = blackRoof;
        glow = t.glow;
        floor.setShader(null);
        invalidate();
    }

    /** Lights on the drawn car; if the state cannot be read the car stays as is (false). */
    public void setLights(boolean on) {
        if (on == lights) return;
        lights = on;
        invalidate();
    }

    /** Lights and turn signals for the car picture option; beam -1 goes back to the plain drawing. */
    public void setFigure(int beam, int leverNow) {
        int lv = leverNow < 0 ? 0 : leverNow;
        if (beam == beamLevel && lv == lever) return;
        beamLevel = beam;
        boolean was = lever > 0;
        lever = lv;
        if (lever > 0 && !was) {
            removeCallbacks(blink);
            blinkOn = true;
            postDelayed(blink, BLINK_MS);
        } else if (lever == 0) {
            removeCallbacks(blink);
            blinkOn = false;
        }
        invalidate();
    }

    @Override
    protected void onWindowVisibilityChanged(int v) {
        super.onWindowVisibilityChanged(v);
        removeCallbacks(blink);
        if (v == VISIBLE && lever > 0) {
            blinkOn = true;
            postDelayed(blink, BLINK_MS);
        } else {
            blinkOn = false;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(blink);
        super.onDetachedFromWindow();
    }

    // ---- geometry: also used by the charging animation (same box, same wheel centers) --

    /** Box scale in a w×h view (same formula as onDraw). */
    public static float photoScale(int w, int h) {
        return Math.min(w / PHOTO_W, (h * 0.9f) / PHOTO_H);
    }

    /** Center of the front wheel (on the left) in px of the w×h view. */
    public static float[] wheelCenter(int w, int h) {
        float s = photoScale(w, h);
        float dw = PHOTO_W * s, dh = PHOTO_H * s;
        float left = (w - dw) / 2f, top = (h - dh) / 2f - h * 0.02f;
        return new float[]{left + WHEEL_CENTERS[0][0] * s, top + WHEEL_CENTERS[0][1] * s};
    }

    /** Distance between the wheel centers (image px). */
    public static float wheelDistance() {
        return WHEEL_CENTERS[1][0] - WHEEL_CENTERS[0][0];
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        load(getContext(), color);
        if (body == null) return;
        float s = photoScale(w, h);
        float dw = PHOTO_W * s, dh = PHOTO_H * s;
        float left = (w - dw) / 2f, top = (h - dh) / 2f - h * 0.02f;
        // the image has 8 extra rows below the box (ground shadow)
        dst.set(left, top, left + dw, top + body.getHeight() * s);

        // halo on the "floor" as in the clips (the shadow under the car is already in the render)
        float cy = top + dh - dh * 0.035f;
        if (floor.getShader() == null) {
            floor.setShader(new RadialGradient(w / 2f, cy, dw * 0.55f, glow, glow & 0x00FFFFFF, Shader.TileMode.CLAMP));
        }
        c.save();
        c.scale(1f, 0.09f, w / 2f, cy);
        c.drawCircle(w / 2f, cy, dw * 0.55f, floor);
        c.restore();

        c.drawBitmap(body, null, dst, plain);
        if (blackRoof) drawPart(c, roof(getContext()), ROOF_OFF[0], ROOF_OFF[1], s, left, top, roofLayer);
        drawWheels(c, s, left, top);
        if (beamLevel >= 0) {
            // position = head and tail lights only, dipped beam = plus the beam, high beam = longer beam
            if (beamLevel >= 1) drawLightParts(c, s, left, top);
            if (beamLevel >= 2) drawBeam(c, s, left, top, beamLevel == 3);
        } else if (lights) {
            drawLights(c, s, left, top);
        }
        if (lever > 0 && blinkOn) drawTurn(c, s, left, top);
    }

    private void drawLightParts(Canvas c, float s, float left, float top) {
        Bitmap[] parts = lightParts(getContext());
        for (int i = 0; i < parts.length; i++) drawPart(c, parts[i], LIGHT_OFF[i][0], LIGHT_OFF[i][1], s, left, top, plain);
    }

    /** Beam in front of the headlight; high beam longer and brighter. */
    private void drawBeam(Canvas c, float s, float left, float top, boolean high) {
        float fx = left + 73 * s, fy = top + 171 * s;
        float r = (high ? 300 : 188) * s, cx = fx - (high ? 90 : 50) * s;
        int a0 = high ? 0x88 : 0x66, a1 = high ? 0x33 : 0x22;
        beamPaint.setShader(new RadialGradient(cx, fy + 8 * s, r, new int[]{(a0 << 24) | 0xFFF6D8, (a1 << 24) | 0xFFF6D8, 0x00FFF6D8},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.save();
        c.scale(1f, high ? 0.32f : 0.38f, cx, fy + 8 * s);
        c.drawCircle(cx, fy + 8 * s, r, beamPaint);
        c.restore();
    }

    /** Turn signal on: amber glow on the headlight and on the tail light, and an arrow above the car on the lever side. */
    private void drawTurn(Canvas c, float s, float left, float top) {
        float[][] lamps = {{44f, 176f}, {905f, 104f}};
        for (float[] l : lamps) {
            float x = left + l[0] * s, y = top + l[1] * s, r = 38 * s;
            turnPaint.setShader(new RadialGradient(x, y, r, new int[]{0xEEFFB020, 0x66FFB020, 0x00FFB020}, new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, turnPaint);
        }
        turnPaint.setShader(null);
        turnPaint.setColor(0xFFFFB020);
        float y = top + 20 * s, h = 26 * s, w = 22 * s;
        if (lever == 1 || lever == 3) arrowAt(c, left + 150 * s, y, -1, w, h);   // left: points left (towards the nose)
        if (lever == 2 || lever == 3) arrowAt(c, left + 925 * s, y, 1, w, h);
    }

    /** Triangle centred on (x, y), w wide and h tall, pointing to dir (-1 left, 1 right). */
    private void arrowAt(Canvas c, float x, float y, int dir, float w, float h) {
        float tip = x + dir * w / 2f, back = x - dir * w / 2f;
        arrow.reset();
        arrow.moveTo(back, y - h / 2f);
        arrow.lineTo(back, y + h / 2f);
        arrow.lineTo(tip, y);
        arrow.close();
        c.drawPath(arrow, turnPaint);
    }

    /** Head and tail lights from the night render, plus a soft beam in front of the headlight (nose on the left). */
    private void drawLights(Canvas c, float s, float left, float top) {
        float fx = left + 73 * s, fy = top + 171 * s;
        beamPaint.setShader(new RadialGradient(fx - 50 * s, fy + 8 * s, 188 * s, new int[]{0x66FFF6D8, 0x22FFF6D8, 0x00FFF6D8},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.save();
        c.scale(1f, 0.38f, fx - 50 * s, fy + 8 * s);
        c.drawCircle(fx - 50 * s, fy + 8 * s, 188 * s, beamPaint);
        c.restore();
        Bitmap[] parts = lightParts(getContext());
        for (int i = 0; i < parts.length; i++) drawPart(c, parts[i], LIGHT_OFF[i][0], LIGHT_OFF[i][1], s, left, top, plain);
    }

    private void drawWheels(Canvas c, float s, float left, float top) {
        if (wheel == Prefs.WHEEL_PHOTO || wheel < 0 || wheel >= Prefs.WHEEL_RES.length) return;
        Bitmap b = rim(wheel);
        if (b == null) return;
        float r = RIM_R * Prefs.WHEEL_SCALE[wheel] * s;
        for (float[] wc : WHEEL_CENTERS) {
            float cx = left + wc[0] * s, cy = top + wc[1] * s;
            rimDst.set(cx - r, cy - r, cx + r, cy + r);
            c.drawBitmap(b, null, rimDst, rimPaint);
            // shadow at the bottom as in the render (light from above)
            rimShade.setShader(new android.graphics.LinearGradient(0, cy - r, 0, cy + r, 0x00000000, 0x55000000, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r, rimShade);
        }
    }
}
