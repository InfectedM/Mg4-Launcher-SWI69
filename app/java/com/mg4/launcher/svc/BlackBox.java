package com.mg4.launcher.svc;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 5 (upstream 0.5.4-0.7.0, from SWI68 1.2.3-1.3.9): BLACK BOX, LOCAL ONLY. The latest events are written
 * continuously into two alternating 64 kB files in the launcher's device-protected storage (readable even before
 * unlock). At the next start it works out whether the system restarted by itself and, in that case, prepares an
 * "unexpected restart" report with the lines from before. The fork never uploads it: the report and the previous run's
 * tail go into "Save log" (USB stick or Download/MG4Launcher) and the full diagnostics, nothing else.
 * <p>
 * What goes in: Diag lines (events and errors), gear/speed (to 10 km/h)/READY/ignition when they change, the app in front
 * when it changes (package only), the launcher's calls to the radio service (only when something changes, plus a
 * per-minute summary) and its commands to the car services. No personal data: quoted texts (titles, names) are removed,
 * no position, no phone names.
 * <p>
 * How a restart is recognised: at start a "### system" line is written with the system identity (kernel boot_id and
 * the pid of zygote, the launcher's parent process, which also changes with a "soft" restart where only system_server
 * dies). The decision at the next start is in {@link #decide}: "unexpected restart" only with a real hint, otherwise
 * "end not recorded" (upstream 0.6.0/0.6.1/0.6.4/0.6.8 false-alarm fixes).
 */
public final class BlackBox {
    private static final int FILE_MAX = 64 * 1024;
    private static final int FLUSH_LINES = 20;
    /**
     * Upstream 0.6.4: lines reach the file within 1 s and are synced to disk (fsync) at most every 5 s. In a full kernel
     * restart what is only in the system's memory is lost: before, the last half minute could be missing.
     */
    private static final long FLUSH_MS = 1000;
    static final long SYNC_EVERY_MS = 5000;
    private static long lastSync;
    private static final int LINE_MAX = 300;
    private static final String END = "### normal end";
    private static final String SYS = "### system ";
    private static final String RESUME = "### resumed";
    private static final String CAR = "car: ";
    private static final String REPORT = "unexpected-restart.txt";
    /** The prepared report is kept (and added to every saved log) for this long, then removed. */
    private static final long REPORT_KEEP_MS = 7 * 24 * 3600_000L;

    public static final String END_NORMAL = "normal", END_CRASH = "unexpected restart", END_LAUNCHER = "launcher only",
            END_UNKNOWN = "unknown", END_UNREGISTERED = "unknown (end not recorded)";

    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger QUEUED = new AtomicInteger();
    private static final AtomicBoolean SCHEDULED = new AtomicBoolean();
    private static volatile Handler bg;
    private static volatile File dir;
    private static volatile String cur = "a";
    private static volatile long curSize;
    private static volatile String writeError;
    /** Previous run: how it ended, time of the last line, detail, last lines, car state in the last car line. */
    private static volatile String prevEnd = END_UNKNOWN, prevWhen = "", prevDetail = "", prevCar = "", prevCarAge = "";
    private static volatile List<String> prevTail = new ArrayList<>();
    /**
     * Upstream 0.6.0: after "normal end" nothing more is written (Android can go on for a few seconds and those lines
     * made the end look like a restart): they are only counted, until the screen comes back or the next start.
     */
    private static volatile boolean ended;
    private static final AtomicInteger AFTER_END = new AtomicInteger();
    private static Context app;

    private BlackBox() {}

    // ---- writing ------------------------------------------------------------------------------------

    /** One line (from Diag and the others). Never blocking: queued, written by the black box thread. */
    public static void line(String text) {
        if (text == null) return;
        if (ended) {
            AFTER_END.incrementAndGet();
            return;
        }
        String t = clean(text);
        String stamp = new SimpleDateFormat("dd/MM HH:mm:ss.SSS", Locale.US).format(new Date());
        QUEUE.add(stamp + " +" + (SystemClock.elapsedRealtime() / 1000) + "s  " + t);
        // before the black box starts at most 600 lines are kept
        if (QUEUED.incrementAndGet() > 600 && bg == null) {
            QUEUE.poll();
            QUEUED.decrementAndGet();
        }
        Handler h = bg;
        if (h == null) return;
        // upstream 0.6.4: car turned off → to disk right away. On some SWI69 cars the ignition is not readable (-1):
        // then READY 0 counts
        if (t.startsWith(CAR) && (t.contains("ignition 0") || t.contains("READY 0 · ignition -1"))) h.post(FLUSH_SYNC);
        else if (QUEUED.get() >= FLUSH_LINES) h.post(FLUSH);
        else if (SCHEDULED.compareAndSet(false, true)) h.postDelayed(FLUSH, FLUSH_MS);
    }

    /** Removes quoted texts (track titles, names) and shortens lines that are too long. */
    static String clean(String s) {
        String t = s.replace('\n', ' ').replace("\0", "").replaceAll("\"[^\"]*\"", "\"…\"").replaceAll("“[^”]*”", "“…”");
        return t.length() > LINE_MAX ? t.substring(0, LINE_MAX) + "…" : t;
    }

    private static final Runnable FLUSH = BlackBox::flush;
    private static final Runnable FLUSH_SYNC = () -> {
        flush();
        sync();
    };

    private static synchronized void flush() {
        SCHEDULED.set(false);
        if (dir == null) return;
        StringBuilder sb = new StringBuilder();
        String l;
        while ((l = QUEUE.poll()) != null) {
            QUEUED.decrementAndGet();
            sb.append(l).append('\n');
        }
        if (sb.length() == 0) return;
        write(sb.toString());
        if (SystemClock.elapsedRealtime() - lastSync >= SYNC_EVERY_MS) sync();
    }

    /** Pushes what was written to the disk (if power goes away afterwards, it stays). */
    private static void sync() {
        File d = dir;
        if (d == null) return;
        lastSync = SystemClock.elapsedRealtime();
        try (FileOutputStream o = new FileOutputStream(new File(d, cur + ".txt"), true)) {
            o.getFD().sync();
        } catch (Throwable ignored) {
        }
    }

    private static void write(String text) {
        try {
            byte[] b = text.getBytes("UTF-8");
            if (curSize + b.length > FILE_MAX) {
                cur = "a".equals(cur) ? "b" : "a";
                curSize = 0;
                try (FileOutputStream o = new FileOutputStream(new File(dir, cur + ".txt"), false)) {
                    o.write(b);
                }
            } else {
                try (FileOutputStream o = new FileOutputStream(new File(dir, cur + ".txt"), true)) {
                    o.write(b);
                }
            }
            curSize += b.length;
            writeError = null;
        } catch (Throwable e) {
            // the black box must never stop the launcher
            writeError = e.getClass().getSimpleName();
        }
    }

    // ---- start ---------------------------------------------------------------------------------------

    private static final AtomicBoolean STARTED = new AtomicBoolean();

    /** Once per process (accessibility service, BootWatcher, MainActivity): also before unlock. */
    public static void start(Context c) {
        if (!STARTED.compareAndSet(false, true)) return;
        app = c.getApplicationContext();
        HandlerThread t = new HandlerThread("mg4-blackbox");
        t.start();
        Handler h = new Handler(t.getLooper());
        h.post(() -> {
            try {
                Context de = app.createDeviceProtectedStorageContext();
                File d = new File(de.getFilesDir(), "blackbox");
                if (!d.isDirectory() && !d.mkdirs()) throw new java.io.IOException("folder not created");
                dir = d;
                dropOldReport();
                readPrevious();
                // continue from the most recent file
                File a = new File(d, "a.txt"), b = new File(d, "b.txt");
                cur = b.exists() && (!a.exists() || b.lastModified() > a.lastModified()) ? "b" : "a";
                File f = new File(d, cur + ".txt");
                repair(f);
                curSize = f.exists() ? f.length() : 0;
                write(SYS + "boot=" + bootId() + " zygote=" + parentPid() + " · launcher started "
                        + (SystemClock.elapsedRealtime() / 1000) + " s after Android start · "
                        + new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(new Date()) + "\n");
            } catch (Throwable e) {
                writeError = e.getClass().getSimpleName();
            }
            bg = h;
            flush();
            Diag.put("blackBox.previousRun", prevEnd + (prevWhen.isEmpty() ? "" : " · last line " + prevWhen)
                    + (prevDetail.isEmpty() ? "" : " · " + prevDetail));
            if (reportFile() != null && reportFile().exists())
                Diag.put("blackBox.restart", "unexpected restart report ready: it is added to every saved log (kept 7 days)");
        });
        registerEnds(app);
    }

    /**
     * Upstream 0.6.0: a file cut by an abrupt power-off can end with zero bytes (the system had already grown the file
     * but not written the data). Only the text part is rewritten, so there are no NUL characters in files and logs.
     */
    private static void repair(File f) {
        if (f == null || !f.exists() || f.length() == 0) return;
        try {
            byte[] b = new byte[(int) Math.min(f.length(), FILE_MAX * 2L)];
            int n = 0, r;
            try (FileInputStream in = new FileInputStream(f)) {
                while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            }
            int keep = 0;
            boolean nul = false;
            for (int i = 0; i < n; i++) {
                if (b[i] == 0) {
                    nul = true;
                    break;
                }
                if (b[i] == '\n') keep = i + 1;
            }
            if (!nul) return;
            try (FileOutputStream o = new FileOutputStream(f, false)) {
                o.write(b, 0, keep);
            }
        } catch (Throwable e) {
            writeError = e.getClass().getSimpleName();
        }
    }

    /** Shutdown (also a manual restart) and screen off with the car off in P: normal end. */
    private static void registerEnds(Context c) {
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_SHUTDOWN);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            c.registerReceiver(new BroadcastReceiver() {
                @Override
                public void onReceive(Context x, Intent i) {
                    String a = i.getAction();
                    if (Intent.ACTION_SHUTDOWN.equals(a)) {
                        endNow("Android shutdown");
                    } else if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                        if (carOffParked()) endNow("screen off, car off in P");
                        else line("screen off (car not off: not an end)");
                    } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                        int skipped = AFTER_END.getAndSet(0);
                        boolean was = ended;
                        ended = false;
                        line(RESUME + ": screen on" + (was ? " (after the end: " + skipped + " lines not written)" : ""));
                    }
                }
            }, f);
        } catch (Throwable e) {
            Diag.error("blackBox", "receiver: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Normal end: written by the black box thread (never the UI one); the caller waits at most 1 s, because at
     * shutdown there is no time.
     */
    static void endNow(String why) {
        if (ended) return;
        // upstream 0.6.8: the last car line also at the end (before, it could be many minutes old)
        String car = snapshot();
        if (car != null) line(car + " (at the end)");
        line(END + " (" + why + ") uptime " + (SystemClock.elapsedRealtime() / 1000) + " s");
        ended = true;
        AFTER_END.set(0);
        Handler h = bg;
        if (h == null) return;
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        h.postAtFrontOfQueue(() -> {
            flush();
            sync();
            done.countDown();
        });
        try {
            done.await(1, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    // ---- car state (upstream SafetyPause, the black box part only) -----------------------------------------

    private static final int NONE = Integer.MIN_VALUE;
    /** Car state service gear: 1 = P (see {@link VehicleClient#gearName}). */
    private static final int STATE_GEAR_P = 1;
    private static int lastGear = NONE, lastReady = NONE, lastIgn = NONE, lastSpeed10 = NONE;
    private static float lastSpeedRaw = Float.NaN;

    /** From VehicleClient at every read of gear, speed, READY and ignition (-1 = not read). Line only on changes. */
    static synchronized void vehicle(int gear, float speed, int ready, int ignition) {
        int s10 = Float.isNaN(speed) ? -1 : Math.round(Math.abs(speed) / 10f) * 10;
        if (gear != lastGear || ready != lastReady || ignition != lastIgn || s10 != lastSpeed10) {
            line(carText(gear, s10, ready, ignition));
        }
        lastSpeedRaw = speed;
        lastGear = gear;
        lastReady = ready;
        lastIgn = ignition;
        lastSpeed10 = s10;
    }

    private static String carText(int gear, int s10, int ready, int ignition) {
        return CAR + "gear " + VehicleClient.gearName(gear) + " · speed " + (s10 < 0 ? "?" : s10 + " km/h")
                + " · READY " + ready + " · ignition " + ignition;
    }

    /** Car line with the last state read (for the normal end), null if not read yet. */
    static synchronized String snapshot() {
        if (lastGear == NONE) return null;
        return carText(lastGear, lastSpeed10, lastReady, lastIgn);
    }

    /**
     * In P, stopped and car off (not READY, ignition 0 or 1): the screen going off now is a normal end. Upstream 0.6.0
     * (SWI69): on some cars the ignition is not readable (-1); then READY 0 read is enough.
     */
    static synchronized boolean carOffParked() {
        if (lastGear != STATE_GEAR_P || Float.isNaN(lastSpeedRaw) || Math.abs(lastSpeedRaw) >= 1f || lastReady == NONE) return false;
        if (lastIgn == NONE || lastIgn < 0) return lastReady == 0;
        return lastReady != 1 && lastIgn <= 1;
    }

    // ---- previous run ---------------------------------------------------------------------------------

    private static void readPrevious() {
        List<String> lines = new ArrayList<>();
        File a = new File(dir, "a.txt"), b = new File(dir, "b.txt");
        File first = a, second = b;
        if (a.exists() && b.exists() && a.lastModified() > b.lastModified()) {
            first = b;
            second = a;
        }
        readInto(first, lines);
        readInto(second, lines);
        if (lines.isEmpty()) {
            prevEnd = END_UNKNOWN;
            prevDetail = "black box empty (first time)";
            return;
        }
        decide(lines, bootId(), parentPid());
        int from = Math.max(0, lines.size() - 300);
        prevTail = new ArrayList<>(lines.subList(from, lines.size()));
        if (END_CRASH.equals(prevEnd)) prepareReport(lines, from);
    }

    /**
     * How the previous run ended (upstream 0.6.0/0.6.1/0.6.8):
     * <ul>
     *   <li>"normal end" in the last stretch (after the last "### system" and the last "### resumed"), even with lines
     *   after it → normal;</li>
     *   <li>same system identity → only the launcher restarted;</li>
     *   <li>unexpected restart ONLY with a real hint: system_server crash (or DeadSystemException) in the crash buffer,
     *   car moving in the last car line (gear other than P or speed above 0), or Android itself recorded a restart
     *   (DropBox). A car in P and stopped turning off (even with READY 1) is not a hint; neither is car data "not
     *   valid" (gear "not read", speed "?", or "(valid false)" lines after the last car line): the car was turning
     *   off;</li>
     *   <li>otherwise "end not recorded": only in the diagnostics.</li>
     * </ul>
     */
    static void decide(List<String> lines, String bootNow, String zygoteNow) {
        String last = lines.get(lines.size() - 1);
        int lastSys = -1, lastRes = -1, lastEnd = -1;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.contains(SYS)) lastSys = i;
            else if (l.contains(RESUME)) lastRes = i;
            else if (l.contains(END)) lastEnd = i;
        }
        String sys = lastSys >= 0 ? lines.get(lastSys) : null;
        String car = "", carWhen = "";
        boolean invalidAfter = false;
        for (int i = Math.max(0, lastSys + 1); i < lines.size(); i++) {
            // upstream 0.6.8: only the real car lines ("+Ns  car: gear …"), never a Diag value that mentions a gear
            int k = carLineStart(lines.get(i));
            if (k >= 0) {
                car = lines.get(i).substring(k + CAR.length());
                carWhen = when(lines.get(i));
                invalidAfter = false;
            } else if (lines.get(i).contains("(valid false)")) {
                invalidAfter = true;
            }
        }
        prevCar = car;
        prevWhen = when(last);
        prevCarAge = ageText(carWhen, prevWhen);
        boolean sameSystem = sys != null && sys.contains("boot=" + bootNow + " zygote=" + zygoteNow);
        if (lastEnd > Math.max(lastSys, lastRes)) {
            String f = lines.get(lastEnd);
            prevEnd = END_NORMAL;
            prevDetail = f.substring(f.indexOf(END) + END.length()).trim();
            prevWhen = when(f);
            return;
        }
        if (sameSystem) {
            prevEnd = END_LAUNCHER;
            prevDetail = "system stayed on, only the launcher restarted";
            return;
        }
        long end = parseWhen(prevWhen);
        long since = end > 0 ? end - 10 * 60_000L : CrashLog.bootWall() - 15 * 60_000L;
        boolean ssCrash = CrashLog.systemServerCrash(since);
        boolean moving = !invalidAfter && carMoving(car);
        boolean kernel = sys != null && !sys.contains("boot=" + bootNow);
        // upstream 0.6.8: third hint, what Android itself saved (system_server restart, watchdog, panic)
        String android = ssCrash || moving ? null : androidHint(since);
        if (ssCrash || moving || android != null) {
            prevEnd = END_CRASH;
            prevDetail = (kernel ? "full restart (kernel)" : "Android system restart (kernel stayed on)")
                    + " · hint: " + (ssCrash ? "system_server crash" : moving ? "car moving in the last line"
                    : "Android recorded " + android);
        } else {
            prevEnd = END_UNREGISTERED;
            prevDetail = "no \"normal end\" and no crash hint ("
                    + (car.isEmpty() ? "car state not read" : invalidAfter || !gearValid(car)
                    ? "car data not valid: it was turning off" : "car in P and stopped") + ")";
        }
    }

    /** Position of "car: gear " only if the line is a car line ("… +Ns  car: gear …"), otherwise -1. */
    static int carLineStart(String l) {
        int k = l == null ? -1 : l.indexOf("s  " + CAR + "gear ");
        if (k < 0) return -1;
        int p = l.lastIndexOf(" +", k);
        if (p < 0) return -1;
        for (int i = p + 2; i < k; i++) if (!Character.isDigit(l.charAt(i))) return -1;
        return k + 3;
    }

    /** "line 12 min before the end" (empty if the times are not readable). */
    static String ageText(String carWhen, String endWhen) {
        long a = parseWhen(carWhen), b = parseWhen(endWhen);
        if (a <= 0 || b <= 0 || b < a) return "";
        long s = (b - a) / 1000;
        return s < 60 ? "line " + s + " s before the end" : "line " + (s / 60) + " min before the end";
    }

    private static String androidHint(long sinceMs) {
        try {
            return AndroidCause.hardIndicator(app, sinceMs);
        } catch (Throwable e) {
            return null;
        }
    }

    private static final java.util.regex.Pattern GEAR = java.util.regex.Pattern.compile("gear (\\S+)");
    private static final java.util.regex.Pattern SPEED = java.util.regex.Pattern.compile("speed (\\d+)");

    /**
     * Upstream 0.6.1: "gear D (4) · speed 60 km/h · READY 1 · ignition 2" → true with gear R, N or D, or with the speed
     * above 0 and the gear read. In P and stopped it is not a hint, even with READY 1. Car data not valid ("not read",
     * speed "?") is not a hint.
     */
    static boolean carMoving(String car) {
        if (car == null || car.isEmpty() || !gearValid(car)) return false;
        java.util.regex.Matcher g = GEAR.matcher(car), v = SPEED.matcher(car);
        boolean notP = g.find() && ("R".equals(g.group(1)) || "N".equals(g.group(1)) || "D".equals(g.group(1)));
        boolean speed = v.find() && Integer.parseInt(v.group(1)) > 0;
        return notP || speed;
    }

    /** Gear really read: P, R, N, D ("D (n)") or "between gears"; "not read" = car data not valid. */
    static boolean gearValid(String car) {
        java.util.regex.Matcher g = GEAR.matcher(car == null ? "" : car);
        if (!g.find()) return false;
        String x = g.group(1);
        return "P".equals(x) || "R".equals(x) || "N".equals(x) || "D".equals(x) || "between".equals(x);
    }

    /**
     * Upstream 0.6.1: check of the hint rule (for the function check). In P and stopped with READY 1 → no hint; in D or
     * at 10 km/h → hint; gear not read → data not valid, no hint. null = all correct.
     */
    static String ruleCheck() {
        StringBuilder bad = new StringBuilder();
        if (carMoving("gear P · speed 0 km/h · READY 1 · ignition 2")) bad.append(" P stopped");
        if (!carMoving("gear D (4) · speed 60 km/h · READY 1 · ignition 2")) bad.append(" D");
        if (!carMoving("gear between gears · speed 10 km/h · READY 1 · ignition -1")) bad.append(" speed");
        if (carMoving("gear not read · speed ? · READY -1 · ignition -1")) bad.append(" not read");
        int k = carLineStart("01/12 10:00:00.000 +12s  car: gear D (4) · speed 0 km/h · READY 1 · ignition 2");
        if (k < 0 || carLineStart("01/12 10:00:00.000 +12s  safety = car: gear D") >= 0) bad.append(" car line");
        return bad.length() == 0 ? null : bad.toString().trim();
    }

    /** Car on (READY 1 or ignition 2/3): only for the report header. */
    static boolean carOn(String car) {
        if (car == null || car.isEmpty()) return false;
        return car.contains("READY 1") || car.contains("ignition 2") || car.contains("ignition 3");
    }

    /** Time at the start of a black box line ("dd/MM HH:mm:ss.SSS"), empty if the line has none. */
    private static String when(String l) {
        if (l == null || l.length() < 18 || l.charAt(2) != '/' || l.charAt(5) != ' ') return "";
        return l.substring(0, 18);
    }

    private static void readInto(File f, List<String> out) {
        if (f == null || !f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            String l;
            while ((l = r.readLine()) != null) {
                // zero bytes left by an abrupt power-off are removed
                if (l.indexOf('\0') >= 0) l = l.replace("\0", "");
                if (!l.trim().isEmpty()) out.add(l);
            }
        } catch (Throwable ignored) {
        }
    }

    /** "Unexpected restart" report written to a local file: it is added to the saved logs (never uploaded). */
    private static void prepareReport(List<String> lines, int from) {
        StringBuilder sb = new StringBuilder();
        sb.append("UNEXPECTED INFOTAINMENT RESTART\n");
        sb.append("reason: ").append(prevDetail).append('\n');
        sb.append("last black box line: ").append(prevWhen.isEmpty() ? "—" : prevWhen).append('\n');
        sb.append("car in the last line: ").append(prevCar.isEmpty() ? "state not read"
                : (carOn(prevCar) ? "ON · " : "off · ") + prevCar + (prevCarAge.isEmpty() ? "" : " (" + prevCarAge + ")"))
                .append('\n');
        sb.append("this start: ").append(SystemClock.elapsedRealtime() / 1000).append(" s after Android start\n");
        sb.append("report prepared: ").append(new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.US).format(new Date()))
                .append(" (at the start right after the restart)\n\n");
        sb.append("===== BLACK BOX (previous run, last ").append(lines.size() - from).append(" lines) =====\n");
        for (int i = from; i < lines.size(); i++) sb.append(lines.get(i)).append('\n');
        // crashes around the end ("soft" restart: the buffer survived); without a readable time, from 15 minutes before
        long end = parseWhen(prevWhen);
        long since = end > 0 ? end - 10 * 60_000L : CrashLog.bootWall() - 15 * 60_000L;
        String crash = CrashLog.text(since, 150_000);
        sb.append("\n===== CRASHES SINCE ").append(new SimpleDateFormat("dd/MM HH:mm", Locale.US).format(new Date(since)))
                .append(" =====\n").append(crash.isEmpty() ? "none (buffer empty: full restart)\n" : crash);
        // upstream 0.6.8: what Android saved about the restart (DropBox, last_kmsg, pstore), technical text only
        sb.append('\n').append(AndroidCause.section(app, Math.min(since, CrashLog.bootWall() - 2 * 60_000L), end));
        // upstream 0.6.9: Android writes the entries of the new boot a bit later: re-read 2 minutes after start
        if (end > 0) {
            Handler h = bg;
            long wait = Math.max(5_000L, 120_000L - SystemClock.elapsedRealtime());
            Runnable r = () -> AndroidCause.reread(app, end);
            if (h != null) h.postDelayed(r, wait);
            else new Handler(android.os.Looper.myLooper() != null ? android.os.Looper.myLooper()
                    : android.os.Looper.getMainLooper()).postDelayed(r, wait);
        }
        try (FileOutputStream o = new FileOutputStream(new File(dir, REPORT), false)) {
            o.write(sb.toString().getBytes("UTF-8"));
        } catch (Throwable e) {
            writeError = e.getClass().getSimpleName();
        }
    }

    static long parseWhen(String w) {
        try {
            // upstream 0.6.8: "01/01" = clock not set yet at start (not January 1st)
            if (w != null && w.startsWith("01/01") && java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) != java.util.Calendar.JANUARY)
                return 0;
            SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm:ss.SSS", Locale.US);
            java.util.Calendar now = java.util.Calendar.getInstance(), s = java.util.Calendar.getInstance();
            s.setTime(f.parse(w));
            s.set(java.util.Calendar.YEAR, now.get(java.util.Calendar.YEAR));
            if (s.getTimeInMillis() > now.getTimeInMillis() + 86_400_000L) s.add(java.util.Calendar.YEAR, -1);
            return s.getTimeInMillis();
        } catch (Throwable e) {
            return 0;
        }
    }

    private static File reportFile() {
        return dir == null ? null : new File(dir, REPORT);
    }

    /** The report is kept for 7 days (added to every saved log meanwhile), then removed. */
    private static void dropOldReport() {
        File f = reportFile();
        if (f != null && f.exists() && System.currentTimeMillis() - f.lastModified() > REPORT_KEEP_MS) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Text of the prepared "unexpected restart" report, null if there is none. */
    public static String report() {
        File f = reportFile();
        if (f == null || !f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 400_000)];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            return new String(b, 0, n, "UTF-8").replace("\0", "");
        } catch (Throwable e) {
            return null;
        }
    }

    // ---- for the diagnostics and the function check ------------------------------------------------------

    /** "Previous run" section: how it ended, time of the last line and the last 60 lines. */
    public static String previousSection() {
        StringBuilder sb = new StringBuilder();
        sb.append("end: ").append(prevEnd).append(prevDetail.isEmpty() ? "" : " (" + prevDetail + ")").append('\n');
        sb.append("last line: ").append(prevWhen.isEmpty() ? "—" : prevWhen).append('\n');
        if (!prevCar.isEmpty()) sb.append("car in the last line: ").append(prevCar).append('\n');
        List<String> t = prevTail;
        int from = Math.max(0, t.size() - 60);
        for (int i = from; i < t.size(); i++) sb.append(t.get(i)).append('\n');
        return sb.toString();
    }

    public static String prevEnd() {
        return prevEnd;
    }

    public static String prevWhen() {
        return prevWhen;
    }

    /** Error of the last write (null = writing). */
    public static String writeError() {
        return dir == null && STARTED.get() ? (writeError == null ? "not ready yet" : writeError) : writeError;
    }

    /** Size of the two files (bytes). */
    public static long size() {
        File d = dir;
        if (d == null) return 0;
        return new File(d, "a.txt").length() + new File(d, "b.txt").length();
    }

    // ---- calls to the radio and commands to the car services ---------------------------------------------

    private static final java.util.Map<Integer, Boolean> RADIO_LAST = new java.util.HashMap<>();
    private static final java.util.TreeSet<Integer> RADIO_CODES = new java.util.TreeSet<>();
    private static int radioOk;
    private static long radioSince;
    static final long RADIO_SUMMARY_MS = 60_000;
    static final long RADIO_SLOW_MS = 500;
    private static final Object RADIO_LOCK = new Object();

    /** Commands to the car services (service, code or property, outcome, milliseconds): one line per command. */
    public static void call(String service, int code, boolean ok, long ms) {
        if ("radio".equals(service)) {
            radio(code, ok, ms);
            return;
        }
        line(service + ": code " + code + " " + (ok ? "ok" : "error") + " · " + ms + " ms");
    }

    /**
     * From Rpc: one call to the radio service. A line only when something changes (new code, outcome different from
     * last time, error, over 500 ms); the rest becomes a per-minute summary (radio.calls).
     */
    public static void radio(int code, boolean ok, long ms) {
        long now = SystemClock.elapsedRealtime();
        String summary = null, single = null;
        synchronized (RADIO_LOCK) {   // own lock: the radio call never waits for the file write
            if (radioSince == 0) radioSince = now;
            Boolean before = RADIO_LAST.put(code, ok);
            if (before == null || before != ok || !ok || ms > RADIO_SLOW_MS) {
                single = "radio: code " + code + " " + (ok ? "ok" : "error") + " · " + ms + " ms"
                        + (before == null ? " (first)" : before != ok ? " (outcome changed)" : ms > RADIO_SLOW_MS ? " (slow)" : "");
            } else {
                radioOk++;
                RADIO_CODES.add(code);
            }
            if (now - radioSince >= RADIO_SUMMARY_MS) {
                if (radioOk > 0) {
                    long perMin = radioOk * 60_000L / Math.max(1, now - radioSince);
                    summary = perMin + " per minute (" + radioOk + " in " + ((now - radioSince) / 1000) + " s) · codes " + RADIO_CODES;
                }
                radioOk = 0;
                RADIO_CODES.clear();
                radioSince = now;
            }
        }
        if (single != null) line(single);
        if (summary != null) Diag.put("radio.calls", summary);
    }

    // ---- app in front ---------------------------------------------------------------------------------------

    private static volatile String lastTop = "";

    /** App in front (package name only), when it changes. */
    public static void foreground(String pkg) {
        if (pkg == null || pkg.equals(lastTop)) return;
        lastTop = pkg;
        line("front: " + pkg);
    }

    // ---- system identity ------------------------------------------------------------------------------------

    static String bootId() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/sys/kernel/random/boot_id"), "UTF-8"))) {
            String s = r.readLine();
            return s == null ? "?" : s.trim().length() > 8 ? s.trim().substring(0, 8) : s.trim();
        } catch (Throwable e) {
            return "?";
        }
    }

    /** Pid of the parent process (zygote): it changes also when only system_server restarts ("soft" restart). */
    static String parentPid() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream("/proc/self/stat"), "UTF-8"))) {
            String s = r.readLine();
            if (s == null) return "?";
            String rest = s.substring(s.lastIndexOf(')') + 2);
            return rest.split(" ")[1];
        } catch (Throwable e) {
            return "?";
        }
    }
}
