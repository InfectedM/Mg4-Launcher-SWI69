package com.mg4.launcher.climate;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.ui.Prefs;
import com.mg4.launcher.ui.Theme;
import com.mg4.launcher.ui.Ui;

import java.util.function.BooleanSupplier;

/** Compact controls over a projection. Only a live reading from this panel's client enables a command. */
final class QuickClimateBar extends LinearLayout {
    private final Theme theme;
    private final float scale;
    private final Runnable touch, close;
    private final HvacClient client;
    private final Commands commands;
    private final TextView temperature, fan, cooler, warmer, slower, faster, ac;

    QuickClimateBar(Context context, int width, Runnable touch, Runnable close, BooleanSupplier allowed) {
        super(context);
        this.touch = touch;
        this.close = close;
        scale = width / 1170f;
        Prefs prefs = new Prefs(context);
        L.init(context, prefs.language());
        theme = Theme.resolve(context, prefs);
        client = new HvacClient(context);
        commands = new Commands(context, client,
                message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show(), null);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(px(18), px(18), px(18), px(18));
        setBackground(Ui.round(theme.panel, px(34)));
        setElevation(px(8));

        OnClickListener act = v -> {
            if (allowed.getAsBoolean()) commands.command((String) v.getTag());
            else close.run();
        };
        cooler = key("−", "temp-", R.string.temp_down, theme.day ? 0xFF155DAD : 0xFF91CEFF, 0, act);
        temperature = reading(R.string.cl_v_temperature);
        warmer = key("+", "temp+", R.string.temp_up, theme.heat, 0, act);
        slower = key("−", "fan-", R.string.fan_down, theme.text, 16, act);
        fan = reading(R.string.cl_v_fan);
        faster = key("+", "fan+", R.string.fan_up, theme.text, 0, act);
        ac = key("A/C", "ac", R.string.cl_t_ac, theme.text, 16, act);
        ac.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(37));
        key("×", "close", R.string.close, theme.text, 16, v -> close.run());
        update(new HvacClient.State());
    }

    private int px(int units) {
        return Math.round(scale * units);
    }

    private TextView text(String value, int size, int color) {
        TextView v = Ui.oneLine(Ui.text(getContext(), value, 16, color, Ui.MEDIUM));
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private TextView key(String label, String id, int description, int color, int gap, OnClickListener click) {
        TextView v = text(label, 61, color);
        v.setTag(id);
        v.setContentDescription(L.s(description));
        v.setBackground(face(theme.chip));
        v.setOnClickListener(click);
        LayoutParams lp = new LayoutParams(px(120), LayoutParams.MATCH_PARENT);
        lp.leftMargin = px(gap);
        addView(v, lp);
        return v;
    }

    private android.graphics.drawable.Drawable face(int color) {
        return Ui.pressable(getContext(), color, px(24) / getResources().getDisplayMetrics().density, theme);
    }

    private TextView reading(int label) {
        LinearLayout group = Ui.column(getContext());
        group.setGravity(Gravity.CENTER);
        LinearLayout line = Ui.row(getContext());
        if (label == R.string.cl_v_fan) {
            line.addView(Ui.icon(getContext(), R.drawable.ic_fan, theme.accent, 36),
                    Ui.margins(new LayoutParams(px(36), px(36)), 0, 0, px(9), 0));
        }
        TextView value = text("–", 54, theme.text);
        line.addView(value, Ui.lp(-2, -2));
        group.addView(line, Ui.lp(-2, -2));
        TextView caption = text(L.s(label), 23, theme.sub);
        caption.setAutoSizeTextTypeUniformWithConfiguration(px(16), px(23), 1, TypedValue.COMPLEX_UNIT_PX);
        group.addView(caption, Ui.lp(-1, px(32)));
        addView(group, Ui.lpWeight(0, -1, 1));
        return value;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
            // NOT_TOUCH_MODAL lets the projection handle the same tap normally.
            post(close);
            return true;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN || event.getActionMasked() == MotionEvent.ACTION_UP) {
            touch.run();
        }
        return super.dispatchTouchEvent(event);
    }

    void start() {
        client.start(this::update);
    }

    void stop() {
        client.stop();
    }

    private static void enable(View button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1f : .45f);
    }

    private void update(HvacClient.State s) {
        commands.onState(s);
        boolean tempKnown = s.usable() && s.temp >= s.tempMin && s.temp <= s.tempMax;
        temperature.setText(!tempKnown ? "–" : s.temp == s.tempMin ? "LO" : s.temp == s.tempMax ? "HI" : s.temp + "°");
        enable(cooler, tempKnown && s.temp > s.setMin());
        enable(warmer, tempKnown && s.temp < s.setMax());

        int level = s.usable() ? ClimateLimits.fanLevel(s.power, s.auto, s.fan, s.fanMax) : -1;
        fan.setText(level < 0 ? "–" : level == ClimateLimits.FAN_AUTO ? "A" : String.valueOf(level));
        enable(slower, level > 0);
        enable(faster, level == ClimateLimits.FAN_AUTO || (level >= 0 && level < ClimateLimits.fanMax(s.fanMax)));
        enable(ac, s.usable() && (s.ac == 0 || s.ac == 1));
        boolean active = s.on() && s.ac == 1;
        if (ac.isSelected() != active) {
            ac.setSelected(active);
            ac.setBackground(face(active ? theme.accent : theme.chip));
            ac.setTextColor(active ? theme.onAccent : theme.text);
        }
    }
}
