package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.LongSparseArray;

/** Launcher surfaces and controls for screens drawn on a scaled 1920 × 720 canvas. */
public abstract class CockpitCanvas {
    public static final Typeface REG = Ui.REGULAR, MED = Ui.MEDIUM, LIGHT = Ui.LIGHT;
    public static final int DANGER = Theme.DANGER;
    public final boolean day;
    public final int bg, panel, chip, track, text, sub, overlay, accent, onAccent;
    private final Theme theme;
    private final GradientDrawable gradient;
    public Canvas c;
    protected final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final RectF r = new RectF();
    private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Icons icons;

    protected CockpitCanvas(Context context, Theme theme) {
        icons = new Icons(context);
        this.theme = theme;
        day = theme.day;
        bg = theme.bg;
        panel = theme.panel;
        chip = theme.chip;
        track = theme.track;
        text = theme.text;
        sub = theme.sub;
        overlay = theme.overlay;
        accent = theme.accent;
        onAccent = theme.onAccent;
        gradient = theme.mediaBackground();
        gradient.setCornerRadius(24);
    }

    /** Reusing a tinted vector for two colours can recolour earlier draws on Android 9. */
    public static final class Icons {
        private final Context context;
        private final LongSparseArray<Drawable> drawables = new LongSparseArray<>();

        public Icons(Context context) {
            this.context = context;
        }

        public void draw(Canvas canvas, int res, float x, float y, float w, float h, int color) {
            if (res == 0) return;
            long key = ((long) res << 32) | (color & 0xFFFFFFFFL);
            Drawable icon = drawables.get(key);
            if (icon == null) {
                icon = context.getDrawable(res);
                if (icon == null) return;
                icon = icon.mutate();
                icon.setTint(color);
                drawables.put(key, icon);
            }
            icon.setBounds(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h));
            icon.draw(canvas);
        }
    }

    protected abstract int iconId(String name);

    public void icon(String name, float cx, float cy, float size, int color) {
        icons.draw(c, iconId(name), cx - size / 2, cy - size / 2, size, size, color);
    }

    public void highlight(float l, float top, float right, float bottom) {
        gradient.setBounds((int) l, (int) top, (int) right, (int) bottom);
        gradient.draw(c);
    }

    public void panel(float l, float top, float right, float bottom) {
        rect(l, top, right, bottom, 24, panel);
    }

    public void rect(float l, float tp, float rt, float b, float rad, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(color);
        r.set(l, tp, rt, b);
        c.drawRoundRect(r, rad, rad, f);
    }

    public void circle(float cx, float cy, float rad, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(color);
        c.drawCircle(cx, cy, rad, f);
    }

    public void line(float l, float y, float rt, int color) {
        f.setStyle(Paint.Style.FILL);
        f.setColor(color);
        c.drawRect(l, y - 1, rt, y + 1, f);
    }

    public float text(String s, float x, float y, float size, int color, Typeface tf) {
        prep(size, color, tf, Paint.Align.LEFT);
        c.drawText(s, x, y, t);
        return t.measureText(s);
    }

    public void textC(String s, float cx, float y, float size, int color, Typeface tf) {
        prep(size, color, tf, Paint.Align.CENTER);
        c.drawText(s, cx, y, t);
    }

    public void textR(String s, float rx, float y, float size, int color, Typeface tf) {
        prep(size, color, tf, Paint.Align.RIGHT);
        c.drawText(s, rx, y, t);
    }

    /** Text that does not exceed the width (shrunk down to 0.7 and then cut). */
    public float textFit(String s, float x, float y, float size, float maxW, int color, Typeface tf) {
        float sz = size;
        while (sz > size * 0.7f && width(s, sz, tf) > maxW) sz -= 1;
        if (width(s, sz, tf) <= maxW) return text(s, x, y, sz, color, tf);
        return text(shorten(s, maxW), x, y, sz, color, tf);
    }

    private String shorten(String s, float maxW) {
        float available = maxW - t.measureText("…");
        if (available < 0) return "";
        int end = t.breakText(s, true, available, null);
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) end--;
        return s.substring(0, end) + "…";
    }

    /** Text on several lines (wrapped on words); returns the y after the last line. */
    public float wrap(String s, float x, float y, float size, float maxW, float lineH, int color, Typeface tf) {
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

    private void prep(float size, int color, Typeface tf, Paint.Align a) {
        t.setTextSize(size);
        t.setColor(color);
        t.setTypeface(tf);
        t.setTextAlign(a);
    }

    public float width(String s, float size, Typeface tf) {
        t.setTextSize(size);
        t.setTypeface(tf);
        return t.measureText(s);
    }

    /** Visual feedback only. The view owns the gesture and its full hit area. */
    public static void pressed(Canvas c, Paint paint, RectF bounds, float radius, boolean day) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(day ? 0x21000000 : 0x28FFFFFF);
        c.drawRoundRect(bounds, radius, radius, paint);
    }

    public void pressed(RectF hit, float inset, float radius) {
        r.set(hit);
        r.inset(inset, inset);
        pressed(c, f, r, radius, day);
    }

    public void iconButton(String name, float cx, float cy) {
        rect(cx - 34, cy - 34, cx + 34, cy + 34, 16, chip);
        icon(name, cx, cy, 32, text);
    }

    public void button(String s, float l, float top, float w, float h, boolean filled, boolean enabled) {
        int surface = filled ? (enabled ? accent : track) : chip;
        label(s, l, top, w, h, 26, surface, !enabled ? sub : filled ? onAccent : text);
    }

    public void action(String s, float l, float top, float w, float h, boolean enabled, boolean danger) {
        if (enabled && danger) {
            label(s, l, top, w, h, 24, DANGER, 0xFFFFFFFF);
        } else {
            label(s, l, top, w, h, 24, panel, enabled ? text : sub);
        }
    }

    public void label(String s, float l, float top, float w, float h, float size, int surface, int color) {
        rect(l, top, l + w, top + h, 16, surface);
        while (size > 16 && width(s, size, MED) > w - 24) size--;
        if (width(s, size, MED) > w - 24) s = shorten(s, w - 24);
        textC(s, l + w / 2, top + h / 2 + size * 0.35f, size, color, MED);
    }

    public void toggle(float l, float top, boolean on, boolean enabled) {
        c.save();
        c.translate(l + 4, top + 2);
        if (!enabled) c.saveLayerAlpha(-1, -1, 81, 45, 130);
        Ui.drawSwitch(c, theme, f, r, 80, 44, 2, on ? 1 : 0);
        if (!enabled) c.restore();
        c.restore();
    }

    public float settingsGroup(float l, float right, float y, String heading, int rows, float h) {
        textFit(heading, l, y + 22, 19, right - l, sub, MED);
        float top = y + 40;
        rect(l, top, right, top + rows * h, 22, chip);
        for (int i = 1; i < rows; i++) line(l + 28, top + i * h, right - 28, bg);
        return top;
    }

    public void settingsText(float x, float top, float h, String title, String hint, float maxWidth) {
        boolean two = hint != null && !hint.isEmpty();
        textFit(title, x, top + h / 2 + (two ? -4 : 9), 26, maxWidth, text, REG);
        if (two) textFit(hint, x, top + h / 2 + 26, 20, maxWidth, sub, REG);
    }

    public void settingsHeader(String title, String section) {
        panel(20, 20, 1900, 700);
        rect(460, 20, 462, 700, 0, track);
        textFit(title, 56, 86, 34, 380, text, MED);
        textFit(section, 505, 96, 34, 1240, text, MED);
        iconButton("close", 1824, 86);
    }

    public void settingsSection(float top, String icon, String name, String description, boolean selected) {
        if (selected) {
            rect(44, top, 436, top + 86, 20, chip);
            rect(40, top + 22, 44, top + 64, 2, accent);
        }
        rect(64, top + 17, 116, top + 69, 14, selected ? accent : chip);
        icon(icon, 90, top + 43, 30, selected ? onAccent : text);
        textFit(name, 134, top + 39, 25, 282, text, MED);
        textFit(description, 134, top + 66, 18, 282, sub, REG);
    }
}
