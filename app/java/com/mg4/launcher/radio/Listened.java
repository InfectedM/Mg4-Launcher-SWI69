package com.mg4.launcher.radio;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.MediaClient.Station;
import com.mg4.launcher.svc.StationLogos;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Most played stations, for the strip at the bottom of the radio screen when there are no favourites (from MG4 Radio's
 * Ascolti). Counted only with the screen open and the radio on air. Kept in the launcher storage, never in the logs.
 */
final class Listened {
    private static final int KEEP = 30, MIN_S = 60;
    private static final long MAX_STEP_MS = 30_000, SAVE_MS = 60_000;

    private static List<Entry> cache;
    private static Station lastSt;
    private static long lastAt, lastSave;

    private static final class Entry {
        Station st;
        long seconds, at;
    }

    private Listened() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().createDeviceProtectedStorageContext()
                .getSharedPreferences("mg4radio-listened", Context.MODE_PRIVATE);
    }

    /** At every new state (main thread). */
    static synchronized void seen(Context c, Station cur, boolean playing) {
        long now = SystemClock.uptimeMillis();
        boolean same = cur != null && lastSt != null && Stations.same(cur, lastSt);
        if (same && playing && lastAt > 0) {
            long step = Math.min(MAX_STEP_MS, now - lastAt);
            if (step > 0) add(c, cur, step);
        }
        if (!same && lastSt != null) save(c);
        lastSt = playing ? cur : null;
        lastAt = lastSt == null ? 0 : now;
        if (now - lastSave > SAVE_MS) save(c);
    }

    /** The most played, from the most played (at least one minute). */
    static synchronized List<Station> top(Context c, int n) {
        List<Entry> l = new ArrayList<>(load(c));
        Collections.sort(l, (a, b) -> Long.compare(b.seconds, a.seconds));
        List<Station> out = new ArrayList<>();
        for (Entry e : l) {
            if (e.seconds < MIN_S) continue;
            out.add(e.st);
            if (out.size() >= n) break;
        }
        return out;
    }

    private static void add(Context c, Station s, long ms) {
        List<Entry> l = load(c);
        Entry hit = null;
        for (Entry e : l) if (Stations.same(e.st, s)) hit = e;
        if (hit == null) {
            hit = new Entry();
            hit.st = copy(s);
            l.add(hit);
        } else if (!s.name.isEmpty() && !s.name.equals(hit.st.name)) {
            hit.st.name = s.name;   // name updated (RDS sometimes arrives later)
            hit.st.key = StationLogos.key(hit.st.band, hit.st.sid, hit.st.khz, hit.st.name);
            hit.st.logo = null;
        }
        hit.seconds += Math.max(1, ms / 1000);
        hit.at = System.currentTimeMillis();
    }

    private static Station copy(Station s) {
        Station o = new Station();
        o.band = s.band;
        o.khz = s.khz;
        o.sid = s.sid;
        o.eid = s.eid;
        o.index = s.index;
        o.pty = s.pty;
        o.type = s.type;
        o.channel = s.channel;
        o.name = s.name;
        o.ensemble = s.ensemble;
        o.key = StationLogos.key(o.band, o.sid, o.khz, o.name);
        return o;
    }

    private static List<Entry> load(Context c) {
        if (cache != null) return cache;
        cache = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("list", "[]"));
            for (int i = 0; i < a.length() && i < KEEP; i++) {
                JSONObject o = a.getJSONObject(i);
                JSONObject so = o.getJSONObject("st");
                Station st = new Station();
                st.band = so.optInt("band", MediaClient.BAND_FM);
                st.khz = so.optInt("khz");
                st.sid = so.optLong("sid");
                st.eid = so.optInt("eid");
                st.index = so.optInt("index");
                st.pty = so.optInt("pty");
                st.type = so.optInt("type");
                st.channel = so.optInt("channel");
                st.name = so.optString("name", "");
                st.ensemble = so.optString("ensemble", "");
                st.key = StationLogos.key(st.band, st.sid, st.khz, st.name);
                Entry e = new Entry();
                e.st = st;
                e.seconds = o.optLong("s");
                e.at = o.optLong("at");
                boolean valid = Stations.dab(st) ? st.sid != 0 || !st.name.isEmpty() : st.khz >= 64_000 && st.khz <= 108_100;
                if (valid) cache.add(e);
            }
        } catch (Throwable e) {
            cache.clear();
        }
        return cache;
    }

    private static void save(Context c) {
        lastSave = SystemClock.uptimeMillis();
        List<Entry> l = load(c);
        if (l.size() > KEEP) {
            Collections.sort(l, (a, b) -> Long.compare(b.seconds, a.seconds));
            while (l.size() > KEEP) l.remove(l.size() - 1);
        }
        try {
            JSONArray a = new JSONArray();
            for (Entry e : l) {
                JSONObject so = new JSONObject().put("band", e.st.band).put("khz", e.st.khz).put("sid", e.st.sid).put("eid", e.st.eid)
                        .put("index", e.st.index).put("pty", e.st.pty).put("type", e.st.type).put("channel", e.st.channel)
                        .put("name", e.st.name).put("ensemble", e.st.ensemble);
                a.put(new JSONObject().put("st", so).put("s", e.seconds).put("at", e.at));
            }
            sp(c).edit().putString("list", a.toString()).apply();
        } catch (Throwable ignored) {
        }
    }
}
