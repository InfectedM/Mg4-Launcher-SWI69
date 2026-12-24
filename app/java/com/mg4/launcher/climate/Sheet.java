package com.mg4.launcher.climate;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.ui.Theme;
import com.mg4.launcher.ui.Ui;

/**
 * Full-screen pages of the climate screen with the same look as the launcher settings: header with title and X,
 * upper-case labels, rounded cards with "title + explanation / control on the right" rows, switches and buttons in
 * the theme colours (day/night).
 */
final class Sheet {
    interface OnToggle {
        void changed(boolean on);
    }

    private final Context c;
    private final FrameLayout host;
    private final Theme theme;
    private final int panel, chip, text, sub;
    private FrameLayout root;
    private LinearLayout col, menu;

    Sheet(Context c, FrameLayout host, ClimateView v) {
        this.c = c;
        this.host = host;
        theme = Theme.cockpit(v.isDayTheme());
        panel = theme.panel;
        chip = theme.chip;
        text = theme.text;
        sub = theme.sub;
    }

    boolean isDay() {
        return theme.day;
    }

    private int dp(float v) {
        return Ui.dp(c, v);
    }

    boolean showing() {
        return root != null && root.getParent() != null;
    }

    void close() {
        if (root != null && root.getParent() != null) ((ViewGroup) root.getParent()).removeView(root);
        root = null;
        menu = col = null;
        scroll = null;
    }

    private ScrollView scroll;
    private String openTitle;

    Sheet openSettings(String title) {
        return open(title, null, true);
    }

    Sheet open(String title, String subtitle) {
        return open(title, subtitle, false);
    }

    /** Keep the scroll offset when a choice or a car response rebuilds the same page. */
    private Sheet open(String title, String subtitle, boolean sections) {
        int keepY = showing() && title.equals(openTitle) && scroll != null ? scroll.getScrollY() : 0;
        openTitle = title;
        close();
        root = new FrameLayout(c);
        root.setBackgroundColor(theme.bg);
        root.setClickable(true);
        LinearLayout surface = Ui.row(c);
        surface.setBackground(Ui.round(panel, dp(24)));
        root.addView(surface, Ui.margins(new FrameLayout.LayoutParams(-1, -1), dp(20), dp(20), dp(20), dp(20)));
        if (sections) {
            menu = Ui.column(c);
            menu.setPadding(dp(24), 0, dp(24), dp(20));
            TextView name = tv(L.s(R.string.cl_s_title), 34, text, true);
            name.setGravity(Gravity.CENTER_VERTICAL);
            menu.addView(name, margins(-1, dp(96), dp(12), 0, 0, 0));
            ScrollView rail = new ScrollView(c);
            rail.addView(menu);
            surface.addView(rail, Ui.lp(dp(440), -1));
            View divider = new View(c);
            divider.setBackgroundColor(theme.track);
            surface.addView(divider, Ui.lp(dp(2), -1));
        }
        LinearLayout page = Ui.column(c);
        page.setPadding(dp(42), dp(32), dp(42), dp(16));
        LinearLayout head = Ui.row(c);
        LinearLayout titles = Ui.column(c);
        titles.addView(tv(title, 34, text, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            titles.addView(tv(subtitle, 18, sub, false), margins(-2, -2, 0, dp(4), 0, 0));
        }
        head.addView(titles, Ui.lpWeight(0, -2, 1));
        head.addView(Ui.iconButton(c, theme, R.drawable.ic_close, text, chip, 68, 32, 16,
                L.s(R.string.close), v -> close()));
        page.addView(head);
        ScrollView sv = new ScrollView(c);
        col = Ui.column(c);
        col.setPadding(0, dp(10), 0, dp(24));
        sv.addView(col);
        scroll = sv;
        page.addView(sv, Ui.lpWeight(-1, 0, 1));
        surface.addView(page, Ui.lpWeight(0, -1, 1));
        host.addView(root, new FrameLayout.LayoutParams(-1, -1));
        if (keepY > 0) sv.post(() -> sv.scrollTo(0, keepY));
        return this;
    }

    void section(int icon, String title, String hint, boolean selected, View.OnClickListener click) {
        FrameLayout item = Ui.settingsItem(c, theme, icon, title, hint, selected, false);
        item.setOnClickListener(click);
        menu.addView(item, margins(-1, dp(86), 0, 0, 0, dp(10)));
    }

    LinearLayout card() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(Ui.round(chip, dp(22)));
        l.setClipToOutline(true);
        col.addView(l, margins(-1, -2, 0, dp(14), 0, 0));
        return l;
    }

    /**
     * Row: title + explanation on the left, control on the right; separator below unless it is the last one.
     * Returns the explanation, to update it without rebuilding the page.
     */
    TextView row(LinearLayout card, String title, String subtitle, View right, boolean last) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(108));
        r.setPadding(dp(28), dp(14), dp(28), dp(14));
        if (!last) {
            LayerDrawable ld = new LayerDrawable(new Drawable[]{new ColorDrawable(theme.bg), new ColorDrawable(chip)});
            ld.setLayerInset(1, 0, 0, 0, dp(2));
            r.setBackground(ld);
        }
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(tv(title, 26, text, false));
        TextView st = tv(subtitle == null ? "" : subtitle, 19, sub, false);
        st.setEllipsize(null);
        st.setVisibility(subtitle == null || subtitle.isEmpty() ? View.GONE : View.VISIBLE);
        tx.addView(st, margins(-2, -2, 0, dp(6), 0, 0));
        r.addView(tx, margins(0, -2, 0, 0, dp(20), 0, 1));
        if (right != null) r.addView(right);
        card.addView(r);
        return st;
    }

    /** Several controls side by side on the right of a row. */
    LinearLayout group(View... views) {
        LinearLayout g = new LinearLayout(c);
        g.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < views.length; i++) {
            if (views[i] == null) continue;
            LinearLayout.LayoutParams lp = views[i].getLayoutParams() instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) views[i].getLayoutParams() : new LinearLayout.LayoutParams(-2, dp(60));
            lp.setMargins(g.getChildCount() == 0 ? 0 : dp(10), 0, 0, 0);
            g.addView(views[i], lp);
        }
        return g;
    }

    /** Disabled button (operation in progress). */
    TextView busyButton(String label) {
        TextView b = button(label, null);
        b.setEnabled(false);
        b.setAlpha(0.5f);
        return b;
    }

    /** Highlighted button (main action), inverted colours. */
    TextView primary(String label, View.OnClickListener l) {
        TextView b = button(label, l);
        Ui.choice(b, theme, true, panel);
        return b;
    }

    /** List item: normal text on several lines. */
    void bullet(LinearLayout card, String s, boolean last) {
        TextView t = tv(s, 21, text, false);
        t.setEllipsize(null);
        t.setLineSpacing(0, 1.15f);
        t.setPadding(dp(28), dp(16), dp(28), last ? dp(20) : dp(4));
        card.addView(t);
    }

    /** Free text inside a card (diagnostics). */
    void body(LinearLayout card, String s) {
        TextView t = tv(s, 17, text, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setPadding(dp(28), dp(22), dp(28), dp(22));
        card.addView(t);
    }

    TextView button(String label, View.OnClickListener l) {
        TextView b = tv(label, 20, text, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(26), 0, dp(26), 0);
        b.setSingleLine(true);
        b.setBackground(Ui.pressable(c, panel, 16, theme));
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(60)));
        return b;
    }

    /** Choice buttons use the same selection and press states as the launcher. */
    LinearLayout choices(String[] names, int sel, java.util.function.IntConsumer l) {
        LinearLayout r = new LinearLayout(c);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView b = tv(names[i], 20, text, true);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(22), 0, dp(22), 0);
            b.setSingleLine(true);
            Ui.choice(b, theme, i == sel, panel);
            b.setOnClickListener(v -> {
                if (idx != sel) l.accept(idx);
            });
            r.addView(b, margins(-2, dp(60), i == 0 ? 0 : dp(8), 0, 0, 0));
        }
        return r;
    }

    View toggle(boolean on, OnToggle l) {
        Toggle t = new Toggle(on, l);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(80), dp(44)));
        return t;
    }

    /** Confirmation in the same style: central card with text and two buttons. */
    void confirm(String title, String msg, String cancel, String ok, Runnable onOk) {
        FrameLayout dim = new FrameLayout(c);
        dim.setBackgroundColor(0xB3000000);
        dim.setClickable(true);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.round(chip, dp(26)));
        box.setPadding(dp(36), dp(30), dp(36), dp(28));
        box.addView(tv(title, 28, text, true));
        box.addView(tv(msg, 19, sub, false), margins(-2, -2, 0, dp(14), 0, 0));
        LinearLayout btns = new LinearLayout(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(cancel, v -> host.removeView(dim)));
        TextView okb = button(ok, v -> {
            host.removeView(dim);
            onOk.run();
        });
        Ui.choice(okb, theme, true, panel);
        btns.addView(okb, margins(-2, dp(60), dp(12), 0, 0, 0));
        box.addView(btns, margins(-1, -2, 0, dp(24), 0, 0));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(820), -2, Gravity.CENTER);
        dim.addView(box, lp);
        host.addView(dim, new FrameLayout.LayoutParams(-1, -1));
    }

    // ------------------------------------------------------------------------------------ helpers

    private TextView tv(String s, float size, int color, boolean medium) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        t.setTextColor(color);
        t.setTypeface(medium ? Ui.MEDIUM : Ui.REGULAR);
        t.setIncludeFontPadding(false);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static LinearLayout.LayoutParams margins(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private static LinearLayout.LayoutParams margins(int w, int h, int l, int t, int r, int b, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h, weight);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private final class Toggle extends View {
        private boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Toggle(boolean on, OnToggle l) {
            super(c);
            this.on = on;
            setClickable(true);
            setOnClickListener(v -> {
                this.on = !this.on;
                invalidate();
                l.changed(this.on);
            });
        }

        @Override
        protected void onDraw(Canvas cv) {
            Ui.drawSwitch(this, cv, theme, p, r, on ? 1 : 0);
        }
    }
}
