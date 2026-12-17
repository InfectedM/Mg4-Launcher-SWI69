package com.mg4.launcher.energy;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

import com.mg4.launcher.R;
import com.mg4.launcher.ui.Theme;

import java.util.HashMap;
import java.util.Map;

/**
 * Drawing primitives of the built-in energy screen (from MG4 Energia, Ui): panels, chips, toggles, sliders, icons, in
 * px of the 1920×720 screen. The colours are the launcher palette ({@link Theme}): no new colours.
 */
final class EnergyUi {
    final boolean day;
    final int bg, panel, chip, track, text, sub, glow, shadow, battery, warm, warmBg, overlay;

    /** Red for the actions that delete (as Confirm.DANGER of the launcher). */
    static final int DANGER = 0xFFE5484D;

    final int accent;
    private final android.graphics.drawable.GradientDrawable gradient;

    EnergyUi(Theme source) {
        Theme t = Theme.cockpit(source.day);
        gradient = t.mediaBackground();
        gradient.setCornerRadius(28);
        accent = t.accent;
        day = t.day;
        bg = t.bg;
        panel = t.panel;
        chip = t.chip;
        track = t.track;
        text = t.text;
        sub = t.sub;
        glow = t.glow;
        overlay = t.overlay;
        shadow = t.shadow;
        battery = t.battery;
        warm = t.heat;
        warmBg = t.warnBg;
    }

    static final Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** As the launcher: no bold, titles in medium and big numbers in light. */
    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    static final Typeface BOLD = MED;

    Canvas c;
    final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    void highlight(float l, float tp, float rt, float b) {
        gradient.setBounds((int) l, (int) tp, (int) rt, (int) b);
        gradient.draw(c);
    }

    void panel(float l, float tp, float rt, float b) {
        panel(l, tp, rt, b, panel);
    }

    /** Panel with a precise colour (only the animation panel: the real edge of the clips). */
    void panel(float l, float tp, float rt, float b, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(shadow);
        r.set(l, tp + 4, rt, b + 6);
        c.drawRoundRect(r, 28, 28, f);
        f.setColor(color);
        r.set(l, tp, rt, b);
        c.drawRoundRect(r, 28, 28, f);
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
        String[] words = s.split(" ");
        StringBuilder row = new StringBuilder();
        for (String w : words) {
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

    /** Big numbers and values (from 44 px up) in light, as "278 km" and the launcher clock. */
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

    /** Chip: selected = text background and panel-coloured label. enabled=false: dimmed label. */
    void chip(String s, float l, float tp, float w, float h, boolean sel, boolean enabled) {
        rect(l, tp, l + w, tp + h, h / 2, sel ? (enabled ? accent : sub) : chip);
        int col = sel ? panel : enabled ? text : sub;
        float size = 28;
        while (size > 18 && width(s, size, MED) > w - 24) size -= 1;
        textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, col, MED);
    }

    /** Filled red button (confirmation of Delete). */
    void dangerButton(String s, float l, float tp, float w, float h) {
        float size = 30;
        while (size > 20 && width(s, size, BOLD) > w - 32) size -= 1;
        rect(l, tp, l + w, tp + h, h / 2, DANGER);
        textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, 0xFFFFFFFF, BOLD);
    }

    void button(String s, float l, float tp, float w, float h, boolean filled, boolean enabled) {
        float size = 30;
        while (size > 20 && width(s, size, BOLD) > w - 32) size -= 1;
        if (filled) {
            rect(l, tp, l + w, tp + h, h / 2, enabled ? accent : track);
            textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, enabled ? panel : sub, BOLD);
        } else {
            rect(l, tp, l + w, tp + h, h / 2, chip);
            textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, enabled ? text : sub, BOLD);
        }
    }

    /** Choice button as in the launcher settings; danger = filled red (Delete). */
    void choice(String s, float l, float tp, float w, float h, boolean sel, boolean enabled, boolean danger) {
        rect(l, tp, l + w, tp + h, 14, sel ? (enabled ? accent : sub) : panel);
        if (danger && enabled && !sel) {
            rect(l, tp, l + w, tp + h, 14, DANGER);
            float sz = 24;
            while (sz > 16 && width(s, sz, REG) > w - 24) sz -= 1;
            textC(s, l + w / 2, tp + h / 2 + sz * 0.36f, sz, 0xFFFFFFFF, MED);
            return;
        }
        int col = sel ? panel : !enabled ? sub : text;
        float size = 24;
        while (size > 16 && width(s, size, REG) > w - 24) size -= 1;
        textC(s, l + w / 2, tp + h / 2 + size * 0.36f, size, col, REG);
    }

    void toggle(float l, float tp, boolean on, boolean enabled) {
        rect(l, tp, l + 88, tp + 48, 24, on ? (enabled ? accent : sub) : track);
        f.setColor(on ? panel : 0xFFFFFFFF);
        c.drawCircle(on ? l + 64 : l + 24, tp + 24, 19, f);
    }

    /** Slider: fill up to value, mark on the limit with its label, ticks every step. */
    void slider(float l, float tp, float rt, int min, int max, float value, int mark, int fill, int step, String markLabel, boolean enabled) {
        float h = 20;
        rect(l, tp, rt, tp + h, h / 2, track);
        if (!Float.isNaN(value) && value > min) {
            float xv = l + (rt - l) * (Math.min(value, max) - min) / (max - min);
            rect(l, tp, xv, tp + h, h / 2, fill);
        }
        if (mark >= min && mark <= max) {
            float xm = l + (rt - l) * (mark - min) / (float) (max - min);
            int col = enabled ? text : sub;
            f.setColor(col);
            c.drawCircle(xm, tp + h / 2, 22, f);
            f.setColor(panel);
            c.drawCircle(xm, tp + h / 2, 12, f);
            float w = Math.max(104, width(markLabel, 26, BOLD) + 32);
            rect(xm - w / 2, tp - 70, xm + w / 2, tp - 30, 20, col);
            textC(markLabel, xm, tp - 40, 26, panel, BOLD);
        }
        for (int v = min; v <= max; v += step) {
            float x = l + (rt - l) * (v - min) / (float) (max - min);
            textC(String.valueOf(v), x, tp + h + 40, 22, sub, REG);
        }
    }

    void bitmap(Bitmap b, float l, float tp, float w, float h) {
        if (b == null || b.isRecycled()) return;
        r.set(l, tp, l + w, tp + h);
        c.drawBitmap(b, null, r, new Paint(Paint.FILTER_BITMAP_FLAG));
    }

    void dashed(float x1, float y1, float x2, float y2, int color) {
        Paint d = new Paint(Paint.ANTI_ALIAS_FLAG);
        d.setColor(color);
        d.setStrokeWidth(3);
        d.setStyle(Paint.Style.STROKE);
        d.setPathEffect(new DashPathEffect(new float[]{12, 10}, 0));
        c.drawLine(x1, y1, x2, y2, d);
    }

    void polyline(float[] xs, float[] ys, int color, float width) {
        if (xs.length < 2) return;
        Path p = new Path();
        p.moveTo(xs[0], ys[0]);
        for (int k = 1; k < xs.length; k++) p.lineTo(xs[k], ys[k]);
        Paint s = new Paint(Paint.ANTI_ALIAS_FLAG);
        s.setStyle(Paint.Style.STROKE);
        s.setStrokeWidth(width);
        s.setColor(color);
        s.setStrokeJoin(Paint.Join.ROUND);
        s.setStrokeCap(Paint.Cap.ROUND);
        c.drawPath(p, s);
    }

    // ---- icons (same vector files as the launcher: 24×24, stroke 1.8) ------------------------------------------------

    /** Context for the icons (set by the screen). */
    static Context res;
    private static final Map<String, Drawable> icons = new HashMap<>();

    void icon(String name, float cx, float cy, int color) {
        icon(name, cx, cy, 48, color);
    }

    void icon(String name, float cx, float cy, float size, int color) {
        Drawable d = drawable(name);
        if (d == null) return;
        int h = Math.round(size / 2);
        draw(d, Math.round(cx) - h, Math.round(cy) - h, Math.round(cx) + h, Math.round(cy) + h, color);
    }

    /** Icon in a w×h box (the X to close, as on the climate screen). */
    void iconBox(String name, float l, float tp, float w, float h, int color) {
        Drawable d = drawable(name);
        if (d != null) draw(d, Math.round(l), Math.round(tp), Math.round(l + w), Math.round(tp + h), color);
    }

    private static Drawable drawable(String name) {
        if (res == null) return null;
        Drawable d = icons.get(name);
        if (d != null) return d;
        int id;
        switch (name) {
            case "bolt": id = R.drawable.ic_bolt; break;
            case "clock": id = R.drawable.energy_clock; break;
            case "chart": id = R.drawable.energy_chart; break;
            case "plug": id = R.drawable.ic_plug; break;
            case "gear": id = R.drawable.ic_gear; break;
            case "heat": id = R.drawable.ic_battery_heat; break;
            case "close": id = R.drawable.ic_close; break;
            case "check": id = R.drawable.ic_check; break;
            case "swap": id = R.drawable.energy_swap; break;
            case "x": id = R.drawable.climate_close; break;
            case "bars": id = R.drawable.energy_bars; break;
            default: return null;
        }
        try {
            d = res.getDrawable(id).mutate();
        } catch (Throwable e) {
            return null;
        }
        icons.put(name, d);
        return d;
    }

    private void draw(Drawable d, int l, int t, int r, int b, int color) {
        d.setBounds(l, t, r, b);
        d.setTint(color);
        d.draw(c);
    }
}
