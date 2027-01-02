package com.mg4.launcher.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small view builders: the whole interface is created in code. */
public final class Ui {
    private Ui() {}

    public static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    public static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    public static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    /** 0.4.2: "360°" label of the camera icons. */
    public static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    /** Size of touchable controls: 1 Normal, 1.15 Large, 1.3 Very large. */
    public static float K = 1f;

    /** Size of a touchable control (dp × K). */
    public static int tp(Context c, float v) {
        return dp(c, v * K);
    }

    /** Text written on a touchable control (sp × K). */
    public static float ts(float sp) {
        return sp * K;
    }

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    /** Background with press effect (ripple) inside a rounded shape. */
    public static Drawable pressable(Context c, int color, float radiusDp, Theme t) {
        return pressable(c, color, radiusDp, t, Color.TRANSPARENT);
    }

    static Drawable pressable(Context c, int color, float radiusDp, Theme t, int border) {
        int r = dp(c, radiusDp);
        boolean lightSurface = color != Theme.DANGER && (color == t.accent ? !t.day : t.day);
        GradientDrawable face = Color.alpha(color) == 0 ? null : round(color, r);
        if (face != null && border != Color.TRANSPARENT) face.setStroke(dp(c, 2), border);
        return ripple(face, r, lightSurface);
    }

    private static Drawable ripple(Drawable face, int radiusPx, boolean lightSurface) {
        return new RippleDrawable(ColorStateList.valueOf(lightSurface ? 0x22000000 : 0x33FFFFFF), face, round(Color.WHITE, radiusPx));
    }

    /** Frosted glass for the controls on the media panel: lets its colours through, lighter at the top. */
    static GradientDrawable glass(Context c, Theme t, float radiusPx) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{t.glassTop, t.glassBottom});
        g.setCornerRadius(radiusPx);
        if (t.glassEdge != 0) g.setStroke(dp(c, 1), t.glassEdge);
        return g;
    }

    static Drawable glassButton(Context c, float radiusDp, Theme t) {
        int r = dp(c, radiusDp);
        return ripple(glass(c, t, r), r, t.day);
    }

    /** A selected option has the same contrast and press feedback as a primary action. */
    public static void choice(TextView button, Theme t, boolean selected, int idleColor) {
        button.setSelected(selected);
        button.setTextColor(selected ? t.onAccent : t.text);
        button.setBackground(pressable(button.getContext(), selected ? t.accent : idleColor, 16 * K, t));
    }

    /** Settings and reorder lists share the track and thumb, including intermediate animation positions. */
    public static void drawSwitch(View view, Canvas canvas, Theme t, Paint paint, RectF bounds, float pos) {
        drawSwitch(canvas, t, paint, bounds, view.getWidth(), view.getHeight(), dp(view.getContext(), 2), pos);
    }

    static void drawSwitch(Canvas canvas, Theme t, Paint paint, RectF bounds, float w, float h,
                           float outline, float pos) {
        float pad = h * 4f / 44f;
        boolean on = pos >= 0.5f;
        float stroke = on ? 0 : outline;
        bounds.set(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(on ? t.accent : t.chip);
        canvas.drawRoundRect(bounds, h / 2, h / 2, paint);
        if (!on) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(t.sub);
            canvas.drawRoundRect(bounds, h / 2, h / 2, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(on ? t.onAccent : t.sub);
        canvas.drawCircle(h / 2 + pos * (w - h), h / 2, h / 2 - pad, paint);
    }

    public static TextView text(Context c, String s, float sizeSp, int color, Typeface tf) {
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(color);
        tv.setTypeface(tf);
        tv.setIncludeFontPadding(false);
        return tv;
    }

    public static TextView oneLine(TextView tv) {
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    public static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView iv = new ImageView(c);
        iv.setImageResource(res);
        iv.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return iv;
    }

    /** Round or rounded icon button, touch area ≥ 56 px. */
    public static FrameLayout iconButton(Context c, Theme t, int res, int iconColor, int bgColor, int sizeDp, int iconDp,
                                         float radiusDp, String description, View.OnClickListener click) {
        sizeDp = Math.round(sizeDp * K);
        iconDp = Math.round(iconDp * K);
        radiusDp = radiusDp * K;
        FrameLayout f = new FrameLayout(c);
        f.setBackground(pressable(c, bgColor, radiusDp, t));
        f.setContentDescription(description);
        ImageView iv = icon(c, res, iconColor, iconDp);
        f.addView(iv, new FrameLayout.LayoutParams(dp(c, iconDp), dp(c, iconDp), Gravity.CENTER));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        f.setClickable(true);
        f.setOnClickListener(click);
        return f;
    }

    /** Section link shared by the launcher and the full-screen climate settings. */
    public static FrameLayout settingsItem(Context c, Theme t, int icon, String name, String description,
                                           boolean selected, boolean right) {
        FrameLayout item = new FrameLayout(c);
        item.setBackground(pressable(c, selected ? t.chip : Color.TRANSPARENT, 20, t));
        item.setContentDescription(name);
        item.setSelected(selected);
        if (selected) {
            View bar = new View(c);
            bar.setBackground(round(t.accent, dp(c, 3)));
            item.addView(bar, new FrameLayout.LayoutParams(dp(c, 5), dp(c, 44),
                    Gravity.CENTER_VERTICAL | (right ? Gravity.RIGHT : Gravity.LEFT)));
        }
        LinearLayout row = row(c);
        row.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        FrameLayout box = new FrameLayout(c);
        box.setBackground(round(selected ? t.accent : t.chip, dp(c, 16)));
        box.addView(icon(c, icon, selected ? t.onAccent : t.text, 28),
                new FrameLayout.LayoutParams(dp(c, 28), dp(c, 28), Gravity.CENTER));
        row.addView(box, lp(dp(c, 52), dp(c, 52)));
        LinearLayout labels = column(c);
        labels.addView(oneLine(text(c, name, 23, t.text, selected ? MEDIUM : REGULAR)));
        labels.addView(oneLine(text(c, description, 15, t.sub, REGULAR)), margins(lp(-2, -2), 0, dp(c, 4), 0, 0));
        row.addView(labels, margins(lpWeight(0, -2, 1), dp(c, 18), 0, 0, 0));
        item.addView(row, new FrameLayout.LayoutParams(-1, -1));
        return item;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lpWeight(int w, int h, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.weight = weight;
        return p;
    }

    public static <T extends ViewGroup.MarginLayoutParams> T margins(T p, int l, int t, int r, int b) {
        p.setMargins(l, t, r, b);
        return p;
    }

    public static View spacer(Context c) {
        View v = new View(c);
        v.setLayoutParams(lpWeight(0, 1, 1f));
        return v;
    }

    public static View divider(Context c, int color, int heightDp) {
        View v = new View(c);
        v.setBackgroundColor(color);
        v.setLayoutParams(margins(new LinearLayout.LayoutParams(dp(c, 1), dp(c, heightDp)), dp(c, 6), 0, dp(c, 6), 0));
        return v;
    }
}
