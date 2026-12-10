package com.mg4.launcher.svc;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.text.SimpleDateFormat;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Upstream 0.6.3: common MG4 folder on the infotainment storage, shared with the MG4 Radio app (com.mg4.radio). The data
 * stays if one of the two apps is removed and nothing is downloaded twice.
 * <pre>
 *   MG4/loghi/&lt;CC&gt;/            country logo pack (one file per station + alias.txt)
 *   MG4/loghi/indice.json      version and SHA-256 of the packs present
 *   MG4/loghi/_stazioni/       logos broadcast by DAB stations, only when the pack has none
 *   MG4/radio/preferiti.json   launcher favourites, shared with MG4 Radio
 *   MG4/radio/dab-elenco.json  DAB stations heard (the R45 radio service does not give the list to external clients)
 *   MG4/.lock                  lock against two writers at once (launcher and MG4 Radio)
 * </pre>
 * The folder names, file names and JSON field names above are a contract with MG4 Radio (written in Italian by the
 * original author): they must NOT be translated or renamed.
 * <p>
 * Rules: write to a temporary file in the same folder and rename it at the end (never a half-written file); JSON files
 * keep the last good copy (.bak) and a broken one is ignored; before writing the file is re-read and only our own change
 * is applied (merge, not overwrite).
 * <p>
 * Permission: Android 9 shared storage with WRITE_EXTERNAL_STORAGE, which the launcher grants itself with the platform
 * signature (GRANT_RUNTIME_PERMISSIONS). If reading or writing fails the launcher keeps logos and lists in its private
 * storage as before and logs it (radio.shared.permission). Everything stays on the car: nothing is uploaded.
 * <p>
 * Compatible with MG4 Radio 0.1.0, which writes the index as {"versione":1,"paesi":{CC:{versione,sha256,da}}} and the lists
 * as {"versione":1,"app":…,"stazioni":[…]}. The launcher reads and writes both shapes (extra fields bother nobody), so
 * neither app downloads again a pack the other already has.
 */
public final class SharedMg4 {
    public static final int FORMAT = 1;
    private static volatile Boolean usable;
    private static volatile long checkedAt;
    private static volatile String lastCheck = "not checked yet";

    private SharedMg4() {}

    public static File root() {
        return new File(Environment.getExternalStorageDirectory(), "MG4");
    }

    public static File logos() {
        return new File(root(), "loghi");
    }

    public static File stationLogos() {
        return new File(logos(), "_stazioni");
    }

    public static File radio() {
        return new File(root(), "radio");
    }

    // ---- permission ---------------------------------------------------------------------------

    /** Grants the launcher read and write access to the shared storage (platform signature). true if granted. */
    public static boolean grantStorage(Context c) {
        boolean all = true;
        for (String perm : new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE}) {
            if (c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) continue;
            try {
                PackageManager pm = c.getPackageManager();
                pm.getClass().getMethod("grantRuntimePermission", String.class, String.class, android.os.UserHandle.class)
                        .invoke(pm, c.getPackageName(), perm, android.os.Process.myUserHandle());
            } catch (Throwable ignored) {
            }
            if (c.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) all = false;
        }
        return all;
    }

    /**
     * Real test of the shared folder: permission, folder, write of a temporary file, rename, read back, delete, lock.
     * Log line radio.shared.permission. Worker thread. Returns {"ok"|"no", text}.
     */
    public static String[] permissionCheck(Context c) {
        boolean granted = grantStorage(c);
        File r = root();
        String res;
        boolean ok = false;
        try {
            if (!r.isDirectory() && !r.mkdirs()) throw new IOException("folder " + r.getPath() + " not created");
            byte[] probe = ("probe " + System.currentTimeMillis()).getBytes("UTF-8");
            File f = new File(r, ".probe-" + android.os.Process.myPid());
            locked(() -> {
                writeAtomic(f, probe);
                return null;
            });
            byte[] back = read(f, 1024);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
            if (!java.util.Arrays.equals(probe, back)) throw new IOException("file read back differs");
            ok = true;
            res = "✓ read and write in " + r.getPath() + " (write permission: " + (granted ? "granted" : "not granted") + ")";
        } catch (Throwable e) {
            res = "✗ shared folder not usable: " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage())
                    + " (write permission: " + (granted ? "granted" : "not granted") + ") · logos in the launcher storage";
        }
        usable = ok;
        checkedAt = System.currentTimeMillis();
        lastCheck = res;
        Diag.put("radio.shared.permission", res);
        return new String[]{ok ? "ok" : "no", res};
    }

    /** Can the shared folder be used? Checked once (again after 10 minutes if it did not work). */
    public static boolean usable(Context c) {
        Boolean u = usable;
        if (u == null || !u && System.currentTimeMillis() - checkedAt > 10 * 60_000L) permissionCheck(c);
        return Boolean.TRUE.equals(usable);
    }

    public static String lastCheck() {
        return lastCheck;
    }

    /** The one-time move has two parts (logo packs; favourites and DAB list): radio.shared.move shows both. */
    private static final Map<String, String> MOVES = new LinkedHashMap<>();

    public static void noteMove(String part, String text) {
        synchronized (MOVES) {
            MOVES.put(part, text);
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : MOVES.entrySet()) sb.append(sb.length() == 0 ? "" : " | ").append(e.getKey()).append(": ").append(e.getValue());
            Diag.put("radio.shared.move", sb.toString());
        }
    }

    // ---- lock and safe writing ---------------------------------------------------------------

    public interface Io<T> {
        T run() throws Exception;
    }

    /**
     * Runs job holding the MG4/.lock lock (also across apps: a system file lock, released by itself if the app stops).
     * Waits at most 10 s.
     */
    public static synchronized <T> T locked(Io<T> job) throws Exception {
        File r = root();
        if (!r.isDirectory() && !r.mkdirs()) throw new IOException("folder not created");
        try (RandomAccessFile raf = new RandomAccessFile(new File(r, ".lock"), "rw"); FileChannel ch = raf.getChannel()) {
            FileLock lock = null;
            long until = System.currentTimeMillis() + 10_000;
            while (lock == null) {
                try {
                    lock = ch.tryLock();
                } catch (java.nio.channels.OverlappingFileLockException e) {
                    lock = null;
                }
                if (lock != null) break;
                if (System.currentTimeMillis() > until) throw new IOException("shared folder busy (another app)");
                Thread.sleep(100);
            }
            try {
                return job.run();
            } finally {
                lock.release();
            }
        }
    }

    /** Writes to a temporary file in the same folder and renames it: readers never see a half-written file. */
    public static void writeAtomic(File f, byte[] data) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("folder not created: " + dir.getName());
        File tmp = new File(dir, "." + f.getName() + ".tmp-" + android.os.Process.myPid());
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(data);
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            throw new IOException("rename failed: " + f.getName());
        }
    }

    /** JSON with the last good copy: the current version becomes .bak, then the new one is written. */
    public static void writeJson(File f, JSONObject o) throws Exception {
        byte[] data = o.toString(1).getBytes("UTF-8");
        if (f.isFile() && readJsonFile(f) != null) writeAtomic(new File(f.getParentFile(), f.getName() + ".bak"), read(f, 4_000_000));
        writeAtomic(f, data);
    }

    /** JSON read; if the file is broken or missing the last good copy (.bak) is used; null if nothing good exists. */
    public static JSONObject readJson(File f) {
        JSONObject o = readJsonFile(f);
        if (o != null) return o;
        return readJsonFile(new File(f.getParentFile(), f.getName() + ".bak"));
    }

    private static JSONObject readJsonFile(File f) {
        try {
            if (!f.isFile()) return null;
            return new JSONObject(new String(read(f, 4_000_000), "UTF-8"));
        } catch (Throwable e) {
            return null;
        }
    }

    static byte[] read(File f, int max) throws IOException {
        if (f.length() > max) throw new IOException("file too large: " + f.getName());
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.max(16, f.length()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    // ---- logo index --------------------------------------------------------------------------

    /** MG4/loghi/indice.json: {"formato":1,"pacchetti":{"IT":{"versione":3,"sha256":"…","fonte":"internet","app":…,"data":…}}}. */
    public static File indexFile() {
        return new File(logos(), "indice.json");
    }

    /** Pack entry in the index (null if missing): "pacchetti" (launcher) or "paesi" (MG4 Radio 0.1.0). */
    public static JSONObject indexEntry(String cc) {
        JSONObject idx = readJson(indexFile());
        if (idx == null) return null;
        JSONObject p = idx.optJSONObject("pacchetti");
        JSONObject e = p == null ? null : p.optJSONObject(cc);
        JSONObject q = idx.optJSONObject("paesi");
        JSONObject r = q == null ? null : q.optJSONObject(cc);
        if (e == null) return r;
        // both present: the newer version wins (the last app that installed the pack)
        if (r != null && r.optInt("versione", 0) > e.optInt("versione", 0)) return r;
        return e;
    }

    /** Version of an index entry (shared-format field "versione"). */
    public static int entryVersion(JSONObject e) {
        return e == null ? 0 : e.optInt("versione", 0);
    }

    /** Updates (entry) or removes (null) a pack in the index: re-read, change, write. Call inside locked. */
    public static void putIndex(String cc, JSONObject entry) throws Exception {
        JSONObject idx = readJson(indexFile());
        if (idx == null) idx = new JSONObject();
        JSONObject p = idx.optJSONObject("pacchetti");
        if (p == null) p = new JSONObject();
        JSONObject q = idx.optJSONObject("paesi");   // MG4 Radio 0.1.0 shape
        if (q == null) q = new JSONObject();
        if (entry == null) {
            p.remove(cc);
            q.remove(cc);
        } else {
            entry.put("app", "com.mg4.launcher");
            entry.put("data", new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
            p.put(cc, entry);
            q.put(cc, new JSONObject().put("versione", entry.optInt("versione", 0)).put("sha256", entry.optString("sha256", ""))
                    .put("da", "com.mg4.launcher"));
        }
        idx.put("formato", FORMAT);
        idx.put("versione", FORMAT);
        idx.put("pacchetti", p);
        idx.put("paesi", q);
        writeJson(indexFile(), idx);
    }

    /** Index entry in the shared format: version, SHA-256 and source ("internet", "usb"). */
    public static JSONObject entry(int version, String sha, String source) throws Exception {
        return new JSONObject().put("versione", version).put("sha256", sha == null ? "" : sha).put("fonte", source == null ? "" : source);
    }

    // ---- station lists (favourites and DAB) -------------------------------------------------

    public interface Key {
        String of(JSONObject station);
    }

    /** Stations of the file ({"formato":1,"versione":1,"stazioni":[…]}); empty if the file is missing or broken (and no good copy). */
    public static JSONArray readStations(File f) {
        JSONObject o = readJson(f);
        JSONArray a = o == null ? null : o.optJSONArray("stazioni");
        return a == null ? new JSONArray() : a;
    }

    /**
     * Merge, not overwrite: the file is re-read, the stations in add are added/updated and those with a key in remove
     * are removed (a station removed by either app disappears for both). Under the lock.
     * @return resulting list
     */
    public static JSONArray updateStations(File f, List<JSONObject> add, Collection<String> remove, Key key) throws Exception {
        return locked(() -> {
            Map<String, JSONObject> m = new LinkedHashMap<>();
            JSONArray cur = readStations(f);
            for (int i = 0; i < cur.length(); i++) {
                JSONObject s = cur.optJSONObject(i);
                if (s != null) m.put(key.of(s), s);
            }
            if (remove != null) for (String k : remove) m.remove(k);
            if (add != null) for (JSONObject s : add) m.put(key.of(s), s);
            JSONArray out = new JSONArray();
            for (JSONObject s : m.values()) out.put(s);
            // "versione" and "app" as MG4 Radio 0.1.0, "formato" as the SWI68 launcher: only "stazioni" is read
            writeJson(f, new JSONObject().put("formato", FORMAT).put("versione", FORMAT).put("app", "com.mg4.launcher").put("stazioni", out));
            return out;
        });
    }

    // ---- folder copy -------------------------------------------------------------------------

    /** Copies the files of src (one level only) into a temporary folder inside dstParent and renames it to name. */
    public static int copyDir(File src, File dstParent, String name) throws IOException {
        File tmp = new File(dstParent, "." + name + ".tmp-" + android.os.Process.myPid());
        deleteTree(tmp);
        if (!tmp.mkdirs()) throw new IOException("temporary folder not created");
        int n = 0;
        File[] fs = src.listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.isFile()) continue;
            try (InputStream in = new FileInputStream(f); FileOutputStream o = new FileOutputStream(new File(tmp, f.getName()))) {
                byte[] buf = new byte[16384];
                int r;
                while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
            }
            n++;
        }
        File dst = new File(dstParent, name);
        deleteTree(dst);
        if (!tmp.renameTo(dst)) {
            deleteTree(tmp);
            throw new IOException("rename failed: " + name);
        }
        return n;
    }

    public static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
