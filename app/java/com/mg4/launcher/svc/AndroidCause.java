package com.mg4.launcher.svc;

import android.content.Context;
import android.os.DropBoxManager;
import android.os.SystemClock;

import java.io.File;
import java.io.FileInputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Phase 5 (upstream 0.6.8-0.7.0, from SWI68 1.3.7-1.3.9): "CAUSE ACCORDING TO ANDROID". After an unexpected restart,
 * what Android itself saved is read: DropBoxManager entries (READ_LOGS and PACKAGE_USAGE_STATS, granted to the platform
 * signature) and, if readable, /proc/last_kmsg and /sys/fs/pstore/*. Technical text only: lines with names, networks,
 * positions or contacts are dropped, MAC addresses keep only the last 4 digits, quoted texts are removed.
 * <p>
 * Fallback: every read is wrapped in try/catch and bounded (64 kB per entry, 3 s in total); if nothing can be read the
 * section says so, with the reason for each source. Local only: the text goes into the black box report and the saved
 * log, never anywhere else.
 */
public final class AndroidCause {
    static final String[] TAGS = {"SYSTEM_LAST_KMSG", "SYSTEM_RESTART", "SYSTEM_TOMBSTONE", "system_server_crash",
            "system_server_watchdog", "system_app_anr", "SYSTEM_BOOT"};
    /** Entries that alone say Android stopped (used for the classification). */
    static final String[] HARD = {"SYSTEM_RESTART", "system_server_crash", "system_server_watchdog"};
    static final int MAX_LINES = 260;   // upstream 0.7.0: 200 kernel lines plus the rest
    static final int KMSG_LINES = 200;
    static final int ENTRY_MAX = 64 * 1024;
    static final long TIME_MAX_MS = 3000;

    private static final Pattern USEFUL = Pattern.compile("(?i)(panic|oops|watchdog|wdt|bug:|unable to handle|pc is at|lr is at"
            + "|call trace|backtrace|reboot|restart|reset|shutdown|thermal|oom|low ?memory|lowmemorykiller|killed process"
            + "|fatal|exception|signal \\d+|abort|crash|died|hung|hang|timeout|power|voltage|brown|rcu_|deadlock|sysrq"
            + "|boot.?reason|subject:|process:|build:|cause|error)");
    private static final Pattern PRIVATE = Pattern.compile("(?i)(ssid|bssid|name\\s*[=:]|device_name|friendly|contact|phonebook"
            + "|pbap|latitude|longitude|\\blat\\b|\\blon\\b|location|gps|nmea|account|email|@[a-z0-9-]+\\.[a-z]|imei|imsi|iccid|msisdn"
            + "|phone ?number|caller|\\+\\d{6,})");
    private static final Pattern MAC = Pattern.compile("(?i)\\b([0-9a-f]{2}[:-]){5}([0-9a-f]{2})\\b");
    private static final Pattern VIN = Pattern.compile("\\b[A-HJ-NPR-Z0-9]{17}\\b");

    static final class Entry {
        final String tag;
        final long at;
        final String text;

        Entry(String tag, long at, String text) {
            this.tag = tag;
            this.at = at;
            this.text = text;
        }
    }

    private AndroidCause() {}

    /** DropBox entries from the given instant (empty if unreadable). Read outcome in {@code note}. */
    static List<Entry> dropbox(Context c, long sinceMs, StringBuilder note) {
        List<Entry> out = new ArrayList<>();
        long t0 = SystemClock.elapsedRealtime();
        DropBoxManager db;
        try {
            db = c == null ? null : (DropBoxManager) c.getSystemService(Context.DROPBOX_SERVICE);
        } catch (Throwable e) {
            note.append("DropBox: unavailable (").append(e.getClass().getSimpleName()).append(')');
            return out;
        }
        if (db == null) {
            note.append("DropBox: unavailable");
            return out;
        }
        String err = null;
        for (String tag : TAGS) {
            long t = sinceMs;
            for (int n = 0; n < 6 && SystemClock.elapsedRealtime() - t0 < TIME_MAX_MS; n++) {
                DropBoxManager.Entry e = null;
                try {
                    e = db.getNextEntry(tag, t);
                    if (e == null) break;
                    t = e.getTimeMillis();
                    String txt = e.getText(ENTRY_MAX);
                    out.add(new Entry(tag, t, txt == null ? "(entry without text, " + tag + ")" : txt));
                } catch (Throwable x) {
                    err = x.getClass().getSimpleName();
                    break;
                } finally {
                    if (e != null) e.close();
                }
            }
        }
        note.append("DropBox: ").append(out.size()).append(out.size() == 1 ? " entry" : " entries");
        if (out.isEmpty() && err == null) note.append(" (no entries or permission denied)");
        if (err != null) note.append(" (error ").append(err).append(')');
        return out;
    }

    /** DropBox entry name that says Android stopped (system_server restart or watchdog, kernel panic); null if none. */
    public static String hardIndicator(Context c, long sinceMs) {
        try {
            for (Entry e : dropbox(c, sinceMs, new StringBuilder())) {
                for (String h : HARD) if (h.equals(e.tag)) return h;
                if ("SYSTEM_LAST_KMSG".equals(e.tag) && Pattern.compile("(?i)kernel panic|watchdog bark|wdog").matcher(e.text).find())
                    return "SYSTEM_LAST_KMSG (kernel panic)";
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** For the function check: what can be read right now (never throws). */
    public static String check(Context c) {
        StringBuilder note = new StringBuilder();
        try {
            List<Entry> l = dropbox(c, CrashLog.bootWall() - 10 * 60_000L, note);
            int boot = 0;
            for (Entry e : l) if ("SYSTEM_BOOT".equals(e.tag)) boot++;
            note.append(boot > 0 ? " (boot of this power-on seen: DropBox readable)" : "");
            for (String f : kernelFiles()) {
                String t = readFile(f);
                note.append(" · ").append(f).append(t == null ? " not readable" : t.isEmpty() ? " empty" : " readable");
            }
        } catch (Throwable e) {
            note.append(" error ").append(e.getClass().getSimpleName());
        }
        String r = note.toString();
        Diag.put("blackBox.androidCauses", r);
        return r;
    }

    /**
     * Section for the "unexpected restart" report. Never throws: in the worst case it says nothing was read.
     * Upstream 0.6.9: Android adds the entries of the new boot a few seconds later; with endMs (last black box line)
     * entries older than one minute before the end are marked "previous run"; the re-read after 2 minutes is
     * {@link #reread}.
     */
    public static String section(Context c, long sinceMs, long endMs) {
        StringBuilder sb = new StringBuilder("===== CAUSE ACCORDING TO ANDROID =====\n");
        try {
            StringBuilder note = new StringBuilder();
            List<String> lines = new ArrayList<>();
            SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US);
            for (Entry e : dropbox(c, sinceMs, note)) {
                boolean kmsg = "SYSTEM_LAST_KMSG".equals(e.tag), tomb = "SYSTEM_TOMBSTONE".equals(e.tag);
                // upstream 0.7.0: the last 200 useful kernel lines; for tombstones the process and the full abort message
                List<String> useful = tomb ? tombstone(e.text) : useful(e.text, kmsg ? KMSG_LINES : 12);
                if (useful.isEmpty()) continue;
                boolean noClock = f.format(new Date(e.at)).startsWith("01/01")
                        && java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) != java.util.Calendar.JANUARY;
                boolean older = !noClock && endMs > 0 && e.at > 0 && e.at < endMs - 60_000L;
                lines.add("[" + e.tag + " " + f.format(new Date(e.at)) + (older ? " · earlier run, not this restart"
                        : noClock ? " · clock not set yet" : "") + "]");
                lines.addAll(useful);
            }
            for (String path : kernelFiles()) {
                String txt = readFile(path);
                note.append(" · ").append(path).append(": ").append(txt == null ? "not readable" : txt.isEmpty() ? "empty" : "read");
                if (txt == null || txt.isEmpty()) continue;
                List<String> useful = useful(txt, 20);
                if (useful.isEmpty()) continue;
                lines.add("[" + path + "]");
                lines.addAll(useful);
            }
            sb.append("sources: ").append(note).append('\n');
            sb.append(bootProps()).append('\n');
            if (lines.isEmpty()) {
                sb.append("nothing readable: Android saved nothing about the restart, or does not let it be read\n");
            } else {
                int from = Math.max(0, lines.size() - MAX_LINES);
                if (from > 0) sb.append("(").append(from).append(" older lines dropped)\n");
                for (int i = from; i < lines.size(); i++) sb.append(lines.get(i)).append('\n');
            }
        } catch (Throwable e) {
            sb.append("read failed (").append(e.getClass().getSimpleName()).append(")\n");
        }
        return sb.toString();
    }

    /**
     * Upstream 0.6.9: DropBox re-read 2 minutes after start, only the entries that arrived after the end of the previous
     * run (endMs - 1 minute): one line blackBox.causeReread with the tags and the first useful lines (at most 12).
     */
    public static String reread(Context c, long endMs) {
        StringBuilder note = new StringBuilder();
        StringBuilder out = new StringBuilder();
        int n = 0, shown = 0;
        try {
            SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US);
            for (Entry e : dropbox(c, endMs - 60_000L, note)) {
                n++;
                out.append(out.length() == 0 ? "" : " | ").append(e.tag).append(' ').append(f.format(new Date(e.at)));
                for (String u : useful(e.text, 6)) {
                    if (shown >= 12) break;
                    out.append(" · ").append(u);
                    shown++;
                }
            }
        } catch (Throwable e) {
            out.append("read failed (").append(e.getClass().getSimpleName()).append(')');
        }
        String r = n == 0 && out.length() == 0 ? "no new DropBox entries after the end of the previous run · " + note
                : (n == 1 ? "1 entry" : n + " entries") + " after the end of the previous run: " + out;
        Diag.put("blackBox.causeReread", r);
        return r;
    }

    /**
     * Boot reason system properties (technical values only). Upstream 0.7.0: SELinux denies some of them to the launcher
     * (platform_app): they exist but come back empty; then it says so and tries /proc/cmdline (only androidboot.*reason
     * and androidboot.mode, no serial numbers).
     */
    static final String[] BOOT_KEYS = {"ro.boot.bootreason", "sys.boot.reason", "sys.boot.reason.last", "persist.sys.boot.reason",
            "persist.sys.boot.reason.history", "ro.boot.reboot_reason", "ro.boot.mode", "sys.powerctl"};

    static String bootProps() {
        StringBuilder sb = new StringBuilder();
        for (String k : BOOT_KEYS) {
            String v = prop(k);
            if (v != null && !v.isEmpty()) {
                String cv = clean(v.replace('\n', ' '));
                if (cv != null) sb.append(sb.length() == 0 ? "boot reason: " : " · ").append(k).append('=').append(cv);
            }
        }
        String cmd = readFile("/proc/cmdline");
        StringBuilder kc = new StringBuilder();
        if (cmd != null) for (String w : cmd.trim().split("\\s+")) {
            if (w.startsWith("androidboot.") && (w.contains("reason") || w.startsWith("androidboot.mode="))) {
                String cw = clean(w);
                if (cw != null) kc.append(kc.length() == 0 ? "" : " ").append(cw);
            }
        }
        if (sb.length() == 0) sb.append("boot reason: properties ").append(String.join(", ", BOOT_KEYS))
                .append(" empty or not readable (SELinux denies them to the launcher)");
        sb.append(" · /proc/cmdline: ").append(cmd == null ? "not readable" : kc.length() == 0 ? "no reason" : kc);
        return sb.toString();
    }

    /**
     * Upstream 0.7.0: useful lines of a tombstone: "pid: …, tid: …, name: …  >>> process <<<", "signal …", the full
     * "Abort message", ABI and cause, plus the first backtrace lines; MAC and VIN masked as in the other lines.
     */
    static List<String> tombstone(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        int bt = 0;
        boolean inBt = false;
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.startsWith("pid:") && l.contains(">>>")) out.add(tech(l, 300));
            else if (l.startsWith("Abort message:")) out.add(tech(l, 600));
            else if (l.startsWith("signal ") || l.startsWith("ABI:") || l.startsWith("Cause:")) out.add(tech(l, 240));
            else if (l.startsWith("backtrace:")) {
                inBt = true;
                out.add("backtrace:");
            } else if (inBt && l.startsWith("#") && bt < 8) {
                out.add(tech(l, 240));
                bt++;
            } else if (inBt && !l.startsWith("#")) inBt = false;
        }
        return out;
    }

    /** Technical text: no word filter (which would drop "name:"), but MAC and VIN masked and length capped. */
    static String tech(String l, int max) {
        String c = VIN.matcher(maskMac(l)).replaceAll("[VIN]");
        return c.length() > max ? c.substring(0, max) + "…" : c;
    }

    private static String maskMac(String l) {
        java.util.regex.Matcher m = MAC.matcher(l);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String mac = m.group().replace("-", ":");
            m.appendReplacement(sb, "xx:xx:xx:xx:" + mac.substring(mac.length() - 5));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String prop(String k) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return (String) sp.getMethod("get", String.class).invoke(null, k);
        } catch (Throwable e) {
            return null;
        }
    }

    static String[] kernelFiles() {
        List<String> l = new ArrayList<>();
        l.add("/proc/last_kmsg");
        try {
            File[] p = new File("/sys/fs/pstore").listFiles();
            if (p != null) for (File x : p) if (x.isFile()) l.add(x.getPath());
            if (p == null || p.length == 0) l.add("/sys/fs/pstore");
        } catch (Throwable e) {
            l.add("/sys/fs/pstore");
        }
        return l.toArray(new String[0]);
    }

    /** Tail of the file (at most 64 kB); null if not readable, "" if empty or a folder. */
    static String readFile(String path) {
        File f = new File(path);
        try {
            if (f.isDirectory()) return "";
            if (!f.canRead()) return null;
            try (FileInputStream in = new FileInputStream(f)) {
                // kernel files often report length 0: read in chunks and keep the tail
                byte[] chunk = new byte[8192];
                java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
                int r;
                while ((r = in.read(chunk)) > 0) {
                    all.write(chunk, 0, r);
                    if (all.size() > 4 * ENTRY_MAX) break;
                }
                byte[] a = all.toByteArray();
                int n = Math.min(a.length, ENTRY_MAX);
                return new String(a, a.length - n, n, "UTF-8").replace("\0", "");
            }
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Useful lines of a text: those with technical restart words (panic, watchdog, crash, reset, oom…) plus the last
     * {@code tail}, always cleaned of personal data.
     */
    static List<String> useful(String text, int tail) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String[] all = text.split("\n");
        int keepFrom = Math.max(0, all.length - tail);
        for (int i = 0; i < all.length; i++) {
            String l = all[i].trim();
            if (l.isEmpty()) continue;
            if (i < keepFrom && !USEFUL.matcher(l).find()) continue;
            String c = clean(l);
            if (c != null) out.add(c);
        }
        // no consecutive duplicates (kernels repeat the same line)
        List<String> dedup = new ArrayList<>();
        for (String l : out) if (dedup.isEmpty() || !dedup.get(dedup.size() - 1).equals(l)) dedup.add(l);
        return dedup;
    }

    /** Removes personal data; null if the whole line must go. */
    static String clean(String l) {
        if (l == null) return null;
        if (PRIVATE.matcher(l).find()) return null;
        String c = maskMac(l.replaceAll("\"[^\"]*\"", "\"…\"").replaceAll("'[^']{3,}'", "'…'"));
        c = VIN.matcher(c).replaceAll("[VIN]");
        return c.length() > 240 ? c.substring(0, 240) + "…" : c;
    }
}
