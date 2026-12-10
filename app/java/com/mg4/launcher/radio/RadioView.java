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
 * Radio screen (1920×720), layout of MG4 Radio: on the left the station on air (FM/DAB at the top, logo in the tile as
 * the launcher's radio tile, round controls, strip of favourites or most played at the bottom), on the right the list
 * always visible with the Favourites / FM / DAB filters, the gear and the X. Drawn by hand on a Canvas; touches go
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
            Z_DLG_OK = 40, Z_DLG_CANCEL = 41, Z_BLOCK = 42;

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
    private Runnable dlgOk;
    private String banner;
    private long bannerUntil;
    // touches
    private Zone down;
    private float downX, downY, downScroll, downStrip;
    private boolean dragging;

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
            dlgTitle = null;
            dlgOk = null;
            invalidate();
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
        return Stations.dab(s) ? "DAB+" : Stations.freq(s) + " MHz";
    }

    private static String detail(Station s) {
        if (Stations.dab(s)) {
            String ch = Stations.channelName(s);
            return "DAB+" + (ch.isEmpty() ? "" : " " + ch) + (s.ensemble.isEmpty() ? "" : " · " + s.ensemble);
        }
        return "FM " + Stations.freq(s) + " MHz";
    }

    // ---- left: station on air ---------------------------------------------------------------------------------------

    private void left() {
        ui.panel(24, 24, 1220, 696);
        if (!ready()) {
            notReady();
            return;
        }
        int band = band();
        float pad = 6, bw = 130, bh = 60;
        ui.rect(56, 52, 56 + pad * 2 + bw * 2, 52 + bh + pad * 2, 20, ui.chip);
        String[] names = {"FM", "DAB"};
        int[] bands = {MediaClient.BAND_FM, MediaClient.BAND_DAB};
        for (int i = 0; i < 2; i++) {
            float bx = 56 + pad + i * bw;
            boolean on = bands[i] == band;
            if (on) ui.rect(bx, 52 + pad, bx + bw, 52 + pad + bh, 16, ui.text);
            ui.textC(names[i], bx + bw / 2, 52 + pad + bh / 2 + 10, 26, on ? ui.panel : ui.sub, Painter.MED);
            zones.add(new Zone(bx, 46, bx + bw, 52 + bh + pad * 2 + 6, Z_BAND, bands[i]));
        }
        Station cur = cur();
        float x = 292, maxW = 1188 - 200 - 24 - x;
        if (cur == null) {
            ui.rect(56, 150, 256, 350, 40, ui.chip);
            ui.icon("radio", 156, 250, 90, ui.sub);
            ui.textFit(L.s(R.string.rd_r_none_title), x, 206, 44, maxW, ui.text, Painter.MED);
            ui.wrap(L.s(R.string.rd_r_none_text), x, 262, 24, maxW, 34, ui.sub, Painter.REG);
        } else {
            logoTile(cur, st.logo, 56, 150, 200);
            ui.textFit(label(cur), x, 206, 64, maxW, ui.text, Painter.MED);
            chips(cur, x, 234, 1188 - x);
            String text = st.subtitle == null ? "" : st.subtitle;
            if (!text.isEmpty()) {
                ui.c.save();
                ui.c.clipRect(x, 286, 1190, 370);
                ui.wrap(text, x, 316, 24, 1188 - x, 34, ui.text, Painter.MED);
                ui.c.restore();
            }
            corner(cur);
        }

        // round controls in a row: favourite, previous, play/pause, next, refresh list
        float cy = 428, small = 48, big = 66;
        float sx = x + small, px = sx + 120, cx = px + 132, nx = cx + 132, ax = nx + 132;
        MediaClient m = media();
        if (cur != null && m != null) {
            boolean fav = m.isFavorite(cur);
            ui.circle(sx, cy, small, ui.chip);
            ui.icon(fav ? "starf" : "star", sx, cy, 32, fav ? ui.warm : ui.text);
            zones.add(new Zone(sx - small, cy - small, sx + small, cy + small, Z_STAR, 0));
        }
        ui.circle(px, cy, small, ui.chip);
        ui.icon("prev", px, cy, 28, ui.text);
        zones.add(new Zone(px - small, cy - small, px + small, cy + small, Z_PREV, 0));
        ui.circle(cx, cy, big, ui.text);
        ui.icon(st.playing ? "pause" : "play", cx, cy, 40, ui.panel);
        zones.add(new Zone(cx - big, cy - big, cx + big, cy + big, Z_PLAY, 0));
        ui.circle(nx, cy, small, ui.chip);
        ui.icon("next", nx, cy, 28, ui.text);
        zones.add(new Zone(nx - small, cy - small, nx + small, cy + small, Z_NEXT, 0));
        ui.circle(ax, cy, small, ui.chip);
        ui.icon("refresh", ax, cy, 30, st.scanning ? ui.sub : ui.text);
        if (!st.scanning) zones.add(new Zone(ax - small, cy - small, ax + small, cy + small, Z_REFRESH, 1));

        ui.line(56, 511, 1188, ui.track);
        strip(cur);
    }

    /** Labels under the name: band and channel/frequency, DAB multiplex, genre (if the station sends it), paused. */
    private void chips(Station cur, float x, float y, float maxW) {
        List<String> l = new ArrayList<>();
        if (Stations.dab(cur)) {
            String ch = Stations.channelName(cur);
            l.add("DAB+" + (ch.isEmpty() ? "" : " " + ch));
            if (!cur.ensemble.isEmpty()) l.add(cur.ensemble);
        } else {
            l.add("FM " + Stations.freq(cur) + " MHz");
        }
        int g = Stations.genre(st.radioPty);
        String gn = genreName(g);
        if (g != Stations.G_NONE) l.add(gn);
        if (!st.playing) l.add(L.s(R.string.rd_r_paused));
        float end = x + maxW;
        for (int i = 0; i < l.size(); i++) {
            String t = l.get(i);
            float w = ui.width(t, 20, Painter.MED) + 32;
            if (x + w > end) break;
            boolean soft = i > 0 && (i == l.size() - 1 && !st.playing || g != Stations.G_NONE && t.equals(gn));
            ui.rect(x, y, x + w, y + 40, 12, ui.chip);
            ui.text(t, x + 16, y + 27, 20, soft ? ui.sub : ui.text, Painter.MED);
            x += w + 10;
        }
    }

    private static String genreName(int g) {
        int[] ids = {R.string.rd_gen_0, R.string.rd_gen_1, R.string.rd_gen_2, R.string.rd_gen_3, R.string.rd_gen_4,
                R.string.rd_gen_5, R.string.rd_gen_6, R.string.rd_gen_7, R.string.rd_gen_8};
        return g >= 0 && g < ids.length ? L.s(ids[g]) : "";
    }

    /**
     * Tile at the top right: an icon of the station genre (news, sport, music...) with its name; if the station does
     * not send the genre, the radio icon with frequency or channel.
     */
    private void corner(Station cur) {
        float l = 1000, t = 52, n = 188;
        int g = Stations.genre(st.radioPty);
        ui.rect(l, t, l + n, t + n, 22, ui.chip);
        ui.icon(Stations.genreIcon(g), l + n / 2, t + 78, 76, g == Stations.G_NONE ? ui.sub : ui.text);
        String lab = g != Stations.G_NONE ? genreName(g) : Stations.dab(cur) ? ("DAB+ " + Stations.channelName(cur)).trim()
                : Stations.freq(cur) + " MHz";
        ui.c.save();
        ui.c.clipRect(l + 8, t, l + n - 8, t + n);
        ui.textC(lab, l + n / 2, t + 158, 20, ui.sub, Painter.MED);
        ui.c.restore();
    }

    // ---- strip at the bottom: favourites, or the most played when there are none -----------------------------------

    private static final float SL = 40, SR = 1204, STEP = 143;
    private final List<Station> strip = new ArrayList<>();
    private float stripScroll;

    private void strip(Station cur) {
        strip.clear();
        boolean recent = st.favorites.isEmpty();
        strip.addAll(recent ? Listened.top(ctx, 12) : st.favorites);
        String head = recent ? L.s(R.string.rd_st_recent) : L.s(R.string.rd_l_fav);
        ui.text(head.toUpperCase(L.locale()), 56, 541, 18, ui.sub, Painter.MED);
        if (strip.isEmpty()) {
            ui.text(L.s(R.string.rd_st_empty), 56, 612, 22, ui.sub, Painter.REG);
            return;
        }
        float max = Math.max(0, strip.size() * STEP - (SR - SL - 16));
        stripScroll = Math.max(0, Math.min(max, stripScroll));
        if (max > 0) ui.textR(L.s(R.string.rd_st_more) + " ›", 1188, 541, 18, ui.sub, Painter.REG);
        zones.add(new Zone(SL, 548, SR, 690, Z_STRIP, -1));
        ui.c.save();
        ui.c.clipRect(SL, 544, SR, 690);
        for (int i = 0; i < strip.size(); i++) {
            float bx = 56 + i * STEP - stripScroll;
            if (bx + STEP < SL || bx > SR) continue;
            Station s = strip.get(i);
            float tx = bx + 16, n = 90;
            boolean on = cur != null && Stations.same(s, cur);
            if (on) {
                ui.rect(tx - 5, 552 - 5, tx + n + 5, 552 + n + 5, n * .2f + 5, ui.text);
                ui.rect(tx - 2, 552 - 2, tx + n + 2, 552 + n + 2, n * .2f + 2, ui.panel);
            }
            logoTile(s, logoOf(s), tx, 552, n);
            ui.textC(cut(label(s), 17, STEP - 14), bx + 16 + n / 2, 670, 17, ui.text, Painter.MED);
            zones.add(new Zone(Math.max(SL, bx), 548, Math.min(SR, bx + STEP), 690, Z_STRIP, i));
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
        ui.circle(622, 190, 86, ui.chip);
        ui.icon("radiooff", 622, 190, 92, ui.text);
        ui.textC(L.s(why == NO_SERVICE ? R.string.rd_r_off_absent : R.string.rd_r_off_title), 622, 340, 40, ui.text, Painter.MED);
        if (why != NO_SERVICE) {
            float y = 392;
            String t = L.s(R.string.rd_r_off_text);
            float w = 1000;
            StringBuilder row = new StringBuilder();
            for (String word : t.split("\\s+")) {   // centred, wrapped on words
                String next = row.length() == 0 ? word : row + " " + word;
                if (ui.width(next, 24, Painter.REG) > w && row.length() > 0) {
                    ui.textC(row.toString(), 622, y, 24, ui.sub, Painter.REG);
                    y += 34;
                    row = new StringBuilder(word);
                } else row = new StringBuilder(next);
            }
            if (row.length() > 0) ui.textC(row.toString(), 622, y, 24, ui.sub, Painter.REG);
        }
        ui.button(L.s(R.string.rd_r_retry), 302, 470, 300, 80, true, why != NO_SERVICE);
        zones.add(new Zone(302, 470, 602, 550, Z_RETRY, 0));
        boolean has = RadioGuard.hasOriginal(ctx);
        ui.button(L.s(R.string.rd_r_original), 626, 470, 320, 80, false, has);
        if (has) zones.add(new Zone(626, 470, 946, 550, Z_ORIGINAL, 0));
    }

    /** Logo in the light tile as the launcher; without a logo, the initials. */
    private void logoTile(Station s, Bitmap b, float x, float y, float n) {
        ui.rect(x, y, x + n, y + n, n * .2f, ui.chip);
        float p = n * .14f;
        if (b != null) {
            ui.bitmapRound(b, x + p, y + p, n - 2 * p, n - 2 * p, (n - 2 * p) * .2f);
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

    // ---- right: list ----------------------------------------------------------------------------------------------

    private static final float LL = 1260, LR = 1880, LT = 176, LB = 682, ROW = 84;

    private void right() {
        ui.panel(1244, 24, 1896, 696);
        int[] names = {R.string.rd_f_fav, R.string.rd_f_fm, R.string.rd_f_dab};
        float x = 1272;
        for (int i = 0; i < 3; i++) {
            String lab = L.s(names[i]);
            float w = ui.width(lab, 24, Painter.MED) + 44;
            boolean on = i == filter;
            ui.rect(x, 46, x + w, 100, 14, on ? ui.text : ui.chip);
            ui.text(lab, x + 22, 82, 24, on ? ui.panel : ui.text, Painter.MED);
            zones.add(new Zone(x, 40, x + w, 106, Z_FILTER, i));
            x += w + 10;
        }
        // gear and X (the X in the same place and size as the climate screen)
        ui.rect(1724, 40, 1796, 112, 20, ui.chip);
        ui.icon("gear", 1760, 76, 30, ui.text);
        zones.add(new Zone(1720, 36, 1800, 116, Z_GEAR, 0));
        ui.rect(1808, 40, 1880, 112, 20, ui.chip);
        ui.iconBox("x", 1817, 56, 54, 40, ui.sub);
        zones.add(new Zone(1804, 36, 1884, 116, Z_CLOSE, 0));

        rows.clear();
        rows.addAll(filter == F_FAV ? st.favorites : filter == F_FM ? st.fm : st.dab);
        boolean ok = ready();
        String head;
        if (!ok) head = L.s(R.string.rd_l_fav_waiting);
        else if (filter == F_FAV) head = L.s(R.string.rd_l_fav).toUpperCase(L.locale()) + " · " + rows.size();
        else head = L.f(filter == F_FM ? R.string.rd_l_fm : R.string.rd_l_dab, rows.size()).toUpperCase(L.locale());
        ui.textFit(head, 1276, 158, 20, 400, ui.sub, Painter.MED);
        if (ok && st.scanning) ui.textR(L.s(R.string.rd_l_searching), 1864, 158, 20, ui.sub, Painter.MED);
        if (rows.isEmpty()) {
            int msg = !ok ? R.string.rd_l_empty_wait : filter == F_FAV ? R.string.rd_l_empty_fav : R.string.rd_l_empty_list;
            ui.wrap(L.s(msg), 1284, 240, 24, 570, 34, ui.sub, Painter.REG);
            return;
        }
        float max = Math.max(0, rows.size() * ROW - (LB - LT - 10));
        scroll = Math.max(0, Math.min(max, scroll));
        zones.add(new Zone(LL, LT, LR, LB, Z_LIST, -1));
        ui.c.save();
        ui.c.clipRect(LL, LT, LR, LB);
        MediaClient m = media();
        Station cur = cur();
        for (int i = 0; i < rows.size(); i++) {
            float y = LT + 10 + i * ROW - scroll;
            if (y + ROW < LT || y > LB) continue;
            Station s = rows.get(i);
            boolean on = ok && cur != null && Stations.same(s, cur);
            if (on) ui.rect(1274, y - 8, 1864, y + 70, 16, ui.chip);
            logoTile(s, logoOf(s), 1284, y, 56);
            ui.textFit(label(s), 1356, y + 28, 26, 430, ok ? ui.text : ui.sub, Painter.MED);
            ui.textFit(detail(s), 1356, y + 58, 20, 430, ui.sub, Painter.REG);
            float top = Math.max(LT, y - 8), bot = Math.min(LB, y + 76);
            if (on) ui.icon(st.playing ? "radio" : "pause", 1834, y + 28, 28, ui.text);
            else if (ok) {
                boolean fav = filter == F_FAV || m != null && m.isFavorite(s);
                ui.icon(fav ? "starf" : "star", 1834, y + 28, 26, fav ? ui.warm : ui.sub);
                zones.add(new Zone(1796, top, 1872, bot, Z_ROW_STAR, i));
            }
            zones.add(new Zone(1274, top, on || !ok ? 1872 : 1794, bot, Z_ROW, i));
        }
        ui.c.restore();
        if (max > 0) {   // thin scroll bar
            float h = (LB - LT) * (LB - LT) / (rows.size() * ROW + 10);
            float t = LT + (LB - LT - h) * (scroll / max);
            ui.rect(1884, t, 1888, t + h, 2, ui.track);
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
        for (String cc : lg.installed().keySet()) have.append(have.length() == 0 ? "" : ", ").append(cc);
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
            ui.button(L.s(R.string.rd_d_cancel), 560, 476, 380, 72, false, true);
            ui.button(L.s(R.string.rd_d_confirm), 980, 476, 380, 72, true, true);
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
        dlgTitle = title;
        dlgText = text;
        dlgOk = ok;
        invalidate();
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
                return true;
            case MotionEvent.ACTION_MOVE:
                if (down != null && down.id == Z_STRIP) {   // strip at the bottom: horizontal scroll
                    if (!dragging && Math.abs(x - downX) > 18) dragging = true;
                    if (dragging) {
                        stripScroll = downStrip - (x - downX);
                        invalidate();
                    }
                } else if (down != null && (down.id == Z_ROW || down.id == Z_ROW_STAR || down.id == Z_LIST)) {
                    if (!dragging && Math.abs(y - downY) > 18) dragging = true;
                    if (dragging) {
                        scroll = downScroll - (y - downY);
                        invalidate();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) {
                    Zone z = find(x, y);
                    if (z != null && down != null && z.id == down.id && z.arg == down.arg) click(z);
                }
                down = null;
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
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
                dlgTitle = null;
                dlgOk = null;
                invalidate();
                break;
            case Z_DLG_OK: {
                Runnable ok = dlgOk;
                dlgTitle = null;
                dlgOk = null;
                if (ok != null) ok.run();
                invalidate();
                break;
            }
            default:
                break;
        }
    }

    private void favorite(Station s) {
        MediaClient m = media();
        if (m == null) return;
        boolean added = m.toggleFavorite(s);
        RadioStore.event(ctx, (added ? "favourite added " : "favourite removed ") + Stations.logText(s));
        showBanner(L.s(added ? R.string.rd_b_fav_added : R.string.rd_b_fav_removed));
    }
}
