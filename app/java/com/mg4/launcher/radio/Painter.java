package com.mg4.launcher.radio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import com.mg4.launcher.R;

import java.util.HashMap;
import java.util.Map;

/**
 * MG4 palette (day/night, as the launcher theme) and the drawing primitives of the radio screen (panels, chips,
 * switches, icons), from MG4 Radio's Ui. Coordinates in px of the 1920×720 screen.
 */
final class Painter {
    final boolean day;
    final int bg, panel, chip, track, text, sub, shadow, warm, overlay, battery;

    Painter(boolean day) {
        this.day = day;
        if (day) {
            bg = 0xFFE6E8EB; panel = 0xFFFFFFFF; chip = 0xFFF1F3F5; track = 0xFFE1E4E8; text = 0xFF111318; sub = 0xFF555C66;
            overlay = 0xEBFFFFFF; shadow = 0x1A000000; warm = 0xFFFF7A3D; battery = 0xFF1E9E5A;
        } else {
            bg = 0xFF0A0B0D; panel = 0xFF15171B; chip = 0xFF1E2126; track = 0xFF262A30; text = 0xFFF2F3F5; sub = 0xFF9BA1A9;
            overlay = 0xEB15171B; shadow = 0x8C000000; warm = 0xFFFF7A3D; battery = 0xFF34C77B;
        }
    }

    static final Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** As the MG4 launcher: no bold, titles in medium and big numbers in light. */
    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);

    Canvas c;
    private final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();

    void panel(float l, float tp, float rt, float b) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(shadow);
        r.set(l, tp + 4, rt, b + 6);
        c.drawRoundRect(r, 28, 28, f);
        f.setColor(panel);
        r.set(l, tp, rt, b);
        c.drawRoundRect(r, 28, 28, f);
    }

    /** Soft round light (radial gradient from color to transparent): the glow behind the station artwork. */
    void glow(float cx, float cy, float rad, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setShader(new android.graphics.RadialGradient(cx, cy, rad, color, color & 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, rad, f);
        f.setShader(null);
    }

    /** Rounded outline. */
    void stroke(float l, float tp, float rt, float b, float rad, float w, int color) {
        f.setStyle(Paint.Style.STROKE);
        f.setStrokeWidth(w);
        f.setColor(color);
        r.set(l + w / 2, tp + w / 2, rt - w / 2, b - w / 2);
        c.drawRoundRect(r, rad, rad, f);
        f.setStyle(Paint.Style.FILL);
    }

    /** Color with a new alpha (0–255). */
    static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24);
    }

    void rect(float l, float tp, float rt, float b, float rad, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(color);
        r.set(l, tp, rt, b);
        c.drawRoundRect(r, rad, rad, f);
    }

    void circle(float cx, float cy, float rad, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(color);
        c.drawCircle(cx, cy, rad, f);
    }

    void line(float l, float y, float rt, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(color);
        c.drawRect(l, y - 1, rt, y + 1, f);
    }

    float text(String s, float x, float y, float size, int color, Typeface tf) {
        prep(size, color, tf, Paint.Align.LEFT);
        c.drawText(s, x, y, t);
        return t.measureText(s);
    }

    void textC(String s, float cx, float y, float size, int color, Typeface tf) {
        prep(size, color, tf, Paint.Align.CENTER);
        c.drawText(s, cx, y, t);
    }

    void textR(String s, float rx, float y, float size, int color, Typeface tf) {
        prep(size, color, tf, Paint.Align.RIGHT);
        c.drawText(s, rx, y, t);
    }

    /** Text that does not exceed the width (shrunk down to 0.7 and then cut). */
    float textFit(String s, float x, float y, float size, float maxW, int color, Typeface tf) {
        float sz = size;
        while (sz > size * 0.7f && width(s, sz, tf) > maxW) sz -= 1;
        String out = s;
        while (out.length() > 2 && width(out, sz, tf) > maxW) out = out.substring(0, out.length() - 2) + "…";
        return text(out, x, y, sz, color, tf);
    }

    /** Text on several lines (wrapped on words); returns the y after the last line. */
    float wrap(String s, float x, float y, float size, float maxW, float lineH, int color, Typeface tf) {
        StringBuilder row = new StringBuilder();
        for (String w : s.split(" ")) {
            String next = row.length() == 0 ? w : row + " " + w;
            if (width(next, size, tf) > maxW && row.length() > 0) {
                text(row.toString(), x, y, size, color, tf);
                y += lineH;
                row = new StringBuilder(w);
            } else {
                row = new StringBuilder(next);
            }
        }
        if (row.length() > 0) {
            text(row.toString(), x, y, size, color, tf);
            y += lineH;
        }
        return y;
    }

    /** Big numbers and values (44 px and up) in light, as the launcher clock. */
    private static Typeface face(float size, Typeface tf) {
        return size >= 44 && tf != REG ? LIGHT : tf;
    }

    private void prep(float size, int color, Typeface tf, Paint.Align a) {
        t.setTextSize(size);
        t.setColor(color);
        t.setTypeface(face(size, tf));
        t.setTextAlign(a);
    }

    float width(String s, float size, Typeface tf) {
        t.setTextSize(size);
        t.setTypeface(face(size, tf));
        return t.measureText(s);
    }

    void button(String s, float l, float tp, float w, float h, boolean filled, boolean enabled) {
        float size = 30;
        while (size > 20 && width(s, size, MED) > w - 32) size -= 1;
        if (filled) {
            rect(l, tp, l + w, tp + h, h / 2, enabled ? text : track);
            textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, enabled ? panel : sub, MED);
        } else {
            rect(l, tp, l + w, tp + h, h / 2, chip);
            textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, enabled ? text : sub, MED);
        }
    }

    /** Choice button as in the launcher settings: chosen = filled dark (light at night), the others as the panel. */
    void choice(String s, float l, float tp, float w, float h, boolean sel, boolean enabled) {
        rect(l, tp, l + w, tp + h, 14, sel ? (enabled ? text : sub) : panel);
        int col = sel ? panel : enabled ? text : sub;
        float size = 24;
        while (size > 16 && width(s, size, REG) > w - 24) size -= 1;
        textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, col, REG);
    }

    void toggle(float l, float tp, boolean on, boolean enabled) {
        rect(l, tp, l + 88, tp + 48, 24, on ? (enabled ? text : sub) : track);
        f.setColor(on ? panel : 0xFFFFFFFF);
        c.drawCircle(on ? l + 64 : l + 24, tp + 24, 19, f);
    }

    /** Image (logo) in a box with rounded corners, not stretched (centred). */
    void bitmapRound(Bitmap b, float l, float tp, float w, float h, float rad) {
        if (b == null || b.isRecycled()) return;
        c.save();
        clip.reset();
        r.set(l, tp, l + w, tp + h);
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.clipPath(clip);
        float s = Math.min(w / b.getWidth(), h / b.getHeight());
        float bw = b.getWidth() * s, bh = b.getHeight() * s;
        r.set(l + (w - bw) / 2, tp + (h - bh) / 2, l + (w + bw) / 2, tp + (h + bh) / 2);
        c.drawBitmap(b, null, r, bmp);
        c.restore();
    }

    // ---- icons (same vector drawings as MG4 Radio, tinted with the palette) -------------------------------------------

    static Context res;
    private static final Map<String, Drawable> ICONS = new HashMap<>();

    void icon(String name, float cx, float cy, float size, int color) {
        Drawable d = drawable(name);
        if (d == null) return;
        int h = Math.round(size / 2);
        draw(d, Math.round(cx) - h, Math.round(cy) - h, Math.round(cx) + h, Math.round(cy) + h, color);
    }

    /** Icon in a w×h box (the close X, as on the climate screen). */
    void iconBox(String name, float l, float tp, float w, float h, int color) {
        Drawable d = drawable(name);
        if (d != null) draw(d, Math.round(l), Math.round(tp), Math.round(l + w), Math.round(tp + h), color);
    }

    private static Drawable drawable(String name) {
        if (res == null) return null;
        Drawable d = ICONS.get(name);
        if (d != null) return d;
        int id;
        switch (name) {
            case "radio": id = R.drawable.radio_radio; break;
            case "radiooff": id = R.drawable.radio_radio_off; break;
            case "star": id = R.drawable.radio_star; break;
            case "starf": id = R.drawable.radio_star_fill; break;
            case "prev": id = R.drawable.radio_prev; break;
            case "next": id = R.drawable.radio_next; break;
            case "play": id = R.drawable.radio_play; break;
            case "pause": id = R.drawable.radio_pause; break;
            case "refresh": id = R.drawable.radio_refresh; break;
            case "grid": id = R.drawable.radio_grid; break;
            case "swap": id = R.drawable.radio_swap; break;
            case "x": id = R.drawable.radio_x; break;
            case "note": id = R.drawable.radio_note; break;
            case "news": id = R.drawable.radio_news; break;
            case "ball": id = R.drawable.radio_ball; break;
            case "talk": id = R.drawable.radio_talk; break;
            case "road": id = R.drawable.radio_road; break;
            case "gear": id = R.drawable.ic_gear; break;
            case "close": id = R.drawable.ic_close; break;
            case "check": id = R.drawable.ic_check; break;
            case "info": id = R.drawable.ic_info; break;
            case "eq": id = R.drawable.radio_eq; break;
            default: return null;
        }
        try {
            d = res.getDrawable(id).mutate();
        } catch (Throwable e) {
            return null;
        }
        ICONS.put(name, d);
        return d;
    }

    private void draw(Drawable d, int l, int tp, int rt, int b, int color) {
        d.setBounds(l, tp, rt, b);
        d.setTint(color);
        d.draw(c);
    }
}
