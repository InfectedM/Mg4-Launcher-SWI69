package com.mg4.launcher.energy;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Log of the AC and DC charges and curve of the DC charges (from MG4 Energia, Ricariche).
 * <ul>
 *   <li>Fed by {@link EnergyReader} at every reading, on its worker thread, also with the screen closed: every 2 s in
 *       DC, every 10 s in AC, every 30 s when not charging.</li>
 *   <li>kWh: the car does not give the charged energy, so the power (pack voltage × current) is integrated over time.
 *       If more than 90 s pass between two readings (infotainment off, launcher restarted) that stretch is not counted
 *       and the charge is marked "partial": no invented kWh.</li>
 *   <li>DC curve: one point (percentage, kW lightly filtered) every 1.5 s. The curves of the last 30 DC charges are kept.</li>
 *   <li>Data only in the launcher (private folder energy-charges/), kept 400 days. Never times or lists in the logs:
 *       only technical counts in the check line.</li>
 * </ul>
 */
final class ChargeLog {
    /** One saved charge. */
    static final class Session {
        long start, end;
        boolean dc, partial;
        float socFrom = Float.NaN, socTo = Float.NaN, kwh, maxKw;
        int points;

        int minutes() {
            return (int) Math.max(0, (end - start + 30_000) / 60_000);
        }

        String csv() {
            return String.format(Locale.US, "%d,%d,%s,%d,%.3f,%.1f,%.1f,%.1f,%d,%d", start, end, dc ? "DC" : "AC",
                    Math.max(0, (end - start) / 1000), kwh, socFrom, socTo, maxKw, partial ? 1 : 0, points);
        }

        static Session parse(String line) {
            String[] p = line.split(",");
            if (p.length < 10) return null;
            try {
                Session s = new Session();
                s.start = Long.parseLong(p[0]);
                s.end = Long.parseLong(p[1]);
                s.dc = "DC".equals(p[2]);
                s.kwh = Float.parseFloat(p[4]);
                s.socFrom = Float.parseFloat(p[5]);
                s.socTo = Float.parseFloat(p[6]);
                s.maxKw = Float.parseFloat(p[7]);
                s.partial = "1".equals(p[8]);
                s.points = Integer.parseInt(p[9]);
                return s.end >= s.start && s.start > 0 ? s : null;
            } catch (RuntimeException e) {
                return null;
            }
        }
    }

    /** Stretch without readings beyond which nothing is integrated. */
    static final long GAP_MS = 90_000;
    /** Charges shorter than this and with less energy are not saved (cable plugged and unplugged). */
    static final long MIN_MS = 60_000;
    static final float MIN_KWH = 0.05f;
    static final long KEEP_MS = 400L * 24 * 3600 * 1000;
    static final int KEEP_CURVES = 30, MAX_POINTS = 4000;
    static final float MAX_KW = 400f;
    private static final long POINT_MS = 1500;
    private static final float FILTER = 0.35f;
    static final String CSV_HEADER = "start,end,type,duration_s,kwh,percent_from,percent_to,peak_kw,partial,curve_points";
    private static final String LIST = "list.csv", CURRENT = "current.txt";

    private static final Object LOCK = new Object();

    // ---- charge in progress (EnergyReader worker thread, under LOCK)
    private static Session cur;
    private static long lastAt, lastPointAt, lastSave;
    private static float lastKw = Float.NaN, filtKw = Float.NaN;
    private static int notCharging;
    private static boolean resumed;
    private static float[] curSoc = new float[256], curKw = new float[256];
    private static int curN;

    // ---- saved list (copy for the screen, always replaced as a whole)
    private static volatile List<Session> list;
    private static volatile boolean loading;
    /** Last write error (for the check), null if all is well. */
    private static volatile String writeError;
    private static volatile float liveMax = Float.NaN;
    private static volatile boolean liveDc, recording;
    private static volatile int livePoints;

    private ChargeLog() {
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "energy-charges");
        if (!d.isDirectory()) //noinspection ResultOfMethodCallIgnored
            d.mkdirs();
        return d;
    }

    // =================================================================================================================
    // recording
    // =================================================================================================================

    /** How often to read with the screen closed. */
    static long pollMs(EnergyState s) {
        if (s == null || !s.charging()) return 30_000;
        return s.dcCharging() ? 2000 : 10_000;
    }

    /** At every car reading (worker thread). The events are written outside the lock. */
    static void onState(Context c, EnergyState s) {
        List<String> logs = new ArrayList<>(2);
        boolean changed;
        synchronized (LOCK) {
            changed = step(c, s, logs);
        }
        for (String l : logs) EnergyStore.event(c, l);
        if (changed) reload(c);
    }

    private static boolean step(Context c, EnergyState s, List<String> logs) {
        long now = s.at > 0 ? s.at : System.currentTimeMillis();
        boolean saved = false;
        if (!s.connected) return false;   // no data: neither a start nor an end of charge
        if (!resumed) {
            resumed = true;
            saved = resume(c, s, now, logs);
        }
        float kw = s.powerKw();
        if (!Float.isNaN(kw) && (kw < 0 || kw > MAX_KW)) kw = Float.NaN;   // out of range: not used
        float soc = s.soc >= 0 && s.soc <= 100 ? s.soc : Float.NaN;
        if (s.charging()) {
            boolean dc = s.dcCharging();
            if (cur != null && cur.dc != dc) saved |= close(c, logs, "AC/DC change");
            if (cur == null) {
                cur = new Session();
                cur.start = now;
                cur.dc = dc;
                cur.socFrom = soc;
                lastAt = now;
                lastKw = Float.NaN;
                filtKw = Float.NaN;
                curN = 0;
                livePoints = 0;
                lastPointAt = 0;
                logs.add("charges: recording started (" + (dc ? "DC" : "AC") + ")");
            } else if (now - lastAt > GAP_MS) {
                cur.partial = true;   // stretch without readings: not integrated
            } else if (!Float.isNaN(kw) && !Float.isNaN(lastKw) && now > lastAt) {
                cur.kwh += (kw + lastKw) / 2f * (now - lastAt) / 3_600_000f;
            }
            if (Float.isNaN(cur.socFrom)) cur.socFrom = soc;
            if (!Float.isNaN(soc)) cur.socTo = soc;
            if (!Float.isNaN(kw)) {
                if (kw > cur.maxKw) cur.maxKw = kw;
                filtKw = Float.isNaN(filtKw) ? kw : filtKw + FILTER * (kw - filtKw);
                if (dc && !Float.isNaN(soc) && now - lastPointAt >= POINT_MS && curN < MAX_POINTS) {
                    addPoint(soc, filtKw);
                    lastPointAt = now;
                }
            }
            cur.end = now;
            lastAt = now;
            lastKw = kw;
            notCharging = 0;
            liveMax = cur.maxKw;
            liveDc = dc;
            recording = true;
            if (now - lastSave > 30_000) {
                lastSave = now;
                saveCurrent(c);
            }
        } else if (cur != null) {
            notCharging++;
            if (notCharging >= 2 || now - lastAt > GAP_MS) saved |= close(c, logs, "end of charge");
        }
        return saved;
    }

    private static void addPoint(float soc, float kw) {
        if (curN == curSoc.length) {
            curSoc = Arrays.copyOf(curSoc, curN * 2);
            curKw = Arrays.copyOf(curKw, curN * 2);
        }
        curSoc[curN] = soc;
        curKw[curN] = kw;
        curN++;
        livePoints = curN;
    }

    /** Closes the charge in progress and saves it (under LOCK). True if it was saved. */
    private static boolean close(Context c, List<String> logs, String why) {
        Session s = cur;
        cur = null;
        recording = false;
        livePoints = 0;
        liveMax = Float.NaN;
        notCharging = 0;
        //noinspection ResultOfMethodCallIgnored
        new File(dir(c), CURRENT).delete();
        if (s == null) return false;
        s.end = Math.max(s.end, s.start);
        s.points = s.dc ? curN : 0;
        if (s.end - s.start < MIN_MS && s.kwh < MIN_KWH) {
            logs.add("charges: too short, not saved (" + (s.dc ? "DC" : "AC") + ", " + why + ")");
            curN = 0;
            return false;
        }
        boolean ok = append(c, s);
        if (ok && s.dc && curN >= 2) ok = writeCurve(c, s.start, curSoc, curKw, curN);
        curN = 0;
        logs.add(String.format(Locale.US, "charges: saved %s · %d min · %.2f kWh · %s → %s · peak %.1f kW · %d points%s%s",
                s.dc ? "DC" : "AC", s.minutes(), s.kwh, pct(s.socFrom), pct(s.socTo), s.maxKw, s.points,
                s.partial ? " · partial" : "", ok ? "" : " · WRITE ERROR: " + writeError));
        return ok;
    }

    static String pct(float v) {
        return Float.isNaN(v) ? "?" : String.format(Locale.US, "%.0f %%", v);
    }

    /** Charge in progress saved every 30 s, so it is not lost if the launcher restarts halfway. */
    private static void saveCurrent(Context c) {
        Session s = cur;
        if (s == null) return;
        String line = s.csv() + "," + lastAt;
        if (write(new File(dir(c), CURRENT), line + "\n", false) && s.dc && curN >= 2)
            writeCurve(c, s.start, curSoc, curKw, curN);
    }

    /** At start: resumes the charge that was in progress, or closes it where it had stopped. */
    private static boolean resume(Context c, EnergyState s, long now, List<String> logs) {
        File f = new File(dir(c), CURRENT);
        String line = read(f);
        if (line == null) return false;
        String[] p = line.trim().split(",");
        Session old = p.length >= 11 ? Session.parse(line.trim()) : null;
        if (old == null) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            return false;
        }
        long at;
        try {
            at = Long.parseLong(p[10]);
        } catch (NumberFormatException e) {
            at = old.end;
        }
        cur = old;
        lastAt = at;
        lastKw = Float.NaN;
        filtKw = Float.NaN;
        curN = 0;
        if (old.dc) {
            float[][] pts = readCurve(c, old.start);
            if (pts != null) for (int k = 0; k < pts[0].length; k++) addPoint(pts[0][k], pts[1][k]);
        }
        boolean same = s.charging() && s.dcCharging() == old.dc && now - at < 15 * 60_000L;
        if (same) {
            if (now - at > GAP_MS) old.partial = true;
            logs.add("charges: resumed the charge in progress (" + (old.dc ? "DC" : "AC") + ")");
            return false;
        }
        old.partial = old.partial || now - at > GAP_MS;
        return close(c, logs, "resumed after restart");
    }

    // =================================================================================================================
    // files
    // =================================================================================================================

    private static boolean append(Context c, Session s) {
        File f = new File(dir(c), LIST);
        List<String> keep = new ArrayList<>();
        long old = System.currentTimeMillis() - KEEP_MS;
        String all = read(f);
        boolean pruned = false;
        if (all != null) {
            for (String l : all.split("\n")) {
                Session x = Session.parse(l.trim());
                if (x == null) continue;
                if (x.end < old) pruned = true;
                else keep.add(l.trim());
            }
        }
        keep.add(s.csv());
        StringBuilder b = new StringBuilder();
        for (String l : keep) b.append(l).append('\n');
        boolean ok = pruned ? write(f, b.toString(), false) : write(f, s.csv() + "\n", true);
        pruneCurves(c);
        return ok;
    }

    private static boolean writeCurve(Context c, long start, float[] soc, float[] kw, int n) {
        StringBuilder b = new StringBuilder(n * 14);
        for (int k = 0; k < n; k++) b.append(String.format(Locale.US, "%.1f,%.1f\n", soc[k], kw[k]));
        return write(new File(dir(c), "curve-" + start + ".csv"), b.toString(), false);
    }

    /** {percentages, kW} of the DC charge that started at start, null if there is no curve. Worker thread. */
    static float[][] readCurve(Context c, long start) {
        String all = read(new File(dir(c), "curve-" + start + ".csv"));
        if (all == null) return null;
        String[] lines = all.split("\n");
        float[] s = new float[lines.length], k = new float[lines.length];
        int n = 0;
        for (String l : lines) {
            int comma = l.indexOf(',');
            if (comma <= 0) continue;
            try {
                s[n] = Float.parseFloat(l.substring(0, comma));
                k[n] = Float.parseFloat(l.substring(comma + 1).trim());
                n++;
            } catch (NumberFormatException ignored) {
            }
        }
        return n < 2 ? null : new float[][]{Arrays.copyOf(s, n), Arrays.copyOf(k, n)};
    }

    private static void pruneCurves(Context c) {
        File[] f = dir(c).listFiles((d, n) -> n.startsWith("curve-") && n.endsWith(".csv"));
        if (f == null || f.length <= KEEP_CURVES) return;
        Arrays.sort(f, (a, b) -> Long.compare(startOf(a), startOf(b)));
        long open = cur != null ? cur.start : -1;
        for (int k = 0; k < f.length - KEEP_CURVES; k++) if (startOf(f[k]) != open) //noinspection ResultOfMethodCallIgnored
            f[k].delete();
    }

    private static long startOf(File f) {
        try {
            return Long.parseLong(f.getName().substring(6, f.getName().length() - 4));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static String read(File f) {
        if (!f.isFile()) return null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            StringBuilder b = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) b.append(l).append('\n');
            return b.toString();
        } catch (Throwable e) {
            return null;
        }
    }

    private static boolean write(File f, String text, boolean append) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f, append), StandardCharsets.UTF_8)) {
            w.write(text);
            writeError = null;
            return true;
        } catch (Throwable e) {
            writeError = e.getClass().getSimpleName();
            return false;
        }
    }

    // =================================================================================================================
    // for the screen (copies, never the objects in use)
    // =================================================================================================================

    /** Saved list, most recent first; null until loaded (the worker thread loads it). */
    static List<Session> list(Context c) {
        List<Session> l = list;
        if (l == null && !loading) {
            loading = true;
            EnergyReader.get(c).work().post(() -> reload(c));
        }
        return l;
    }

    /** Re-reads the list from the file (worker thread). */
    static void reload(Context c) {
        String all = read(new File(dir(c), LIST));
        List<Session> out = new ArrayList<>();
        if (all != null) for (String l : all.split("\n")) {
            Session s = Session.parse(l.trim());
            if (s != null) out.add(s);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.start, a.start));
        list = Collections.unmodifiableList(out);
        loading = false;
    }

    /** Curve of the DC charge in progress: {percentages, kW}, null if there is none. */
    static float[][] liveCurve() {
        synchronized (LOCK) {
            if (cur == null || !cur.dc || curN == 0) return null;
            return new float[][]{Arrays.copyOf(curSoc, curN), Arrays.copyOf(curKw, curN)};
        }
    }

    static int livePoints() {
        return livePoints;
    }

    static float liveMax() {
        return liveMax;
    }

    /** Sum of the kWh per day (n days, the last is today) or per week (Monday-Sunday). [0]=AC, [1]=DC. */
    static float[][] buckets(List<Session> l, boolean weeks, int n, long now) {
        float[][] out = new float[2][n];
        if (l == null) return out;
        long[] from = new long[n + 1];
        long[] starts = bucketStarts(weeks, n, now);
        System.arraycopy(starts, 0, from, 0, n);
        from[n] = Long.MAX_VALUE;
        for (Session s : l) {
            for (int k = 0; k < n; k++) {
                if (s.start >= from[k] && s.start < from[k + 1]) {
                    out[s.dc ? 1 : 0][k] += s.kwh;
                    break;
                }
            }
        }
        return out;
    }

    /** Start of each bar (for the labels). */
    static long[] bucketStarts(boolean weeks, int n, long now) {
        Calendar cal = Calendar.getInstance();
        cal.setFirstDayOfWeek(Calendar.MONDAY);
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (weeks) while (cal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) cal.add(Calendar.DAY_OF_MONTH, -1);
        long[] out = new long[n];
        for (int k = n - 1; k >= 0; k--) {
            out[k] = cal.getTimeInMillis();
            cal.add(weeks ? Calendar.WEEK_OF_YEAR : Calendar.DAY_OF_MONTH, -1);
        }
        return out;
    }

    // =================================================================================================================
    // settings: export and delete (worker thread)
    // =================================================================================================================

    /** Writes the CSV to out; returns the number of charges, -1 if it fails. */
    static int export(Context c, File out) {
        reload(c);
        List<Session> l = new ArrayList<>(list);
        Collections.reverse(l);
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        StringBuilder b = new StringBuilder(CSV_HEADER).append('\n');
        for (Session s : l) {
            b.append(f.format(new java.util.Date(s.start))).append(',').append(f.format(new java.util.Date(s.end))).append(',')
                    .append(s.dc ? "DC" : "AC").append(',').append(Math.max(0, (s.end - s.start) / 1000)).append(',')
                    .append(String.format(Locale.US, "%.3f,%.1f,%.1f,%.1f", s.kwh, s.socFrom, s.socTo, s.maxKw)).append(',')
                    .append(s.partial ? 1 : 0).append(',').append(s.points).append('\n');
        }
        return write(out, b.toString(), false) ? l.size() : -1;
    }

    /** Deletes the whole log and the curves (the charge in progress continues from now). */
    static int clear(Context c) {
        int n;
        synchronized (LOCK) {
            File[] f = dir(c).listFiles();
            n = 0;
            if (f != null) for (File x : f) {
                if (x.getName().equals(CURRENT) || cur != null && x.getName().equals("curve-" + cur.start + ".csv"))
                    continue;
                if (x.delete()) n++;
            }
        }
        reload(c);
        return n;
    }

    // =================================================================================================================
    // check line (without lock: EnergyStore calls it while writing the log)
    // =================================================================================================================

    static String verify() {
        List<Session> l = list;
        String rec = recording ? "in progress (" + (liveDc ? "DC" : "AC") + ")" : "idle, no charge";
        String err = writeError;
        if (l == null) return "… list not loaded yet · recording " + rec;
        int ac = 0, dc = 0, part = 0;
        for (Session s : l) {
            if (s.dc) dc++;
            else ac++;
            if (s.partial) part++;
        }
        return (err != null ? "✗ write error " + err : "✓") + " " + l.size() + " charges saved (AC " + ac + ", DC " + dc
                + ", partial " + part + ") · kWh integrated from the power · recording " + rec;
    }
}
