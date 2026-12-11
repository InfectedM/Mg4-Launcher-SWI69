package com.mg4.launcher.radio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.LogoPacks;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.MediaClient.Station;

import java.util.ArrayList;
import java.util.List;

/**
 * Radio screen (1920×720), in the launcher's style: on the left the station on air (FM/DAB switch, artwork with a soft
 * light in the station's colour, name, radio text, round controls, FM band scale, strip of favourites or most played),
 * on the right the list always visible with the Favourites / FM / DAB switch, the gear and the X. Drawn by hand on a Canvas; touches go
 * through "zones" registered while drawing. Car reads never run on the main thread: only the snapshot already read by
 * the launcher's {@link MediaClient} is used here.
 */
final class RadioView extends View {
    interface Host {
        void openOriginal();

        void close(String how);

        /** The car is moving (read in the background): no settings while driving. */
        boolean moving();
    }

    static final int W = 1920, H = 720;
    static final int F_FAV = 0, F_FM = 1, F_DAB = 2;
    /** Why the radio cannot be used now (0 = it can). */
    static final int OK = 0, NOT_LINKED = 1, NO_SERVICE = 2;

    private static final int Z_BAND = 1, Z_PREV = 2, Z_PLAY = 3, Z_NEXT = 4, Z_STAR = 5, Z_FILTER = 6, Z_GEAR = 7, Z_CLOSE = 8,
            Z_ROW = 9, Z_ROW_STAR = 10, Z_REFRESH = 11, Z_RETRY = 12, Z_ORIGINAL = 13, Z_LIST = 14, Z_STRIP = 15,
            Z_SEC = 20, Z_SET_CLOSE = 21, Z_REPLACE = 23, Z_VERIFY = 24, Z_LOGOS = 25,
            Z_DLG_OK = 40, Z_DLG_CANCEL = 41, Z_BLOCK = 42, Z_ART = 43;

    private static final class Zone {
        final RectF r;
        final int id, arg;

        Zone(float l, float t, float rt, float b, int id, int arg) {
            r = new RectF(l, t, rt, b);
            this.id = id;
            this.arg = arg;
        }
    }

    private final Context ctx;
    private final Host host;
    private Painter ui;
    private MediaClient.State st = new MediaClient.State();
    private int why = NOT_LINKED;
    private final List<Zone> zones = new ArrayList<>();
    private float scale = 1, offX, offY;

    // list on the right: filter, scroll (px) and rows shown
    private int filter;
    private float scroll;
    private final List<Station> rows = new ArrayList<>();
    // settings
    private boolean settingsOpen;
    private int setSec;
    // dialog and message at the bottom
    private String dlgTitle, dlgText;
    private Runnable dlgOk, dlgCancel;
    /** Button labels of the dialog (null = Cancel / Confirm). */
    private String dlgOkLabel, dlgCancelLabel;
    private String banner;
    private long bannerUntil;
    // touches
    private Zone down;
    private float downX, downY, downScroll, downStrip;
    private boolean dragging, longDone;
    private final Runnable longPress = () -> {
        if (down == null || dragging) return;
        Station s = stationAt(down);
        if (s == null || Stations.dab(s)) return;
        longDone = true;
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        nameDialog(s.khz);
    };

    RadioView(Context c, Host host, boolean day) {
        super(c);
        ctx = c;
        this.host = host;
        Painter.res = c.getApplicationContext();
        ui = new Painter(day);
        filter = Math.max(F_FAV, Math.min(F_DAB, RadioStore.listFilter(c)));
    }

    // ---- state ---------------------------------------------------------------------------------------------------

    void setDay(boolean day) {
        if (ui.day != day) {
            ui = new Painter(day);
            invalidate();
        }
    }

    boolean isDay() {
        return ui.day;
    }

    private static MediaClient media() {
        return MediaClient.current();
    }

    /** New snapshot of the radio (main thread). */
    void onState(MediaClient.State s) {
        if (s != null) st = s;
        why = s == null || media() == null ? NOT_LINKED : !s.radioAppPresent ? NO_SERVICE : !s.radioServiceLinked ? NOT_LINKED : OK;
        if (why == OK) Listened.seen(ctx, st.radioStation, st.playing);
        if (settingsOpen && host.moving()) {   // no complicated screens while driving
            settingsOpen = false;
            showBanner(L.s(R.string.rd_b_moving_settings));
        }
        invalidate();
    }

    /** Back: closes the dialog, then the settings. True if it closed something. */
    boolean closeOverlay() {
        if (dlgTitle != null) {
            dialogCancelled();
            return true;
        }
        if (settingsOpen) {
            settingsOpen = false;
            invalidate();
            return true;
        }
        return false;
    }

    // ---- size ----------------------------------------------------------------------------------------------------

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        int w = r - l, h = b - t;
        scale = Math.min(w / (float) W, h / (float) H);
        offX = (w - W * scale) / 2;
        offY = (h - H * scale) / 2;
    }

    // ---- drawing -------------------------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(ui.bg);
        canvas.save();
        canvas.translate(offX, offY);
        canvas.scale(scale, scale);
        ui.c = canvas;
        zones.clear();
        if (settingsOpen) settings();
        else {
            left();
            right();
        }
        overlays();
        canvas.restore();
    }

    private boolean ready() {
        return why == OK;
    }

    private Station cur() {
        return st.radioStation;
    }

    /** Band shown in the selector: the one on air, otherwise the one of the filter. */
    private int band() {
        Station c = cur();
        if (c != null) return Stations.dab(c) ? MediaClient.BAND_DAB : MediaClient.BAND_FM;
        if (st.radioFreq != null && !st.radioFreq.isEmpty()) return st.radioBand == MediaClient.BAND_DAB ? MediaClient.BAND_DAB : MediaClient.BAND_FM;
        return filter == F_DAB ? MediaClient.BAND_DAB : MediaClient.BAND_FM;
    }

    private static String label(Station s) {
        if (!s.name.isEmpty()) return s.name;
        return Stations.dab(s) ? "DAB+" : "FM " + Stations.freq(s);
    }

    private static String detail(Station s) {
        if (Stations.dab(s)) {
            String ch = Stations.channelName(s);
            return "DAB+" + (ch.isEmpty() ? "" : " " + ch) + (s.ensemble.isEmpty() ? "" : " · " + s.ensemble);
        }
        return Stations.freq(s) + " MHz";
    }

    /** Accent when the station has no logo colour: a calm blue, a little deeper by day. */
    private int defAccent() {
        return ui.day ? 0xFF2F6FE0 : 0xFF4C8DFF;
    }

    private static final java.util.WeakHashMap<Bitmap, Integer> TINTS = new java.util.WeakHashMap<>();

    /** Main colour of a logo (average of its saturated pixels), or 0 if it is grey/black/white. */
    private static int tintOf(Bitmap b) {
        if (b == null || b.isRecycled()) return 0;
        Integer c = TINTS.get(b);
        if (c != null) return c;
        int out = 0;
        try {
            Bitmap sm = Bitmap.createScaledBitmap(b, 16, 16, true);
            float[] hsv = new float[3];
            long r = 0, g = 0, bl = 0, n = 0;
            for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                int px = sm.getPixel(x, y);
                if ((px >>> 24) < 160) continue;
                android.graphics.Color.colorToHSV(px, hsv);
                if (hsv[1] < .35f || hsv[2] < .3f) continue;
                r += (px >> 16) & 0xFF;
                g += (px >> 8) & 0xFF;
                bl += px & 0xFF;
                n++;
            }
            if (sm != b) sm.recycle();
            if (n >= 6) {
                android.graphics.Color.RGBToHSV((int) (r / n), (int) (g / n), (int) (bl / n), hsv);
                hsv[1] = Math.max(hsv[1], .55f);
                hsv[2] = Math.max(hsv[2], .8f);
                out = android.graphics.Color.HSVToColor(hsv);
            }
        } catch (Throwable ignored) {
        }
        TINTS.put(b, out);
        return out;
    }

    private int accentOf(Bitmap logo) {
        int t = tintOf(logo);
        return t != 0 ? t : defAccent();
    }

    // ---- left: station on air ---------------------------------------------------------------------------------------

    private static final float PL = 24, PR = 1236, PT = 24, PB = 696;

    private void left() {
        ui.panel(PL, PT, PR, PB);
        if (!ready()) {
            notReady();
            return;
        }
        int band = band();
        Station cur = cur();
        Bitmap logo = cur == null ? null : st.logo != null ? st.logo : logoOf(cur);
        int acc = accentOf(logo);

        // soft light of the station colour behind the artwork (clipped to the panel)
        ui.c.save();
        ui.c.clipRect(PL, PT, PR, PB);
        ui.glow(206, 278, 520, Painter.alpha(acc, ui.day ? 0x30 : 0x48));
        ui.c.restore();

        // FM / DAB segmented control
        int[] bands = {MediaClient.BAND_FM, MediaClient.BAND_DAB};
        String[] names = {"FM", "DAB"};
        float sx = 56, sy = 52, sw = 120, sh = 56;
        ui.rect(sx, sy, sx + sw * 2 + 12, sy + sh + 12, (sh + 12) / 2, Painter.alpha(ui.chip, 0xE6));
        for (int i = 0; i < 2; i++) {
            float bx = sx + 6 + i * sw;
            boolean on = bands[i] == band;
            if (on) ui.rect(bx, sy + 6, bx + sw, sy + 6 + sh, sh / 2, ui.text);
            ui.textC(names[i], bx + sw / 2, sy + 6 + sh / 2 + 9, 24, on ? ui.panel : ui.sub, Painter.MED);
            zones.add(new Zone(bx, sy - 6, bx + sw, sy + sh + 18, Z_BAND, bands[i]));
        }
        // on-air pill at the top right
        if (cur != null) {
            String live = st.playing ? L.s(R.string.rd_r_live) : L.s(R.string.rd_r_paused);
            float lw = ui.width(live, 20, Painter.MED) + 64;
            float lx = PR - 32 - lw;
            ui.rect(lx, sy + 8, lx + lw, sy + 60, 26, Painter.alpha(ui.chip, 0xE6));
            ui.circle(lx + 28, sy + 34, 7, st.playing ? 0xFFFF4D4F : ui.sub);
            ui.text(live, lx + 46, sy + 41, 20, st.playing ? ui.text : ui.sub, Painter.MED);
        }

        float ax = 56, ay = 136, an = 300;   // artwork
        float x = 400, maxW = PR - 40 - x;
        if (cur == null) {
            ui.rect(ax, ay, ax + an, ay + an, 56, ui.chip);
            ui.icon("radio", ax + an / 2, ay + an / 2, 120, ui.sub);
            ui.textFit(L.s(R.string.rd_r_none_title), x, 236, 48, maxW, ui.text, Painter.MED);
            ui.wrap(L.s(R.string.rd_r_none_text), x, 292, 24, maxW, 34, ui.sub, Painter.REG);
        } else {
            artwork(cur, logo, acc, ax, ay, an);
            if (!Stations.dab(cur)) zones.add(new Zone(ax, ay, PR - 40, 280, Z_ART, cur.khz));
            String cap = Stations.dab(cur) ? detail(cur) : "FM · " + Stations.freq(cur) + " MHz";
            int g = Stations.genre(st.radioPty);
            if (g != Stations.G_NONE) cap += " · " + genreName(g);
            ui.textFit(cap, x, 184, 22, maxW, acc, Painter.MED);
            ui.textFit(label(cur), x, 262, 72, maxW, ui.text, Painter.MED);
            float y = 300;
            String text = st.subtitle == null ? "" : st.subtitle.trim();
            if (text.isEmpty() && !Stations.dab(cur) && cur.name.isEmpty()) text = L.s(R.string.rd_n_hint_tap);
            if (!text.isEmpty()) {
                ui.c.save();
                ui.c.clipRect(x, y - 4, PR - 32, y + 42);
                ui.textFit(text, x, y + 26, 24, maxW, ui.sub, Painter.REG);
                ui.c.restore();
            }
        }

        // controls: favourite · previous · play/pause · next · search
        float cy = 406, small = 40, big = 52;
        float c0 = x + small, c1 = c0 + 108, c2 = c1 + 120, c3 = c2 + 120, c4 = c3 + 108;
        if (cur == null) cy = 420;
        MediaClient m = media();
        if (cur != null && m != null) {
            boolean fav = m.isFavorite(cur);
            ghost(c0, cy, small, fav ? "starf" : "star", fav ? ui.warm : ui.text, Z_STAR, 0, 28);
        }
        ghost(c1, cy, small, "prev", ui.text, Z_PREV, 0, 26);
        ui.glow(c2, cy + 6, big + 26, Painter.alpha(acc, ui.day ? 0x40 : 0x60));
        ui.circle(c2, cy, big, ui.text);
        ui.icon(st.playing ? "pause" : "play", c2, cy, 36, ui.panel);
        zones.add(new Zone(c2 - big - 8, cy - big - 8, c2 + big + 8, cy + big + 8, Z_PLAY, 0));
        ghost(c3, cy, small, "next", ui.text, Z_NEXT, 0, 26);
        if (st.scanning) ghost(c4, cy, small, "refresh", ui.sub, 0, 0, 26);
        else ghost(c4, cy, small, "refresh", ui.text, Z_REFRESH, 1, 26);

        if (cur != null && !Stations.dab(cur)) dial(cur.khz, acc, 56, PR - 56, 476);
        strip(cur, acc);
    }

    /** Round button without fill, only a faint disc: the secondary controls. */
    private void ghost(float cx, float cy, float r, String icon, int color, int zone, int arg, float size) {
        ui.circle(cx, cy, r, Painter.alpha(ui.chip, 0xF0));
        ui.icon(icon, cx, cy, size, color);
        if (zone != 0) zones.add(new Zone(cx - r - 8, cy - r - 8, cx + r + 8, cy + r + 8, zone, arg));
    }

    /** Station artwork: the logo on a light card, or the frequency (FM) / initials (DAB) on the station colour. */
    private void artwork(Station cur, Bitmap logo, int acc, float x, float y, float n) {
        float rad = n * .18f;
        if (logo != null) {
            ui.rect(x, y, x + n, y + n, rad, ui.day ? 0xFFFFFFFF : 0xFFF4F5F7);
            float p = n * .09f;
            ui.bitmapRound(logo, x + p, y + p, n - 2 * p, n - 2 * p, rad * .6f);
            return;
        }
        ui.rect(x, y, x + n, y + n, rad, Painter.alpha(acc, ui.day ? 0x26 : 0x33));
        ui.stroke(x, y, x + n, y + n, rad, 2, Painter.alpha(acc, 0x80));
        if (Stations.dab(cur)) {
            String in = initials(cur);
            if (in.isEmpty()) ui.icon("radio", x + n / 2, y + n / 2, n * .4f, ui.text);
            else ui.textC(in, x + n / 2, y + n / 2 + n * .12f, n * .34f, ui.text, Painter.MED);
        } else {
            ui.textC(Stations.freq(cur), x + n / 2, y + n / 2 + 24, 84, ui.text, Painter.LIGHT);
            ui.textC("MHz", x + n / 2, y + n / 2 + 72, 22, ui.sub, Painter.MED);
            ui.textC("FM", x + n / 2, y + n / 2 - 62, 22, acc, Painter.MED);
        }
    }

    /** FM band scale 87.5–108 MHz with the station on air marked in its colour. */
    private void dial(int khz, int acc, float l, float r, float y) {
        float lo = 87500, hi = 108000;
        for (int k = 88000; k <= 108000; k += 500) {
            float tx = l + (k - lo) / (hi - lo) * (r - l);
            boolean major = k % 4000 == 0, mid = k % 1000 == 0;
            float h = major ? 18 : mid ? 10 : 5;
            ui.rect(tx - 1, y - h / 2, tx + 1, y + h / 2, 1, major ? ui.sub : Painter.alpha(ui.sub, 0x66));
            if (major) ui.textC(String.valueOf(k / 1000), tx, y + 34, 16, Painter.alpha(ui.sub, 0xCC), Painter.REG);
        }
        if (khz < lo || khz > hi) return;
        float mx = l + (khz - lo) / (hi - lo) * (r - l);
        ui.glow(mx, y, 34, Painter.alpha(acc, 0x90));
        ui.rect(mx - 3, y - 20, mx + 3, y + 20, 3, acc);
    }

    // ---- strip at the bottom: favourites, or the most played when there are none -----------------------------------

    private static final float SL = 40, SR = 1220, STEP = 128, ST = 552;
    private final List<Station> strip = new ArrayList<>();
    private float stripScroll;

    private void strip(Station cur, int acc) {
        strip.clear();
        boolean recent = st.favorites.isEmpty();
        strip.addAll(recent ? Listened.top(ctx, 12) : st.favorites);
        String head = recent ? L.s(R.string.rd_st_recent) : L.s(R.string.rd_l_fav);
        ui.text(head.toUpperCase(L.locale()), 56, ST, 17, ui.sub, Painter.MED);
        if (strip.isEmpty()) {
            ui.text(L.s(R.string.rd_st_empty), 56, ST + 60, 22, ui.sub, Painter.REG);
            return;
        }
        float max = Math.max(0, strip.size() * STEP - (SR - SL - 16));
        stripScroll = Math.max(0, Math.min(max, stripScroll));
        if (max > 0) ui.textR(L.s(R.string.rd_st_more) + " ›", PR - 40, ST, 17, ui.sub, Painter.REG);
        zones.add(new Zone(SL, ST + 8, SR, 692, Z_STRIP, -1));
        ui.c.save();
        ui.c.clipRect(SL, ST + 8, SR, 692);
        for (int i = 0; i < strip.size(); i++) {
            float bx = 56 + i * STEP - stripScroll;
            if (bx + STEP < SL || bx > SR) continue;
            Station s = strip.get(i);
            float n = 84, ty = ST + 20;
            boolean on = cur != null && Stations.same(s, cur);
            float tx = bx + (STEP - 16 - n) / 2;
            if (on) ui.stroke(tx - 6, ty - 6, tx + n + 6, ty + n + 6, n * .22f + 6, 3, acc);
            logoTile(s, logoOf(s), tx, ty, n);
            ui.textC(cut(label(s), 16, STEP - 20), tx + n / 2, ty + n + 26, 16, on ? ui.text : ui.sub, Painter.MED);
            zones.add(new Zone(Math.max(SL, bx), ST + 8, Math.min(SR, bx + STEP), 692, Z_STRIP, i));
        }
        ui.c.restore();
    }

    /** Text cut with "…" until it fits the width. */
    private String cut(String t, float size, float maxW) {
        if (ui.width(t, size, Painter.MED) <= maxW) return t;
        String s = t;
        while (s.length() > 1 && ui.width(s + "…", size, Painter.MED) > maxW) s = s.substring(0, s.length() - 1);
        return s.trim() + "…";
    }

    /** Logo thumbnail of a station: its own, or the one of the same station in the lists (read in the background). */
    private Bitmap logoOf(Station s) {
        if (s.logo != null) return s.logo;
        for (List<Station> l : new List[]{st.favorites, st.fm, st.dab}) {
            for (Station o : l) if (o.logo != null && Stations.same(o, s)) return o.logo;
        }
        return null;
    }

    /** Radio not ready: why, Retry and Original radio. */
    private void notReady() {
        float cx = (PL + PR) / 2;
        ui.glow(cx, 200, 260, Painter.alpha(defAccent(), ui.day ? 0x22 : 0x33));
        ui.circle(cx, 200, 86, ui.chip);
        ui.icon("radiooff", cx, 200, 92, ui.text);
        ui.textC(L.s(why == NO_SERVICE ? R.string.rd_r_off_absent : R.string.rd_r_off_title), cx, 350, 40, ui.text, Painter.MED);
        if (why != NO_SERVICE) {
            float y = 400;
            String t = L.s(R.string.rd_r_off_text);
            float w = 1000;
            StringBuilder row = new StringBuilder();
            for (String word : t.split("\\s+")) {   // centred, wrapped on words
                String next = row.length() == 0 ? word : row + " " + word;
                if (ui.width(next, 24, Painter.REG) > w && row.length() > 0) {
                    ui.textC(row.toString(), cx, y, 24, ui.sub, Painter.REG);
                    y += 34;
                    row = new StringBuilder(word);
                } else row = new StringBuilder(next);
            }
            if (row.length() > 0) ui.textC(row.toString(), cx, y, 24, ui.sub, Painter.REG);
        }
        ui.button(L.s(R.string.rd_r_retry), cx - 320, 490, 300, 80, true, why != NO_SERVICE);
        zones.add(new Zone(cx - 320, 490, cx - 20, 570, Z_RETRY, 0));
        boolean has = RadioGuard.hasOriginal(ctx);
        ui.button(L.s(R.string.rd_r_original), cx + 4, 490, 320, 80, false, has);
        if (has) zones.add(new Zone(cx + 4, 490, cx + 324, 570, Z_ORIGINAL, 0));
    }

    /** Small station tile: the logo on a light card; without a logo the frequency (FM) or the initials (DAB). */
    private void logoTile(Station s, Bitmap b, float x, float y, float n) {
        float rad = n * .22f;
        if (b != null) {
            ui.rect(x, y, x + n, y + n, rad, ui.day ? 0xFFFFFFFF : 0xFFF4F5F7);
            float p = n * .1f;
            ui.bitmapRound(b, x + p, y + p, n - 2 * p, n - 2 * p, rad * .6f);
            return;
        }
        ui.rect(x, y, x + n, y + n, rad, ui.chip);
        if (!Stations.dab(s)) {
            ui.textC(Stations.freq(s), x + n / 2, y + n / 2 + n * .06f, n * .3f, ui.text, Painter.MED);
            ui.textC("FM", x + n / 2, y + n / 2 + n * .3f, n * .15f, ui.sub, Painter.MED);
            return;
        }
        String in = initials(s);
        if (in.isEmpty()) ui.icon("radio", x + n / 2, y + n / 2, n * .44f, ui.sub);
        else ui.textC(in, x + n / 2, y + n / 2 + n * .13f, n * .36f, ui.sub, Painter.MED);
    }

    private static String initials(Station s) {
        String n = s.name.trim();
        if (n.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String w : n.split("\\s+")) {
            if (w.isEmpty()) continue;
            int cp = w.codePointAt(0);
            if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(Character.toUpperCase(cp));
            if (sb.length() >= 2) break;
        }
        return sb.toString();
    }

    private static String genreName(int g) {
        int[] ids = {R.string.rd_gen_0, R.string.rd_gen_1, R.string.rd_gen_2, R.string.rd_gen_3, R.string.rd_gen_4,
                R.string.rd_gen_5, R.string.rd_gen_6, R.string.rd_gen_7, R.string.rd_gen_8};
        return g >= 0 && g < ids.length ? L.s(ids[g]) : "";
    }

    // ---- right: list ----------------------------------------------------------------------------------------------

    private static final float LL = 1272, LR = 1880, LT = 168, LB = 684, ROW = 88;

    private void right() {
        ui.panel(1256, 24, 1896, 696);
        // Favourites / FM / DAB segmented control
        int[] names = {R.string.rd_f_fav, R.string.rd_f_fm, R.string.rd_f_dab};
        float x = 1284, y = 44, h = 56;
        float[] w = new float[3];
        float tot = 12;
        for (int i = 0; i < 3; i++) {
            w[i] = ui.width(L.s(names[i]), 22, Painter.MED) + 44;
            tot += w[i];
        }
        ui.rect(x, y, x + tot, y + h + 12, (h + 12) / 2, ui.chip);
        float bx = x + 6;
        for (int i = 0; i < 3; i++) {
            boolean on = i == filter;
            if (on) ui.rect(bx, y + 6, bx + w[i], y + 6 + h, h / 2, ui.text);
            ui.textC(L.s(names[i]), bx + w[i] / 2, y + 6 + h / 2 + 8, 22, on ? ui.panel : ui.sub, Painter.MED);
            zones.add(new Zone(bx, y - 4, bx + w[i], y + h + 16, Z_FILTER, i));
            bx += w[i];
        }
        // gear and X
        ui.circle(1772, 78, 34, ui.chip);
        ui.icon("gear", 1772, 78, 28, ui.text);
        zones.add(new Zone(1730, 36, 1812, 120, Z_GEAR, 0));
        ui.circle(1850, 78, 34, ui.chip);
        ui.iconBox("x", 1830, 62, 40, 32, ui.sub);
        zones.add(new Zone(1814, 36, 1892, 120, Z_CLOSE, 0));

        rows.clear();
        rows.addAll(filter == F_FAV ? st.favorites : filter == F_FM ? st.fm : st.dab);
        boolean ok = ready();
        String head;
        if (!ok) head = L.s(R.string.rd_l_fav_waiting);
        else if (filter == F_FAV) head = L.s(R.string.rd_l_fav).toUpperCase(L.locale()) + " · " + rows.size();
        else head = L.f(filter == F_FM ? R.string.rd_l_fm : R.string.rd_l_dab, rows.size()).toUpperCase(L.locale());
        ui.textFit(head, 1288, 152, 17, 400, ui.sub, Painter.MED);
        if (ok && st.scanning) ui.textR(L.s(R.string.rd_l_searching), 1864, 152, 17, ui.sub, Painter.MED);
        if (rows.isEmpty()) {
            int msg = !ok ? R.string.rd_l_empty_wait : filter == F_FAV ? R.string.rd_l_empty_fav : R.string.rd_l_empty_list;
            ui.wrap(L.s(msg), 1288, 230, 24, 570, 34, ui.sub, Painter.REG);
            return;
        }
        float max = Math.max(0, rows.size() * ROW - (LB - LT - 10));
        scroll = Math.max(0, Math.min(max, scroll));
        zones.add(new Zone(LL, LT, LR, LB, Z_LIST, -1));
        ui.c.save();
        ui.c.clipRect(LL, LT, LR + 8, LB);
        MediaClient m = media();
        Station cur = cur();
        for (int i = 0; i < rows.size(); i++) {
            float ry = LT + 8 + i * ROW - scroll;
            if (ry + ROW < LT || ry > LB) continue;
            Station s = rows.get(i);
            boolean on = ok && cur != null && Stations.same(s, cur);
            Bitmap lg = logoOf(s);
            if (on) {
                int acc = accentOf(lg);
                ui.rect(LL, ry, LR, ry + ROW - 8, 22, Painter.alpha(acc, ui.day ? 0x1F : 0x2E));
                ui.rect(LL, ry + 18, LL + 4, ry + ROW - 26, 2, acc);
            }
            logoTile(s, lg, LL + 16, ry + 10, 60);
            ui.textFit(label(s), LL + 92, ry + 40, 25, 400, ok ? ui.text : ui.sub, Painter.MED);
            ui.textFit(detail(s), LL + 92, ry + 68, 18, 400, ui.sub, Painter.REG);
            float top = Math.max(LT, ry), bot = Math.min(LB, ry + ROW - 8);
            if (on) ui.icon(st.playing ? "eq" : "pause", LR - 40, ry + 40, 28, accentOf(lg));
            else if (ok) {
                boolean fav = filter == F_FAV || m != null && m.isFavorite(s);
                ui.icon(fav ? "starf" : "star", LR - 40, ry + 40, 26, fav ? ui.warm : Painter.alpha(ui.sub, 0xAA));
                zones.add(new Zone(LR - 80, top, LR, bot, Z_ROW_STAR, i));
            }
            zones.add(new Zone(LL, top, on || !ok ? LR : LR - 82, bot, Z_ROW, i));
        }
        ui.c.restore();
        if (max > 0) {   // thin scroll bar
            float bh = (LB - LT) * (LB - LT) / (rows.size() * ROW + 10);
            float t = LT + (LB - LT - bh) * (scroll / max);
            ui.rect(1886, t, 1890, t + bh, 2, ui.track);
        }
    }

    // ---- settings -------------------------------------------------------------------------------------------------
    // Menu on the left with the sections, items grouped in boxes on the right. Theme and language follow the launcher
    // (its settings); updates and logs are the launcher's ("Save log" includes the radio screen).

    private static final int SEC_RADIO = 0, SEC_LOGOS = 1, SEC_OPEN = 2;
    private static final String[] SEC_ICONS = {"radio", "grid", "swap"};
    private static final int[] SEC_NAMES = {R.string.rd_sec_radio, R.string.rd_sec_logos, R.string.rd_sec_open};
    private static final int[] SEC_SUBS = {R.string.rd_g_lists, R.string.rd_sec_logos_sub, R.string.rd_sec_open_sub};
    private static final float RL = 505, RR = 1856;

    private void settings() {
        ui.panel(20, 20, 1900, 700);
        ui.rect(460, 20, 462, 700, 0, ui.track);
        ui.text(L.s(R.string.rd_set_title), 56, 86, 34, ui.text, Painter.REG);
        for (int i = 0; i < SEC_NAMES.length; i++) {
            float top = 116 + i * 96;
            boolean on = i == setSec;
            if (on) {
                ui.rect(44, top, 436, top + 86, 20, ui.chip);
                ui.rect(40, top + 22, 44, top + 64, 2, ui.text);
            }
            ui.rect(64, top + 17, 116, top + 69, 14, on ? ui.text : ui.chip);
            ui.icon(SEC_ICONS[i], 90, top + 43, 30, on ? ui.panel : ui.text);
            ui.textFit(L.s(SEC_NAMES[i]), 134, top + 40, 26, 290, ui.text, Painter.REG);
            ui.textFit(L.s(SEC_SUBS[i]), 134, top + 68, 18, 290, ui.sub, Painter.REG);
            zones.add(new Zone(44, top, 436, top + 86, Z_SEC, i));
        }
        ui.text(L.s(SEC_NAMES[setSec]), RL, 100, 38, ui.text, Painter.REG);
        ui.circle(1824, 86, 32, ui.chip);
        ui.icon("close", 1824, 86, 30, ui.text);
        zones.add(new Zone(1784, 46, 1864, 126, Z_SET_CLOSE, 0));
        switch (setSec) {
            case SEC_RADIO: secRadio(); break;
            case SEC_LOGOS: secLogos(); break;
            default: secOpen(); break;
        }
    }

    private float group(float y, int title, int rows, float h) {
        ui.text(L.s(title).toUpperCase(L.locale()), RL, y + 22, 19, ui.sub, Painter.MED);
        float top = y + 40;
        ui.rect(RL, top, RR, top + rows * h, 22, ui.chip);
        for (int i = 1; i < rows; i++) ui.rect(RL + 28, top + i * h - 1, RR - 28, top + i * h + 1, 0, ui.bg);
        return top;
    }

    private void line2(float top, float h, String title, String sub, float maxW) {
        boolean two = sub != null && !sub.isEmpty();
        ui.textFit(title, RL + 28, top + (two ? h / 2 - 4 : h / 2 + 9), 26, maxW, ui.text, Painter.REG);
        if (two) ui.textFit(sub, RL + 28, top + h / 2 + 26, 20, maxW, ui.sub, Painter.REG);
    }

    private void toggleRow(float top, float h, String title, String sub, boolean on, int zone, boolean enabled) {
        line2(top, h, title, sub, 1150);
        ui.toggle(RR - 28 - 88, top + h / 2 - 24, on, enabled);
        if (enabled) zones.add(new Zone(RR - 260, top, RR, top + h, zone, 0));
    }

    private void rowButton(float top, float h, String label, int zone, boolean enabled) {
        float w = Math.max(170, ui.width(label, 24, Painter.REG) + 56);
        ui.choice(label, RR - 28 - w, top + (h - 60) / 2, w, 60, false, enabled);
        if (enabled) zones.add(new Zone(RR - 28 - w, top, RR, top + h, zone, 0));
    }

    private void secRadio() {
        float top = group(122, R.string.rd_g_lists, 1, 96);
        line2(top, 96, L.f(R.string.rd_s_lists, st.favorites.size(), st.fm.size(), st.dab.size()), null, 1300);
    }

    private void secLogos() {
        LogoPacks lg = LogoPacks.get(ctx);
        float top = group(122, R.string.rd_g_logos, 1, 96);
        StringBuilder have = new StringBuilder();
        // with the pack version, so "Check" shows at once whether the pack was updated (e.g. "PT v3")
        for (LogoPacks.Pack p : lg.installed().values())
            have.append(have.length() == 0 ? "" : ", ").append(p.cc).append(p.version > 0 ? " v" + p.version : "");
        line2(top, 96, L.f(R.string.rd_s_logos_country, String.join(", ", lg.chosen())),
                have.length() == 0 ? L.s(R.string.rd_s_logos_none) : L.f(R.string.rd_s_logos_have, have.toString()), 1000);
        rowButton(top, 96, L.s(lg.isBusy() ? R.string.rd_s_logos_busy : R.string.rd_s_logos_check), Z_LOGOS, !lg.isBusy());
    }

    private void secOpen() {
        boolean has = RadioGuard.hasOriginal(ctx), known = RadioGuard.versionKnown(ctx);
        boolean active = RadioGuard.active(ctx);
        float top = group(122, R.string.rd_g_open, 3, 96);
        String sub = !known ? L.s(R.string.rd_s_replace_unknown) : active ? L.s(R.string.rd_s_replace_ok) : L.s(R.string.rd_s_replace_wait);
        toggleRow(top, 96, L.s(R.string.rd_s_replace), sub, RadioStore.replace(ctx), Z_REPLACE, has && known);
        String vr = RadioStore.verifyResult(ctx);
        String vs = RadioCheck.running() ? L.s(R.string.rd_s_verify_running) : RadioGuard.verified(ctx) ? L.s(R.string.rd_s_verify_ok)
                : vr.isEmpty() ? L.s(R.string.rd_s_verify_never)
                : vr.startsWith("failed") ? L.f(R.string.rd_s_verify_fail, RadioStore.verifyTries(ctx, RadioGuard.originalVersion(ctx)))
                : L.s(R.string.rd_s_verify_later);
        line2(top + 96, 96, L.s(R.string.rd_s_verify), vs, 1000);
        rowButton(top + 96, 96, L.s(R.string.rd_s_verify_btn), Z_VERIFY, has && known && !RadioCheck.running());
        String av = RadioGuard.originalVersion(ctx);
        line2(top + 192, 96, L.s(R.string.rd_s_orig_app), has && !"absent".equals(av) ? av : L.s(R.string.rd_s_absent), 1000);
        rowButton(top + 192, 96, L.s(R.string.rd_s_open), Z_ORIGINAL, has);
    }

    // ---- dialogs and messages ---------------------------------------------------------------------------------------

    private void overlays() {
        if (dlgTitle != null) {
            zones.clear();
            ui.rect(0, 0, W, H, 0, ui.overlay);
            zones.add(new Zone(0, 0, W, H, Z_BLOCK, 0));
            ui.panel(470, 150, 1450, 580);
            float y = ui.wrap(dlgTitle, 520, 220, 34, 880, 44, ui.text, Painter.MED);
            if (dlgText != null) ui.wrap(dlgText, 520, y + 10, 24, 880, 34, ui.sub, Painter.REG);
            ui.button(dlgCancelLabel != null ? dlgCancelLabel : L.s(R.string.rd_d_cancel), 560, 476, 380, 72, false, true);
            ui.button(dlgOkLabel != null ? dlgOkLabel : L.s(R.string.rd_d_confirm), 980, 476, 380, 72, true, true);
            zones.add(new Zone(560, 476, 940, 548, Z_DLG_CANCEL, 0));
            zones.add(new Zone(980, 476, 1360, 548, Z_DLG_OK, 0));
        }
        if (banner != null && SystemClock.uptimeMillis() < bannerUntil) {
            float bw = Math.min(1500, ui.width(banner, 26, Painter.MED) + 80);
            ui.rect((W - bw) / 2, 612, (W + bw) / 2, 680, 34, ui.text);
            ui.textC(banner, W / 2f, 655, 26, ui.panel, Painter.MED);
        } else {
            banner = null;
        }
    }

    void showBanner(String text) {
        banner = text;
        bannerUntil = SystemClock.uptimeMillis() + 4500;
        invalidate();
        postDelayed(this::invalidate, 4600);
    }

    private void confirm(String title, String text, Runnable ok) {
        confirm(title, text, null, null, ok, null);
    }

    private void confirm(String title, String text, String cancelLabel, String okLabel, Runnable ok, Runnable cancel) {
        if (dlgTitle != null) dialogCancelled();   // a question already open is answered "cancel", never lost
        dlgTitle = title;
        dlgText = text;
        dlgCancelLabel = cancelLabel;
        dlgOkLabel = okLabel;
        dlgOk = ok;
        dlgCancel = cancel;
        invalidate();
    }

    private void dialogCancelled() {
        Runnable c = dlgCancel;
        dlgTitle = null;
        dlgOk = null;
        dlgCancel = null;
        invalidate();
        if (c != null) c.run();
    }

    /**
     * NetGate question on the car's mobile data ("Download now / Wait for Wi-Fi"), asked here while the radio screen is
     * in front: the launcher home is paused then and cannot ask, so "Check" for the logo packs waited silently.
     */
    void askDownload(String what, long bytes, boolean important, Runnable now, Runnable waitWifi) {
        String size = com.mg4.launcher.svc.NetGate.size(bytes);
        confirm(L.s(R.string.net_ask_title), important ? L.f(R.string.net_ask_important, size) : L.f(R.string.net_ask_pack, what, size),
                L.s(R.string.net_wait), L.s(R.string.net_now), now, waitWifi);
    }

    // ---- touches ------------------------------------------------------------------------------------------------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = (e.getX() - offX) / scale, y = (e.getY() - offY) / scale;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = find(x, y);
                downX = x;
                downY = y;
                downScroll = scroll;
                downStrip = stripScroll;
                dragging = false;
                longDone = false;
                removeCallbacks(longPress);
                if (down != null && (down.id == Z_ROW || down.id == Z_STRIP || down.id == Z_ART)) postDelayed(longPress, 650);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (down != null && down.id == Z_STRIP) {   // strip at the bottom: horizontal scroll
                    if (!dragging && Math.abs(x - downX) > 18) {
                        dragging = true;
                        removeCallbacks(longPress);
                    }
                    if (dragging) {
                        stripScroll = downStrip - (x - downX);
                        invalidate();
                    }
                } else if (down != null && (down.id == Z_ROW || down.id == Z_ROW_STAR || down.id == Z_LIST)) {
                    if (!dragging && Math.abs(y - downY) > 18) {
                        dragging = true;
                        removeCallbacks(longPress);
                    }
                    if (dragging) {
                        scroll = downScroll - (y - downY);
                        invalidate();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (!dragging && !longDone) {
                    Zone z = find(x, y);
                    if (z != null && down != null && z.id == down.id && z.arg == down.arg) click(z);
                }
                down = null;
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                down = null;
                dragging = false;
                return true;
            default:
                return true;
        }
    }

    private Zone find(float x, float y) {
        for (int i = zones.size() - 1; i >= 0; i--) if (zones.get(i).r.contains(x, y)) return zones.get(i);
        return null;
    }

    private void tap(Station s, int row, int rows) {
        MediaClient m = media();
        if (m == null) return;
        Station cur = cur();
        if (cur != null && Stations.same(s, cur)) {
            if (!st.playing) m.radioPlayPause();
        } else {
            m.tuneFromList(s, row, rows);
        }
    }

    private void click(Zone z) {
        MediaClient m = media();
        switch (z.id) {
            case Z_BAND:
                if (!ready() || m == null) break;
                if (z.arg != band() || cur() == null || !st.playing) m.switchBand(z.arg);
                filter = z.arg == MediaClient.BAND_DAB ? F_DAB : F_FM;
                RadioStore.setListFilter(ctx, filter);
                scroll = 0;
                invalidate();
                break;
            case Z_PREV:
            case Z_NEXT:
                if (ready() && m != null) m.radioSkip(z.id == Z_NEXT);
                break;
            case Z_PLAY:
                if (ready() && m != null) {
                    m.radioPlayPause();
                    invalidate();
                }
                break;
            case Z_ART:
                if (ready() && cur() != null && cur().name.isEmpty()) nameDialog(z.arg);
                break;
            case Z_STAR:
                if (ready() && cur() != null) favorite(cur());
                break;
            case Z_FILTER:
                filter = z.arg;
                RadioStore.setListFilter(ctx, filter);
                scroll = 0;
                invalidate();
                break;
            case Z_ROW:
                if (z.arg < 0 || z.arg >= rows.size()) break;
                if (!ready()) {
                    showBanner(L.s(R.string.rd_b_not_ready));
                    break;
                }
                tap(rows.get(z.arg), z.arg, rows.size());
                break;
            case Z_STRIP:
                if (z.arg < 0 || z.arg >= strip.size() || !ready()) break;
                tap(strip.get(z.arg), z.arg, strip.size());
                break;
            case Z_ROW_STAR:
                if (ready() && z.arg >= 0 && z.arg < rows.size()) favorite(rows.get(z.arg));
                break;
            case Z_REFRESH: {
                if (!ready() || m == null) break;
                int band = band();   // the round button refreshes the list of the band on air
                filter = band == MediaClient.BAND_DAB ? F_DAB : F_FM;
                RadioStore.setListFilter(ctx, filter);
                scroll = 0;
                if (band != MediaClient.BAND_DAB) {
                    // the FM search is the radio service's: music stops until it ends
                    confirm(L.s(R.string.rd_q_scan), L.s(R.string.rd_q_scan_text), () -> m.searchStations(band));
                } else {
                    m.searchStations(band);
                    showBanner(L.s(R.string.rd_b_refreshing));
                }
                break;
            }
            case Z_RETRY:
                if (m != null) m.refreshRadioLists("radio screen: Retry");
                invalidate();
                break;
            case Z_ORIGINAL:
                if (host != null) host.openOriginal();
                break;
            case Z_GEAR:
                if (host.moving()) {
                    showBanner(L.s(R.string.rd_b_moving_settings));
                    break;
                }
                settingsOpen = true;
                invalidate();
                break;
            case Z_CLOSE:
                if (host != null) host.close("X at the top right");
                break;
            case Z_SEC:
                setSec = z.arg;
                invalidate();
                break;
            case Z_SET_CLOSE:
                settingsOpen = false;
                invalidate();
                break;
            case Z_REPLACE:
                RadioStore.setReplace(ctx, !RadioStore.replace(ctx));
                RadioStore.event(ctx, "replacement " + (RadioStore.replace(ctx) ? "on" : "off") + " from the settings");
                invalidate();
                break;
            case Z_VERIFY:
                if (RadioCheck.running()) break;
                showBanner(L.s(R.string.rd_b_verify_started));
                RadioCheck.start(ctx, true, (ok, text) -> {
                    showBanner(ok ? L.s(R.string.rd_b_verify_ok) : L.s(R.string.rd_b_verify_no));
                    invalidate();
                });
                postDelayed(this::invalidate, 300);
                break;
            case Z_LOGOS:
                LogoPacks.get(ctx).refresh(true);
                showBanner(L.s(R.string.rd_b_logos_check));
                postDelayed(this::invalidate, 1500);
                break;
            case Z_DLG_CANCEL:
                dialogCancelled();
                break;
            case Z_DLG_OK: {
                Runnable ok = dlgOk;
                dlgTitle = null;
                dlgOk = null;
                dlgCancel = null;
                if (ok != null) ok.run();
                invalidate();
                break;
            }
            default:
                break;
        }
    }

    /** Station under a touch zone (list row, strip tile or the artwork of the station on air). */
    private Station stationAt(Zone z) {
        if (z.id == Z_ROW && z.arg >= 0 && z.arg < rows.size()) return rows.get(z.arg);
        if (z.id == Z_STRIP && z.arg >= 0 && z.arg < strip.size()) return strip.get(z.arg);
        if (z.id == Z_ART) return cur();
        return null;
    }

    /**
     * Name for an FM frequency without RDS (system keyboard): the logo is then looked up with that name. An empty
     * name removes it.
     */
    private void nameDialog(int khz) {
        MediaClient m = media();
        if (m == null || khz <= 0) return;
        if (host.moving()) {
            showBanner(L.s(R.string.rd_b_moving_settings));
            return;
        }
        final android.widget.EditText in = new android.widget.EditText(ctx);
        in.setSingleLine(true);
        in.setText(m.fmUserName(khz));
        in.setSelection(in.getText().length());
        in.setHint(R.string.rd_n_hint);
        in.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        android.widget.FrameLayout box = new android.widget.FrameLayout(ctx);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(in);
        String freq = String.format(L.locale(), "%.1f", khz / 1000f);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(ctx,
                ui.day ? android.R.style.Theme_DeviceDefault_Light_Dialog_Alert : android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(L.f(R.string.rd_n_title, freq))
                .setMessage(L.s(R.string.rd_n_text))
                .setView(box)
                .setPositiveButton(L.s(R.string.rd_n_save), (dd, w) -> {
                    String n = in.getText().toString().trim();
                    m.setFmUserName(khz, n);
                    RadioStore.event(ctx, "FM name " + freq + " MHz → " + (n.isEmpty() ? "removed" : n));
                    showBanner(L.s(n.isEmpty() ? R.string.rd_b_name_removed : R.string.rd_b_name_saved));
                })
                .setNegativeButton(L.s(R.string.rd_d_cancel), null)
                .create();
        d.setOnShowListener(x -> {
            in.requestFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(in, 0);
        });
        d.show();
    }

    private void favorite(Station s) {
        MediaClient m = media();
        if (m == null) return;
        boolean added = m.toggleFavorite(s);
        RadioStore.event(ctx, (added ? "favourite added " : "favourite removed ") + Stations.logText(s));
        showBanner(L.s(added ? R.string.rd_b_fav_added : R.string.rd_b_fav_removed));
    }
}
