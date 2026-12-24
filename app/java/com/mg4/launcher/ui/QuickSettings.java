package com.mg4.launcher.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.AutoBrightness;
import com.mg4.launcher.svc.QuickCar;
import com.mg4.launcher.svc.QuickSystem;
import com.mg4.launcher.svc.VehicleClient;

import java.util.ArrayList;
import java.util.List;

/**
 * Quick settings panel: brightness, Bluetooth, Wi-Fi, central screen off and the car's own switches (ESC,
 * doors) when the car reports them; the rear fog light has its button in the bar. It opens from the button at the bottom right of the cockpit, floats over the
 * bar and closes by tapping outside, with the Home key or after a few seconds without a touch. The media and phone
 * volumes are not here: on the SWI69 they do not follow Android's own volume.
 */
final class QuickSettings {
    private static final long AUTO_CLOSE_MS = 15_000, REFRESH_MS = 1_000, HOLD_MS = 6_000, MESSAGE_MS = 5_000;
    private static final int COLUMNS = 3;

    /** Last answer of the car, so the next opening shows all the tiles at once. */
    private static QuickCar car;

    private final FrameLayout root;
    private final Theme t;
    private final VehicleClient vehicle;
    private final int bottomInset;
    private final Context c;
    private final AutoBrightness autoLight;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoClose = this::close, refreshTick = this::tick, hideMessage = this::hideMessage;

    private FrameLayout scrim;
    private QuickSlider brightness;
    private LinearLayout grid;
    private TextView message, auto;
    private Tile bluetooth, wifi, esc, doors, screen;
    private int shownTiles = -1;

    QuickSettings(FrameLayout root, Theme t, VehicleClient vehicle, int bottomInset) {
        this.root = root;
        this.c = root.getContext();
        this.t = t;
        this.vehicle = vehicle;
        this.autoLight = AutoBrightness.get(c);
        this.bottomInset = bottomInset;
    }

    /** Which of the car's tiles to offer, as bits: 1 ESC, 2 doors, 4 screen off. */
    static int offered(int esc, int doors, boolean display) {
        return (esc >= 0 ? 1 : 0) | (doors >= 0 ? 2 : 0) | (display ? 4 : 0);
    }

    /** A reading that still contradicts a recent request is ignored until the hold expires. */
    static boolean keepRequested(boolean shown, boolean read, long now, long holdUntil) {
        return read != shown && now < holdUntil;
    }

    boolean isOpen() {
        return scrim != null;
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
        LinearLayout card = Ui.column(c);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 28), Ui.dp(c, 24), Ui.dp(c, 28), Ui.dp(c, 28));
        card.setClickable(true);

        card.addView(Ui.text(c, L.s(R.string.qs_brightness), 18, t.sub, Ui.REGULAR),
                Ui.margins(new LinearLayout.LayoutParams(-2, -2), Ui.dp(c, 6), 0, 0, 0));
        brightness = new QuickSlider(c, t, R.drawable.ic_brightness, QuickSystem.MIN_BRIGHTNESS_PERCENT, (p, done) -> {
            if (autoLight.on()) {
                autoLight.corrected(p, done);
                if (done) say(R.string.qs_msg_learned);
                return;
            }
            QuickSystem.setBrightnessPercent(c, p);
            if (done) QuickSystem.report(c);
        });
        auto = Ui.text(c, L.s(R.string.qs_auto), 19, t.text, Ui.MEDIUM);
        auto.setGravity(Gravity.CENTER);
        auto.setClickable(true);
        auto.setOnClickListener(v -> onAuto());
        Ui.choice(auto, t, autoLight.on(), t.chip);
        LinearLayout light = Ui.row(c);
        light.addView(brightness, Ui.lpWeight(0, -1, 1));
        light.addView(auto, Ui.margins(Ui.lp(Ui.dp(c, 104), -1), Ui.dp(c, 12), 0, 0, 0));
        card.addView(light, Ui.margins(Ui.lp(-1, Ui.dp(c, 56)), 0, Ui.dp(c, 6), 0, 0));

        bluetooth = new Tile(R.drawable.ic_bluetooth, L.s(R.string.qs_bluetooth), v -> onBluetooth());
        wifi = new Tile(R.drawable.ic_wifi, L.s(R.string.qs_wifi), v -> onWifi());
        screen = new Tile(R.drawable.ic_screen_off, L.s(R.string.qs_screen), v -> onScreen());
        esc = new Tile(R.drawable.ic_esc, L.s(R.string.qs_esc), v -> onEsc());
        doors = new Tile(R.drawable.ic_lock, L.s(R.string.qs_doors_locked), v -> onDoors());
        grid = Ui.column(c);
        shownTiles = -1;
        card.addView(grid, Ui.margins(Ui.lp(-1, -2), 0, Ui.dp(c, 8), 0, 0));

        message = Ui.text(c, "", 18, t.text, Ui.REGULAR);
        message.setVisibility(View.GONE);
        card.addView(message, Ui.margins(new LinearLayout.LayoutParams(-1, -2), Ui.dp(c, 6), Ui.dp(c, 16), 0, 0));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(c, 780), -2, Gravity.BOTTOM | Gravity.END);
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
        handler.removeCallbacks(hideMessage);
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

    /** Reads every control again, so a change made elsewhere (the car's own menu, the key) shows up. */
    private void refresh() {
        if (!isOpen()) return;
        brightness.show(QuickSystem.brightnessPercent(c));
        bluetooth.set(QuickSystem.bluetoothOn());
        wifi.set(QuickSystem.wifiOn(c));
        showCar();
        vehicle.readQuick(q -> {
            car = q;
            showCar();
        });
    }

    private void showCar() {
        if (!isOpen()) return;
        int escNow = car == null ? -1 : car.esc, doorsNow = car == null ? -1 : car.doors;
        layoutTiles(offered(escNow, doorsNow, car != null && car.display));
        if (escNow >= 0) esc.set(escNow == 1);
        if (doorsNow >= 0) doors.set(doorsNow == 1);
        boolean locked = doors.on;
        doors.name(L.s(locked ? R.string.qs_doors_locked : R.string.qs_doors_open), locked ? R.drawable.ic_lock : R.drawable.ic_lock_open);
    }

    /** Three tiles a row, all of the same width; only laid out again when the car offers other tiles. */
    private void layoutTiles(int offered) {
        if (offered == shownTiles) return;
        shownTiles = offered;
        List<Tile> tiles = new ArrayList<>();
        tiles.add(bluetooth);
        tiles.add(wifi);
        if ((offered & 4) != 0) tiles.add(screen);
        if ((offered & 2) != 0) tiles.add(doors);
        if ((offered & 1) != 0) tiles.add(esc);
        for (int i = 0; i < grid.getChildCount(); i++) ((LinearLayout) grid.getChildAt(i)).removeAllViews();
        grid.removeAllViews();
        int columns = Math.min(COLUMNS, tiles.size());
        LinearLayout row = null;
        for (int i = 0; i < tiles.size(); i++) {
            if (i % columns == 0) {
                row = Ui.row(c);
                grid.addView(row, Ui.margins(Ui.lp(-1, Ui.dp(c, 76)), 0, Ui.dp(c, 12), 0, 0));
            }
            row.addView(tiles.get(i).box, Ui.margins(Ui.lpWeight(0, -1, 1), i % columns == 0 ? 0 : Ui.dp(c, 12), 0, 0, 0));
        }
        // an incomplete last row keeps the width of the others
        for (int i = tiles.size(); i % columns != 0; i++)
            row.addView(new View(c), Ui.margins(Ui.lpWeight(0, -1, 1), Ui.dp(c, 12), 0, 0, 0));
    }

    private void say(int text) {
        if (!isOpen()) return;
        message.setText(L.s(text));
        message.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideMessage);
        handler.postDelayed(hideMessage, MESSAGE_MS);
        rearm();
    }

    private void hideMessage() {
        message.setVisibility(View.GONE);
    }

    /** The car's answer to a command: when it did not follow, the tile goes back to the truth and a line says why. */
    private void answered(Tile tile, String result, int refused) {
        if (QuickCar.DONE.equals(result)) return;
        tile.release();
        refresh();
        say(QuickCar.NOT_PARKED.equals(result) ? R.string.qs_msg_park : refused);
    }

    private void onAuto() {
        boolean on = !autoLight.on();
        autoLight.set(on);
        Ui.choice(auto, t, on, t.chip);
        if (on) say(R.string.qs_msg_auto);
        else hideMessage();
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

    private void onEsc() {
        if (esc.on) Confirm.show(root, t, L.s(R.string.qs_esc_off_title), L.s(R.string.qs_esc_off_msg), L.s(R.string.btn_cancel),
                L.s(R.string.qs_turn_off), () -> setEsc(false));
        else setEsc(true);
    }

    private void setEsc(boolean on) {
        esc.expect(on);
        vehicle.setEsc(on, r -> answered(esc, r, R.string.qs_msg_refused));
    }

    private void onDoors() {
        boolean lock = !doors.on;
        doors.expect(lock);
        showCar();
        vehicle.setDoors(lock, r -> answered(doors, r, R.string.qs_msg_refused));
    }

    private void onScreen() {
        new Thread(() -> {
            boolean parked = vehicle.parkedNow();
            handler.post(() -> {
                if (!isOpen()) return;
                if (!parked) {
                    say(R.string.qs_msg_park);
                    return;
                }
                close();
                ScreenOffActivity.open(c);
            });
        }, "mg4-quick-parked").start();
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
            label = Ui.text(c, name, 19, t.text, Ui.MEDIUM);
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(label, Ui.margins(Ui.lpWeight(0, -2, 1), Ui.dp(c, 14), 0, 0, 0));
            paint(false);
        }

        void name(String text, int iconRes) {
            if (text.contentEquals(label.getText())) return;
            label.setText(text);
            box.setContentDescription(text);
            icon.setImageResource(iconRes);
        }

        /** The request was refused: the next reading is shown whatever it says. */
        void release() {
            holdUntil = 0;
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
