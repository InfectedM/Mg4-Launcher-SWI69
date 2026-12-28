package com.mg4.launcher.svc;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.mg4.launcher.ui.Prefs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 5 (upstream 0.5.0 / SWI68 1.2.0 point 11): drive profiles the user can switch between.
 * <ul>
 * <li>Up to {@link #MAX} profiles. Each one remembers drive mode (also Custom), regeneration (also One Pedal), the
 * Custom items (power, steering: only with Custom), brake pedal, LKA and the driving assistant (ACC/TJA). Every item
 * can be "leave as is" ({@link Prefs#KEEP}).</li>
 * <li>Drive mode and regeneration go through the path confirmed in the car (CarService properties, as
 * {@link StartProfile}); the other items through the vehicle settings service, value read before and after.</li>
 * <li>Applied by hand (Driving group of the bar, Settings → When the car starts), at the start as the "profile at
 * start" (inside {@link StartProfile}, so a start applies one thing only) and when a phone linked to a profile
 * connects (Bluetooth; only a hash of the address is stored, the logs say "phone of profile N"). The automatic
 * ones only with the start settings switched on (one switch for everything the launcher does by itself at a start). Precedence in one
 * start: by hand, then phone, then start: an automatic profile never covers one chosen higher up.</li>
 * <li>Manual ACC/TJA can change in motion. Start ACC/TJA waits for P. Other items require a stop. If the car
 * moves the rest is skipped and the log says what was left.</li>
 * </ul>
 * Not ported from upstream: the Comfort part (battery heating, temperature: the climate at start is already in
 * StartProfile), export/import to a file and the automatic switch-off with MG4 Control installed.
 * Diag keys: driveProfile.apply (profile number, never the name), driveProfile.saved.
 */
public final class DriveProfiles {
    public static final int MAX = 5;
    private static final String K_LIST = "driveProfiles", K_START = "driveProfileStart";
    private static final String TAG = "driveProfile.apply";

    /** Reasons, in order of precedence. */
    public static final int WHY_START = 1, WHY_PHONE = 2, WHY_MANUAL = 3;

    public static final class Profile {
        public String name = "";
        public int mode = Prefs.KEEP, regen = Prefs.KEEP, power = Prefs.KEEP, steer = Prefs.KEEP, pedal = Prefs.KEEP;
        public int lka = Prefs.KEEP, acc = Prefs.KEEP;
        /** Linked phone: hash of the Bluetooth address (never the address itself); "" none. */
        public String phone = "";

        JSONObject toJson() throws org.json.JSONException {
            return new JSONObject().put("name", name).put("mode", mode).put("regen", regen).put("power", power)
                    .put("steer", steer).put("pedal", pedal).put("lka", lka).put("acc", acc).put("phone", phone);
        }

        static Profile fromJson(JSONObject o) {
            Profile p = new Profile();
            p.name = o.optString("name", "");
            int m = o.optInt("mode", Prefs.KEEP);
            p.mode = m == 2 || m == 3 || m == 4 || m == 6 || m == VehicleClient.MODE_CUSTOM ? m : Prefs.KEEP;
            int r = o.optInt("regen", Prefs.KEEP);
            p.regen = (r >= 0 && r <= 3) || r == VehicleClient.REGEN_ONE_PEDAL ? r : Prefs.KEEP;
            int pw = o.optInt("power", Prefs.KEEP), st = o.optInt("steer", Prefs.KEEP);
            p.power = VehicleClient.customValid(VehicleClient.ITEM_POWER, pw) ? pw : Prefs.KEEP;
            p.steer = VehicleClient.customValid(VehicleClient.ITEM_STEER, st) ? st : Prefs.KEEP;
            int pd = o.optInt("pedal", Prefs.KEEP);
            p.pedal = pd >= 0 && pd <= 2 ? pd : Prefs.KEEP;
            int l = o.optInt("lka", Prefs.KEEP);
            p.lka = l == 0 || l == 1 ? l : Prefs.KEEP;
            int a = o.optInt("acc", Prefs.KEEP);
            p.acc = a == 1 || a == 2 || a == 4 ? a : Prefs.KEEP;
            String ph = o.optString("phone", "");
            p.phone = ph.matches("[0-9a-f]{12}") ? ph : "";
            return p;
        }

        public boolean empty() {
            return mode == Prefs.KEEP && regen == Prefs.KEEP && power == Prefs.KEEP && steer == Prefs.KEEP
                    && pedal == Prefs.KEEP && lka == Prefs.KEEP && acc == Prefs.KEEP;
        }
    }

    private DriveProfiles() {}

    private static volatile int count = -1;

    private static SharedPreferences sp(Context c) {
        return Prefs.sp(c);
    }

    public static synchronized List<Profile> load(Context c) {
        List<Profile> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp(c).getString(K_LIST, "[]"));
            for (int i = 0; i < a.length() && out.size() < MAX; i++) out.add(Profile.fromJson(a.getJSONObject(i)));
        } catch (Exception e) {
            Diag.error("driveProfile.saved", "not readable: " + e.getClass().getSimpleName());
        }
        count = out.size();
        return out;
    }

    public static synchronized void save(Context c, List<Profile> list) {
        try {
            JSONArray a = new JSONArray();
            for (int i = 0; i < list.size() && i < MAX; i++) a.put(list.get(i).toJson());
            cancelStartAcc();
            sp(c).edit().putString(K_LIST, a.toString()).apply();
            if (count != Math.min(list.size(), MAX)) lastApplied = -1;   // a profile was added or removed
            else if (lastApplied >= 0 && lastApplied < list.size()) lastName = title(list.get(lastApplied), "#" + (lastApplied + 1));
            count = Math.min(list.size(), MAX);
            if (startIndex(c) >= list.size()) setStartIndex(c, -1);
        } catch (Exception e) {
            Diag.error("driveProfile.saved", "not saved: " + e.getClass().getSimpleName());
        }
    }

    /** Number of saved profiles (cached after the first load; the Driving group asks on every reading). */
    public static int count() {
        return Math.max(0, count);
    }

    /** Display name ("Profile N" text given by the caller when the name is empty). */
    public static String title(Profile p, String fallback) {
        String n = p.name.trim();
        return n.isEmpty() ? fallback : n;
    }

    /** Profile applied at the start (inside StartProfile): index, -1 none. */
    public static int startIndex(Context c) {
        return sp(c).getInt(K_START, -1);
    }

    public static synchronized void setStartIndex(Context c, int i) {
        cancelStartAcc();
        sp(c).edit().putInt(K_START, i).apply();
    }

    // ---- phone ---------------------------------------------------------------------------------------

    /** Hash of a Bluetooth address (SHA-256, 12 characters): the address is never stored nor logged. */
    public static String phoneKey(String address) {
        if (address == null || address.isEmpty()) return "";
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(address.toUpperCase(java.util.Locale.ROOT).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format(java.util.Locale.ROOT, "%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static final PhoneSessions phones = new PhoneSessions();

    /** Phone connected now {address, name (screen only)}, or null. */
    public static String[] connectedPhone() {
        PhoneSessions.Link link = phoneLink();
        return link == null ? null : new String[]{link.address, link.name};
    }

    static PhoneSessions.Link phoneLink() {
        long scan = phones.beforeScan();
        if (phones.current() == null) {
            // Do not let a slow scan resurrect a phone disconnected during discovery.
            try {
                BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
                if (ad != null && ad.getBondedDevices() != null) for (BluetoothDevice d : ad.getBondedDevices()) {
                    if (Boolean.TRUE.equals(d.getClass().getMethod("isConnected").invoke(d))) {
                        phones.discovered(scan, d.getAddress(), d.getName());
                        break;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return phones.current();
    }

    /** Index and saved phone key are valid only within the request's profile revision. */
    static int phoneProfile(Context c, PhoneSessions.Link link) {
        if (link == null) return -1;
        String key = phoneKey(link.address);
        List<Profile> list = load(c);
        for (int i = 0; i < list.size(); i++) if (!key.isEmpty() && key.equals(list.get(i).phone)) return i;
        return -1;
    }

    // ---- start, phone, by hand -----------------------------------------------------------------------

    private static Context app;
    private static volatile VehicleClient vehicle;
    private static final java.util.concurrent.ExecutorService EXEC = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mg4-profiles");
        t.setDaemon(true);
        return t;
    });
    /** Last profile applied (index, -1 none), for the Driving group tile. */
    private static volatile int lastApplied = -1;

    public static int lastApplied() {
        return lastApplied;
    }

    private static volatile String lastName = "";

    /** Name of the last profile applied, "" none (cached: the Driving group asks on every reading). */
    public static String lastAppliedName() {
        return lastApplied >= 0 ? lastName : "";
    }

    /** Precedence of the profile already applied in this start (WHY_*), 0 none. */
    private static volatile int startLevel;
    private static volatile boolean busy;

    /** From MainActivity: vehicle client and the Bluetooth receiver (once). */
    public static synchronized void start(Context c, VehicleClient v) {
        vehicle = v;
        if (app != null) return;
        app = c.getApplicationContext();
        load(app);   // fills the cached count
        BroadcastReceiver bt = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                try {
                    BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (d == null) return;
                    if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(i.getAction())) {
                        phones.disconnect(d.getAddress());
                        return;
                    }
                    // security: only a paired phone whose calls or audio profile really connected (a raw ACL link
                    // can be opened by any nearby device using a known address)
                    if (i.getIntExtra("android.bluetooth.profile.extra.STATE", -1) != 2) return;   // BluetoothProfile.STATE_CONNECTED
                    if (d.getBondState() != BluetoothDevice.BOND_BONDED) {
                        Diag.put("driveProfile.phone", "profile connected from a device that is not paired: ignored");
                        return;
                    }
                    phoneConnected(phones.connect(d.getAddress(), d.getName()));
                } catch (Throwable e) {
                    Diag.error("driveProfile.phone", e.getClass().getSimpleName());
                }
            }
        };
        // the car is the hands-free / audio sink side: HFP client and A2DP sink connection states (hidden constants)
        IntentFilter f = new IntentFilter("android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED");
        f.addAction("android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED");
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        app.registerReceiver(bt, f);
    }

    /** From StartProfile: a new start begins (resets the precedence). */
    static synchronized void newStart() {
        cancelStartAcc();
        startLevel = 0;
        phoneDone = false;
        startMark = android.os.SystemClock.elapsedRealtime() - NOTICE_MS;
    }

    /** A start is noticed by polling: a tile used just before belongs to it already. */
    private static final long NOTICE_MS = 3000L;
    private static long startMark;
    /** When the driver last changed each item (LKA, brake pedal, Custom) by hand. */
    private static final long[] byHand = new long[VehicleClient.ITEM_STEER + 1];

    /** The driver used the tile: an automatic profile of this start no longer touches this item. */
    static synchronized void itemByHand(int item) {
        byHand[item] = android.os.SystemClock.elapsedRealtime();
    }

    // Separate from the ACC ticket: authorizing ACC itself consumes its own ticket.
    private static volatile long revision;
    private static volatile long drivingRevision;

    /** Editing start mode or regen invalidates old drive retries, not cabin settings or ACC. */
    public static synchronized void drivingChanged() {
        drivingRevision++;
    }

    public static synchronized void cancelStartAcc() {
        revision++;
        VehicleClient.ACC.cancel();
    }

    static boolean currentClient(VehicleClient v) {
        return v != null && vehicle == v;
    }

    /** Snapshot at scheduling time. Even a short READY exit invalidates pending writes. */
    static final class Request {
        final VehicleClient client;
        final boolean explicit;
        final boolean manualProfile;
        final DrivePolicy.StartDrive startDrive;
        private final long ticket, drivingTicket;
        private final PhoneSessions.Link phone;

        Request(VehicleClient client, boolean explicit, boolean manualProfile, PhoneSessions.Link phone) {
            this(client, explicit, manualProfile, phone, revision, drivingRevision, null);
        }

        Request(VehicleClient client, boolean explicit, DrivePolicy.StartDrive startDrive) {
            this(client, explicit, false, null, revision, drivingRevision, startDrive);
        }

        private Request(VehicleClient client, boolean explicit, boolean manualProfile, PhoneSessions.Link phone,
                        long ticket, long drivingTicket, DrivePolicy.StartDrive startDrive) {
            this.ticket = ticket;
            this.drivingTicket = drivingTicket;
            this.startDrive = startDrive;
            this.client = client;
            this.explicit = explicit;
            this.manualProfile = manualProfile;
            this.phone = phone;
        }

        Request forPhone(PhoneSessions.Link link) {
            // Retain the original trip/profile revision when the start task selects a phone.
            return new Request(client, explicit, manualProfile, link, ticket, drivingTicket, startDrive);
        }

        boolean current() {
            return currentClient(client) && ticket == revision
                    && (explicit || new Prefs(app).startEnabled())
                    && (phone == null || phone == phones.current());
        }

        String blocked() {
            if (!current()) return "obsolete profile";
            String reason = client.profileBlock(!manualProfile, startDrive);
            return current() ? reason : "obsolete profile";
        }

        /** Automatic profiles respect what the driver changed; one chosen by hand applies everything. */
        boolean leaves(int item) {
            if (explicit || manualProfile) return false;
            synchronized (DriveProfiles.class) {
                return byHand[item] > 0 && byHand[item] >= startMark;
            }
        }

        String drivingBlock() {
            String reason = blocked();
            if (reason == null && !manualProfile && drivingTicket != drivingRevision) reason = "driving selection changed";
            if (reason == null && startDrive != null) reason = startDrive.blocked(android.os.SystemClock.elapsedRealtime());
            if (reason != null) Diag.put(TAG, "not sent: " + reason);
            return reason;
        }

        boolean allowed() {
            String reason = blocked();
            if (reason != null) Diag.put(TAG, "not sent: " + reason);
            return reason == null;
        }
    }

    /** Called from the normal vehicle poll. Never retain a pending change across trips. */
    static void checkStartAcc(Context c, VehicleClient v, VehicleClient.State state) {
        AccControl acc = VehicleClient.ACC;
        // StartProfile already invalidates the trip on the actual READY exit.
        // Repeated OFF samples must leave a new manual request alone.
        if (!AccControl.parked(state.ready, state.gear, state.speedKmh)) return;
        long revision = acc.revision();
        int mode = acc.pending(startIndex(c));
        if (mode == 0 || !new Prefs(c).startEnabled()) return;
        v.requestAcc(mode, AccControl.Source.START, revision, ok -> Diag.put("driveProfile.acc", ok ? "confirmed in P" : "not confirmed"));
    }

    /** True if a profile of higher precedence than why was already applied in this start (applySync would skip it). */
    static boolean outranked(int why) {
        return why < startLevel;
    }

    /** The phone profile was already taken in this start (a Bluetooth reconnection does not apply it again). */
    private static boolean phoneDone;

    /** Takes the phone profile for this start: false if the Bluetooth path (or StartProfile) already took it. */
    static synchronized boolean claimPhone(Request request) {
        if (phoneDone || request.phone == null || !request.current()) return false;
        phoneDone = true;
        return true;
    }

    private static synchronized void phoneConnected(PhoneSessions.Link link) {
        String key = phoneKey(link.address);
        Context c = app;
        if (c == null || key.isEmpty()) return;
        List<Profile> list = load(c);
        for (int i = 0; i < list.size(); i++) {
            if (!key.equals(list.get(i).phone)) continue;
            if (!new Prefs(c).startEnabled()) {
                Diag.put(TAG, "phone of profile " + (i + 1) + " connected · not applied: start settings off");
                return;
            }
            VehicleClient v = vehicle;
            if (v == null || v.last().ready != 1) {
                Diag.put(TAG, "phone of profile " + (i + 1) + " connected · not applied: car not in READY");
                return;
            }
            Request request = new Request(v, false, false, link);
            if (!claimPhone(request)) {
                Diag.put(TAG, "phone of profile " + (i + 1) + " connected again · already applied in this start");
                return;
            }
            VehicleClient.ACC.cancel();
            // the phone usually connects a few seconds after READY: after the start (which waits 4 s itself)
            final int idx = i;
            long delay = 8000;
            DrivePolicy.Attempt pending = new DrivePolicy.Attempt(android.os.SystemClock.elapsedRealtime(), delay + 5000);
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (pending.fresh(android.os.SystemClock.elapsedRealtime()) && request.current())
                    enqueue(c, idx, WHY_PHONE, null, request);
            }, delay);
            return;
        }
    }

    public interface Done {
        /** ok, and why not: "" ok, "moving", "busy", "level", "none", "refused". */
        void done(boolean ok, String why);
    }

    /** Applies a profile on its own thread; done on the main thread, if not null. */
    public static void apply(Context c, int idx, int why, Done done) {
        if (why == WHY_MANUAL) cancelStartAcc();
        enqueue(c, idx, why, done, new Request(vehicle, why == WHY_MANUAL, why == WHY_MANUAL, null));
    }

    private static void enqueue(Context c, int idx, int why, Done done, Request request) {
        Context ac = c.getApplicationContext();
        DrivePolicy.Attempt queued = new DrivePolicy.Attempt(android.os.SystemClock.elapsedRealtime(), 5000);
        EXEC.execute(() -> {
            StringBuilder log = new StringBuilder();
            String res = queued.fresh(android.os.SystemClock.elapsedRealtime())
                    ? applySync(ac, idx, why, false, log, request) : "busy";
            if (done != null) new Handler(Looper.getMainLooper()).post(() -> done.done(res.isEmpty(), res));
        });
    }

    /** Wait only on a profile worker. The vehicle thread handles the one-second readback. */
    static String applyAccSync(VehicleClient v, int mode, AccControl.Source source, long revision) {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        boolean[] confirmed = {false};
        if (!v.requestAcc(mode, source, revision, ok -> {
            confirmed[0] = ok;
            done.countDown();
        })) return "busy";
        try {
            return done.await(5, java.util.concurrent.TimeUnit.SECONDS) && confirmed[0] ? "" : "acc";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "acc";
        }
    }

    private static String whyText(int why) {
        return why == WHY_MANUAL ? "by hand" : why == WHY_PHONE ? "phone connected" : "car start";
    }

    /** A slow readback from a previous trip must not claim precedence in a new one. */
    private static synchronized boolean recordProfile(Request request, int why, int idx, Profile profile) {
        if (!request.current()) return false;
        startLevel = Math.max(startLevel, why);
        lastApplied = idx;
        lastName = title(profile, "#" + (idx + 1));
        return true;
    }

    /**
     * Applies profile idx now (worker thread). skipDriving: drive mode and regeneration were already done by the
     * caller (StartProfile merges them with its own). Appends the result to log; returns "" if everything was read
     * back right, otherwise the reason (see {@link Done}).
     */
    static String applySync(Context c, int idx, int why, boolean skipDriving, StringBuilder log, Request request) {
        VehicleClient v = request.client;
        List<Profile> list = load(c);
        String head = "profile " + (idx + 1) + " · " + whyText(why);
        if (!request.current() || idx < 0 || idx >= list.size()) {
            Diag.put(TAG, head + " · profile not found");
            return "none";
        }
        if (why < startLevel) {
            Diag.put(TAG, head + " · skipped: a profile " + whyText(startLevel) + " was already applied in this start");
            return "level";
        }
        synchronized (DriveProfiles.class) {
            if (busy) {
                Diag.put(TAG, head + " · skipped: another profile is being applied");
                return "busy";
            }
            busy = true;
        }
        StringBuilder sb = new StringBuilder(head);
        try {
            Profile p = list.get(idx);
            if (why == WHY_PHONE && (request.phone == null || !p.phone.equals(phoneKey(request.phone.address)))) {
                sb.append(" · phone no longer matches profile");
                return "none";
            }
            if (why == WHY_PHONE) VehicleClient.ACC.cancel();
            boolean accOk = true;
            boolean manualAcc = why == WHY_MANUAL && p.acc != Prefs.KEEP;
            if (manualAcc) {
                String status = applyAccSync(v, p.acc, AccControl.Source.MANUAL, VehicleClient.ACC.revision());
                if ("busy".equals(status)) return status;
                accOk = status.isEmpty();
                sb.append(accOk ? " · ACC/TJA confirmed" : " · ACC/TJA not confirmed");
                if (accOk && !recordProfile(request, why, idx, p)) return "none";
            }
            String stop = request.blocked();
            if (stop != null) {
                if (manualAcc) {
                    if (!accOk) return "acc";
                    boolean other = p.mode != Prefs.KEEP || p.regen != Prefs.KEEP || p.power != Prefs.KEEP
                            || p.steer != Prefs.KEEP || p.pedal != Prefs.KEEP || p.lka != Prefs.KEEP;
                    if (other) sb.append(" · other items skipped: ").append(stop);
                    return other ? "accOnly" : "";
                }
                sb.append(" · STOPPED: ").append(stop).append(" · no other items applied");
                return "moving";
            }
            boolean allOk = accOk;
            if (!skipDriving && (p.mode != Prefs.KEEP || p.regen != Prefs.KEEP)) {
                StringBuilder d = new StringBuilder();
                try {
                    allOk &= StartProfile.driving(request, p.mode, p.regen, d);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    allOk = false;
                }
                sb.append(" · ").append(d);
            }
            List<int[]> items = new ArrayList<>();
            // Custom items only count with the drive mode Custom (the one of the profile, or the car's if kept)
            boolean custom = p.mode == VehicleClient.MODE_CUSTOM || (p.mode == Prefs.KEEP && v.readDrivingSync()[0] == VehicleClient.MODE_CUSTOM);
            if (custom && p.power != Prefs.KEEP) items.add(new int[]{VehicleClient.ITEM_POWER, p.power});
            if (custom && p.steer != Prefs.KEEP) items.add(new int[]{VehicleClient.ITEM_STEER, p.steer});
            if (p.pedal != Prefs.KEEP) items.add(new int[]{VehicleClient.ITEM_PEDAL, p.pedal});
            // security: driver assistance (LKA, ACC/TJA) is never changed just because a phone connected
            boolean byPhone = why == WHY_PHONE;
            if (p.lka != Prefs.KEEP && !byPhone) items.add(new int[]{VehicleClient.ITEM_LKA, p.lka});
            if (byPhone && (p.lka != Prefs.KEEP || p.acc != Prefs.KEEP)) sb.append(" · LKA/ACC left as they are (applied by phone)");
            for (int k = 0; k < items.size(); k++) {
                int[] it = items.get(k);
                stop = request.blocked();
                if (stop != null) {
                    StringBuilder rest = new StringBuilder();
                    for (int j = k; j < items.size(); j++) rest.append(j == k ? "" : ", ").append(VehicleClient.itemName(items.get(j)[0]));
                    sb.append(" · STOPPED: ").append(stop).append(" · left to do: ").append(rest);
                    return !accOk ? "acc" : manualAcc ? "accOnly" : "moving";
                }
                int[] r = v.setItemSync(it[0], it[1], request);
                boolean ok = r[2] == VehicleClient.ITEM_OK || r[2] == VehicleClient.ITEM_SAME
                        || r[2] == VehicleClient.ITEM_BY_HAND;
                if (!ok) allOk = false;
                sb.append(" · ").append(VehicleClient.itemName(it[0])).append(' ')
                        .append(r[0] == Integer.MIN_VALUE ? "?" : String.valueOf(r[0])).append('→')
                        .append(r[1] == Integer.MIN_VALUE ? "?" : String.valueOf(r[1]))
                        .append(r[2] == VehicleClient.ITEM_SAME ? " (already so)" : r[2] == VehicleClient.ITEM_OK ? "" : " (" + VehicleClient.itemResult(r[2]) + ")");
            }
            if (p.empty()) sb.append(" · nothing to change");
            if (!recordProfile(request, why, idx, p)) {
                sb.append(" · obsolete profile");
                return "none";
            }
            sb.append(allOk ? " · all read back right" : " · some items did not change");
            return !accOk ? "acc" : allOk ? "" : "refused";
        } finally {
            Diag.put(TAG, sb.toString());
            log.append(log.length() > 0 ? " · " : "").append(sb);
            synchronized (DriveProfiles.class) {
                busy = false;
            }
        }
    }
}
