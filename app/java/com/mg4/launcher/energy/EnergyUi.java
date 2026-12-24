package com.mg4.launcher.energy;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;

import com.mg4.launcher.R;
import com.mg4.launcher.ui.CockpitCanvas;
import com.mg4.launcher.ui.Theme;

/** Energy-specific indicators and icons. */
final class EnergyUi extends CockpitCanvas {
    final int battery, warm, warmBg;

    EnergyUi(Context context, Theme theme) {
        super(context, theme);
        battery = theme.battery;
        warm = theme.heat;
        warmBg = theme.warnBg;
    }

    void chip(String s, float l, float top, float w, float h, boolean selected, boolean enabled) {
        label(s, l, top, w, h, 24, selected ? (enabled ? accent : track) : chip,
                !enabled ? sub : selected ? onAccent : text);
    }

    void limitLabel(int limit, float x, float y, boolean enabled) {
        label(limit + " %", x, y, 122, 46, 26, enabled ? accent : chip, enabled ? onAccent : sub);
    }

    /** The thumb marks the limit. The coloured track shows the actual charge. */
    void slider(float l, float tp, float rt, int min, int max, float value, int mark, boolean enabled) {
        float h = 16;
        rect(l, tp, rt, tp + h, h / 2, track);
        if (!Float.isNaN(value) && value > min) {
            float xv = l + (rt - l) * (Math.min(value, max) - min) / (max - min);
            rect(l, tp, xv, tp + h, h / 2, battery);
        }
        if (mark >= min && mark <= max) {
            float xm = l + (rt - l) * (mark - min) / (float) (max - min);
            circle(xm, tp + h / 2, 26, panel);
            circle(xm, tp + h / 2, 22, enabled ? accent : sub);
            circle(xm, tp + h / 2, 11, panel);
        }
        for (int v = min; v <= max; v += 10) {
            float x = l + (rt - l) * (v - min) / (float) (max - min);
            textC(String.valueOf(v), x, tp + h + 40, 22, sub, REG);
        }
    }

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    void bitmap(Bitmap b, float l, float tp, float w, float h) {
        if (b == null || b.isRecycled()) return;
        r.set(l, tp, l + w, tp + h);
        c.drawBitmap(b, null, r, bitmapPaint);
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

    void icon(String name, float cx, float cy, int color) {
        icon(name, cx, cy, 48, color);
    }

    @Override
    protected int iconId(String name) {
        switch (name) {
            case "bolt": return R.drawable.ic_bolt;
            case "clock": return R.drawable.energy_clock;
            case "chart": return R.drawable.energy_chart;
            case "plug": return R.drawable.ic_plug;
            case "gear": return R.drawable.ic_gear;
            case "heat": return R.drawable.ic_battery_heat;
            case "close": return R.drawable.ic_close;
            case "check": return R.drawable.ic_check;
            case "swap": return R.drawable.energy_swap;
            case "bars": return R.drawable.energy_bars;
            default: return 0;
        }
    }
}
