package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Full-screen confirmation in the launcher's style: title, explanation, "Cancel" and the main button. */
public final class Confirm {
    private Confirm() {}

    public static View show(FrameLayout root, Theme t, String title, String msg, String cancel, String ok, Runnable onOk) {
        return show(root, t, title, msg, cancel, ok, onOk, null);
    }

    /** 0.4.2: like show, with an action on the secondary button too (e.g. OK of a remote notice). */
    public static View show(FrameLayout root, Theme t, String title, String msg, String cancel, String ok, Runnable onOk, Runnable onCancel) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 30, t.text, Ui.MEDIUM));
        TextView m = Ui.text(c, msg, 20, t.sub, Ui.REGULAR);
        m.setLineSpacing(0, 1.15f);
        card.addView(m, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 16), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, v -> {
            if (!dismiss(dim)) return;
            if (onCancel != null) onCancel.run();
        }), Ui.lp(-2, Ui.tp(c, 60)));
        btns.addView(button(c, t, ok, true, v -> {
            if (!dismiss(dim)) return;
            onOk.run();
        }), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 12), 0, 0, 0));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 28), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 980), -2, Gravity.CENTER));
        open(root, dim);
        return dim;
    }

    public interface OnText {
        void text(String value);
    }

    /** Text field (0.9.6: logo country code). The keyboard is the system one. */
    public static void input(FrameLayout root, Theme t, String title, String msg, String initial, String hint,
                             String cancel, String ok, OnText onOk) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 30, t.text, Ui.MEDIUM));
        TextView m = Ui.text(c, msg, 20, t.sub, Ui.REGULAR);
        m.setLineSpacing(0, 1.15f);
        card.addView(m, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 16), 0, 0));
        android.widget.EditText e = new android.widget.EditText(c);
        e.setSingleLine(true);
        e.setText(initial == null ? "" : initial);
        e.setHint(hint);
        e.setTextSize(26);
        e.setTextColor(t.text);
        e.setHintTextColor(t.sub);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setPadding(Ui.dp(c, 20), Ui.dp(c, 12), Ui.dp(c, 20), Ui.dp(c, 12));
        e.setBackground(Ui.round(t.chip, Ui.dp(c, 16)));
        e.setSelection(e.getText().length());
        card.addView(e, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 22), 0, 0));
        Runnable close = () -> {
            try {
                ((android.view.inputmethod.InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(e.getWindowToken(), 0);
            } catch (Throwable ignored) {
            }
            if (!dismiss(dim)) return;
        };
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, v -> close.run()), Ui.lp(-2, Ui.tp(c, 60)));
        btns.addView(button(c, t, ok, true, v -> {
            if (((Scrim) dim).closing) return;   // fork: double tap — the text is delivered only once
            close.run();
            onOk.text(e.getText().toString());
        }), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 12), 0, 0, 0));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 28), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 980), -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP));
        ((FrameLayout.LayoutParams) card.getLayoutParams()).topMargin = Ui.dp(c, 60);
        open(root, dim);
        e.requestFocus();
        e.postDelayed(() -> {
            try {
                ((android.view.inputmethod.InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE))
                        .showSoftInput(e, 0);
            } catch (Throwable ignored) {
            }
        }, 200);
    }

    public interface OnPick {
        void picked(int index);
    }

    /**
     * Choice among a few values (e.g. charge limit, current): title, explanation, one button per value
     * (the current one highlighted) and "Cancel". Tapping a value closes and applies it.
     */
    public static View pick(FrameLayout root, Theme t, String title, String msg, String[] options, int selected, String cancel, OnPick onPick) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        dim.setOnClickListener(v -> dismiss(dim));
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 30, t.text, Ui.MEDIUM));
        if (msg != null && !msg.isEmpty()) {
            TextView m = Ui.text(c, msg, 20, t.sub, Ui.REGULAR);
            m.setLineSpacing(0, 1.15f);
            card.addView(m, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 16), 0, 0));
        }
        LinearLayout opts = Ui.row(c);
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            boolean on = i == selected;
            TextView b = Ui.text(c, options[i], Ui.ts(24), on ? t.panel : t.text, Ui.MEDIUM);
            b.setGravity(Gravity.CENTER);
            b.setBackground(on ? Ui.round(t.text, Ui.tp(c, 18)) : Ui.pressable(c, t.chip, 18 * Ui.K, t));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (!dismiss(dim)) return;
                if (idx != selected) onPick.picked(idx);
            });
            opts.addView(b, Ui.margins(Ui.lpWeight(0, Ui.tp(c, 84), 1), i == 0 ? 0 : Ui.dp(c, 12), 0, 0, 0));
        }
        card.addView(opts, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 26), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, v -> dismiss(dim)), Ui.lp(-2, Ui.tp(c, 60)));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 24), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 1080), -2, Gravity.CENTER));
        open(root, dim);
        return dim;
    }

    /** 0.4.2: choice from a long list (e.g. the app for the top-right button): scrolling rows. */
    public static void list(FrameLayout root, Theme t, String title, String[] options, String cancel, OnPick onPick) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        dim.setOnClickListener(v -> dismiss(dim));
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 30), Ui.dp(c, 40), Ui.dp(c, 24));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 28, t.text, Ui.MEDIUM));
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        LinearLayout items = Ui.column(c);
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView b = Ui.oneLine(Ui.text(c, options[i], Ui.ts(22), t.text, Ui.MEDIUM));
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(Ui.dp(c, 22), 0, Ui.dp(c, 22), 0);
            b.setBackground(Ui.pressable(c, t.chip, 16 * Ui.K, t));
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (!dismiss(dim)) return;
                onPick.picked(idx);
            });
            items.addView(b, Ui.margins(new LinearLayout.LayoutParams(-1, Ui.tp(c, 64)), 0, i == 0 ? 0 : Ui.dp(c, 8), 0, 0));
        }
        sv.addView(items);
        card.addView(sv, Ui.margins(new LinearLayout.LayoutParams(-1, Math.min(Ui.dp(c, 400), options.length * (Ui.tp(c, 64) + Ui.dp(c, 8)))), 0, Ui.dp(c, 18), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, v -> dismiss(dim)), Ui.lp(-2, Ui.tp(c, 60)));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 16), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 820), -2, Gravity.CENTER));
        open(root, dim);
    }

    public interface OnTime {
        void set(int hour, int minute);
    }

    /** 0.4.2 (point 7d): picking a time with − / + buttons for hours (1 h) and minutes (5 min). */
    public static View time(FrameLayout root, Theme t, String title, int hour, int minute, String cancel, String ok, OnTime onSet) {
        Context c = root.getContext();
        final int[] v = {Math.max(0, Math.min(23, hour)), Math.max(0, Math.min(59, minute)) / 5 * 5};
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        dim.setOnClickListener(x -> dismiss(dim));
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 30), Ui.dp(c, 40), Ui.dp(c, 24));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 28, t.text, Ui.MEDIUM));
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER);
        TextView[] tv = new TextView[2];
        for (int k = 0; k < 2; k++) {
            final int part = k;
            LinearLayout col = Ui.column(c);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView plus = Ui.text(c, "+", Ui.ts(34), t.text, Ui.MEDIUM);
            TextView minus = Ui.text(c, "−", Ui.ts(34), t.text, Ui.MEDIUM);
            tv[k] = Ui.text(c, "", Ui.ts(56), t.text, Ui.REGULAR);
            tv[k].setGravity(Gravity.CENTER);
            for (TextView b : new TextView[]{plus, minus}) {
                b.setGravity(Gravity.CENTER);
                b.setBackground(Ui.pressable(c, t.chip, 18 * Ui.K, t));
                b.setClickable(true);
            }
            View.OnClickListener step = x -> {
                int d = x == plus ? 1 : -1;
                if (part == 0) v[0] = (v[0] + d + 24) % 24;
                else v[1] = (v[1] + 5 * d + 60) % 60;
                tv[0].setText(String.format(java.util.Locale.ROOT, "%02d", v[0]));
                tv[1].setText(String.format(java.util.Locale.ROOT, "%02d", v[1]));
            };
            plus.setOnClickListener(step);
            minus.setOnClickListener(step);
            col.addView(plus, Ui.lp(Ui.tp(c, 120), Ui.tp(c, 64)));
            col.addView(tv[k], Ui.lp(Ui.tp(c, 120), Ui.tp(c, 90)));
            col.addView(minus, Ui.lp(Ui.tp(c, 120), Ui.tp(c, 64)));
            row.addView(col);
            if (k == 0) row.addView(Ui.text(c, ":", Ui.ts(56), t.text, Ui.REGULAR), Ui.margins(Ui.lp(-2, -2), Ui.dp(c, 18), 0, Ui.dp(c, 18), 0));
        }
        tv[0].setText(String.format(java.util.Locale.ROOT, "%02d", v[0]));
        tv[1].setText(String.format(java.util.Locale.ROOT, "%02d", v[1]));
        card.addView(row, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 20), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, x -> dismiss(dim)), Ui.lp(-2, Ui.tp(c, 60)));
        btns.addView(button(c, t, ok, true, x -> {
            if (!dismiss(dim)) return;
            onSet.set(v[0], v[1]);
        }), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 14), 0, 0, 0));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 20), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 640), -2, Gravity.CENTER));
        open(root, dim);
        return dim;
    }

    public interface OnMulti {
        /** Chosen indices; empty = first item ("Automatic"). */
        void chosen(java.util.List<Integer> indices);
    }

    /**
     * Multiple choice on a grid (e.g. radio logo countries). Item 0 is exclusive ("Automatic"): choosing it
     * deselects the others and vice versa. "Cancel" and "OK".
     */
    public static void multi(FrameLayout root, Theme t, String title, String msg, String[] options, boolean[] checked,
                             String cancel, String ok, OnMulti onOk) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 30, t.text, Ui.MEDIUM));
        if (msg != null && !msg.isEmpty()) {
            TextView m = Ui.text(c, msg, 18, t.sub, Ui.REGULAR);
            m.setLineSpacing(0, 1.15f);
            card.addView(m, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        }
        boolean[] on = checked.clone();
        TextView[] chips = new TextView[options.length];
        Runnable paint = () -> {
            for (int i = 0; i < chips.length; i++) {
                chips[i].setTextColor(on[i] ? t.panel : t.text);
                chips[i].setBackground(on[i] ? Ui.round(t.text, Ui.tp(c, 14)) : Ui.pressable(c, t.chip, 14 * Ui.K, t));
            }
        };
        LinearLayout grid = Ui.column(c);
        int cols = 5;
        LinearLayout row = null;
        for (int i = 0; i < options.length; i++) {
            if (i % cols == 0) {
                row = Ui.row(c);
                grid.addView(row, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, i == 0 ? 0 : Ui.dp(c, 10), 0, 0));
            }
            final int idx = i;
            TextView b = Ui.oneLine(Ui.text(c, options[i], Ui.ts(18), t.text, Ui.MEDIUM));
            b.setGravity(Gravity.CENTER);
            b.setPadding(Ui.dp(c, 8), 0, Ui.dp(c, 8), 0);
            b.setClickable(true);
            b.setOnClickListener(v -> {
                on[idx] = !on[idx];
                if (idx == 0 && on[0]) for (int k = 1; k < on.length; k++) on[k] = false;
                if (idx != 0 && on[idx]) on[0] = false;
                boolean any = false;
                for (boolean x : on) any |= x;
                if (!any) on[0] = true;
                paint.run();
            });
            chips[i] = b;
            row.addView(b, Ui.margins(Ui.lpWeight(0, Ui.tp(c, 60), 1), i % cols == 0 ? 0 : Ui.dp(c, 10), 0, 0, 0));
        }
        int rest = (cols - options.length % cols) % cols;
        for (int k = 0; k < rest && row != null; k++) row.addView(new View(c), Ui.margins(Ui.lpWeight(0, 1, 1), Ui.dp(c, 10), 0, 0, 0));
        paint.run();
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(grid);
        card.addView(sv, Ui.margins(new LinearLayout.LayoutParams(-1, Ui.dp(c, 420)), 0, Ui.dp(c, 22), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, v -> dismiss(dim)), Ui.lp(-2, Ui.tp(c, 60)));
        btns.addView(button(c, t, ok, true, v -> {
            if (!dismiss(dim)) return;
            java.util.List<Integer> out = new java.util.ArrayList<>();
            for (int i = 1; i < on.length; i++) if (on[i]) out.add(i);
            onOk.chosen(out);
        }), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 12), 0, 0, 0));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 24), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 1180), -2, Gravity.CENTER));
        open(root, dim);
    }

    /**
     * 0.4.3: simple multiple choice (at most {@code max} items, in the order they are tapped), in 3 columns.
     * onOk receives the chosen indices in the order of choice.
     */
    public static void pickMany(FrameLayout root, Theme t, String title, String msg, String[] options, java.util.List<Integer> preset,
                                int max, String cancel, String ok, OnMulti onOk) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 40), Ui.dp(c, 34), Ui.dp(c, 40), Ui.dp(c, 30));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 30, t.text, Ui.MEDIUM));
        TextView m = Ui.text(c, msg == null ? "" : msg, 18, t.sub, Ui.REGULAR);
        m.setLineSpacing(0, 1.15f);
        card.addView(m, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        java.util.List<Integer> on = new java.util.ArrayList<>(preset);
        TextView[] chips = new TextView[options.length];
        Runnable paint = () -> {
            for (int i = 0; i < chips.length; i++) {
                boolean sel = on.contains(i);
                chips[i].setTextColor(sel ? t.panel : t.text);
                chips[i].setBackground(sel ? Ui.round(t.text, Ui.tp(c, 14)) : Ui.pressable(c, t.chip, 14 * Ui.K, t));
            }
        };
        LinearLayout grid = Ui.column(c);
        int cols = 3;
        LinearLayout row = null;
        for (int i = 0; i < options.length; i++) {
            if (i % cols == 0) {
                row = Ui.row(c);
                grid.addView(row, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, i == 0 ? 0 : Ui.dp(c, 10), 0, 0));
            }
            final Integer idx = i;
            TextView b = Ui.oneLine(Ui.text(c, options[i], Ui.ts(18), t.text, Ui.MEDIUM));
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(Ui.dp(c, 18), 0, Ui.dp(c, 12), 0);
            b.setClickable(true);
            b.setOnClickListener(v -> {
                if (on.contains(idx)) on.remove(idx);
                else if (on.size() < max) on.add(idx);
                paint.run();
            });
            chips[i] = b;
            row.addView(b, Ui.margins(Ui.lpWeight(0, Ui.tp(c, 60), 1), i % cols == 0 ? 0 : Ui.dp(c, 10), 0, 0, 0));
        }
        int rest = (cols - options.length % cols) % cols;
        for (int k = 0; k < rest && row != null; k++) row.addView(new View(c), Ui.margins(Ui.lpWeight(0, 1, 1), Ui.dp(c, 10), 0, 0, 0));
        paint.run();
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(grid);
        card.addView(sv, Ui.margins(new LinearLayout.LayoutParams(-1, listMaxHeight(c, true, 420)), 0, Ui.dp(c, 22), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, cancel, false, v -> dismiss(dim)), Ui.lp(-2, Ui.tp(c, 60)));
        btns.addView(button(c, t, ok, true, v -> {
            if (!dismiss(dim)) return;
            onOk.chosen(new java.util.ArrayList<>(on));
        }), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 12), 0, 0, 0));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 24), 0, 0));
        dim.addView(card, new FrameLayout.LayoutParams(Ui.dp(c, 1180), -2, Gravity.CENTER));
        open(root, dim);
    }

    /** Maximum height of a list in the popup, so the buttons always stay on screen. */
    private static int listMaxHeight(Context c, boolean hasMsg, int wantDp) {
        int screen = c.getResources().getDisplayMetrics().heightPixels;
        int fixed = Ui.dp(c, 34 + 30 + 40 + 22 + 24 + 40) + Ui.tp(c, 60) + (hasMsg ? Ui.dp(c, 70) : 0);
        return Math.max(Ui.dp(c, 140), Math.min(Ui.dp(c, wantDp), screen - fixed));
    }

    /** Notice with a bulleted list and a single button ("What's new" popup). */
    public static void notice(FrameLayout root, Theme t, String title, String subtitle, String[] items, String ok, Runnable onClose) {
        Context c = root.getContext();
        FrameLayout dim = new Scrim(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 44), Ui.dp(c, 36), Ui.dp(c, 44), Ui.dp(c, 30));
        card.setClickable(true);
        card.addView(Ui.text(c, title, 32, t.text, Ui.MEDIUM));
        if (subtitle != null && !subtitle.isEmpty()) {
            card.addView(Ui.text(c, subtitle, 18, t.sub, Ui.REGULAR), Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, Ui.dp(c, 8), 0, 0));
        }
        LinearLayout list = Ui.column(c);
        for (String it : items) {
            LinearLayout r = Ui.row(c);
            r.setGravity(Gravity.TOP);
            View dot = new View(c);
            dot.setBackground(Ui.round(t.text, Ui.dp(c, 4)));
            r.addView(dot, Ui.margins(new LinearLayout.LayoutParams(Ui.dp(c, 8), Ui.dp(c, 8)), 0, Ui.dp(c, 10), Ui.dp(c, 16), 0));
            TextView tv = Ui.text(c, it, 20, t.text, Ui.REGULAR);
            tv.setLineSpacing(0, 1.1f);
            r.addView(tv, Ui.lpWeight(0, -2, 1));
            list.addView(r, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        }
        android.widget.ScrollView sv = new android.widget.ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(list);
        card.addView(sv, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 12), 0, 0));
        LinearLayout btns = Ui.row(c);
        btns.setGravity(Gravity.END);
        btns.addView(button(c, t, ok, true, v -> {
            if (!dismiss(dim)) return;
            if (onClose != null) onClose.run();
        }), Ui.lp(-2, Ui.tp(c, 60)));
        card.addView(btns, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 26), 0, 0));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(c, 1000), -2, Gravity.CENTER);
        lp.topMargin = Ui.dp(c, 30);
        lp.bottomMargin = Ui.dp(c, 30);
        dim.addView(card, lp);
        open(root, dim);
    }

    private static TextView button(Context c, Theme t, String text, boolean primary, View.OnClickListener l) {
        TextView b = Ui.text(c, text, Ui.ts(20), primary ? t.panel : t.text, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.tp(c, 28), 0, Ui.tp(c, 28), 0);
        b.setBackground(Ui.pressable(c, primary ? t.text : t.chip, 16 * Ui.K, t));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }

    // ---- fork: transitions (150 ms in, 120 ms out) ---------------------------------------------------------------

    /**
     * Dark backdrop of the dialogs. Once it starts closing it intercepts all touches: during the exit animation no
     * button receives a second tap (without this a double tap would repeat car commands, e.g. charging or V2L).
     */
    static final class Scrim extends FrameLayout {
        boolean closing;

        Scrim(Context c) {
            super(c);
        }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            return closing || super.onInterceptTouchEvent(e);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            return closing || super.onTouchEvent(e);
        }
    }

    /** Shows the dialog with a smooth entrance; removes at once any still exiting (never two backdrops together). */
    private static void open(FrameLayout root, FrameLayout dim) {
        boolean swap = false;
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View v = root.getChildAt(i);
            if (v instanceof Scrim && ((Scrim) v).closing) {
                root.removeViewAt(i);
                swap = true;
            }
        }
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        // dialog replacing one that is closing: the backdrop is opaque right away (no flicker), only the card animates in
        animate(dim, true, null, swap);
    }

    /**
     * Closes with a smooth exit. Returns false if it was already closing (the action must not run again). The view is removed
     * from the parent captured now: if it has meanwhile already been removed (Home key), it does nothing.
     */
    static boolean dismiss(View view) {
        if (!(view instanceof Scrim)) {
            ViewGroup p = (ViewGroup) view.getParent();
            if (p != null) p.removeView(view);
            return true;
        }
        Scrim dim = (Scrim) view;
        if (dim.closing) return false;
        dim.closing = true;
        ViewGroup p = (ViewGroup) dim.getParent();
        if (p == null) return true;
        animate(dim, false, () -> {
            if (dim.getParent() == p) p.removeView(dim);
        }, false);
        return true;
    }

    /** Animates only the backdrop (color alpha, no full-screen layer) and the card (with a layer only its own size). */
    private static void animate(FrameLayout dim, boolean in, Runnable end, boolean keepBg) {
        View card = dim.getChildCount() > 0 ? dim.getChildAt(0) : null;
        android.graphics.drawable.Drawable bg = dim.getBackground();
        float shift = Ui.dp(dim.getContext(), 12);
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(in ? 0f : 1f, in ? 1f : 0f);
        a.setDuration(in ? 150 : 120);
        a.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
        if (card != null) card.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        if (in) {   // initial values applied up front: the first frame does not flash opaque
            if (bg != null && !keepBg) bg.setAlpha(0);
            if (card != null) {
                card.setAlpha(0f);
                card.setTranslationY(shift);
            }
        }
        a.addUpdateListener(x -> {
            float f = (float) x.getAnimatedValue();
            if (bg != null && !(in && keepBg)) bg.setAlpha(Math.round(255 * f));
            if (card != null) {
                card.setAlpha(f);
                if (in) card.setTranslationY((1f - f) * shift);
            }
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator an) {
                if (card != null) card.setLayerType(View.LAYER_TYPE_NONE, null);
                if (end != null) end.run();
            }
        });
        a.start();
    }
}
