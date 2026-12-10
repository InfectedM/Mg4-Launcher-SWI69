package com.mg4.launcher.svc;

import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Phase 5 (upstream 0.5.4, from SWI68 1.2.3): the logcat crash buffer read BY TIME, not by lines.
 * <p>
 * Reading the last 300 lines lost what matters after a restart with many crashes (e.g. 16 radio service crashes): the
 * first one, which usually explains the others, fell out of the window. Now the whole buffer is read (it is small) and
 * the lines from a given instant on are kept. Lines dated "01-01" belong to a boot whose clock was not set yet: they
 * are from this kernel boot (the buffer does not survive a full reboot) and are always kept.
 */
public final class CrashLog {
    private CrashLog() {}

    /** Instant (ms, wall clock) of the kernel boot: now minus the time since power-on. */
    public static long bootWall() {
        return System.currentTimeMillis() - SystemClock.elapsedRealtime();
    }

    /** One buffer line with its instant (0 = unreadable, -1 = clock not set "01-01"). */
    public static final class Line {
        public final String text;
        public final long at;

        Line(String text, long at) {
            this.text = text;
            this.at = at;
        }

        public boolean unsetClock() {
            return at == -1;
        }
    }

    /** Whole crash buffer ("-v time" lines). Empty if unreadable. */
    public static List<Line> all() {
        List<Line> out = new ArrayList<>();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-b", "crash", "-v", "time"});
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), "UTF-8"))) {
                String l;
                long last = 0;
                while ((l = r.readLine()) != null) {
                    long t = parse(l);
                    if (t == 0) t = last;   // line without a time: it takes the previous one
                    else last = t;
                    out.add(new Line(l, t));
                    if (out.size() > 20_000) out.remove(0);
                }
            }
            p.waitFor();
        } catch (Exception e) {
            Diag.error("crash.read", e.getClass().getSimpleName());
        }
        return out;
    }

    /** Lines from sinceMs on (plus those with the clock not set). */
    public static List<Line> since(long sinceMs) {
        List<Line> out = new ArrayList<>();
        for (Line l : all()) if (l.at == -1 || l.at >= sinceMs) out.add(l);
        return out;
    }

    /**
     * Text from sinceMs on, at most capBytes: if longer, the start (first crash, which usually explains the others) and
     * the end are kept, with a line saying how many lines are missing in between.
     */
    public static String text(long sinceMs, int capBytes) {
        List<Line> l = since(sinceMs);
        if (l.isEmpty()) return "";
        int total = 0;
        for (Line x : l) total += x.text.length() + 1;
        StringBuilder sb = new StringBuilder();
        if (total <= capBytes) {
            for (Line x : l) sb.append(x.text).append('\n');
            return sb.toString();
        }
        int head = capBytes * 6 / 10, tail = capBytes - head, i = 0, used = 0;
        for (; i < l.size() && used + l.get(i).text.length() + 1 <= head; i++) {
            sb.append(l.get(i).text).append('\n');
            used += l.get(i).text.length() + 1;
        }
        int j = l.size(), back = 0;
        while (j > i && back + l.get(j - 1).text.length() + 1 <= tail) back += l.get(--j).text.length() + 1;
        sb.append("… ").append(j - i).append(" lines not reported (cap ").append(capBytes / 1000).append(" kB) …\n");
        for (int k = j; k < l.size(); k++) sb.append(l.get(k).text).append('\n');
        return sb.toString();
    }

    private static final java.util.regex.Pattern SYSTEM_SERVER = java.util.regex.Pattern.compile(
            "IN SYSTEM PROCESS|>>> system_server <<<|pid \\d+ \\(system_server\\)|DeadSystemException");

    /**
     * Upstream 0.6.0 (SWI68 1.3.0): is there a system_server crash (exception in the system process or fatal signal) from
     * sinceMs on (plus lines with the clock not set)? It is the real hint of an unexpected restart.
     */
    public static boolean systemServerCrash(long sinceMs) {
        for (Line l : since(sinceMs)) if (SYSTEM_SERVER.matcher(l.text).find()) return true;
        return false;
    }

    /** Instant of the line ("MM-dd HH:mm:ss.SSS …"), -1 if the date is "01-01" (clock not set), 0 if missing. */
    public static long parse(String l) {
        if (l == null || l.length() < 18 || l.charAt(2) != '-' || l.charAt(5) != ' ' || l.charAt(8) != ':') return 0;
        try {
            String stamp = l.substring(0, 18);
            Calendar now = Calendar.getInstance();
            if (stamp.startsWith("01-01") && now.get(Calendar.MONTH) != Calendar.JANUARY) return -1;
            SimpleDateFormat f = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
            f.setTimeZone(TimeZone.getDefault());
            Calendar s = Calendar.getInstance();
            s.setTime(f.parse(stamp));
            s.set(Calendar.YEAR, now.get(Calendar.YEAR));
            // a December crash read in January is from the previous year
            if (s.getTimeInMillis() > now.getTimeInMillis() + 86_400_000L) s.add(Calendar.YEAR, -1);
            return s.getTimeInMillis();
        } catch (Exception e) {
            return 0;
        }
    }
}
