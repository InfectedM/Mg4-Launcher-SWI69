package com.mg4.launcher.radio;

import com.mg4.launcher.L;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.MediaClient.Station;

/** Station helpers of the radio screen (from MG4 Radio's Stazione), over the launcher's {@link Station}. */
final class Stations {
    private Stations() {
    }

    static boolean dab(Station s) {
        return s.band == MediaClient.BAND_DAB;
    }

    /** Same station: FM by frequency, DAB by service (and ensemble when both have it); names only without ids. */
    static boolean same(Station a, Station b) {
        if (a == null || b == null || dab(a) != dab(b)) return false;
        if (dab(a)) {
            if (a.sid != 0 && b.sid != 0) return a.sid == b.sid && (a.eid == 0 || b.eid == 0 || a.eid == b.eid);
            return !a.name.isEmpty() && a.name.equalsIgnoreCase(b.name);
        }
        return a.khz == b.khz;
    }

    /** Frequency "101,5" (FM) or DAB channel. */
    static String freq(Station s) {
        if (dab(s)) return channelName(s);
        return s.khz <= 0 ? "" : String.format(L.locale(), "%.1f", s.khz / 1000f);
    }

    /** DAB channel from the frequency (e.g. 225648 kHz → 12B), if known. */
    static String channelName(Station s) {
        int f = s.khz;
        if (f <= 0) return "";
        for (String[] c : CHANNELS) if (Math.abs(Integer.parseInt(c[1]) - f) < 10) return c[0];
        return "";
    }

    /** Band III channels (frequencies in kHz). */
    private static final String[][] CHANNELS = {
            {"5A", "174928"}, {"5B", "176640"}, {"5C", "178352"}, {"5D", "180064"}, {"6A", "181936"}, {"6B", "183648"},
            {"6C", "185360"}, {"6D", "187072"}, {"7A", "188928"}, {"7B", "190640"}, {"7C", "192352"}, {"7D", "194064"},
            {"8A", "195936"}, {"8B", "197648"}, {"8C", "199360"}, {"8D", "201072"}, {"9A", "202928"}, {"9B", "204640"},
            {"9C", "206352"}, {"9D", "208064"}, {"10A", "209936"}, {"10N", "210096"}, {"10B", "211648"}, {"10C", "213360"},
            {"10D", "215072"}, {"11A", "216928"}, {"11N", "217088"}, {"11B", "218640"}, {"11C", "220352"}, {"11D", "222064"},
            {"12A", "223936"}, {"12N", "224096"}, {"12B", "225648"}, {"12C", "227360"}, {"12D", "229072"}, {"13A", "230784"},
            {"13B", "232496"}, {"13C", "234208"}, {"13D", "235776"}, {"13E", "237488"}, {"13F", "239200"}};

    // ---- genre from the PTY code (European RDS table, the same for DAB) ---------------------------------------------

    static final int G_NONE = -1, G_NEWS = 0, G_SPORT = 1, G_TALK = 2, G_POP = 3, G_ROCK = 4, G_CLASSIC = 5, G_JAZZ = 6,
            G_MUSIC = 7, G_TRAFFIC = 8;

    /** Genre of the PTY code, G_NONE if the station does not send it (PTY 0 or out of the table). */
    static int genre(int pty) {
        switch (pty) {
            case 1: case 2: case 3: case 17: return G_NEWS;
            case 4: return G_SPORT;
            case 5: case 6: case 7: case 8: case 9: case 18: case 19: case 20: case 21: case 23: case 29: return G_TALK;
            case 10: case 12: case 27: return G_POP;
            case 11: return G_ROCK;
            case 13: case 14: return G_CLASSIC;
            case 24: return G_JAZZ;
            case 15: case 25: case 26: case 28: return G_MUSIC;
            case 16: case 22: return G_TRAFFIC;
            default: return G_NONE;
        }
    }

    /** Icon of the genre (Painter.icon). */
    static String genreIcon(int g) {
        switch (g) {
            case G_NEWS: return "news";
            case G_SPORT: return "ball";
            case G_TALK: return "talk";
            case G_TRAFFIC: return "road";
            case G_NONE: return "radio";
            default: return "note";
        }
    }

    /** For the logs: band and frequency/service, nothing else. */
    static String logText(Station s) {
        if (s == null) return "none";
        return dab(s) ? "DAB " + (s.name.isEmpty() ? "?" : s.name) + " (sid " + Long.toHexString(s.sid) + ")"
                : "FM " + freq(s) + (s.name.isEmpty() ? "" : " " + s.name);
    }
}
