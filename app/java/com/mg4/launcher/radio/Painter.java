package com.mg4.launcher.radio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Path;

import com.mg4.launcher.R;
import com.mg4.launcher.ui.CockpitCanvas;
import com.mg4.launcher.ui.Theme;

/** Radio-specific artwork and icons. */
final class Painter extends CockpitCanvas {
    final int warm;
    private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();

    Painter(Context context, boolean day) {
        super(context, Theme.cockpit(day));
        warm = Theme.cockpit(day).warn;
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

    @Override
    protected int iconId(String name) {
        switch (name) {
            case "radio": return R.drawable.ic_radio;
            case "radiooff": return R.drawable.radio_radio_off;
            case "star": return R.drawable.radio_star;
            case "starf": return R.drawable.radio_star_fill;
            case "prev": return R.drawable.ic_prev;
            case "next": return R.drawable.ic_next;
            case "play": return R.drawable.ic_play;
            case "pause": return R.drawable.ic_pause;
            case "refresh": return R.drawable.radio_refresh;
            case "grid": return R.drawable.radio_grid;
            case "swap": return R.drawable.radio_swap;
            case "note": return R.drawable.radio_note;
            case "news": return R.drawable.radio_news;
            case "ball": return R.drawable.radio_ball;
            case "talk": return R.drawable.radio_talk;
            case "road": return R.drawable.radio_road;
            case "gear": return R.drawable.ic_gear;
            case "close": return R.drawable.ic_close;
            case "check": return R.drawable.ic_check;
            case "info": return R.drawable.ic_info;
            case "eq": return R.drawable.radio_eq;
            default: return 0;
        }
    }
}
