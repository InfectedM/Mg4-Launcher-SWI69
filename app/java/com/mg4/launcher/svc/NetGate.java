package com.mg4.launcher.svc;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Upstream 0.6.2/0.6.3: large downloads (launcher update, charging animation packs, logo packs) start right away on
 * Wi-Fi; on the car's mobile data the user is asked first, with the real size of the file.
 * <ul>
 *   <li>Wi-Fi = network with TRANSPORT_WIFI (or Ethernet) and NOT_METERED; everything else (mobile data, metered
 *   hotspot, unknown network) counts as data;</li>
 *   <li>"Wait for Wi-Fi": not asked again on every check; the download starts by itself as soon as Wi-Fi arrives; the
 *   question comes back at most once a day; the buttons in the settings always ask;</li>
 *   <li>mandatory update ("minimum"): same question, with the stronger warning;</li>
 *   <li>small things (latest.json, notices, indexes, logs) do not go through here.</li>
 * </ul>
 * Diag key updates.network: network, what, size, choice.
 */
public final class NetGate {
    public static final String WIFI = "wifi", DATA = "data", NONE = "none";
    static final long ASK_AGAIN_MS = 24 * 60 * 60_000L;
    private static final String K_WAIT = "netWait.";

    /** Question to the user (MainActivity, only with the launcher in front). */
    public interface Asker {
        void ask(String what, long bytes, boolean important, Runnable now, Runnable waitWifi);
    }

    private static volatile Asker asker;
    private static final Map<String, Runnable> PENDING = new LinkedHashMap<>();
    private static final java.util.Set<String> GRANTED = new java.util.HashSet<>();
    /**
     * Questions open now (one per item, even if the checks repeat), with the time they were asked. A question that
     * disappeared without an answer (e.g. the home rebuilt after a theme change) can be asked again after 10 minutes.
     */
    private static final java.util.Map<String, Long> ASKING = new java.util.HashMap<>();
    static final long ASK_OPEN_MS = 10 * 60_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean watching;
    private static volatile String lastChoice = "—";

    private NetGate() {}

    public static void setAsker(Asker a) {
        asker = a;
    }

    /** Active network now: wifi, data or none. If unclear: data (the user is asked). */
    public static String kind(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return DATA;
            Network n = cm.getActiveNetwork();
            if (n == null) return NONE;
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc == null) return DATA;
            boolean wifi = nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            return wifi && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? WIFI : DATA;
        } catch (Throwable e) {
            return DATA;
        }
    }

    /** Readable size: "12.3 MB", "850 kB", "size unknown". */
    public static String size(long bytes) {
        if (bytes <= 0) return com.mg4.launcher.L.s(com.mg4.launcher.R.string.net_size_unknown);
        if (bytes < 1_000_000) return Math.max(1, bytes / 1000) + " kB";
        return String.format(com.mg4.launcher.L.locale(), "%.1f MB", bytes / 1_000_000.0);
    }

    /**
     * Can it download now? True on Wi-Fi or if the user already said "Download now" for this item. Otherwise asks (or,
     * if the user said "Wait for Wi-Fi" less than a day ago, waits silently) and calls retry when possible: after
     * "Download now" or when Wi-Fi arrives. byUser = button pressed right now: always ask.
     *
     * @param key  the item, to remember the choice (e.g. "launcher v0.4.17", "charge Black Pearl", "logos IT")
     * @param what text for the question and the log
     */
    public static boolean allowed(Context ctx, String key, String what, long bytes, boolean important, boolean byUser, Runnable retry) {
        Context c = ctx.getApplicationContext();
        String net = kind(c);
        String head = net + " · " + what + " · " + size(bytes);
        if (WIFI.equals(net)) {
            synchronized (PENDING) {
                PENDING.remove(key);
            }
            prefs(c).edit().remove(K_WAIT + key).apply();
            log(head + " · right away (Wi-Fi)");
            return true;
        }
        synchronized (GRANTED) {
            if (GRANTED.contains(key)) {
                log(head + " · download now (chosen by the user)");
                return true;
            }
        }
        if (NONE.equals(net)) {
            log(head + " · no network: retrying later");
            waitWifi(c, key, retry);
            return false;
        }
        long asked = prefs(c).getLong(K_WAIT + key, 0);
        if (!byUser && asked > 0 && System.currentTimeMillis() - asked < ASK_AGAIN_MS) {
            log(head + " · waiting for Wi-Fi (chosen by the user, asking again in " + hoursLeft(asked) + " h)");
            waitWifi(c, key, retry);
            return false;
        }
        Asker a = asker;
        if (a == null) {
            log(head + " · launcher not in front: waiting for Wi-Fi (asking at the next chance)");
            waitWifi(c, key, retry);
            return false;
        }
        synchronized (ASKING) {
            Long open = ASKING.get(key);
            if (open != null && System.currentTimeMillis() - open < ASK_OPEN_MS) {
                waitWifi(c, key, retry);
                return false;   // the question is already on screen
            }
            ASKING.put(key, System.currentTimeMillis());
        }
        log(head + " · asking the user" + (important ? " (important update)" : ""));
        MAIN.post(() -> a.ask(what, bytes, important, () -> {
            synchronized (ASKING) {
                ASKING.remove(key);
            }
            synchronized (GRANTED) {
                GRANTED.add(key);
            }
            // "Download now": the same item does not also stay waiting for Wi-Fi (it would be downloaded twice)
            synchronized (PENDING) {
                PENDING.remove(key);
            }
            prefs(c).edit().remove(K_WAIT + key).apply();
            lastChoice = "download now (" + what + ")";
            log(head + " · choice: download now");
            if (retry != null) retry.run();
        }, () -> {
            synchronized (ASKING) {
                ASKING.remove(key);
            }
            prefs(c).edit().putLong(K_WAIT + key, System.currentTimeMillis()).apply();
            lastChoice = "wait for Wi-Fi (" + what + ")";
            log(head + " · choice: wait for Wi-Fi");
            waitWifi(c, key, retry);
        }));
        return false;
    }

    /** "Download now" is valid only once: removed when the download ends (or fails). */
    public static void done(String key) {
        synchronized (GRANTED) {
            GRANTED.remove(key);
        }
    }

    private static long hoursLeft(long asked) {
        return Math.max(1, (ASK_AGAIN_MS - (System.currentTimeMillis() - asked) + 3_599_999L) / 3_600_000L);
    }

    static void waitWifi(Context c, String key, Runnable retry) {
        if (retry == null) return;
        synchronized (PENDING) {
            PENDING.put(key, retry);
        }
        watch(c);
    }

    static void cancelWait(Context c, String key) {
        synchronized (PENDING) {
            PENDING.remove(key);
        }
        done(key);
        prefs(c).edit().remove(K_WAIT + key).apply();
    }

    /** When Wi-Fi arrives the waiting items start (once each). */
    private static synchronized void watch(Context c) {
        if (watching) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkRequest req = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).build();
            cm.registerNetworkCallback(req, new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network n) {
                    MAIN.postDelayed(() -> runPending(c, "Wi-Fi arrived"), 5_000);
                }
            });
            watching = true;
        } catch (Throwable e) {
            log("waiting for Wi-Fi not active: " + e.getClass().getSimpleName());
        }
    }

    /** Starts everything that was waiting. */
    static void runPending(Context c, String why) {
        if (!WIFI.equals(kind(c))) return;
        Map<String, Runnable> todo;
        synchronized (PENDING) {
            if (PENDING.isEmpty()) return;
            todo = new LinkedHashMap<>(PENDING);
            PENDING.clear();
        }
        log(why + ": starting " + android.text.TextUtils.join(", ", todo.keySet()));
        for (Runnable r : todo.values()) {
            try {
                r.run();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Waiting for Wi-Fi (for the diagnostics). */
    public static String pending() {
        synchronized (PENDING) {
            return PENDING.isEmpty() ? "nothing" : android.text.TextUtils.join(", ", PENDING.keySet());
        }
    }

    /** Diagnostics line: network, what is waiting, last choice. */
    public static String checkText(Context c) {
        String net = kind(c);
        String what = WIFI.equals(net) ? "Wi-Fi: downloads right away" : DATA.equals(net) ? "car's mobile data: ask before downloading"
                : "no network";
        return "network " + net + " (" + what + ") · waiting for Wi-Fi: " + pending() + " · last choice: " + lastChoice;
    }

    private static SharedPreferences prefs(Context c) {
        return com.mg4.launcher.ui.Prefs.sp(c);
    }

    private static void log(String s) {
        Diag.put("updates.network", s);
    }

    /**
     * Download with resume: if part of the file is already there only the rest is requested (Range); if the server
     * does not allow it (answer 200) the download starts from zero. size &gt; 0: the complete file has this size.
     */
    public static void fetchResume(String url, File part, long size, String ua, int readTimeoutMs) throws Exception {
        long have = part.isFile() ? part.length() : 0;
        if (size > 0 && have > size) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            have = 0;
        }
        if (size > 0 && have == size) return;
        String u = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection con = (HttpURLConnection) new URL(u).openConnection();
            con.setInstanceFollowRedirects(false);
            con.setConnectTimeout(15_000);
            con.setReadTimeout(readTimeoutMs);
            con.setRequestProperty("User-Agent", ua);
            con.setRequestProperty("Cache-Control", "no-cache");
            if (have > 0) con.setRequestProperty("Range", "bytes=" + have + "-");
            int code = con.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = con.getHeaderField("Location");
                con.disconnect();
                if (loc == null) throw new java.io.IOException("redirect without location");
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            if (code == 416) {   // the part is already complete (or wrong): the check afterwards decides
                con.disconnect();
                return;
            }
            if (code != 200 && code != 206) {
                con.disconnect();
                throw new java.io.IOException("HTTP " + code);
            }
            boolean append = code == 206;
            try (InputStream in = con.getInputStream(); OutputStream out = new FileOutputStream(part, append)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } finally {
                con.disconnect();
            }
            return;
        }
        throw new java.io.IOException("too many redirects");
    }
}
