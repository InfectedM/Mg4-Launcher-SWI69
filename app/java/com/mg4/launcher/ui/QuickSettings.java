package com.mg4.launcher.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.QuickSystem;

/**
 * Quick settings panel: brightness, media and phone volume, Bluetooth, Wi-Fi and the rear fog light. It opens from the
 * button at the bottom right of the cockpit, floats over the bar and closes by tapping outside, on the button again or
 * after a few seconds without a touch. Nothing here can lock the driver out: no control hides the screen or a vehicle
 * safety system.
 */
final class QuickSettings {
    /** The rear fog light, which belongs to the car and not to the phone: state 1 on, 0 off, -1 not available. */
    interface Fog {
        int state();

        void toggle();
    }

    private static final long AUTO_CLOSE_MS = 15_000, REFRESH_MS = 1_000, HOLD_MS = 6_000;

    private final FrameLayout root;
    private final Theme t;
    private final Fog fog;
    private final int bottomInset;
    private final Context c;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoClose = this::close, refreshTick = this::tick;

    private FrameLayout scrim;
    private QuickSlider brightness, media, phone;
    private Tile bluetooth, wifi, rearFog;

    QuickSettings(FrameLayout root, Theme t, Fog fog, int bottomInset) {
        this.root = root;
        this.c = root.getContext();
        this.t = t;
        this.fog = fog;
        this.bottomInset = bottomInset;
    }

    /** The button is shown unless Android Auto or CarPlay is connected (they bring their own controls). */
    static boolean buttonVisible(int mediaDeviceType) {
        return mediaDeviceType != com.mg4.launcher.svc.MediaClient.DEV_AAUTO
                && mediaDeviceType != com.mg4.launcher.svc.MediaClient.DEV_CARPLAY;
    }

    /** A reading that still contradicts a recent request is ignored until the hold expires. */
    static boolean keepRequested(boolean shown, boolean read, long now, long holdUntil) {
        return read != shown && now < holdUntil;
    }

    boolean isOpen() {
        return scrim != null;
    }

    void toggle() {
        if (isOpen()) close();
        else open();
    }

    void open() {
        if (isOpen()) return;
        FrameLayout dim = new FrameLayout(c) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) rearm();
                return super.dispatchTouchEvent(e);
            }
        };
        // a light veil, so the card does not blend into the panels behind it
        dim.setBackgroundColor(t.day ? 0x33000000 : 0x66000000);
        dim.setClickable(true);
        dim.setOnClickListener(v -> close());
        LinearLayout card = Ui.row(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 28), Ui.dp(c, 24), Ui.dp(c, 28), Ui.dp(c, 24));
        card.setClickable(true);

        LinearLayout sliders = Ui.column(c);
        brightness = slider(sliders, R.drawable.ic_brightness, L.s(R.string.qs_brightness), QuickSystem.MIN_BRIGHTNESS_PERCENT,
                (p, done) -> {
                    QuickSystem.setBrightnessPercent(c, p);
                    if (done) QuickSystem.report(c);
                });
        media = slider(sliders, R.drawable.ic_music, L.s(R.string.qs_media_volume), 0,
                (p, done) -> {
                    QuickSystem.setVolumePercent(c, QuickSystem.STREAM_MEDIA, p);
                    if (done) QuickSystem.report(c);
                });
        phone = slider(sliders, R.drawable.ic_phone, L.s(R.string.qs_phone_volume), 0,
                (p, done) -> {
                    QuickSystem.setVolumePercent(c, QuickSystem.STREAM_PHONE, p);
                    if (done) QuickSystem.report(c);
                });
        card.addView(sliders, Ui.lpWeight(0, -2, 1));

        LinearLayout tiles = Ui.column(c);
        bluetooth = new Tile(R.drawable.ic_bluetooth, L.s(R.string.qs_bluetooth), v -> onBluetooth());
        wifi = new Tile(R.drawable.ic_wifi, L.s(R.string.qs_wifi), v -> onWifi());
        tiles.addView(bluetooth.box, Ui.lp(-1, Ui.dp(c, 72)));
        tiles.addView(wifi.box, Ui.margins(Ui.lp(-1, Ui.dp(c, 72)), 0, Ui.dp(c, 12), 0, 0));
        rearFog = null;
        if (fog != null && fog.state() >= 0) {
            rearFog = new Tile(R.drawable.ic_fog_rear, L.s(R.string.fog_rear), v -> onFog());
            tiles.addView(rearFog.box, Ui.margins(Ui.lp(-1, Ui.dp(c, 72)), 0, Ui.dp(c, 12), 0, 0));
        }
        card.addView(tiles, Ui.margins(Ui.lp(Ui.dp(c, 270), -2), Ui.dp(c, 28), 0, 0, 0));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(c, 760), -2, Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, Ui.dp(c, 16), bottomInset);
        dim.addView(card, lp);
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        scrim = dim;
        card.setAlpha(0f);
        card.setTranslationY(Ui.dp(c, 14));
        card.animate().alpha(1f).translationY(0f).setDuration(140).start();
        refresh();
        rearm();
        handler.postDelayed(refreshTick, REFRESH_MS);
    }

    void close() {
        handler.removeCallbacks(autoClose);
        handler.removeCallbacks(refreshTick);
        FrameLayout dim = scrim;
        scrim = null;
        if (dim == null) return;
        View card = dim.getChildAt(0);
        if (card == null || dim.getParent() == null) {
            if (dim.getParent() != null) root.removeView(dim);
            return;
        }
        dim.setClickable(false);
        card.animate().alpha(0f).translationY(Ui.dp(c, 14)).setDuration(110)
                .withEndAction(() -> root.removeView(dim)).start();
    }

    private void rearm() {
        handler.removeCallbacks(autoClose);
        handler.postDelayed(autoClose, AUTO_CLOSE_MS);
    }

    private void tick() {
        if (!isOpen()) return;
        refresh();
        handler.postDelayed(refreshTick, REFRESH_MS);
    }

    /** Reads every control again, so a change made elsewhere (volume keys, the phone) shows up. */
    private void refresh() {
        if (!isOpen()) return;
        brightness.show(QuickSystem.brightnessPercent(c));
        media.show(QuickSystem.volumePercent(c, QuickSystem.STREAM_MEDIA));
        phone.show(QuickSystem.volumePercent(c, QuickSystem.STREAM_PHONE));
        bluetooth.set(QuickSystem.bluetoothOn());
        wifi.set(QuickSystem.wifiOn(c));
        if (rearFog != null) rearFog.set(fog.state() == 1);
    }

    private void onBluetooth() {
        boolean on = QuickSystem.bluetoothOn();
        if (on && QuickSystem.bluetoothConnected()) {
            // turning it off drops the phone, and with it Android Auto and the calls
            Confirm.show(root, t, L.s(R.string.qs_bt_off_title), L.s(R.string.qs_bt_off_msg), L.s(R.string.btn_cancel),
                    L.s(R.string.qs_turn_off), () -> setBluetooth(false));
        } else setBluetooth(!on);
    }

    private void setBluetooth(boolean on) {
        if (QuickSystem.setBluetooth(on)) bluetooth.expect(on);
    }

    private void onWifi() {
        boolean on = QuickSystem.wifiOn(c);
        if (on && QuickSystem.wifiConnected(c)) {
            Confirm.show(root, t, L.s(R.string.qs_wifi_off_title), L.s(R.string.qs_wifi_off_msg), L.s(R.string.btn_cancel),
                    L.s(R.string.qs_turn_off), () -> setWifi(false));
        } else setWifi(!on);
    }

    private void setWifi(boolean on) {
        if (QuickSystem.setWifi(c, on)) wifi.expect(on);
    }

    private void onFog() {
        boolean was = fog.state() == 1;
        fog.toggle();
        rearFog.expect(!was);
    }

    private QuickSlider slider(LinearLayout column, int icon, String label, int min, QuickSlider.Listener l) {
        TextView name = Ui.text(c, label, 18, t.sub, Ui.REGULAR);
        int top = column.getChildCount() == 0 ? 0 : Ui.dp(c, 16);
        column.addView(name, Ui.margins(new LinearLayout.LayoutParams(-2, -2), Ui.dp(c, 6), top, 0, 0));
        QuickSlider s = new QuickSlider(c, t, icon, min, l);
        column.addView(s, Ui.margins(Ui.lp(-1, Ui.dp(c, 56)), 0, Ui.dp(c, 6), 0, 0));
        return s;
    }

    /** A switch tile: icon and name, accent colour when on. */
    private final class Tile {
        final LinearLayout box;
        private final ImageView icon;
        private final TextView label;
        private boolean on, known;
        private long holdUntil;

        Tile(int iconRes, String name, View.OnClickListener click) {
            box = Ui.row(c);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(Ui.dp(c, 20), 0, Ui.dp(c, 16), 0);
            box.setClickable(true);
            box.setContentDescription(name);
            box.setOnClickListener(click);
            icon = Ui.icon(c, iconRes, t.text, 30);
            box.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 30)));
            label = Ui.oneLine(Ui.text(c, name, 22, t.text, Ui.MEDIUM));
            box.addView(label, Ui.margins(new LinearLayout.LayoutParams(-2, -2), Ui.dp(c, 14), 0, 0, 0));
            paint(false);
        }

        /** Shows the requested state while the system gets there, so the refresh does not flash the old one. */
        void expect(boolean value) {
            holdUntil = 0;
            set(value);
            holdUntil = SystemClock.uptimeMillis() + HOLD_MS;
        }

        void set(boolean value) {
            if (keepRequested(on, value, SystemClock.uptimeMillis(), holdUntil)) return;
            holdUntil = 0;
            if (known && value == on) return;
            known = true;
            on = value;
            paint(value);
        }

        private void paint(boolean value) {
            box.setBackground(Ui.pressable(c, value ? t.accent : t.chip, 20, t));
            int fg = value ? t.onAccent : t.text;
            icon.setColorFilter(fg, android.graphics.PorterDuff.Mode.SRC_IN);
            label.setTextColor(fg);
        }
    }
}
