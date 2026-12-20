package com.mg4.launcher.svc;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.ui.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Callable;

/**
 * Updates from the GitHub repository: reads the latest release, downloads the attached APK and installs it
 * with PackageInstaller (the launcher is signed with the platform key, so no confirmation is needed).
 */
public final class Updater {
    private static final String ACTION_RESULT = "com.mg4.launcher.INSTALL_RESULT";
    private static final String BETA_WIFI = "launcher beta check";

    // A fresh object on every change invalidates old checks, popups and deferred Wi-Fi actions,
    // even if the driver opts out and back in while GitHub is responding.
    static final class Channel {
        final boolean betas;

        Channel(boolean betas) {
            this.betas = betas;
        }

        boolean accepts(Release r) {
            return r != null && (UpdateVersion.stable(r.tag)
                    || betas && r.channel == this && r.beta());
        }
    }

    public static final class Release {
        public String tag = "";
        public String name = "";
        public String notes = "";
        public String apkUrl;       // API URL of the asset
        public String apkName = "";
        public long apkSize;
        public String sha256 = "";
        public boolean newer;
        boolean raw;                // repository file (contents API) instead of a release asset
        String repo = "", path = "";  // for the fallback download from raw.githubusercontent.com
        Channel channel;

        boolean beta() {
            return UpdateVersion.beta(tag);
        }
    }

    public interface Listener {
        /** Status message to show (on the main thread). */
        void onUpdateStatus(String text, Release r, boolean busy);
    }

    private final Context ctx;
    // One instance per process in LauncherServices. Network callbacks own no Activity.
    private final java.util.Map<String, Runnable> ready = new java.util.LinkedHashMap<>();
    private final Handler bg;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private volatile boolean busy, homeAttached;
    private static volatile UpdatePolicy.Download deferred;
    private volatile Channel channel;
    private volatile UpdatePolicy.Download betaApk;

    public Updater(Context c) {
        ctx = c.getApplicationContext();
        channel = new Channel(new Prefs(ctx).betaUpdates());
        HandlerThread worker = new HandlerThread("mg4-update");
        worker.start();
        bg = new Handler(worker.getLooper());
    }

    /** Called on main. Keep Wi-Fi choices even if the network returns between two homes. */
    public void setHomeAttached(boolean attached) {
        homeAttached = attached;
        if (attached) resumeReady();
    }

    private Runnable retry(Release r, Runnable action) {
        return () -> main.post(() -> {
            if (!accepts(r)) {
                NetGate.done(key(r));
                return;
            }
            ready.put(key(r), () -> { if (accepts(r)) action.run(); });
            resumeReady();
        });
    }

    private void resumeReady() {
        while (homeAttached && !busy && !ready.isEmpty()) {
            String key = ready.keySet().iterator().next();
            ready.remove(key).run();
        }
    }

    private synchronized boolean begin() {
        if (!homeAttached || busy) return false;
        busy = true;
        return true;
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void removeListener(Listener l) {
        if (listener == l) listener = null;
    }

    public boolean isBusy() {
        return busy;
    }

    public boolean accepts(Release r) {
        return channel.accepts(r);
    }

    /** Called on main. Opting out also retires any previously offered beta. */
    public void setBetaUpdates(boolean on) {
        if (channel.betas == on) return;
        new Prefs(ctx).setBetaUpdates(on);
        channel = new Channel(on);
        if (!on) {
            NetGate.cancelWait(ctx, BETA_WIFI);
            betaApk = null;
            bg.post(this::clearBetaCache);
        }
    }

    public String currentVersion() {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void status(String s, Release r, boolean b) {
        busy = b;
        Diag.put("updates", s);
        main.post(() -> {
            if (listener != null && (r == null || accepts(r))) listener.onUpdateStatus(s, r, b);
            if (!b) resumeReady();
        });
    }

    /** Checks the repository's latest release. */
    public void check(String repo, String token) {
        if (!begin()) return;
        Channel requested = channel;
        status(L.s(R.string.upd_checking), null, true);
        bg.post(() -> {
            try {
                Release r = latest(repo, token, requested);
                if (requested != channel) {
                    status(L.s(R.string.upd_unknown), null, false);
                    return;
                }
                if (r.apkUrl == null) {
                    status(L.f(R.string.upd_no_apk, r.tag), r, false);
                } else if (r.newer && r.beta() && prepareBeta(r, repo, token, true)) {
                    status(L.f(R.string.upd_beta_ready, r.tag), r, false);
                } else if (r.newer) {
                    status(L.f(R.string.upd_available, r.tag), r, false);
                } else if (compare(currentVersion(), r.tag) > 0) {
                    // Leaving the beta channel can put the installed version ahead of stable.
                    status(L.s(R.string.upd_current), r, false);
                } else {
                    status(L.f(R.string.upd_latest, currentVersion(), r.tag), r, false);
                }
            } catch (HttpError e) {
                status(e.getMessage(), null, false);
            } catch (Exception e) {
                status(L.f(R.string.upd_no_connection, e.getClass().getSimpleName()), null, false);
                if (!Offline.failed("updates", e)) Diag.error("updates", e.toString());
            }
        });
    }

    public interface Found {
        void found(Release r);
    }

    /**
     * Silent background check (for the popup): does not touch the status shown in the settings and
     * calls {@code cb} on the main thread only if there is a newer version with an APK.
     */
    public void checkQuiet(String repo, String token, Found cb) {
        if (!homeAttached || busy) return;
        if (!Offline.canTry()) {
            Diag.put("updates.auto", "offline: postponed");
            return;
        }
        Channel requested = channel;
        bg.post(() -> {
            try {
                Release r = latest(repo, token, requested);
                Offline.ok();
                Diag.put("updates.auto", "latest " + r.tag + (r.newer ? " (new)" : ""));
                if (r.newer && r.apkUrl != null) {
                    prepareBeta(r, repo, token, false);
                    main.post(() -> { if (homeAttached && requested == channel) cb.found(r); });
                }
            } catch (Exception e) {
                if (Offline.failed("updates", e)) Diag.put("updates.auto", "offline: postponed");
                else Diag.put("updates.auto", "failed: " + e.getClass().getSimpleName() + " (" + Diag.netError(e) + ")");
            }
        });
    }

    /** Silent check for the settings: always returns the latest release found (even if it is not newer). */
    public void checkSilent(String repo, String token, Found cb) {
        if (!homeAttached || busy) return;
        if (!Offline.canTry()) {
            Diag.put("updates.check", "offline: postponed");
            return;
        }
        Channel requested = channel;
        bg.post(() -> {
            try {
                Release r = latest(repo, token, requested);
                Offline.ok();
                Diag.put("updates.check", "latest " + r.tag + (r.newer ? " (new)" : ""));
                prepareBeta(r, repo, token, false);
                main.post(() -> { if (homeAttached && requested == channel) cb.found(r); });
            } catch (Exception e) {
                if (Offline.failed("updates", e)) Diag.put("updates.check", "offline: postponed");
                else Diag.put("updates.check", "failed: " + e.getClass().getSimpleName() + " (" + Diag.netError(e) + ")");
            }
        });
    }

    /** Manual and automatic updates validate the file in private storage before opening a session. */
    public void install(Release r, String token) {
        if (!complete(r) || !r.newer || !accepts(r) || !begin()) return;
        if (HomeMode.workshop(ctx)) {
            status(L.s(R.string.workshop_active_title), r, false);
            return;
        }
        File cached = deferredApk(r);
        // upstream 0.6.2: on Wi-Fi right away; on the car's mobile data ask first (Update button: always ask)
        if (cached == null && !NetGate.allowed(ctx, key(r), what(r), r.apkSize, false, true, retry(r, () -> install(r, token)))) {
            status(L.s(R.string.net_waiting), r, false);
            return;
        }
        if (cached == null) status(L.f(R.string.upd_downloading, r.apkName), r, true);
        bg.post(() -> {
            File apk;
            try {
                apk = cached != null ? cached : downloadWithFallback(r, token);
            } catch (HttpError e) {
                status(e.getMessage(), r, false);
                Diag.error("updates.download", e.getMessage());
                return;
            } catch (Exception e) {
                status(L.f(R.string.upd_download_failed, describe(e)), r, false);
                Diag.error("updates.download", Diag.trace(e));
                return;
            } finally {
                NetGate.done(key(r));
            }
            try {
                String version = validatedVersion(r, apk);
                if (version == null) {
                    status(L.s(R.string.upd_wrong_package), r, false);
                    return;
                }
                installApk(r, apk, version);
            } catch (Exception e) {
                status(L.f(R.string.upd_install_failed, describe(e)), r, false);
                Diag.error("updates.install", Diag.trace(e));
            }
        });
    }

    private static boolean isApk(File f) {
        if (f == null || !f.isFile() || f.length() < 1024) return false;
        try (InputStream in = new FileInputStream(f)) { return in.read() == 'P' && in.read() == 'K'; }
        catch (IOException e) { return false; }
    }

    private String validatedVersion(Release r, File apk) throws IOException {
        String version = isApk(apk) && UpdateTransfer.matches(apk, r.apkSize, r.sha256) ? checkPackage(apk) : null;
        if (sameVersion(version, r.tag) && (!r.beta() || sameSignature(apk) == null)) return version;
        Diag.error("updates.download", "APK size, digest, package or version did not match " + r.tag);
        UpdateTransfer.discard(apk);
        return null;
    }

    static boolean sameVersion(String actual, String requested) {
        return actual != null && !actual.isEmpty() && actual.equals(requested.replaceFirst("^[vV]", ""));
    }

    private static String describe(Exception e) {
        String m = e.getMessage();
        return e.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : " – " + m);
    }

    /**
     * Repository files: first raw.githubusercontent.com (no request limit, as in SWI69 0.2.x),
     * then the GitHub API. Release assets: API only.
     */
    private File downloadWithFallback(Release r, String token) throws Exception {
        if (r.raw && !r.repo.isEmpty()) {
            try {
                File b = download("https://raw.githubusercontent.com/" + r.repo + "/main/" + r.path, r, "", "application/octet-stream");
                if (isApk(b)) return b;
                UpdateTransfer.discard(b);
            } catch (Exception e) {
                Diag.error("updates.download", "raw.githubusercontent.com: " + describe(e) + " → trying the GitHub API");
            }
        }
        return download(r.apkUrl, r, token, r.raw ? "application/vnd.github.raw" : "application/octet-stream");
    }

    /** PackageManager parses the local file without first copying the whole APK into memory. */
    private String checkPackage(File apk) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
            if (pi == null || !ctx.getPackageName().equals(pi.packageName)) return null;
            return pi.versionName;
        } catch (Exception e) {
            Diag.error("updates.check", describe(e));
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------

    private static final class HttpError extends IOException {
        HttpError(String m) {
            super(m);
        }
    }

    /**
     * First the repository's releases/ folder (latest.json + APK, uploaded with a normal push),
     * then the GitHub Releases.
     */
    private Release latest(String repo, String token, Channel requested) throws Exception {
        Release r = select(() -> latestFromRepo(repo, token), () -> latestRelease(repo, token, requested.betas));
        if (r == null) throw new HttpError(L.f(R.string.upd_not_found, repo));
        r.channel = requested;
        return r;
    }

    /** A timeout, malformed JSON or incomplete manifest cannot mask a usable result. */
    static Release select(Callable<Release> manifest, Callable<Release> release) throws Exception {
        Release first = null, second = null;
        Exception failure = null;
        try {
            first = manifest.call();
        } catch (Exception e) {
            failure = e;
        }
        try {
            second = release.call();
        } catch (Exception e) {
            if (failure == null) failure = e;
        }
        if (complete(first) && (!complete(second) || compare(first.tag, second.tag) >= 0)) return first;
        if (complete(second)) return second;
        if (failure != null) throw failure;
        return null;
    }

    private static boolean complete(Release r) {
        return r != null && (UpdateVersion.stable(r.tag) || !r.raw && r.beta()) && r.apkUrl != null
                && r.apkUrl.startsWith("https://api.github.com/") && r.apkSize > 0
                && r.apkName.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")
                && (r.sha256.isEmpty() || r.sha256.matches("(?i)[0-9a-f]{64}"));
    }

    private JSONObject json(String url, String token, String accept, String repo) throws Exception {
        return new JSONObject(getJson(url, token, accept, repo));
    }

    private String getJson(String url, String token, String accept, String repo) throws Exception {
        HttpURLConnection c = open(url, token, accept);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw httpError(code, token, repo);
            return readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private Release latestFromRepo(String repo, String token) throws Exception {
        String base = "https://api.github.com/repos/" + repo + "/contents/";
        try {
            JSONObject raw = json("https://raw.githubusercontent.com/" + repo + "/main/releases/latest.json", "", "*/*", repo);
            Release r = fromManifest(repo, raw);
            if (complete(r)) return r;
        } catch (Exception e) {
            Diag.putQuiet("updates.raw", e.getClass().getSimpleName());
        }
        return fromManifest(repo, json(base + "releases/latest.json", token, "application/vnd.github.raw", repo));
    }

    private Release fromManifest(String repo, JSONObject o) {
        String base = "https://api.github.com/repos/" + repo + "/contents/";
        Release r = new Release();
        r.raw = true;
        r.tag = o.optString("version", "");
        r.name = "MG4 Launcher " + r.tag;
        r.notes = o.optString("notes", "");
        String apk = o.optString("apk", "");
        if (!apk.isEmpty()) {
            r.apkUrl = base + apk;
            r.apkName = apk.substring(apk.lastIndexOf('/') + 1);
            r.apkSize = o.optLong("size");
            r.sha256 = o.optString("sha256", "");
            r.repo = repo;
            r.path = apk;
        }
        r.newer = compare(r.tag, currentVersion()) > 0;
        return r;
    }

    private static HttpError httpError(int code, String token, String repo) {
        if (code == 404) return new HttpError(L.f(R.string.upd_not_found, repo));
        if (code == 401) return new HttpError(L.s(R.string.upd_token_invalid));
        if (code == 403) return new HttpError(L.s(R.string.upd_refused));
        return new HttpError(L.f(R.string.upd_unexpected, code));
    }

    private Release latestRelease(String repo, String token, boolean betas) throws Exception {
        String base = "https://api.github.com/repos/" + repo + "/releases";
        String accept = "application/vnd.github+json";
        String installed = currentVersion();
        if (!betas) return publishedRelease(json(base + "/latest", token, accept, repo), false, installed);
        JSONArray releases = new JSONArray(getJson(base + "?per_page=30", token, accept, repo));
        Release best = null;
        for (int i = 0; i < releases.length(); i++) {
            Release r = publishedRelease(releases.optJSONObject(i), true, installed);
            if (complete(r) && (best == null || compare(r.tag, best.tag) > 0)) best = r;
        }
        return best;
    }

    static Release publishedRelease(JSONObject o, boolean betas, String installed) {
        if (o == null) return null;
        Release r = new Release();
        r.tag = o.optString("tag_name", "");
        if (!UpdateVersion.published(r.tag, o.optBoolean("draft"), o.optBoolean("prerelease"), betas)) return null;
        r.name = o.optString("name", r.tag);
        r.notes = o.optString("body", "");
        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a != null && a.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                    r.apkUrl = a.optString("url");
                    r.apkName = a.optString("name");
                    r.apkSize = a.optLong("size");
                    String digest = a.optString("digest", "");
                    r.sha256 = digest.startsWith("sha256:") ? digest.substring(7) : "";
                    if (complete(r)) break;
                }
            }
        }
        r.newer = compare(r.tag, installed) > 0;
        return r;
    }

    /** Stage a beta in private cache only. Only an explicit Install action may start a session. */
    private boolean prepareBeta(Release r, String repo, String token, boolean visible) {
        if (!r.newer || !r.beta() || !accepts(r) || HomeMode.workshop(ctx)) return false;
        if (deferredApk(r) != null) return true;
        if (!NetGate.WIFI.equals(NetGate.kind(ctx))) {
            // Recheck the channel and the newest release when the network returns.
            NetGate.waitWifi(ctx, BETA_WIFI, retry(r, () -> check(repo, token)));
            return false;
        }
        try {
            if (visible) status(L.f(R.string.upd_downloading, r.apkName), r, true);
            File apk = download(r.apkUrl, r, token, "application/octet-stream", true, visible);
            if (!accepts(r) || validatedVersion(r, apk) == null) return false;
            betaApk = new UpdatePolicy.Download(r.tag, r.apkUrl, r.apkSize, r.sha256, apk);
            Diag.put("updates.beta", "ready " + r.tag);
            return true;
        } catch (Exception e) {
            Diag.error("updates.beta", describe(e));
            return false; // still offer the manual download
        }
    }

    private void clearBetaCache() {
        File[] files = ctx.getCacheDir().listFiles((dir, name) -> name.startsWith("beta-update-"));
        if (files != null) for (File f : files) {
            if (!f.delete() && f.exists()) Diag.error("updates.cleanup", "could not remove cached beta");
        }
    }

    private File download(String url, Release r, String token, String accept) throws Exception {
        return download(url, r, token, accept, false, true);
    }

    private File download(String url, Release r, String token, String accept, boolean wifiOnly, boolean visible) throws Exception {
        String id = UpdateTransfer.identity(r.tag, url, r.apkName, r.apkSize, r.sha256);
        File part = new File(ctx.getCacheDir(), (r.beta() ? "beta-update-" : "update-") + id + ".part.apk");
        return UpdateTransfer.fetch(part, r.apkSize, r.sha256,
                (offset, etag) -> {
                    if (!accepts(r) || wifiOnly && !NetGate.WIFI.equals(NetGate.kind(ctx)))
                        throw new IOException("Download no longer allowed");
                    return openDownload(url, token, accept, offset, etag);
                },
                pct -> {
                    if (!accepts(r) || wifiOnly && !NetGate.WIFI.equals(NetGate.kind(ctx)))
                        throw new java.util.concurrent.CancellationException("Network or update channel changed");
                    if (visible) status(L.f(R.string.upd_download_pct, pct), r, true);
                });
    }

    /** Follow GitHub asset redirects without forwarding the token to the storage host. */
    private static HttpURLConnection openDownload(String url, String token, String accept, long offset, String etag)
            throws IOException {
        for (int hop = 0; hop <= 5; hop++) {
            if (url == null || !url.startsWith("https://")) throw new IOException("Invalid download redirect");
            boolean api = url.startsWith("https://api.github.com/");
            HttpURLConnection c = open(url, api ? token : "", api ? accept : "application/octet-stream");
            boolean handedOff = false;
            try {
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Accept-Encoding", "identity");
                if (offset > 0) {
                    c.setRequestProperty("Range", "bytes=" + offset + "-");
                    if (!etag.isEmpty()) c.setRequestProperty("If-Range", etag);
                }
                if (c.getResponseCode() / 100 != 3) {
                    handedOff = true;
                    return c;
                }
                url = c.getHeaderField("Location");
            } finally {
                if (!handedOff) c.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    /** Upstream 0.6.2: key and text for the Wi-Fi / mobile data question. */
    private static String key(Release r) {
        return "launcher " + r.tag;
    }

    private static String what(Release r) {
        return "MG4 Launcher " + r.tag;
    }

    private File deferredApk(Release r) {
        UpdatePolicy.Download d = r.beta() ? betaApk : deferred;
        return d == null ? null : d.forRelease(r.tag, r.apkUrl, r.apkSize, r.sha256);
    }

    public boolean betaReady(Release r) {
        return accepts(r) && r.beta() && deferredApk(r) != null;
    }

    /** Only call on the worker thread. Never use the cached Home state for an installation. */
    private boolean installationAllowed() {
        VehicleClient vehicle = SelfCheck.vehicle();
        int carStateGear = vehicle == null ? Integer.MIN_VALUE : vehicle.gearState();
        int vehicleGear = VehicleClient.gear();
        float speed = VehicleClient.speedKmh();
        boolean workshop = HomeMode.workshop(ctx);
        boolean allowed = homeAttached && UpdatePolicy.allowed(vehicleGear, carStateGear, speed, workshop);
        if (!allowed) {
            Diag.putQuiet("car.stopForUpdate", "deferred · VehicleGear " + vehicleGear + " · CarState " + carStateGear
                    + " · km/h " + speed + " · workshop " + workshop + " · home " + homeAttached);
        }
        return allowed;
    }

    private void defer(Release r, File apk) {
        UpdatePolicy.Download file = new UpdatePolicy.Download(r.tag, r.apkUrl, r.apkSize, r.sha256, apk);
        if (r.beta()) betaApk = file;
        else deferred = file;
        status(L.s(HomeMode.workshop(ctx) ? R.string.workshop_active_title : R.string.upd_park_required), r, false);
    }

    /** false = postponed. Both manual (including Wi-Fi retries) and mandatory updates come here. */
    private boolean installApk(Release r, File apk, String version) throws Exception {
        if (!accepts(r)) throw new IOException("Update channel changed");
        if (!installationAllowed()) {
            defer(r, apk);
            return false;
        }
        status(L.f(R.string.upd_installing, version), r, true);
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(ctx.getPackageName());
        p.setSize(apk.length());
        // explicit internal storage: the MG firmware blocks non-system apps on the "automatic" internal storage
        p.setInstallLocation(PackageInfo.INSTALL_LOCATION_INTERNAL_ONLY);
        // like "adb install -r -f": INSTALL_REPLACE_EXISTING (0x2) + INSTALL_INTERNAL (0x10)
        try {
            java.lang.reflect.Field f = PackageInstaller.SessionParams.class.getField("installFlags");
            f.setInt(p, f.getInt(p) | 0x2 | 0x10);
        } catch (Throwable t) {
            Diag.error("updates.flag", t.toString());
        }
        int id = pi.createSession(p);
        InstallResult result = new InstallResult(id);
        boolean committed = false;
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream os = s.openWrite("base.apk", 0, apk.length())) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) os.write(buffer, 0, n);
                s.fsync(os);
            }
            ctx.registerReceiver(result, new IntentFilter(ACTION_RESULT));
            PendingIntent cb = PendingIntent.getBroadcast(ctx, id,
                    new Intent(ACTION_RESULT).setPackage(ctx.getPackageName()), PendingIntent.FLAG_UPDATE_CURRENT);
            // The gear, speed and workshop setting may have changed even during the session write.
            if (!installationAllowed()) {
                cb.cancel();
                defer(r, apk);
                return false;
            }
            if (!accepts(r)) {
                cb.cancel();
                throw new IOException("Update channel changed");
            }
            s.commit(cb.getIntentSender());
            committed = true;
            if (r.beta()) betaApk = null;
            else deferred = null;
            // PackageInstaller owns its copy now. Cache cleanup must not report a failed install.
            try {
                UpdateTransfer.discard(apk);
            } catch (IOException e) {
                Diag.error("updates.cleanup", describe(e));
            }
            return true;
        } finally {
            if (!committed) {
                result.unregister();
                try {
                    pi.abandonSession(id);
                } catch (Exception e) {
                    Diag.error("updates.abandon", describe(e));
                }
            }
        }
    }

    private final class InstallResult extends BroadcastReceiver {
        private final int id;

        InstallResult(int id) {
            this.id = id;
        }

        void unregister() {
            try {
                ctx.unregisterReceiver(this);
            } catch (IllegalArgumentException ignored) {
                // A failed session write can exit before registration.
            }
        }

        @Override
        public void onReceive(Context c, Intent i) {
            if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != id) return;
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                try {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm == null) throw new IllegalStateException("missing confirmation");
                    ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    status(L.s(R.string.upd_confirm), null, true);
                } catch (RuntimeException e) {
                    unregister();
                    try {
                        ctx.getPackageManager().getPackageInstaller().abandonSession(id);
                    } catch (Exception ignored) {
                    }
                    status(L.f(R.string.upd_install_failed, describe(e)), null, false);
                }
                return;
            }
            unregister();
            if (st == PackageInstaller.STATUS_SUCCESS) {
                status(L.s(R.string.upd_installed), null, false);
            } else {
                String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Diag.error("updates.install", "state " + st + ": " + msg);
                status(L.f(R.string.upd_install_failed, msg == null ? L.f(R.string.upd_error_code, st) : msg), null, false);
            }
        }
    }

    private static HttpURLConnection open(String url, String token, String accept) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Accept", accept);
        c.setRequestProperty("User-Agent", "MG4Launcher");
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "token " + token);
        return c;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    static int compare(String a, String b) {
        return UpdateVersion.compare(a, b);
    }

    // ---- 0.4.2 (point 12): automatic check, forced update and remote notices ------------------------------------
    // Only HTTPS addresses of the launcher's repository (raw.githubusercontent.com/<repo>/main/releases/...).

    // fork: updates come from the InfectedM repository (Ernesto's original version does not replace this one)
    public static final String OWN_REPO = "InfectedM/Mg4-Launcher-SWI69";
    private static final String RAW = "https://raw.githubusercontent.com/" + OWN_REPO + "/main/";
    /** 0.4.4: address of the files in our own repository (animations.json, animation packs). */
    public static final String OWN_RAW = RAW;
    private static final int MAX_FORCED_TRIES = 3;

    /** Outcome of the automatic check (on the main thread). */
    public interface Auto {
        /** New version available (for the unobtrusive notice with the Update button). */
        void onNewVersion(Release r);

        /** Remote notices to show. */
        void onNotices(java.util.List<Notice> list);
    }

    /** A notice from releases/notices.json. */
    public static final class Notice {
        public String id = "";
        public boolean important, updateButton;
        public org.json.JSONObject text;

        /** Text in the launcher's language, English as fallback. */
        public String text(String lang) {
            if (text == null) return "";
            String t = text.optString(lang, "");
            if (t.isEmpty()) t = text.optString("en", "");
            if (t.isEmpty() && text.length() > 0) t = text.optString(text.keys().next(), "");
            return t;
        }
    }

    private volatile String autoState = "never";
    /** For the notices.state diagnostics. */
    public volatile String noticeIds = "", noticeShown = "shown - · confirmed -";

    private void autoDiag(String s) {
        autoState = s;
        Diag.put("update.state", s);
    }

    /** Automatic check (2 minutes after power-on, then every 6 hours). Does not block the UI. */
    public void autoCheck(String lang, Auto cb) {
        if (!homeAttached) return;
        if (!Offline.canTry()) {
            autoDiag("last check " + now() + " · offline: postponed");
            return;
        }
        Channel requested = channel;
        bg.post(() -> {
            String when = now();
            Release r = null;
            String minimum = "";
            try {
                JSONObject manifest = new JSONObject(fetch(RAW + "releases/latest.json"));
                r = fromManifest(OWN_REPO, manifest);
                if (!complete(r)) throw new IOException("Incomplete update manifest");
                minimum = manifest.optString("minima", "");
            } catch (Exception first) {
                // Keep routine checks to one download. Release fallback is advisory only.
                try {
                    r = latestRelease(OWN_REPO, "", requested.betas);
                    if (!complete(r)) throw new IOException("Incomplete release");
                } catch (Exception second) {
                    Offline.failed("updates", second);
                    autoDiag("last check " + when + " · manifest " + first.getClass().getSimpleName()
                            + " · releases " + second.getClass().getSimpleName());
                    notices(lang, cb);
                    return;
                }
            }
            Offline.ok();
            String cur = currentVersion();
            // Only a stable, mandatory manifest can bypass the normal Install button.
            boolean mandatory = r.raw && r.newer && UpdateVersion.stable(minimum) && compare(cur, minimum) < 0;
            if (r.raw && requested.betas && requested == channel && !mandatory) {
                try {
                    Release candidate = latestRelease(OWN_REPO, "", true);
                    if (complete(candidate) && compare(candidate.tag, r.tag) > 0) r = candidate;
                } catch (Exception e) {
                    Diag.putQuiet("updates.beta", "release check failed: " + e.getClass().getSimpleName());
                }
            }
            r.channel = requested;
            String base = "last check " + when + " · installed " + cur + " · found " + r.tag
                    + " · minimum " + (minimum.isEmpty() ? "-" : minimum);
            if (r.newer) {
                if (mandatory) forced(r, base);
                else {
                    prepareBeta(r, OWN_REPO, "", false);
                    autoDiag(base + " · result: new version, notice shown");
                }
                Release next = r;
                main.post(() -> { if (homeAttached && requested == channel) cb.onNewVersion(next); });
            } else {
                autoDiag(base + " · result: already up to date");
            }
            notices(lang, cb);
        });
    }

    /** Forced update attempts already made for a version. */
    private int forcedTries(String ver) {
        return com.mg4.launcher.ui.Prefs.sp(ctx).getInt("updateAttempts." + ver, 0);
    }

    private int forcedWaits;

    private Runnable retryForced(Release release, String base) {
        return retry(release, () -> bg.post(() -> forced(release, base)));
    }

    /** Only mandatory updates retry automatically. An incompatible car state is not an install failure. */
    private void waitForPark(Release r, String base) {
        if (!homeAttached) {
            retryForced(r, base).run();
            return;
        }
        if (HomeMode.workshop(ctx)) {
            autoDiag(base + " · forced: postponed in workshop mode");
        } else if (forcedWaits++ < 60) {
            autoDiag(base + " · forced: waiting for confirmed Park");
            bg.postDelayed(() -> forced(r, base), 60_000);
        } else {
            autoDiag(base + " · forced: Park not confirmed for an hour, retrying at the next check");
            forcedWaits = 0;
        }
    }

    /**
     * Forced update ("minima" newer than the installed one): only with the car stopped, APK with the same key and the
     * stated size, at most 3 attempts per version.
     */
    private void forced(Release r, String base) {
        if (!r.raw || !UpdateVersion.stable(r.tag)) return;
        // The home can detach between the Wi-Fi callback on main and this worker.
        if (!homeAttached) {
            retryForced(r, base).run();
            return;
        }
        int tries = forcedTries(r.tag);
        if (tries >= MAX_FORCED_TRIES) {
            autoDiag(base + " · forced: STOPPED after " + tries + " failed attempts (notice only)");
            return;
        }
        if (busy || HomeMode.workshop(ctx)) {
            autoDiag(base + " · forced: postponed (" + (busy ? "update already in progress" : "workshop mode") + ")");
            return;
        }
        if (!installationAllowed()) {
            waitForPark(r, base);
            return;
        }
        if (!r.path.startsWith("releases/") || r.path.contains("..")) {
            autoDiag(base + " · forced: invalid APK path (" + r.path + ")");
            return;
        }
        // Wi-Fi/mobile data retries re-enter forced() and read the vehicle state again.
        File cached = deferredApk(r);
        if (cached == null && !NetGate.allowed(ctx, key(r), what(r), r.apkSize, true, false,
                retryForced(r, base))) {
            autoDiag(base + " · forced: " + Diag.value("updates.network"));
            return;
        }
        if (!begin()) {
            if (!homeAttached) retryForced(r, base).run();
            return;
        }
        String t = "attempt " + (tries + 1) + "/" + MAX_FORCED_TRIES;
        String attemptsKey = "updateAttempts." + r.tag;
        try {
            com.mg4.launcher.ui.Prefs.sp(ctx).edit().putInt(attemptsKey, tries + 1).apply();
            File apk = cached != null ? cached : download(RAW + r.path, r, "", "application/octet-stream");
            if (validatedVersion(r, apk) == null) throw new IOException("APK validation failed");
            String why = sameSignature(apk);
            if (why != null) throw new IOException(why);
            autoDiag(base + " · forced: " + t + " · verified (size and signature)");
            if (!installApk(r, apk, r.tag)) {
                com.mg4.launcher.ui.Prefs.sp(ctx).edit().putInt(attemptsKey, tries).apply();
                waitForPark(r, base);
            } else {
                forcedWaits = 0;
            }
        } catch (Exception e) {
            status(L.f(R.string.upd_install_failed, describe(e)), r, false);
            autoDiag(base + " · forced: " + t + " FAILED: " + describe(e) + " (resumes where it stopped)");
        } finally {
            NetGate.done(key(r));
        }
    }

    /** null if the APK has the same package and key as the installed launcher, otherwise the reason. */
    @SuppressWarnings("deprecation")
    private String sameSignature(File f) {
        try {
            PackageManager pm = ctx.getPackageManager();
            PackageInfo a = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNATURES);
            PackageInfo me = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
            if (a == null) return "APK unreadable";
            if (!ctx.getPackageName().equals(a.packageName)) return "different package (" + a.packageName + ")";
            if (a.signatures == null || a.signatures.length == 0 || me.signatures == null || me.signatures.length == 0) return "signature unreadable";
            return a.signatures[0].equals(me.signatures[0]) ? null : "signature differs from the installed launcher";
        } catch (Exception e) {
            return "signature check failed: " + e.getClass().getSimpleName();
        }
    }

    /** releases/notices.json: notices for this version (empty or missing = none, with no visible errors). */
    private void notices(String lang, Auto cb) {
        java.util.List<Notice> out = new java.util.ArrayList<>();
        String cur = currentVersion();
        StringBuilder ids = new StringBuilder();
        try {
            org.json.JSONObject o = new org.json.JSONObject(fetch(RAW + "releases/notices.json"));
            JSONArray a = o.optJSONArray("notices");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject n = a.optJSONObject(i);
                if (n == null || n.optString("id", "").isEmpty()) continue;
                JSONArray vs = n.optJSONArray("versions");
                boolean match = vs == null || vs.length() == 0;
                for (int k = 0; vs != null && k < vs.length(); k++) if (cur.equals(vs.optString(k))) match = true;
                ids.append(ids.length() == 0 ? "" : ",").append(n.optString("id")).append(match ? "" : "(other version)");
                if (!match) continue;
                Notice x = new Notice();
                x.id = n.optString("id");
                x.important = n.optBoolean("important", false);
                x.updateButton = "update".equals(n.optString("button", ""));
                x.text = n.optJSONObject("text");
                if (!x.text(lang).isEmpty()) out.add(x);
            }
            noticeIds = ids.length() == 0 ? "none" : ids.toString();
        } catch (Exception e) {
            noticeIds = "file missing or unreadable (" + e.getClass().getSimpleName() + ")";
        }
        Diag.put("notices.state", "read " + noticeIds + " · " + noticeShown);
        if (!out.isEmpty()) main.post(() -> { if (homeAttached) cb.onNotices(out); });
    }

    /** 0.4.4: GET of a small text file from our own repository (animations.json). */
    public static String getText(String url) throws IOException {
        return fetch(url);
    }

    private static String fetch(String url) throws IOException {
        if (!url.startsWith(RAW)) throw new IOException("address not allowed");
        HttpURLConnection c = open(url, "", "*/*");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            return readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static String now() {
        return new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ITALY).format(new java.util.Date());
    }

    /** true if the launcher has permission to install without confirmation (signed with the platform key). */
    public boolean canInstallSilently() {
        return ctx.checkSelfPermission("android.permission.INSTALL_PACKAGES") == PackageManager.PERMISSION_GRANTED;
    }

    /** 0.4.3 (Feature check): reads latest.json and notices.json without touching the update status. */
    public static String[] probeRemote() {
        String[] out = new String[2];
        try {
            out[0] = new JSONObject(fetch(RAW + "releases/latest.json")).optString("version", "?");
        } catch (Exception e) {
            out[0] = null;
        }
        try {
            JSONArray a = new JSONObject(fetch(RAW + "releases/notices.json")).optJSONArray("notices");
            out[1] = String.valueOf(a == null ? 0 : a.length());
        } catch (Exception e) {
            out[1] = null;
        }
        return out;
    }
}
