package com.mg4.launcher.ui;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Weather;

/**
 * Upstream 0.6.0: weather icon BEFORE the outside temperature on the home (instead of the thermometer) and one word
 * after it. Without recent data the thermometer stays as before; frost and heat come from the car's temperature.
 */
final class WeatherBadge implements Weather.Listener {
    /** Word of each icon (same order as Weather.CLEAR … Weather.HOT). */
    static final int[] WORDS = {R.string.wx_clear, R.string.wx_clear, R.string.wx_partly, R.string.wx_cloudy,
            R.string.wx_rain, R.string.wx_storm, R.string.wx_snow, R.string.wx_fog, R.string.wx_wind, R.string.wx_frost, R.string.wx_hot};

    private final Runnable onChange;
    private final Prefs prefs;
    private final Theme t;
    private final ImageView icon;
    private final TextView word;
    private float outside = Float.NaN;
    private int shown = Integer.MIN_VALUE;

    /** icon: the thermometer of the home; the word is created here (see {@link #word()}). */
    WeatherBadge(Context c, Theme t, Prefs prefs, ImageView icon, Runnable onChange) {
        this.onChange = onChange;
        this.prefs = prefs;
        this.t = t;
        this.icon = icon;
        word = Ui.oneLine(Ui.text(c, "", 20, t.sub, Ui.REGULAR));
        word.setVisibility(View.GONE);
    }

    TextView word() {
        return word;
    }

    /** Outside temperature from the car (NaN if not valid). */
    void setOutside(float out) {
        outside = out;
        update();
    }

    void attach() {
        Weather.setListener(this);
        shown = Integer.MIN_VALUE;
        update();
    }

    void detach() {
        Weather.clearListener(this);
    }

    @Override
    public void onWeather() {
        update();
    }

    int condition() {
        return shown < 0 ? Weather.NONE : shown;
    }

    private void update() {
        // only next to a real outside temperature: without it the row stays empty as before
        int k = prefs.weather() && !Float.isNaN(outside) ? Weather.icon(outside) : Weather.NONE;
        if (k == shown) return;
        shown = k;
        onChange.run();
        if (k < 0) {
            icon.setImageResource(R.drawable.ic_thermo);
            icon.setColorFilter(t.text);
            word.setVisibility(View.GONE);
            return;
        }
        icon.clearColorFilter();
        icon.setImageDrawable(new WeatherIcon(k));
        word.setText(L.s(WORDS[k]));
        word.setVisibility(View.VISIBLE);
    }
}
