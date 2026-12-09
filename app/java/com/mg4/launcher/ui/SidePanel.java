package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.PhoneClient;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * Widget in place of the car when the car panel is hidden (ported from upstream 0.4.6, issue SWI132 #4). It takes the
 * same space as the car (between the temperature row and the charging buttons) with the theme colours: large clock and
 * date (no background), or a card (t.chip, 20 dp corners) with the map, the media or the phone favourites.
 * No charging animation in this mode.
 */
final class SidePanel {

    /** What the home does for the widget. */
    interface Actions {
        void openNavigation();

        void openMedia();

        void openPhone();
    }

    private final Context c;
    private final Theme t;
    private final Prefs prefs;
    private final MediaClient media;
    private final Actions actions;
    private final View root;

    private TextView clock, date, mediaTitle, mediaSub, navTitle, navSub;
    private ImageView mediaArt, mediaPlay;
    private View navIdle, navCard;
    private LinearLayout favBox;
    private Boolean phoneShown;
    private android.graphics.Bitmap artShown;
    private final PhoneClient.Listener phoneListener;

    SidePanel(Context c, Theme t, Prefs prefs, MediaClient media, Actions actions) {
        this.c = c;
        this.t = t;
        this.prefs = prefs;
        this.media = media;
        this.actions = actions;
        String kind = prefs.sideWidget();
        Diag.put("home.carPanel", "hidden · in its place " + kind);
        phoneListener = () -> {
            boolean conn = PhoneClient.get(c).phoneConnected();
            if (phoneShown == null || phoneShown != conn) fillFavs();
        };
        if (Prefs.SIDE_MAP.equals(kind)) root = map();
        else if (Prefs.SIDE_MEDIA.equals(kind)) root = media();
        else if (Prefs.SIDE_PHONE.equals(kind)) root = phone();
        else root = clock();
    }

    View view() {
        return root;
    }

    private int dp(float v) {
        return Ui.dp(c, v);
    }

    private int tp(float v) {
        return Ui.tp(c, v);
    }

    private View clock() {
        LinearLayout col = Ui.column(c);
        col.setGravity(Gravity.CENTER);
        clock = Ui.oneLine(Ui.text(c, "", 150, t.text, Ui.LIGHT));
        clock.setLetterSpacing(-0.03f);
        clock.setGravity(Gravity.CENTER);
        col.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        date = Ui.oneLine(Ui.text(c, "", 30, t.sub, Ui.REGULAR));
        col.addView(date, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        return col;
    }

    private FrameLayout card(View.OnClickListener l) {
        FrameLayout f = new FrameLayout(c);
        f.setBackground(Ui.pressable(c, t.chip, 20, t));
        f.setClickable(true);
        f.setOnClickListener(l);
        int r = dp(20);
        f.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        f.setClipToOutline(true);
        return f;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private View map() {
        FrameLayout f = card(v -> actions.openNavigation());
        Bars.MapDecor decor = new Bars.MapDecor(c);
        decor.setColors(t.map, t.road, t.roadMinor);
        f.addView(decor, new FrameLayout.LayoutParams(-1, -1));
        View veil = new View(c);
        veil.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{withAlpha(t.panel, 0xF2), withAlpha(t.panel, 0xB0), withAlpha(t.panel, 0x00)}));
        f.addView(veil, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout idle = Ui.column(c);
        idle.setGravity(Gravity.CENTER_VERTICAL);
        idle.setPadding(dp(32), dp(20), dp(32), dp(20));
        idle.addView(Ui.text(c, L.s(R.string.where_to), 36, t.text, Ui.MEDIUM));
        LinearLayout search = Ui.row(c);
        search.setGravity(Gravity.CENTER_VERTICAL);
        search.setPadding(dp(22), 0, dp(22), 0);
        search.setBackground(Ui.pressable(c, t.panel, 30, t));
        search.setClickable(true);
        search.setOnClickListener(v -> actions.openNavigation());
        // SWI69: no MG navigator, the bar opens the chosen navigator (usually CarPlay / Android Auto)
        search.addView(Ui.icon(c, R.drawable.ic_smartphone, t.sub, 26), new LinearLayout.LayoutParams(tp(26), tp(26)));
        search.addView(Ui.oneLine(Ui.text(c, L.s(R.string.nav_waiting), Ui.ts(20), t.sub, Ui.REGULAR)),
                Ui.margins(Ui.lpWeight(0, -2, 1), dp(14), 0, 0, 0));
        idle.addView(search, Ui.margins(new LinearLayout.LayoutParams(dp(480), tp(64)), 0, dp(18), 0, 0));
        navIdle = idle;
        f.addView(idle, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout guide = Ui.row(c);
        guide.setGravity(Gravity.CENTER_VERTICAL);
        guide.setPadding(dp(32), dp(20), dp(32), dp(20));
        guide.addView(Ui.icon(c, R.drawable.ic_turn, t.text, 56));
        LinearLayout txt = Ui.column(c);
        navTitle = Ui.oneLine(Ui.text(c, "", 36, t.text, Ui.MEDIUM));
        navSub = Ui.oneLine(Ui.text(c, "", 20, t.sub, Ui.REGULAR));
        txt.addView(navTitle);
        txt.addView(navSub, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(6), 0, 0));
        guide.addView(txt, Ui.margins(Ui.lpWeight(0, -2, 1), dp(22), 0, 0, 0));
        guide.setVisibility(View.GONE);
        navCard = guide;
        f.addView(guide, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private View media() {
        FrameLayout f = card(v -> actions.openMedia());
        LinearLayout row = Ui.row(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), dp(20), dp(24), dp(20));
        FrameLayout art = new FrameLayout(c);
        art.setBackground(Ui.round(t.panel, dp(18)));
        art.setClipToOutline(true);
        mediaArt = Ui.icon(c, R.drawable.ic_music, t.sub, 56);
        mediaArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(mediaArt, new FrameLayout.LayoutParams(-1, -1));
        row.addView(art, new LinearLayout.LayoutParams(dp(150), dp(150)));
        LinearLayout col = Ui.column(c);
        mediaTitle = Ui.oneLine(Ui.text(c, "", 30, t.text, Ui.MEDIUM));
        mediaSub = Ui.oneLine(Ui.text(c, "", 20, t.sub, Ui.REGULAR));
        col.addView(mediaTitle);
        col.addView(mediaSub, Ui.margins(new LinearLayout.LayoutParams(-2, -2), 0, dp(4), 0, 0));
        LinearLayout ctl = Ui.row(c);
        ctl.setGravity(Gravity.CENTER_VERTICAL);
        ctl.addView(Ui.iconButton(c, t, R.drawable.ic_prev, t.text, 0, 60, 28, 30, L.s(R.string.previous), v -> media.skip(false)));
        FrameLayout pp = Ui.iconButton(c, t, R.drawable.ic_play, t.panel, t.text, 68, 30, 34, L.s(R.string.play_pause), v -> media.playPause());
        mediaPlay = (ImageView) pp.getChildAt(0);
        ctl.addView(pp, Ui.margins(Ui.lp(-2, -2), dp(10), 0, dp(10), 0));
        ctl.addView(Ui.iconButton(c, t, R.drawable.ic_next, t.text, 0, 60, 28, 30, L.s(R.string.next), v -> media.skip(true)));
        col.addView(ctl, Ui.margins(new LinearLayout.LayoutParams(-2, -2), -dp(10), dp(14), 0, 0));
        row.addView(col, Ui.margins(Ui.lpWeight(0, -2, 1), dp(24), 0, 0, 0));
        f.addView(row, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private View phone() {
        FrameLayout f = card(v -> actions.openPhone());
        LinearLayout col = Ui.column(c);
        col.setPadding(dp(24), dp(18), dp(24), dp(18));
        TextView lbl = Ui.text(c, L.s(R.string.tile_phone).toUpperCase(L.locale()), 13, t.sub, Ui.MEDIUM);
        lbl.setLetterSpacing(0.08f);
        col.addView(lbl);
        favBox = Ui.column(c);
        col.addView(favBox, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, dp(12), 0, 0));
        f.addView(col, new FrameLayout.LayoutParams(-1, -1));
        PhoneClient.get(c).start(phoneListener);
        fillFavs();
        return f;
    }

    /** Phone favourites (the same as in the bar tile), two per row. */
    private void fillFavs() {
        if (favBox == null) return;
        favBox.removeAllViews();
        PhoneClient pc = PhoneClient.get(c);
        boolean conn = pc.phoneConnected();
        phoneShown = conn;
        java.util.List<String[]> favs = prefs.tileContacts();
        int h = tp(64);
        if (!conn || favs.isEmpty()) {
            favBox.addView(Ui.text(c, L.s(conn ? R.string.tile_hint_contacts : R.string.tile_connect_phone), 20, t.sub, Ui.REGULAR));
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < favs.size() && i < 6; i++) {
            if (i % 2 == 0) {
                row = Ui.row(c);
                favBox.addView(row, Ui.margins(new LinearLayout.LayoutParams(-1, h), 0, i == 0 ? 0 : dp(10), 0, 0));
            }
            String[] fv = favs.get(i);
            LinearLayout chip = Ui.row(c);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(8), 0, dp(14), 0);
            chip.setBackground(Ui.pressable(c, t.panel, 18, t));
            chip.setClickable(true);
            chip.setContentDescription(fv[0]);
            TextView ini = Ui.text(c, initials(fv[0]), Ui.ts(18), t.text, Ui.MEDIUM);
            ini.setGravity(Gravity.CENTER);
            ini.setBackground(Ui.round(t.chip, dp(100)));
            chip.addView(ini, new LinearLayout.LayoutParams(h - dp(16), h - dp(16)));
            chip.addView(Ui.oneLine(Ui.text(c, firstName(fv[0]), Ui.ts(20), t.text, Ui.MEDIUM)),
                    Ui.margins(Ui.lpWeight(0, -2, 1), dp(12), 0, 0, 0));
            chip.setOnClickListener(v -> pc.call(fv[1], ok -> {
                if (!ok) android.widget.Toast.makeText(c, L.s(R.string.tile_call_failed), android.widget.Toast.LENGTH_SHORT).show();
            }));
            row.addView(chip, Ui.margins(Ui.lpWeight(0, -1, 1), i % 2 == 0 ? 0 : dp(10), 0, 0, 0));
        }
        if (row != null && row.getChildCount() == 1) row.addView(new View(c), Ui.margins(Ui.lpWeight(0, -1, 1), dp(10), 0, 0, 0));
    }

    private static String initials(String name) {
        StringBuilder sb = new StringBuilder();
        for (String w : name.trim().split("\\s+")) {
            if (w.isEmpty()) continue;
            int cp = w.codePointAt(0);
            if (Character.isLetterOrDigit(cp)) sb.appendCodePoint(Character.toUpperCase(cp));
            if (sb.length() >= 2) break;
        }
        return sb.length() == 0 ? "?" : sb.toString();
    }

    private static String firstName(String name) {
        String n = name.trim();
        int sp = n.indexOf(' ');
        return sp > 0 && sp < n.length() - 1 ? n.substring(0, sp) : n;
    }

    // ---- updates from the home --------------------------------------------------------------------------------------

    /** Every minute: same time text as the car panel clock, and the long date. */
    void onClock(CharSequence time, Date now) {
        if (clock == null) return;
        clock.setText(time);
        date.setText(new SimpleDateFormat("EEEE d MMMM", L.locale()).format(now));
    }

    /** Guidance on (next maneuver text) or idle ("Where to?"). */
    void onNav(boolean guiding, String title, String sub) {
        if (navIdle == null) return;
        navIdle.setVisibility(guiding ? View.GONE : View.VISIBLE);
        navCard.setVisibility(guiding ? View.VISIBLE : View.GONE);
        navTitle.setText(title);
        navSub.setText(sub);
    }

    void onMedia(MediaClient.State m, String sourceLabel, int sourceIcon) {
        if (mediaTitle == null) return;
        mediaTitle.setText(m.title.isEmpty() ? sourceLabel : m.title);
        mediaSub.setText(sourceLabel + (m.subtitle.isEmpty() ? "" : " · " + m.subtitle));
        mediaPlay.setImageResource(m.playing ? R.drawable.ic_pause : R.drawable.ic_play);
        boolean radio = m.source == MediaClient.SRC_RADIO;
        android.graphics.Bitmap img = radio ? m.logo : m.art;
        if (img != null) {
            if (img != artShown) {
                mediaArt.clearColorFilter();
                mediaArt.setPadding(0, 0, 0, 0);
                mediaArt.setScaleType(radio ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
                mediaArt.setImageBitmap(img);
                artShown = img;
            }
        } else {
            artShown = null;
            int pad = dp(40);
            mediaArt.setPadding(pad, pad, pad, pad);
            mediaArt.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mediaArt.setColorFilter(t.sub, android.graphics.PorterDuff.Mode.SRC_IN);
            mediaArt.setImageResource(sourceIcon);
        }
    }

    /** The home leaves the window: no more phone updates. */
    void detach() {
        if (favBox != null) PhoneClient.get(c).stop(phoneListener);
    }
}
