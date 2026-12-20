package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import com.mg4.launcher.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Car audio sources, SWI69 version (EH32 Color Radio), like the original SWI69 home:
 *  - USB and online music: MediaBrowserService of the com.saicmotor.media app
 *  - Bluetooth: A2dpMediaBrowserService of com.android.bluetooth
 *  - FM/DAB radio: RadioMBService (session: title, text, logo, play/pause, search) +
 *    IRadioManager of com.saicmotor.radio (frequency, direct tuning, DAB stations)
 *  - CarPlay / Android Auto (allgo): com.allgo.rui + MediaBrowser for the metadata, as on the SWI68
 * Radio favorites are kept by the launcher (the Radio app saves them in a private database).
 */
public final class MediaClient {
    // --- launcher sources ------------------------------------------------------------------
    public static final int SRC_RADIO = 1, SRC_USB = 2, SRC_ONLINE = 3, SRC_BT = 4, SRC_CARPLAY = 5, SRC_AAUTO = 6;
    /** 0.4.3 (point 5): second USB port (type C), Usb2MediaBrowserService of the Media app. */
    public static final int SRC_USB2 = 7;
    /** upstream 0.4.8 (point 14): installed app that is playing (Spotify, YouTube Music…), from the active media sessions. */
    public static final int SRC_APP = 8;

    private static volatile int lastActiveSrc;

    /** Source playing right now (for the steering-wheel button log). */
    public static String currentSourceName() {
        return lastActiveSrc == 0 ? "none" : sourceName(lastActiveSrc);
    }

    public static String sourceName(Context c, int s) {
        return sourceName(s);
    }

    public static String sourceName(int s) {
        switch (s) {
            case SRC_RADIO: return "RADIO";
            case SRC_USB: return "USB MUSIC";
            case SRC_USB2: return "USB 2 MUSIC";
            case SRC_ONLINE: return "ONLINE MUSIC";
            case SRC_BT: return "BLUETOOTH";
            case SRC_CARPLAY: return "CARPLAY";
            case SRC_AAUTO: return "ANDROID AUTO";
            case SRC_APP: return "APP";
            default: return "MEDIA";
        }
    }

    // --- MediaBrowserService (SWI69) ----------------------------------------------------------
    private static final String MEDIA_PKG = "com.saicmotor.media";
    private static final String RADIO_PKG = "com.saicmotor.radio";

    // --- radio: IRadioManager (com.android.car.radio.service) ----------------------------------
    private static final String RADIO_ACTION = "com.saicmotor.IRadioService";
    private static final String RAD = "com.android.car.radio.service.IRadioManager";
    private static final int RAD_TUNE = 1, RAD_SCAN = 8, RAD_ADD_CB = 14, RAD_CURRENT = 16, RAD_ADD_DAB_CB = 37,
            RAD_DAB_TUNE = 41, RAD_DAB_QUERY_LIST = 46;
    private static final String RAD_CB = "com.android.car.radio.service.IRadioCallback";
    private static final String DAB_CB = "com.android.car.radio.service.IDabCallback";
    private static final String ACTION_NEXT_BAND = "__ACTION_NEXT_SOURCE__";
    private static final String ACTION_PREV_BAND = "__ACTION_PREV_SOURCE__";
    /** SWI69 Radio app bands (order of FeatureUtil.getRadioBands: DAB, FM, AM). */
    public static final int BAND_AM = 0, BAND_FM = 1, BAND_DAB = 4;

    // --- CarPlay / Android Auto ---------------------------------------------------------------
    private static final String RUI = "com.allgo.rui.IRemoteUIService";
    private static final int RUI_LAUNCH_APP = 8, RUI_ACTIVE_DEVICE = 15, RUI_GET_STATUS = 17, RUI_MEDIA_KEY = 18;
    public static final int DEV_CARPLAY = 1, DEV_AAUTO = 2;

    /** Radio station (FM / DAB favorites). DAB needs all the fields of RadioDabStation. */
    public static final class Station {
        public int band, khz, eid, index, pty, type, channel;
        public long sid;
        public String name = "", ensemble = "";
        public String key = "";
        public Bitmap logo;

        /** Stable station identity for list matching; deliberately independent of the logo cache key. */
        public String identityKey() {
            if (band != BAND_DAB) return "fm:" + band + ":" + khz;
            if (sid != 0 && eid != 0) return "dab:" + eid + ":" + sid;
            if (sid != 0) return "dab:sid:" + sid;
            // The ensemble alone identifies a multiplex, never a service within it.
            String multiplex = eid != 0 ? "eid:" + eid : "channel:" + channel + ":" + ensemble;
            if (index > 0) return "dab:" + multiplex + ":index:" + index + ":" + type;
            return "dab:" + multiplex + ":name:" + name.trim().toLowerCase(java.util.Locale.ROOT) + ":" + type;
        }

        /** A title alone may describe multiple DAB services. Never take the first ambiguous match. */
        static Station findDab(List<Station> stations, String name, Station hint) {
            Station match = null;
            for (Station st : stations) {
                if (st.band != BAND_DAB || !name.equalsIgnoreCase(st.name)) continue;
                if (hint != null) {
                    if (hint.eid != 0 && hint.eid != st.eid) continue;
                    if (hint.eid == 0 && hint.channel != 0 && hint.channel != st.channel) continue;
                    if (hint.eid == 0 && !hint.ensemble.isEmpty() && !hint.ensemble.equalsIgnoreCase(st.ensemble)) continue;
                    if (hint.index > 0 && hint.index != st.index) continue;
                    if (hint.type != 0 && hint.type != st.type) continue;
                }
                if (match != null && !match.identityKey().equals(st.identityKey())) return null;
                match = st;
            }
            if (match != null) return match;
            // Keep a saved tune address when the list is empty. A bare title is insufficient.
            return hint != null && (hint.index > 0 || hint.eid != 0 || hint.channel != 0) ? hint : null;
        }

        Station forTune(List<Station> dab) {
            if (band != BAND_DAB || sid != 0) return this;
            return findDab(dab, name, this);
        }

        boolean removeFrom(List<Station> stations) {
            String id = identityKey();
            for (int i = 0; i < stations.size(); i++) {
                if (!id.equals(stations.get(i).identityKey())) continue;
                stations.remove(i);
                return true;
            }
            return false;
        }

        /** Short name to show: RDS/DAB name or frequency. */
        public String label() {
            if (!name.isEmpty()) return name;
            if (band == BAND_AM) return khz + " kHz";
            return String.format(com.mg4.launcher.L.locale(), "%.1f", khz / 1000f);
        }

        /** Second line in the list: frequency (FM) or multiplex (DAB). */
        public String detail() {
            if (band == BAND_DAB) return ensemble.isEmpty() ? "DAB+" : "DAB+ · " + ensemble;
            if (band == BAND_AM) return khz + " kHz";
            return String.format(com.mg4.launcher.L.locale(), "%.1f MHz", khz / 1000f);
        }

        JSONObject toJson() throws Exception {
            return new JSONObject().put("band", band).put("khz", khz).put("sid", sid).put("eid", eid)
                    .put("index", index).put("pty", pty).put("type", type).put("channel", channel)
                    .put("name", name).put("ensemble", ensemble);
        }

        static Station fromJson(JSONObject o) {
            Station s = new Station();
            s.band = o.optInt("band", BAND_FM);
            s.khz = o.optInt("khz");
            s.sid = o.optLong("sid");
            s.eid = o.optInt("eid");
            s.index = o.optInt("index");
            s.pty = o.optInt("pty");
            s.type = o.optInt("type");
            s.channel = o.optInt("channel");
            s.name = o.optString("name", "");
            s.ensemble = o.optString("ensemble", "");
            return s;
        }
    }

    /** Media state shown by the launcher. */
    public static final class State {
        public int source;                 // active or chosen source
        public boolean playing;
        public String title = "";
        public String subtitle = "";
        public String artist = "";
        private MediaController seekSession;

        public boolean canSeek() { return seekSession != null && durationMs > 0; }

        public boolean sameTrack(State other) {
            return other != null && source == other.source && seekSession == other.seekSession
                    && durationMs == other.durationMs && title.equals(other.title) && subtitle.equals(other.subtitle);
        }
        public long positionMs = -1, durationMs = -1;
        public int radioBand = BAND_FM;
        public String radioFreq = "";      // e.g. "101,5"
        public String radioUnit = "MHz";
        public String stationKey = "";     // logo cache key, never a station identifier
        public boolean stationIsFavorite;
        public Bitmap logo;                // logo of the station on air, if available
        public Bitmap art;                 // 0.4.2: cover art from the session (Bluetooth/USB/online), if the phone sends it
        public List<Station> favorites = new ArrayList<>();
        public List<Station> stations = new ArrayList<>();   // list for the band on air (FM or DAB)
        public boolean scanning;                              // station search in progress
        /** upstream 0.6.7: failed searches since the launcher started (the home shows a notice when it grows). */
        public int scanFailures;
        public int radioKhz;                                  // FM frequency on air (to highlight it)
        public int deviceType;             // 0 none, 1 CarPlay, 2 Android Auto
        /** upstream 0.4.8: app that is playing ("Playing app" source): package and app name, empty if none. */
        public String appPkg = "", appLabel = "";
        public String deviceName = "";
        public final List<Integer> sources = new ArrayList<>();
        // navigation directions from CarPlay/AA
        public boolean tbtActive;
        public String tbtDistance = "", tbtRoad = "", tbtArrival = "";
        // built-in radio screen (com.mg4.launcher.radio): both band lists with thumbnails, DAB service and PTY on air,
        // source actually playing (filled only in the snapshot for the radio screen)
        public List<Station> fm = new ArrayList<>(), dab = new ArrayList<>();
        public long radioSid;
        public int radioPty = -1;
        public int active;
        /** Station on air with all the fields needed to tune it again or add it to the favourites (null if none). */
        public Station radioStation;
        /** Radio app installed and radio service connected (read on the worker thread). */
        public boolean radioAppPresent, radioServiceLinked;
    }

    public interface Listener {
        void onMediaState(State s);
    }

    /** A MediaBrowserService with its controller and automatic reconnection. */
    private final class Browser {
        final String name;
        final ComponentName cn;
        volatile MediaBrowser browser;
        volatile MediaController controller;
        MediaController.Callback callback;
        /**
         * Fork: cached metadata, updated by the service itself (onMetadataChanged). Before, the 1 s poll requested it over
         * binder every second and each reply brought a new DAB cover/logo (~400 KB). With the same object, the cover is
         * the same Bitmap and the screen does not re-upload the texture. Safety net: re-read after 30 s.
         */
        volatile MediaMetadata meta;
        volatile long metaAt;
        private MediaController.Callback metaCb;

        private MediaController.Callback metadataCallback(MediaController owner) {
            return new MediaController.Callback() {
                @Override public void onMetadataChanged(MediaMetadata md) {
                    if (owner != controller) return;
                    meta = md;
                    metaAt = SystemClock.uptimeMillis();
                }

                @Override public void onSessionDestroyed() {
                    if (owner != controller) return;
                    dropController();
                    retry(5000);
                }
            };
        }

        /** Current metadata (only on the poll thread: the Bundle cannot be unparceled on two threads). */
        MediaMetadata meta() {
            MediaController c = controller;
            if (c == null) return null;
            long now = SystemClock.uptimeMillis();
            if (metaAt == 0 || now - metaAt > 30_000) {
                meta = c.getMetadata();
                metaAt = now;
            }
            return meta;
        }

        private void dropController() {
            MediaController old = controller;
            controller = null;
            if (old != null && browserFor(chosen) == this) playbackIntent.change();
            if (this == remote) {
                clearDirections("RemoteUI session replaced");
            }
            meta = null;
            metaAt = 0;
            if (old != null) {
                try {
                    old.unregisterCallback(metaCb);
                    old.unregisterCallback(callback != null ? callback : refresh);
                } catch (Exception ignored) {
                }
            }
        }

        Browser(String name, String pkg, String cls, MediaController.Callback cb) {
            this.name = name;
            this.cn = new ComponentName(pkg, cls);
            this.callback = cb;
        }

        void connect() {
            main.post(() -> {
                if (browser != null) return;
                browser = new MediaBrowser(ctx, cn, new MediaBrowser.ConnectionCallback() {
                    @Override
                    public void onConnected() {
                        try {
                            MediaController c = new MediaController(ctx, browser.getSessionToken());
                            dropController();
                            // metaCb BEFORE the callback that runs the poll: callbacks arrive in registration order, on the same
                            // handler, so the poll already finds the new metadata
                            if (Browser.this == remote) callback = remoteCallback(c);
                            metaCb = metadataCallback(c);
                            c.registerCallback(metaCb, main);
                            c.registerCallback(callback != null ? callback : refresh, main);
                            meta = null;
                            metaAt = 0;
                            controller = c;
                            if (Browser.this == remote) {
                                try {
                                    readDirections(c.getExtras(), false);
                                } catch (RuntimeException ignored) {
                                    // Some sessions only supply navigation through subsequent callbacks.
                                }
                            }
                            Diag.put("media." + name, "connected");
                            post(MediaClient.this::poll);
                        } catch (Exception e) {
                            Diag.error("media." + name, e.toString());
                        }
                    }

                    @Override
                    public void onConnectionSuspended() {
                        dropController();
                        Diag.put("media." + name, "suspended");
                        retry(5000);
                    }

                    @Override
                    public void onConnectionFailed() {
                        dropController();
                        Diag.put("media." + name, "unavailable");
                        retry(15000);
                    }
                }, null);
                try {
                    browser.connect();
                } catch (Exception e) {
                    Diag.error("media." + name, e.toString());
                    retry(15000);
                }
            });
        }

        void retry(long ms) {
            main.post(() -> {
                MediaBrowser b = browser;
                browser = null;
                if (b != null) {
                    try {
                        b.disconnect();
                    } catch (Exception ignored) {
                    }
                }
                if (started) main.postDelayed(this::connect, ms);
            });
        }

        void disconnect() {
            main.post(() -> {
                MediaBrowser b = browser;
                browser = null;
                dropController();
                if (b != null) {
                    try {
                        b.disconnect();
                    } catch (Exception ignored) {
                    }
                }
            });
        }

        boolean ready() {
            return controller != null;
        }

        boolean isPlaying() {
            MediaController c = controller;
            PlaybackState ps = c == null ? null : c.getPlaybackState();
            return ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
        }

        /** Session state for the logs: "playing", "paused", "stopped"… */
        String stateName() {
            MediaController c = controller;
            PlaybackState ps = c == null ? null : c.getPlaybackState();
            if (c == null) return "session not connected";
            if (ps == null) return "no state";
            switch (ps.getState()) {
                case PlaybackState.STATE_PLAYING: return "playing";
                case PlaybackState.STATE_PAUSED: return "paused";
                case PlaybackState.STATE_STOPPED: return "stopped";
                case PlaybackState.STATE_BUFFERING: return "buffering";
                case PlaybackState.STATE_NONE: return "none";
                default: return "state " + ps.getState();
            }
        }

        boolean isPaused() {
            MediaController c = controller;
            PlaybackState ps = c == null ? null : c.getPlaybackState();
            return ps != null && ps.getState() == PlaybackState.STATE_PAUSED;
        }

        MediaController.TransportControls controls() {
            MediaController c = controller;
            return c == null ? null : c.getTransportControls();
        }
    }

    private final Context ctx;
    private final ServiceLink radio, rui;
    private final Browser usb, usb2, online, bt, radioMbs, remote;
    private final HandlerThread thread = new HandlerThread("mg4-media");
    private Handler bg;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences sp;
    private Listener listener;
    private volatile State last = new State();
    private volatile int chosen;               // source chosen by the user
    /** Invalidates delayed start work across every source when playback intent changes. */
    private final PlaybackIntent playbackIntent = new PlaybackIntent();
    private volatile Directions tbt;
    private volatile int tbtSessionDevice;
    private int remoteEvents, allgoEvents;

    // Decode the remote session on its callback thread. Do not retain or log the phone's Bundle.
    private static final class Directions {
        final String road, distance, arrival;

        Directions(Bundle b) {
            road = field(b, "ROAD_AFTER_JUNCTION");
            String value = field(b, "DIST_TO_NEXT_JUNCTION");
            distance = value.isEmpty() || value.startsWith("-") ? ""
                    : (value + " " + field(b, "DIST_TO_NEXT_JUNCTION_UNIT")).trim();
            arrival = arrivalTime(b);
        }

        private static String field(Bundle b, String key) {
            Object value = b.get(key);
            return value instanceof CharSequence || value instanceof Number ? value.toString().trim() : "";
        }

        // Optional hints vary by phone. Never infer arrival from the distance to the next turn.
        private static String arrivalTime(Bundle b) {
            for (String key : new String[]{"ESTIMATED_TIME_OF_ARRIVAL", "ARRIVAL_TIME", "ETA"}) {
                String time = field(b, key);
                if (time.matches("([01]?[0-9]|2[0-3]):[0-5][0-9]")) return time;
                if (time.matches("[0-9]{10}|[0-9]{13}")) {
                    long ms = Long.parseLong(time) * (time.length() == 10 ? 1000L : 1L);
                    long delta = ms - System.currentTimeMillis();
                    if (delta >= -60_000 && delta < 86_400_000)
                        return new java.text.SimpleDateFormat("HH:mm", com.mg4.launcher.L.locale()).format(new java.util.Date(ms));
                }
            }
            return "";
        }
    }

    private synchronized void clearDirections(String why) {
        tbt = null;
        remoteEvents = allgoEvents = 0;
        Diag.putQuiet("carplay.tbt.session", remoteDeviceName(tbtSessionDevice) + ": " + why);
        Diag.putQuiet("carplay.tbt.remote", "0 events");
        Diag.putQuiet("carplay.tbt.allgo", "0 events");
    }

    private synchronized void projectionChanged(int device) {
        if (device == tbtSessionDevice) return;
        int previous = tbtSessionDevice;
        tbtSessionDevice = device;
        if (previous != 0) clearDirections("phone session changed");
        else Diag.putQuiet("carplay.tbt.session", remoteDeviceName(device) + ": connected");
    }

    private synchronized void readDirections(Bundle b, boolean allgo) {
        String key = allgo ? "carplay.tbt.allgo" : "carplay.tbt.remote";
        int event = allgo ? ++allgoEvents : ++remoteEvents;
        String header = (allgo ? "AllGo" : "RemoteUI") + " event " + event + " · ";
        try {
            if (b == null) {
                Diag.putQuiet(key, header + "extras absent");
                return;
            }
            String types = GuidanceTrace.types(b::get);
            String outcome;
            if (allgo) outcome = "observed only";
            else if (!b.containsKey("IS_TBT_ACTIVE")) outcome = "indicator absent";
            else {
                Object active = b.get("IS_TBT_ACTIVE");
                if (Boolean.TRUE.equals(active) || Integer.valueOf(1).equals(active)) {
                    Directions d = new Directions(b);
                    tbt = d;
                    outcome = d.distance.isEmpty() && d.road.isEmpty() && d.arrival.isEmpty()
                            ? "active, no usable fields" : "accepted";
                } else {
                    tbt = null;
                    outcome = Boolean.FALSE.equals(active) || Integer.valueOf(0).equals(active)
                            ? "inactive" : "unsupported indicator";
                }
            }
            Diag.putQuiet(key, header + outcome + " · " + types);
        } catch (RuntimeException malformed) {
            Diag.putQuiet(key, header + "discarded malformed extras");
        }
    }

    private static String remoteDeviceName(int device) {
        return device == DEV_AAUTO ? "AA" : device == DEV_CARPLAY ? "CarPlay" : "none";
    }
    private final StationLogos logos;
    private volatile List<Station> favorites = new ArrayList<>();
    // radio: data from the IRadioManager callbacks
    private volatile Station fmCurrent, dabCurrent;
    private volatile int bandFromCallback = -1;
    private volatile List<Station> dabList = new ArrayList<>();
    private volatile List<Station> fmList = new ArrayList<>();
    private volatile boolean scanning;
    private volatile long scanUntil;
    private volatile String dabText = "";
    private volatile boolean started, running;   // fork: written on main, read on bg (powerWatch, SessionWatch)

    public MediaClient(Context c) {
        ctx = c.getApplicationContext();
        instanceNow = this;
        sp = com.mg4.launcher.ui.Prefs.sp(ctx);
        radio = new ServiceLink(ctx, "radio", ServiceLink.byAction(RADIO_PKG, RADIO_ACTION));
        radio.setOnConnected(() -> post(this::registerRadioCallbacks));
        rui = new ServiceLink(ctx, "carplay", ServiceLink.byComponent("com.allgo.rui", "com.allgo.rui.RemoteUIService", null));
        usb = new Browser("usb", MEDIA_PKG, "com.saicmotor.media.mbs.Usb1MediaBrowserService", null);
        usb2 = new Browser("usb2", MEDIA_PKG, "com.saicmotor.media.mbs.Usb2MediaBrowserService", null);
        online = new Browser("online", MEDIA_PKG, "com.saicmotor.media.mbs.OnlineMediaBrowserService", null);
        bt = new Browser("bt", "com.android.bluetooth", "com.android.bluetooth.a2dpsink.mbs.A2dpMediaBrowserService", null);
        radioMbs = new Browser("radio.session", RADIO_PKG, "com.saicmotor.radio.service.RadioMBService", null);
        remote = new Browser("carplay.media", "com.allgo.remoteui.mediabrowserservice",
                "com.allgo.remoteui.mediabrowserservice.RemoteUIMediaBrowserService", null);
        logos = new StationLogos(ctx);
        logos.setOnUpdate(this::refreshLogosSoon);
        loadFavorites();
        fmList = loadList("radioFmList");
        dabList = loadList("radioDabList");
    }

    public void setListener(Listener l) {
        listener = l;
    }

    /** Call in progress on CarPlay/Android Auto (Allgo state: com.allgo.extra.CallStatus other than 0). */
    public boolean remoteCallActive() {
        IBinder r = rui.binder();
        if (r == null) return false;
        try {
            android.os.Bundle b = Rpc.call(r, RUI, RUI_GET_STATUS, Rpc.NONE,
                    p -> Rpc.readNullable(p, q -> android.os.Bundle.CREATOR.createFromParcel(q)));
            return b != null && b.getInt("com.allgo.extra.CallStatus", 0) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    public State last() {
        return last;
    }

    public void start() {
        if (started) return;
        started = true;
        running = true;
        homeRunning = true;
        resuming = false;   // upstream 0.6.3: no resume in progress when the launcher starts (before a possible resume below)
        if (bg == null) {
            thread.start();
            bg = new Handler(thread.getLooper());
            loop = new PollLoop(bg, this::poll, 1000);
        }
        radio.start();
        rui.start();
        usb.connect();
        usb2.connect();
        online.connect();
        bt.connect();
        radioMbs.connect();
        remote.connect();
        bg.post(this::importSharedListsOnce);   // built-in radio: one-time import of the old shared MG4/radio lists
        loop.restart(0);
        WheelKeys.start(ctx);
        WheelKeys.setMedia(wheel);
        // upstream 0.4.6 (point 0b): power-on seen before the media services started (by the system or the launcher): resume now
        String sys = takeSystemPowerOn();
        String pw = pendingPowerOn != null ? pendingPowerOn : sys;
        pendingPowerOn = null;
        if (pw != null) resumeLastSource(pw);
        else {   // upstream 0.5.0: trip check even without a marked power-on (end of trip, car switched on again)
            bg.removeCallbacks(powerWatch);
            bg.postDelayed(powerWatch, 1000);
        }
    }

    /** Pauses the reads (launcher not visible) without disconnecting from the services. */
    public void pause() {
        homeRunning = false;
        if (screenOpen) return;   // built-in radio screen in front: the reads go on for it
        running = false;
        if (bg != null) loop.stop();
    }

    public void resume() {
        homeRunning = true;
        if (bg == null || running) return;
        running = true;
        loop.restart(0);
    }

    // ---- built-in radio screen (com.mg4.launcher.radio) -----------------------------------------------------------
    // The radio screen runs in the launcher process over this client: same radio service, station lists, favourites
    // and logos as the home. While it is open the 1 s reads go on even with the home stopped behind it.

    private volatile boolean homeRunning, screenOpen;
    private volatile Listener screenListener;

    /** The client of the launcher home, null if the home has not started it (or stopped it). */
    public static MediaClient current() {
        MediaClient m = instanceNow;
        return m != null && m.started ? m : null;
    }

    /** Radio screen open (listener = radio snapshot at every read) or closed (null). Main thread. */
    public void setScreen(Listener l) {
        screenListener = l;
        screenOpen = l != null;
        if (screenOpen) {
            if (bg == null || running) return;
            running = true;
            loop.restart(0);
        } else if (!homeRunning) {
            running = false;
            if (bg != null) loop.stop();
        }
    }

    /** Play/pause on the radio: play = real start of the radio source (audio focus, last station), as the Play button. */
    public void radioPlayPause() {
        final long generation = playbackIntent.change();
        markRadioByUser();
        chosen = SRC_RADIO;
        post(() -> {
            if (!playbackIntent.isCurrent(generation)) return;
            try {
                if (radioMbs.isPlaying()) {
                    MediaController.TransportControls tc = radioMbs.controls();
                    if (tc == null) throw new RemoteException("radio session unavailable");
                    tc.pause();
                } else {
                    startRadio("radio screen Play", generation);
                }
            } catch (Exception e) {
                Diag.error("radio.screen.play", e.toString());
            }
            poll();
        });
    }

    /** Previous/next station on the radio session (as the stock radio app's arrows). */
    public void radioSkip(boolean forward) {
        final long generation = playbackIntent.change();
        markRadioByUser();
        chosen = SRC_RADIO;
        post(() -> radioRetry(forward ? "next" : "previous", 0, generation, () -> {
            MediaController.TransportControls tc = radioMbs.controls();
            if (tc == null) throw new RemoteException("radio session unavailable");
            if (forward) tc.skipToNext();
            else tc.skipToPrevious();
        }));
    }

    /** Radio service package installed (the original radio app: UI and service in the same app). */
    public boolean radioAppInstalled() {
        try {
            ctx.getPackageManager().getPackageInfo(RADIO_PKG, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Radio state for the screen, also when another source is shown in the home (worker thread, inside poll). */
    private State screenRadio(State shownState, int shown, int active) {
        State rs;
        if (shown == SRC_RADIO) rs = shownState;
        else {
            rs = new State();
            rs.source = SRC_RADIO;
            try {
                fillRadio(rs);
            } catch (Exception e) {
                Diag.error("radio.screen", e.toString());
            }
        }
        State out = new State();
        out.source = SRC_RADIO;
        out.playing = rs.playing;
        out.title = rs.title;
        out.subtitle = rs.subtitle;
        out.radioBand = rs.radioBand;
        out.radioFreq = rs.radioFreq;
        out.radioUnit = rs.radioUnit;
        out.radioKhz = rs.radioKhz;
        out.stationKey = rs.stationKey;
        out.stationIsFavorite = rs.stationIsFavorite;
        out.logo = rs.logo;
        out.scanning = rs.scanning;
        out.scanFailures = rs.scanFailures;
        out.favorites = rs.favorites;
        out.active = active;
        out.radioAppPresent = radioAppInstalled();
        out.radioServiceLinked = radioLinked();
        out.radioStation = rs.radioStation;
        out.radioSid = rs.radioSid;
        out.radioPty = rs.radioPty;
        out.fm = withThumbs(fmList);
        out.dab = withThumbs(dabList);
        return out;
    }

    private static Station copy(Station d) {
        Station c = new Station();
        c.band = d.band;
        c.khz = d.khz;
        c.sid = d.sid;
        c.eid = d.eid;
        c.index = d.index;
        c.pty = d.pty;
        c.type = d.type;
        c.channel = d.channel;
        c.name = d.name;
        c.ensemble = d.ensemble;
        c.key = d.key;
        return c;
    }

    /** Fresh station read forced (radio check): the 1 s / screen-on limits of the home reads do not apply. */
    private volatile boolean forceRead;

    /**
     * Radio snapshot read now on the worker thread, with a fresh read of the station on air (radio check). Never call it
     * from the main thread. Null if the client is not started or the read takes more than 5 s.
     */
    public State radioNow() {
        Handler h = bg;
        if (h == null || !started) return null;
        final State[] out = {null};
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        h.post(() -> {
            try {
                State s = new State();
                s.source = SRC_RADIO;
                forceRead = true;
                radioReadAt = 0;
                fillRadio(s);
                out[0] = screenRadio(s, SRC_RADIO, lastActiveSrc);
            } catch (Exception e) {
                Diag.error("radio.check.read", e.toString());
            } finally {
                forceRead = false;
                done.countDown();
            }
        });
        try {
            done.await(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        return out[0];
    }

    private List<Station> withThumbs(List<Station> l) {
        for (Station st : l) {
            if (st.key.isEmpty()) st.key = StationLogos.key(st.band, st.sid, st.khz, st.name);
            if (st.logo == null) st.logo = logos.getThumb(st.key, st.name);
        }
        return l;
    }

    public void stop() {
        playbackIntent.change();
        running = false;
        if (instanceNow == this) instanceNow = null;   // upstream 0.4.7: a power-on after stop waits for the next client
        started = false;
        if (bg != null) loop.stop();
        if (bg != null) bg.removeCallbacks(powerWatch);   // upstream 0.5.0
        // fork: drop the AllGo/app session callbacks, otherwise a stopped client keeps polling on their events
        post(() -> {
            allgoWatch.follow(null);
            appWatch.follow(null);
        });
        radio.stop();
        rui.stop();
        usb.disconnect();
        usb2.disconnect();
        online.disconnect();
        bt.disconnect();
        radioMbs.disconnect();
        remote.disconnect();
    }

    private void post(Runnable r) {
        if (bg != null) bg.post(r);
    }

    private PollLoop loop;

    /** Generic callback: every state/metadata change updates the UI immediately. */
    private final MediaController.Callback refresh = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            post(MediaClient.this::poll);
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            post(MediaClient.this::poll);
        }
    };

    // ------------------------------------------------------------------------------------------
    // State reading
    // ------------------------------------------------------------------------------------------

    private static String nz(String s) {
        return s == null ? "" : s.trim();
    }

    private static String join(String a, String b) {
        a = nz(a);
        b = nz(b);
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + " · " + b;
    }

    private Browser browserFor(int src) {
        switch (src) {
            case SRC_USB: return usb;
            case SRC_USB2: return usb2;
            case SRC_ONLINE: return online;
            case SRC_BT: return bt;
            case SRC_RADIO: return radioMbs;
            case SRC_CARPLAY:
            case SRC_AAUTO: return remote;
            default: return null;
        }
    }

    // ---- upstream 0.4.6 / 0.4.8 (point 14): extra media sessions (AllGo metadata, "Playing app" source) -----------

    /**
     * Fork: one media session followed through its own callback, so its metadata (with the cover Bitmap) is not fetched
     * over binder at every 1 s poll (same idea as Browser.meta). Re-read as a safety net after 30 s.
     */
    private final class SessionWatch {
        final String name;
        volatile MediaController controller;
        volatile MediaMetadata meta;
        volatile long metaAt;
        private MediaController.Callback cb;

        private MediaController.Callback callbackFor(MediaController owner) {
            return new MediaController.Callback() {
                private void trace(Bundle extras) {
                    if (controller == owner && SessionWatch.this == allgoWatch) readDirections(extras, true);
                }

                @Override public void onExtrasChanged(Bundle extras) { trace(extras); }
                @Override public void onSessionEvent(String event, Bundle extras) { trace(extras); }

                @Override public void onMetadataChanged(MediaMetadata md) {
                    if (controller != owner) return;
                    meta = md;
                    metaAt = SystemClock.uptimeMillis();
                    if (started) post(MediaClient.this::poll);
                }

                @Override public void onPlaybackStateChanged(PlaybackState state) {
                    if (controller == owner && started) post(MediaClient.this::poll);
                }

                @Override public void onSessionDestroyed() {
                    if (controller == owner) follow(null);
                }
            };
        }

        SessionWatch(String name) {
            this.name = name;
        }

        /** Follows c (null = none). Only on the bg thread. */
        void follow(MediaController c) {
            if (!started) c = null;   // fork: a poll still queued after stop() must not register again
            MediaController old = controller;
            if (old == c || old != null && c != null && old.getSessionToken().equals(c.getSessionToken())) return;
            if (old != null) {
                if (this == allgoWatch) clearDirections("AllGo session replaced");
                try {
                    old.unregisterCallback(cb);
                } catch (Exception ignored) {
                }
            }
            meta = null;
            metaAt = 0;
            controller = c;
            cb = c == null ? null : callbackFor(c);
            if (c != null) {
                try {
                    c.registerCallback(cb, bg);
                    if (this == allgoWatch) readDirections(c.getExtras(), true);
                } catch (Exception e) {
                    Diag.error("media." + name, e.getClass().getSimpleName());
                }
            }
        }

        MediaMetadata meta() {
            MediaController c = controller;
            if (c == null) return null;
            long now = SystemClock.uptimeMillis();
            if (metaAt == 0 || now - metaAt > 30_000) {
                try {
                    meta = c.getMetadata();
                } catch (Exception e) {
                    meta = null;
                }
                metaAt = now;
            }
            return meta;
        }
    }

    private final SessionWatch allgoWatch = new SessionWatch("allgo"), appWatch = new SessionWatch("app");

    /**
     * upstream 0.4.8: current position from the session state: the one sent plus the time elapsed since then (if
     * playing), like Android does. Never beyond the duration. -1 if missing.
     */
    private static long position(PlaybackState ps, long durationMs) {
        long pos = ps.getPosition();
        if (pos < 0) return -1;
        long at = ps.getLastPositionUpdateTime();
        if (ps.getState() == PlaybackState.STATE_PLAYING && at > 0) {
            long el = SystemClock.elapsedRealtime() - at;
            if (el > 0) pos += (long) (el * (ps.getPlaybackSpeed() > 0 ? ps.getPlaybackSpeed() : 1f));
        }
        return durationMs > 0 ? Math.min(pos, durationMs) : pos;
    }

    private boolean appWasPlaying;
    private String appLog = "";
    private final java.util.Map<String, String> appLabels = new java.util.HashMap<>();
    /** Fork: package → installed by the user (not a system app), so the flags are not read at every poll. */
    private final java.util.Map<String, Boolean> userApps = new java.util.HashMap<>();

    private static boolean isPlaying(MediaController c) {
        try {
            PlaybackState ps = c.getPlaybackState();
            return ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
        } catch (Throwable e) {
            return false;
        }
    }

    private boolean userApp(String p) {
        Boolean u = userApps.get(p);
        if (u != null) return u;
        try {
            android.content.pm.ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(p, 0);
            u = (ai.flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0;
        } catch (Exception e) {
            return false;   // not cached: the app may be installed later
        }
        userApps.put(p, u);
        return u;
    }

    /**
     * upstream 0.4.8 (point 14): active media session of an app installed by the user (not a system app, not
     * AllGo/SAIC, not ours): first the one that is playing, otherwise a paused one with metadata.
     */
    private MediaController appSession(List<MediaController> sessions) {
        MediaController paused = null;
        for (MediaController mc : sessions) {
            try {
                String p = mc.getPackageName();
                if (p == null || p.startsWith("com.allgo.") || p.startsWith("com.saicmotor.") || p.startsWith("com.mg4.")) continue;
                if (!userApp(p)) continue;
                PlaybackState ps = mc.getPlaybackState();
                int st = ps == null ? PlaybackState.STATE_NONE : ps.getState();
                if (st == PlaybackState.STATE_PLAYING) return mc;
                if (paused == null && (st == PlaybackState.STATE_PAUSED || st == PlaybackState.STATE_BUFFERING)) {
                    // the metadata of the session already followed is cached; another one is read once here
                    MediaController cur = appWatch.controller;
                    boolean same = cur != null && cur.getSessionToken().equals(mc.getSessionToken());
                    if (same ? appWatch.meta() != null : mc.getMetadata() != null) paused = mc;
                }
            } catch (Throwable ignored) {
            }
        }
        return paused;
    }

    /** upstream 0.4.6: media session of the AllGo app (Android Auto or CarPlay), null if none. */
    private static MediaController allgoSession(List<MediaController> sessions) {
        for (MediaController mc : sessions) {
            String p = mc.getPackageName();
            if ("com.allgo.app.androidauto".equals(p) || "com.allgo.carplay.service".equals(p)) return mc;
        }
        return null;
    }

    /** Active media sessions (empty if they cannot be read). */
    private List<MediaController> activeSessions() {
        try {
            android.media.session.MediaSessionManager msm =
                    (android.media.session.MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> l = msm.getActiveSessions(null);
            return l != null ? l : new ArrayList<>();
        } catch (Throwable e) {
            return new ArrayList<>();
        }
    }

    private String appLabel(String pkg) {
        String l = appLabels.get(pkg);
        if (l != null) return l;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            l = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            l = pkg;
        }
        appLabels.put(pkg, l);
        return l;
    }

    /** Log media.app: package and session state when they change (never the titles). */
    private void noteApp(MediaController app) {
        String txt;
        if (app == null) txt = "no app playing";
        else {
            PlaybackState ps = app.getPlaybackState();
            txt = app.getPackageName() + " · state " + (ps == null ? "?" : String.valueOf(ps.getState()));
        }
        if (txt.equals(appLog)) return;
        appLog = txt;
        Diag.put("media.app", txt);
    }

    /** Opens the app that is playing (tap on the cover). */
    public boolean openApp() {
        String pkg = last.appPkg;
        if (pkg.isEmpty()) return false;
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            Diag.error("media.app", "open: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private MediaController.TransportControls appControls() throws RemoteException {
        MediaController c = appWatch.controller;
        if (c == null) throw new RemoteException("no app playing");
        return c.getTransportControls();
    }

    /**
     * upstream (issue #28): CarPlay/AA chip among the sources = audio only. Play to the AllGo session (or remote
     * command); after 3 s, if it is not playing, a second attempt with the remote command. Log media.source.
     */
    public void projectionAudio(int src) {
        final long generation = playbackIntent.change();
        chosen = src;
        phoneWaitGen++;   // the user chose: the wait for the phone at power-on stops
        radioInsteadOfPhoneAt = 0;
        String name = sourceName(src);
        post(() -> {
            if (!playbackIntent.isCurrent(generation)) return;
            String how;
            try {
                MediaController a = allgoSession(activeSessions());
                if (a != null) {
                    a.getTransportControls().play();
                    how = "play to session " + a.getPackageName();
                } else {
                    remotePlay(true);
                    how = "remote play command";
                }
            } catch (Exception e) {
                how = "error " + e.getClass().getSimpleName();
            }
            final String h = how;
            if (bg != null) bg.postDelayed(() -> {
                if (!playbackIntent.isCurrent(generation)) return;
                poll();
                State s = last;
                boolean ok = s.playing && s.source == src;
                String extra = "";
                if (!ok) {
                    try {
                        remotePlay(true);
                        extra = " · second attempt with the remote command";
                    } catch (Exception e) {
                        extra = " · second attempt failed: " + e.getClass().getSimpleName();
                    }
                }
                Diag.put("media.source", "chip " + name + " tapped · audio only (no screen opened) · " + h + " · "
                        + (ok ? "playing after 3 s" : "not playing after 3 s") + extra);
            }, 3000);
        });
    }

    /** Fallback: CarPlay / Android Auto from the active media session of the AllGo apps (0 if none). */
    private int projectionFromSessions() {
        try {
            android.media.session.MediaSessionManager msm =
                    (android.media.session.MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            for (MediaController mc : msm.getActiveSessions(null)) {
                String p = mc.getPackageName();
                if ("com.allgo.app.androidauto".equals(p)) return DEV_AAUTO;
                if ("com.allgo.carplay.service".equals(p)) return DEV_CARPLAY;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private void poll() {
        State s = new State();

        // CarPlay / Android Auto connected?
        // 1.0.4 (point E5): main source is the AllGo service (getActiveRemoteDevice, code 15: null = no
        // session; type 1 CarPlay, 2 Android Auto). If it does not answer, the media sessions of the AllGo apps.
        IBinder r = rui.binder();
        String projSrc = "AllGo (code 15)";
        boolean ruiOk = false;
        if (r != null) {
            try {
                int[] dev = Rpc.call(r, RUI, RUI_ACTIVE_DEVICE, Rpc.NONE, p -> Rpc.readNullable(p, q -> {
                    int session = q.readInt();
                    String name = q.readString();
                    q.readString();
                    q.readString();
                    int type = q.readInt();
                    s.deviceName = nz(name);
                    return new int[]{type, session};
                }));
                s.deviceType = dev == null ? 0 : dev[0];
                ruiOk = true;
                // no phone name in the log (personal data)
                Diag.put("carplay.device", dev == null ? "none" : ("type " + dev[0] + ", session " + dev[1]));
            } catch (Exception e) {
                Diag.error("carplay", e.toString());
            }
        }
        if (!ruiOk) {
            projSrc = "AllGo media sessions (AllGo service not responding)";
            s.deviceType = projectionFromSessions();
        }
        Diag.putQuiet("projection", "source " + projSrc + " · " + (s.deviceType == DEV_AAUTO ? "AA" : s.deviceType == DEV_CARPLAY ? "CarPlay" : "none"));
        if (radioInsteadOfPhoneAt != 0 && s.deviceType != 0) phoneArrivedLate(s);
        AaConnect.onDevice(ctx, s.deviceType);   // phase 4: phone connection (Android Auto / CarPlay in the panel)

        // available sources
        s.sources.add(SRC_RADIO);
        s.sources.add(SRC_USB);
        // 0.4.3 (point 5): USB 2 only if there is music on the second port (state written by the Media app) or if it is playing/paused
        boolean usb2Shown = usb2Available() || usb2.isPlaying() || usb2.isPaused();
        if (usb2Shown) s.sources.add(SRC_USB2);
        usbBoth = usb2Shown;
        s.sources.add(SRC_BT);
        if (online.ready() && onlineAvailable()) s.sources.add(SRC_ONLINE);
        onlinePossible = s.sources.contains(SRC_ONLINE);
        if (s.deviceType == DEV_CARPLAY) s.sources.add(SRC_CARPLAY);
        if (s.deviceType == DEV_AAUTO) s.sources.add(SRC_AAUTO);
        // upstream 0.4.8 (point 14): "Playing app", only with an active session of a non-system app
        List<MediaController> sessions = activeSessions();
        MediaController app = appSession(sessions);
        appWatch.follow(app);
        if (app != null) {
            s.appPkg = app.getPackageName();
            s.appLabel = appLabel(s.appPkg);
            s.sources.add(SRC_APP);
        }
        noteApp(app);
        // upstream 0.4.6: AllGo session (title/artist when the RemoteUI session is empty), followed only with a phone
        projectionChanged(s.deviceType);
        allgoWatch.follow(s.deviceType != 0 ? allgoSession(sessions) : null);

        // source playing (the one whose session is PLAYING)
        int active = 0;
        if (radioMbs.isPlaying()) active = SRC_RADIO;
        else if (usb.isPlaying()) active = SRC_USB;
        else if (usb2.isPlaying()) active = SRC_USB2;
        else if (bt.isPlaying()) active = SRC_BT;
        else if (online.isPlaying()) active = SRC_ONLINE;
        else if (remote.isPlaying() && s.deviceType != 0) active = s.deviceType == DEV_AAUTO ? SRC_AAUTO : SRC_CARPLAY;
        boolean appPlaying = active == 0 && app != null && isPlaying(app);
        if (appPlaying) {
            if (!appWasPlaying && chosen != SRC_APP) chosen = 0;   // the app has just started playing: it is shown
            active = SRC_APP;
        }
        appWasPlaying = appPlaying;
        Diag.put("media.active", sourceName(ctx, active));
        lastActiveSrc = active;
        String u2 = "USB 1 " + usb.stateName() + " · USB 2 " + usb2.stateName() + " (music on the port: " + (usb2Available() ? "yes" : "no") + ")";
        if (!u2.equals(usbLog)) {
            usbLog = u2;
            Diag.put("media.usb2", u2);
        }
        rememberSource(active, s.deviceType);
        if (s.deviceType != 0) Diag.put("carplay.playback", remote.stateName());
        // when the phone (CarPlay / Android Auto) starts playing it becomes the active source: the buttons control it
        if ((active == SRC_CARPLAY || active == SRC_AAUTO) && prevActive != active && chosen != active) {
            chosen = active;
            Diag.put("carplay.source", sourceName(ctx, active) + " playing: becomes the active source");
        }
        checkHijack(active);

        // by default the playing source is shown, otherwise the radio
        int shown = chosen != 0 ? chosen : (active != 0 ? active : SRC_RADIO);
        if (!s.sources.contains(shown)) shown = active != 0 && s.sources.contains(active) ? active : SRC_RADIO;
        s.source = shown;

        try {
            if (shown == SRC_RADIO) fillRadio(s);
            else if (shown == SRC_APP) fillApp(s);
            else fillSession(s, shown);
        } catch (Exception e) {
            Diag.error("media." + sourceName(ctx, shown), e.toString());
        }

        Directions d = tbt;
        if (d != null && s.deviceType != 0) {
            s.tbtActive = true;
            s.tbtDistance = d.distance;
            s.tbtRoad = d.road;
            s.tbtArrival = d.arrival;
        }

        last = s;
        if (firstListPending && s.source != 0 && s.source != SRC_RADIO) firstDabList("source other than the radio");   // upstream 0.6.5
        Listener sl = screenListener;
        State rs = sl == null ? null : screenRadio(s, shown, active);
        main.post(() -> {
            if (listener != null) listener.onMediaState(s);
            if (rs != null && screenListener == sl) sl.onMediaState(rs);
        });
    }

    /** upstream 0.4.8 (point 14): title, artist, cover and state from the session of the app that is playing. */
    private void fillApp(State s) {
        MediaController c = appWatch.controller;
        if (c == null) return;
        MediaMetadata m = appWatch.meta();
        PlaybackState ps = c.getPlaybackState();
        if (m != null) {
            s.title = nz(m.getString(MediaMetadata.METADATA_KEY_TITLE));
            s.subtitle = join(m.getString(MediaMetadata.METADATA_KEY_ARTIST), m.getString(MediaMetadata.METADATA_KEY_ALBUM));
            s.durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
            Bitmap a = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (a == null) a = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            s.art = a;
        }
        if (ps != null) {
            s.playing = ps.getState() == PlaybackState.STATE_PLAYING;
            s.positionMs = position(ps, s.durationMs);
        }
        if (s.title.isEmpty()) s.title = s.appLabel;
    }

    /** USB, Bluetooth, online, CarPlay/AA: everything from the media session. */
    private void fillSession(State s, int src) {
        Browser b = browserFor(src);
        MediaController c = b == null ? null : b.controller;
        if (c != null) {
            MediaMetadata m = b.meta();   // fork: cached (see Browser.meta)
            PlaybackState ps = c.getPlaybackState();
            if (m != null) {
                s.title = nz(m.getString(MediaMetadata.METADATA_KEY_TITLE));
                s.artist = nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST));
                s.subtitle = join(s.artist, m.getString(MediaMetadata.METADATA_KEY_ALBUM));
                s.durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                Bitmap art = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                s.art = art;
            }
            if (src == SRC_BT) {
                // 0.4.2 (point 11e): what the phone sends via AVRCP
                btMetaSource = m == null ? "no data from the phone" : "Bluetooth A2DP session (AVRCP)";
                Diag.putQuiet("media.bt.info", "source " + btMetaSource + " · title " + (s.title.isEmpty() ? "no" : "yes") + " · artist "
                        + (m != null && !nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST)).isEmpty() ? "yes" : "no")
                        + " · cover " + (s.art != null ? "yes" : "no"));
            }
            if (ps != null) {
                s.playing = ps.getState() == PlaybackState.STATE_PLAYING;
                if (src == SRC_BT || src == SRC_AAUTO) {
                    s.positionMs = position(ps, s.durationMs);
                    if (supportsSeek(ps)) s.seekSession = c;
                } else {
                    long pos = ps.getPosition();
                    if (s.playing && ps.getLastPositionUpdateTime() > 0) {
                        pos += (long) ((SystemClock.elapsedRealtime() - ps.getLastPositionUpdateTime()) * ps.getPlaybackSpeed());
                    }
                    s.positionMs = pos >= 0 ? Math.min(pos, s.durationMs > 0 ? s.durationMs : pos) : -1;
                }
                Diag.put("media." + b.name + ".state", ps.getState());
            }
        } else if (b != null) {
            Diag.put("media." + b.name + ".state", "not connected");
        }
        switch (src) {
            case SRC_USB:
            case SRC_USB2:
                if (s.title.isEmpty()) s.title = com.mg4.launcher.L.s(R.string.no_track);
                if (s.subtitle.isEmpty()) s.subtitle = com.mg4.launcher.L.s(R.string.plug_usb);
                break;
            case SRC_BT:
                if (s.title.isEmpty()) s.title = com.mg4.launcher.L.s(R.string.bt_music);
                if (s.subtitle.isEmpty()) s.subtitle = com.mg4.launcher.L.s(R.string.bt_start);
                break;
            case SRC_ONLINE:
                if (s.title.isEmpty()) s.title = com.mg4.launcher.L.s(R.string.online_music);
                break;
            case SRC_CARPLAY:
            case SRC_AAUTO: {
                // upstream 0.4.6: if the RemoteUI session is empty, title and artist from the session of the AllGo app
                if (s.title.isEmpty()) {
                    MediaMetadata m = allgoWatch.meta();
                    if (m != null) {
                        s.title = nz(m.getString(MediaMetadata.METADATA_KEY_TITLE));
                        s.artist = nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST));
                        s.subtitle = join(s.artist, m.getString(MediaMetadata.METADATA_KEY_ALBUM));
                        if (s.durationMs <= 0) s.durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
                        if (s.art == null) {
                            Bitmap a = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                            s.art = a != null ? a : m.getBitmap(MediaMetadata.METADATA_KEY_ART);
                        }
                    }
                }
                if (src == SRC_AAUTO && allgoWatch.controller != null && (s.artist.isEmpty() || s.art == null
                        || s.durationMs <= 0 || s.positionMs < 0 || s.seekSession == null)) {
                    MediaMetadata fallback = allgoWatch.meta();
                    if (fallback != null && !s.title.isEmpty() && s.title.equals(nz(fallback.getString(MediaMetadata.METADATA_KEY_TITLE)))) {
                        if (s.artist.isEmpty()) s.artist = nz(fallback.getString(MediaMetadata.METADATA_KEY_ARTIST));
                        if (s.durationMs <= 0) s.durationMs = fallback.getLong(MediaMetadata.METADATA_KEY_DURATION);
                        if (s.art == null) s.art = fallback.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                        if (s.art == null) s.art = fallback.getBitmap(MediaMetadata.METADATA_KEY_ART);
                        PlaybackState other = allgoWatch.controller.getPlaybackState();
                        if (other != null && s.positionMs < 0) s.positionMs = position(other, s.durationMs);
                        if (s.seekSession == null && supportsSeek(other)) s.seekSession = allgoWatch.controller;
                    }
                }
                if (s.title.isEmpty()) s.title = src == SRC_CARPLAY ? "CarPlay" : "Android Auto";
                if (s.subtitle.isEmpty()) s.subtitle = s.deviceName.isEmpty() ? com.mg4.launcher.L.s(R.string.from_phone) : s.deviceName;
                break;
            }
            default:
                break;
        }
    }

    /** upstream 0.6.4: last read of the current station (RAD_CURRENT). */
    private long radioReadAt;
    private long screenCheckedAt;
    private boolean screenOnCached = true;

    /**
     * upstream 0.6.4: screen on? Off = system not interactive, or screen switched off from the SAIC/launcher shade
     * (Settings.System "screen_off_state" = 1, R45). Read at most every 2 s; when in doubt (error) on, as before.
     */
    private boolean screenOn() {
        long now = SystemClock.uptimeMillis();
        if (now - screenCheckedAt < 2000) return screenOnCached;
        screenCheckedAt = now;
        boolean on = true;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isInteractive()) on = false;
            if (on && android.provider.Settings.System.getInt(ctx.getContentResolver(), "screen_off_state", 0) == 1) on = false;
        } catch (Throwable e) {
            on = true;
        }
        screenOnCached = on;
        return on;
    }

    /** Radio: RadioMBService session (name, text, DAB logo, state) + frequency from IRadioManager. */
    private void fillRadio(State s) {
        MediaController c = radioMbs.controller;
        MediaMetadata m = c == null ? null : radioMbs.meta();   // fork: cached
        PlaybackState ps = c == null ? null : c.getPlaybackState();
        String author = m == null ? "" : nz(m.getString(MediaMetadata.METADATA_KEY_AUTHOR));
        // upstream 0.4.8: unreadable RDS name -> empty (the frequency is shown)
        String title = m == null ? "" : rdsName(nz(m.getString(MediaMetadata.METADATA_KEY_TITLE)));
        if (freqLike(title)) title = "";   // "FM 100.40": the session's placeholder without RDS, not a name
        String artist = m == null ? "" : nz(m.getString(MediaMetadata.METADATA_KEY_ARTIST));
        Bitmap art = m == null ? null : m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        s.playing = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;

        // current FM/AM station (frequency) from the radio service
        IBinder b = radio.binder();
        // upstream 0.6.4 (fewer calls to the radio): the station is read at most once per second and only with the
        // launcher in front and the screen on (or during the source resume, which must see when the radio is ready).
        // Launcher behind or screen off: no repeated reads, the service events remain. Updates triggered by the events
        // use the last station read.
        long nowRead = SystemClock.uptimeMillis();
        if (b != null && !resuming && !forceRead && (!running || nowRead - radioReadAt < 900 || !screenOn())) b = null;
        if (b != null) {
            radioReadAt = nowRead;
            try {
                Station cur = Rpc.call(b, RAD, RAD_CURRENT, Rpc.NONE, p -> Rpc.readNullable(p, MediaClient::readRadioStation));
                if (cur != null) {
                    fmCurrent = cur;
                    radioCurrentAt = SystemClock.uptimeMillis();   // upstream 0.4.8: the tuner answers (radio ready)
                }
            } catch (Exception e) {
                if (retryable(e)) Diag.putQuiet("radio.current.state", "not ready yet (" + e.getClass().getSimpleName() + "): retrying next round");
                else Diag.error("radio.current", e.toString());
            }
        }

        // the radio session sets "DAB" as the author for DAB; for FM/AM no author
        int band;
        if ("DAB".equalsIgnoreCase(author)) band = BAND_DAB;
        else if (m != null) band = fmCurrent != null && fmCurrent.band == BAND_AM ? BAND_AM : BAND_FM;
        else band = bandFromCallback >= 0 ? bandFromCallback : BAND_FM;
        s.radioBand = band;

        if (band == BAND_DAB) {
            Station d = currentDab(title);
            String name = !title.isEmpty() ? title : d != null ? d.name : "";
            s.title = name;
            s.radioFreq = "DAB";
            s.radioUnit = d != null ? d.ensemble : "";
            s.subtitle = !artist.isEmpty() ? artist : nz(dabText);
            s.stationKey = StationLogos.key(BAND_DAB, d != null ? d.sid : 0, 0, name);
            if (d != null && (d.sid != 0 || d.index > 0 || !name.isEmpty())) {
                s.radioStation = copy(d);
                s.radioStation.key = s.stationKey;
                if (s.radioStation.name.isEmpty()) s.radioStation.name = name;
                s.radioSid = d.sid;
                s.radioPty = d.pty;
            }
            if (art != null) logos.put(s.stationKey, name, art);   // upstream 0.6.3: also in MG4/loghi/_stazioni if the pack lacks it
            s.logo = art != null ? art : logos.get(s.stationKey, name);
        } else {
            Station f = fmCurrent;
            int khz = f != null ? f.khz : 0;
            // the session title can still be the previous station's for a moment after tuning: the RDS name read from
            // the tuner (programService) of this very frequency comes first
            String name = f != null && !f.name.isEmpty() ? f.name : title;
            if (freqLike(name) || name.isEmpty()) name = khz > 0 ? fmUserName(khz) : "";   // no RDS: the name the user gave
            if (band == BAND_AM) {
                s.radioFreq = khz > 0 ? String.valueOf(khz) : "";
                s.radioUnit = "kHz";
            } else {
                s.radioFreq = khz > 0 ? String.format(com.mg4.launcher.L.locale(), "%.1f", khz / 1000f) : "";
                s.radioUnit = "MHz";
            }
            // for FM the session uses the RDS name as the title; if it is just the frequency it is not a name
            s.title = freqLike(name) ? "" : name;
            s.subtitle = artist;
            s.stationKey = StationLogos.key(band, 0, khz, s.title);
            s.logo = logos.get(s.stationKey, s.title);
            s.radioKhz = khz;
            if (khz > 0) {
                s.radioStation = new Station();
                s.radioStation.band = band;
                s.radioStation.khz = khz;
                s.radioStation.name = s.title;
                s.radioStation.key = s.stationKey;
            }
            if (band == BAND_FM && khz > 0) rememberFm(khz, stableName(khz, s.title));
        }
        // list of the stations of the band on air. 0.4.3 (point 6): if it is empty the band's favorites are shown
        List<Station> list = band == BAND_DAB ? dabList : fmList;
        String listSrc = band == BAND_DAB ? sp.getString("radioDabSource", "DAB stations listened to")
                : sp.getString("radioFmSource", "stations listened to");
        if (list.isEmpty()) {
            List<Station> favBand = new ArrayList<>();
            for (Station st : favorites) if ((st.band == BAND_DAB) == (band == BAND_DAB)) favBand.add(st);
            if (!favBand.isEmpty()) {
                list = favBand;
                listSrc = "favorites (service list empty)";
            }
        }
        String el = "source " + listSrc + " · " + (band == BAND_DAB ? "DAB " : "FM ") + list.size() + " stations";
        if (!el.equals(radioListLog)) {
            radioListLog = el;
            Diag.put("radio.list", el + " · updated: " + radioListWhy);
        }
        for (Station st : list) {
            if (st.key.isEmpty()) st.key = StationLogos.key(st.band, st.sid, st.khz, st.name);
            if (st.logo == null) st.logo = logos.getThumb(st.key, st.name);   // fork: thumbnail (list at 40–60 px)
        }
        s.stations = list;
        scanTimeouts();
        s.scanning = scanning;
        s.scanFailures = scanFailures;
        Diag.put("radio.current", "band " + band + ", " + s.radioFreq + " " + s.radioUnit + ", " + s.title
                + (ps != null ? " (state " + ps.getState() + ")" : ""));

        List<Station> fav = favorites;
        String activeIdentity = s.radioStation == null ? "" : s.radioStation.identityKey();
        for (Station st : fav) {
            if (st.logo == null) st.logo = logos.getThumb(st.key, st.name);   // fork: thumbnail
            if (st.identityKey().equals(activeIdentity)) s.stationIsFavorite = true;
        }
        s.favorites = fav;
        if (s.title.isEmpty()) s.title = s.radioFreq.isEmpty() ? com.mg4.launcher.L.s(R.string.src_radio) : s.radioFreq + " " + s.radioUnit;
    }

    /** DAB station on air: from the callback, or looked up by name in the DAB list. */
    private Station currentDab(String name) {
        Station d = dabCurrent;
        if (d != null && (name.isEmpty() || d.name.equalsIgnoreCase(name))) return d;
        return name.isEmpty() ? null : Station.findDab(dabList, name, null);
    }

    /** RadioStation: channel (kHz), subchannel, band, RadioRds (Parcelable or null). */
    private static Station readRadioStation(Parcel p) {
        Station st = new Station();
        st.khz = p.readInt();
        p.readInt();                               // subchannel
        st.band = p.readInt();
        String cls = p.readString();               // writeParcelable: class name, null if absent
        if (cls != null) {
            st.name = rdsName(nz(p.readString()));   // programService (RDS name); upstream 0.4.8: RDS bytes read as UTF-16 rebuilt
            p.readString();                        // artist
            p.readString();                        // title
        }
        return st;
    }

    /** RadioDabStation (writeToParcel order). */
    private static Station readDabStation(Parcel p) {
        Station st = new Station();
        st.band = BAND_DAB;
        st.pty = p.readInt();
        st.name = rdsName(nz(p.readString()));
        st.sid = p.readLong();
        st.ensemble = nz(p.readString());
        st.eid = p.readInt();
        st.index = p.readInt();
        st.type = p.readInt();
        st.channel = p.readInt();
        return st;
    }

    private static void writeDabStation(Parcel p, Station st) {
        p.writeInt(1);                             // not null
        p.writeInt(st.pty);
        p.writeString(st.name);
        p.writeLong(st.sid);
        p.writeString(st.ensemble);
        p.writeInt(st.eid);
        p.writeInt(st.index);
        p.writeInt(st.type);
        p.writeInt(st.channel);
    }

    // ---- callbacks from the radio service (station, band, DAB) ------------------------------

    private final Binder radioCallback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(RAD_CB);
                return true;
            }
            try {
                data.enforceInterface(RAD_CB);
                if (code == 1) {                   // onRadioStationChanged(RadioStation)
                    if (data.readInt() != 0) fmCurrent = readRadioStation(data);
                } else if (code == 4) {            // onScanStarted(int band)
                    // upstream 0.6.7: the answer arrives; the deadline stays 60 s from the request (before: 120 s from here)
                    int band = data.readInt();
                    scanStartedSeen = true;
                    if (!scanning) {               // search started by someone else (Radio app): shown anyway
                        scanning = true;
                        scanRequestedAt = SystemClock.uptimeMillis();
                        scanUntil = scanRequestedAt + SCAN_TIMEOUT_MS;
                    }
                    Diag.put("radio.search", "started (service callback), band " + band);
                } else if (code == 5) {            // onScanFinished(int band, List<RadioStation>)
                    int band = data.readInt();
                    int n = data.readInt();
                    List<Station> found = new ArrayList<>();
                    for (int i = 0; i < n && i < 200; i++) if (data.readInt() != 0) found.add(readRadioStation(data));
                    boolean wasOurs = scanning;
                    scanning = false;
                    if (!found.isEmpty() && band != BAND_DAB) {
                        mergeFm(found, true);
                        sp.edit().putString("radioFmSource", "radio service (search)").apply();
                    }
                    // upstream 0.6.7: on the R45 the service sends the list only when the search completes; if the search is
                    // interrupted (a tune, another source) it sends null (n = -1) and the list does not change.
                    if (n < 0) {
                        boolean byTune = SystemClock.uptimeMillis() - tuneAt < 3000;
                        scanEnd(!byTune && wasOurs ? 0 : -1, "interrupted: the service did not send the list"
                                + (byTune ? " (a station was tuned during the search)" : ""), wasOurs && !byTune);
                    } else {
                        scanEnd(found.isEmpty() ? 0 : 1, "finished with " + found.size() + " stations, band " + band, wasOurs && found.isEmpty());
                    }
                    radioListWhy = "service event: search finished" + askedBy();
                    if (band != BAND_DAB) LogoPacks.noteStations(BAND_FM, found);
                } else if (code == 3) {            // onRadioBandChanged(int)
                    bandFromCallback = data.readInt();
                    Diag.put("radio.band", bandFromCallback);
                }
            } catch (Exception e) {
                Diag.error("radio.callback", e.toString());
            }
            if (reply != null) reply.writeNoException();
            if (code == 1 || code == 3 || code == 4 || code == 5) post(MediaClient.this::poll);   // not for signal, RDS…
            return true;
        }
    };

    private final Binder dabCallback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(DAB_CB);
                return true;
            }
            try {
                data.enforceInterface(DAB_CB);
                if (code == 2) {                   // notifyDabStationListInfoChanged(List<RadioDabStation>)
                    int n = data.readInt();
                    List<Station> out = new ArrayList<>();
                    for (int i = 0; i < n && i < 300; i++) if (data.readInt() != 0) out.add(readDabStation(data));
                    if (!out.isEmpty()) {
                        java.util.Collections.sort(out, (x, y) -> x.name.compareToIgnoreCase(y.name));
                        dabList = out;
                        saveList("radioDabList", out);
                        sp.edit().putString("radioDabSource", "radio service (DAB list)").apply();
                    }
                    Diag.put("radio.dab.list", out.size() + " stations");
                    radioListWhy = "service event: DAB list" + askedBy();
                    if (scanning && scanBand == BAND_DAB) scanEnd(out.isEmpty() ? 0 : 1, "finished with " + out.size() + " DAB stations (service list)", out.isEmpty());
                    // RDS country from the DAB stations (confirms or corrects the automatic logo country)
                    LogoPacks.noteStations(BAND_DAB, out);
                } else if (code == 3) {            // notifyDabMainInfoChanged(RadioDabStation)
                    if (data.readInt() != 0) {
                        dabCurrent = readDabStation(data);
                        bandFromCallback = BAND_DAB;
                        rememberDab(dabCurrent);
                    }
                } else if (code == 4) {            // notifyDabDLSChanged(char[])
                    char[] t = data.createCharArray();
                    dabText = t == null ? "" : new String(t).trim();
                }
            } catch (Exception e) {
                Diag.error("radio.dab.callback", e.toString());
            }
            if (reply != null) reply.writeNoException();
            if (code == 2 || code == 3) {
                dabEventAt = SystemClock.uptimeMillis();   // upstream 0.4.9: the radio service has real DAB data (tuner active)
                post(MediaClient.this::poll);
            }
            return true;
        }
    };

    private void registerRadioCallbacks() {
        IBinder b = radio.binder();
        if (b == null) return;
        radioLinkedAt = SystemClock.uptimeMillis();   // upstream 0.4.9: tuner answers count from here
        try {
            Rpc.call(b, RAD, RAD_ADD_CB, p -> p.writeStrongBinder(radioCallback));
            Diag.put("radio.callback", "registered");
        } catch (Exception e) {
            Diag.error("radio.callback.register", e.toString());
        }
        try {
            Rpc.call(b, RAD, RAD_ADD_DAB_CB, p -> p.writeStrongBinder(dabCallback));
        } catch (Exception e) {
            Diag.error("radio.dab.register", e.toString());
        }
        // upstream 0.6.5: the DAB list is no longer requested at every connection. On the R45 queryDabStationList is the
        // tuner "search" (the stock Radio app calls it only from the search button, btn_dab_scan) and with the radio on
        // air it goes through the other stations of the ensemble. Requested only if the launcher has no list and the
        // radio is not on air (firstDabList).
        firstDabList("connection to the radio service");
    }

    /** upstream 0.6.5: who asked the service for the last list/search ("" = nobody: event arrived by itself, e.g. Radio app). */
    private volatile String lastAsk = "";

    private String askedBy() {
        String a = lastAsk;
        lastAsk = "";
        return a.isEmpty() ? " (not asked by the launcher)" : " (asked by: " + a + ")";
    }

    /** upstream 0.6.5: waiting for the first DAB list until the radio is no longer the source on air. */
    private volatile boolean firstListPending;

    /**
     * upstream 0.6.5: first DAB list (launcher without a DAB list). Requested from the service only with a source other
     * than the radio on air; with the radio on air (or source not read yet) it waits, and poll requests it as soon as
     * the source is not the radio. Never with extra commands.
     */
    private void firstDabList(String why) {
        if (!dabList.isEmpty()) {
            firstListPending = false;
            Diag.put("radio.list.first", "not needed: " + dabList.size() + " DAB stations already known (launcher)");
            return;
        }
        State st = last;
        if (st.source == 0 || st.source == SRC_RADIO) {
            firstListPending = true;
            Diag.put("radio.list.first", "postponed: " + (st.source == 0 ? "source not read yet" : "radio on air") + " (" + why + ")");
            return;
        }
        firstListPending = false;
        IBinder b = radio.binder();
        if (b == null) return;
        try {
            radioListWhy = "first list (radio not on air)";
            lastAsk = "first list, radio not on air";
            Rpc.call(b, RAD, RAD_DAB_QUERY_LIST, Rpc.NONE);
            Diag.put("radio.list.first", "asked the service: no DAB list and radio not on air (" + why + ")");
        } catch (Exception e) {
            Diag.error("radio.list.first", e.getClass().getSimpleName());
        }
    }

    // ------------------------------------------------------------------------------------------
    // Commands
    // ------------------------------------------------------------------------------------------

    /** Switches to the previous/next source and starts it. */
    public void cycleSource(int dir) {
        State s = last;
        List<Integer> list = s.sources;
        if (list.isEmpty()) return;
        int i = list.indexOf(s.source);
        int next = list.get(((i < 0 ? 0 : i) + dir + list.size()) % list.size());
        selectSource(next);
    }

    /** Shows the source and starts it (play on its session, as the original home does). */
    // --- online music: works only if the car has the feature enabled (like the original Media app) ---
    private static final String FEATURE_URI = "content://com.saicmotor.caradapter.featureprovider/feature/key/";
    private static final String FEATURE_ONLINE = "media_Onlinemusic___";
    private volatile String onlineFeature;      // configuration value, null = not read yet / not readable
    private volatile boolean onlineFeatureRead;
    private volatile boolean onlineFailed;      // tapped but did not start: hidden until the launcher restarts

    /** "0" = feature absent on the car: the service exists but plays nothing, so the button is not shown. */
    /** 0.4.4: on the SWI69 Online music is usually absent: the option is shown only if the source has appeared. */
    public static volatile boolean onlinePossible;

    private boolean onlineAvailable() {
        if (!onlineFeatureRead) {
            onlineFeatureRead = true;
            try (android.database.Cursor q = ctx.getContentResolver().query(
                    android.net.Uri.parse(FEATURE_URI + FEATURE_ONLINE), null, null, null, null)) {
                if (q != null && q.moveToNext()) onlineFeature = q.getString(0);
            } catch (Throwable e) {
                Diag.error("media.online.function", e.toString());
            }
            Diag.put("media.online.function", onlineFeature == null ? "unreadable" : onlineFeature + (("0".equals(onlineFeature)) ? " (absent)" : ""));
        }
        if (onlineFailed) return false;
        return !"0".equals(onlineFeature);
    }

    public void selectSource(int src) {
        final long generation = playbackIntent.change();
        if (src != SRC_BT && btWaitSince != 0) post(() -> {
            btWaitGen++;
            btWaitDone();
            Diag.put("media.bt.wait", "interrupted: the user chose " + sourceName(src));
        });
        chosen = src;
        phoneWaitGen++;   // upstream 0.4.8: user choice -> the wait for the phone at power-on stops
        radioInsteadOfPhoneAt = 0;
        if (src == SRC_RADIO) markRadioByUser();
        post(() -> {
            if (!playbackIntent.isCurrent(generation)) return;
            try {
                if (src == SRC_CARPLAY || src == SRC_AAUTO) {
                    remotePlay(true);
                } else if (src == SRC_APP) {
                    appControls().play();
                } else {
                    Browser b = browserFor(src);
                    MediaController.TransportControls tc = b == null ? null : b.controls();
                    if (src == SRC_BT) {
                        // Bluetooth: like the original SWI69 R45 home, the source change is requested from the Media app, which
                        // takes audio focus, starts A2DP audio and presses play. The launcher does not take focus on its own
                        // (taking it away from the Media app made it pause: play/pause over and over).
                        startBt("user choice", generation);
                    } else if (src == SRC_RADIO) {
                        // 0.4.2 (point 11b): the radio really starts (source, audio focus, last station)
                        startRadio("user choice", generation);
                    } else if (tc != null) {
                        tc.play();
                    } else {
                        Diag.put("media.start", sourceName(ctx, src) + ": session not connected");
                    }
                    if (src == SRC_ONLINE) {
                        // if it has not started after a few seconds, the feature is missing: back to the radio and hide it
                        bg.postDelayed(() -> {
                            if (playbackIntent.isCurrent(generation) && !online.isPlaying()) {
                                onlineFailed = true;
                                Diag.put("media.online", "not starting: hidden");
                                if (chosen == SRC_ONLINE) chosen = SRC_RADIO;
                                poll();
                            }
                        }, 6000);
                    }
                }
            } catch (Exception e) {
                Diag.error("media.start " + sourceName(ctx, src), e.toString());
            }
            poll();
        });
    }

    // --- Bluetooth: car audio source, like the original Media app (com.saicmotor.media) -------------------

    /**
     * Switches the source to Bluetooth music like the original SWI69 R45 home (ModeManager.sendCommand):
     * startService to com.saicmotor.media/.service.MediaService with extra "command" = CommandParcelable
     * (event 32769 = change source, 32773 = change and play; type 2 = Bluetooth music).
     */
    private boolean btSwitchCommand(int event) {
        try {
            Intent i = new Intent().setComponent(new android.content.ComponentName("com.saicmotor.media",
                    "com.saicmotor.media.service.MediaService")).setPackage("com.saicmotor.media");
            i.putExtra("command", new com.saicmotor.common.CommandParcelable(event,
                    com.saicmotor.common.CommandParcelable.TYPE_BT_MUSIC, "com.saicmotor.launcher"));
            boolean ok = ctx.startService(i) != null;
            Diag.put("media.bt.source", "command to the Media app (event " + event + "): " + (ok ? "sent" : "service not found"));
            return ok;
        } catch (Exception e) {
            Diag.put("media.bt.source", "command to the Media app failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    // ---- 0.4.2 (point 11c): reliable Bluetooth start ----------------------------------------------------------
    // Why it sometimes did not start: the Media app (MediaService.k) starts Bluetooth only if it gets audio focus right away
    // and already has its own A2DP session controller; just started (cold process) or with the radio holding
    // focus, command 32769 does nothing. Now: command, then after 1.5 s "change and play" (32773), after another 2 s
    // direct play on the A2DP session, and only at the end the Bluetooth page of the Media app.
    private int btAttempt;

    private void startBt(String why, long generation) {
        if (!playbackIntent.isCurrent(generation)) return;
        btAttempt++;
        final int attempt = btAttempt;
        boolean sent = btSwitchCommand(com.saicmotor.common.CommandParcelable.SWITCH_SOURCE);
        Diag.put("media.bt.result", "start (" + why + "): command 32769 " + (sent ? "sent" : "not sent"));
        bg.postDelayed(() -> {
            if (!playbackIntent.isCurrent(generation) || attempt != btAttempt) return;
            if (bt.isPlaying()) {
                Diag.put("media.bt.result", "started on attempt 1 (" + why + ")");
                return;
            }
            if (!playbackIntent.isCurrent(generation)) return;
            boolean s2 = btSwitchCommand(com.saicmotor.common.CommandParcelable.SWITCH_SOURCE_PLAY);
            Diag.put("media.bt.result", "not started: attempt 2 (32773) " + (s2 ? "sent" : "not sent"));
            bg.postDelayed(() -> {
                if (!playbackIntent.isCurrent(generation) || attempt != btAttempt) return;
                if (bt.isPlaying()) {
                    Diag.put("media.bt.result", "started on attempt 2 (" + why + ")");
                    return;
                }
                MediaController.TransportControls tc = bt.controls();
                if (!playbackIntent.isCurrent(generation)) return;
                if (tc != null) tc.play();
                Diag.put("media.bt.result", "not started: attempt 3 (play on the A2DP session" + (tc == null ? ": not connected" : "") + ")");
                checkBtStarted(attempt, generation, sent || s2 || tc != null);
            }, 2000);
        }, 1500);
    }

    private void btCommandResult(String what, boolean wantPlaying) {
        bg.postDelayed(() -> Diag.put("media.bt.commands", what + ": sent · " + (bt.isPlaying() == wantPlaying ? "succeeded"
                : "no effect after 2 s (" + bt.stateName() + ")")), 2000);
    }

    /**
     * Final outcome (after the three attempts): if Bluetooth has not started, fall back to the original Media app (Bluetooth page),
     * which starts the music as when the source is chosen there.
     */
    private void checkBtStarted(int attempt, long generation, boolean sent) {
        bg.postDelayed(() -> {
            if (!playbackIntent.isCurrent(generation) || attempt != btAttempt) return;
            boolean playing = bt.isPlaying();
            if (playing) {
                Diag.put("media.bt.result", "started on attempt 3");
                return;
            }
            if (resuming) {
                Diag.put("media.bt.result", "not started after 3 attempts at power-on: switching to radio");
                startRadio("Bluetooth did not start at power-on", generation);
                return;
            }
            Diag.put("media.bt.result", "not started after 3 attempts" + (sent ? "" : " (session not connected)") + ": opening the Media app's Bluetooth page");
            try {
                Intent i = new Intent(Intent.ACTION_MAIN)
                        .setComponent(new android.content.ComponentName(com.mg4.launcher.apps.MgApps.MEDIA_PKG, com.mg4.launcher.apps.MgApps.MEDIA_CLS))
                        .putExtra("type", 2)   // Media app MainActivity: type 2 = Bluetooth page
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (!playbackIntent.isCurrent(generation)) return;
                ctx.startActivity(i);
            } catch (Exception e) {
                Diag.error("media.bt.app", e.toString());
            }
            poll();
        }, 2000);
    }

    // ---- 0.4.2 (points 4 and 11b): radio really started, with new attempts --------------------------------------

    /** Radio errors that clear by themselves shortly (service just started). */
    static boolean retryable(Throwable e) {
        String m = String.valueOf(e) + " " + (e.getCause() == null ? "" : e.getCause().toString());
        return m.contains("NOT_INITIALIZED") || m.contains("not connected") || e instanceof android.os.DeadObjectException;
    }

    private static final long[] RETRY_MS = {1000, 2000, 4000};

    /** Runs a radio command; if it answers "not initialized"/"not connected" it retries after 1, 2, 4 s. */
    private void radioRetry(String what, int attempt, long generation, RadioOp op) {
        if (!playbackIntent.isCurrent(generation)) return;
        try {
            op.run();
            if (attempt > 0) Diag.put("radio.attempts", what + ": succeeded on attempt " + (attempt + 1));
        } catch (Exception e) {
            if (retryable(e) && attempt < RETRY_MS.length) {
                Diag.put("radio.attempts", what + ": " + e.getClass().getSimpleName() + " (" + e.getMessage() + ") → retrying in "
                        + (RETRY_MS[attempt] / 1000) + " s");
                bg.postDelayed(() -> radioRetry(what, attempt + 1, generation, op), RETRY_MS[attempt]);
            } else {
                Diag.error("radio." + what, e.toString() + (attempt > 0 ? " (after " + (attempt + 1) + " attempts)" : ""));
            }
        }
        poll();
    }

    private interface RadioOp {
        void run() throws Exception;
    }

    private int radioAttempt;

    /**
     * Starts the radio session like the original home (ModeManager.launchSourceLastMode): "change source and
     * play" command (32773) to the Radio app's RadioService, which reopens the saved band, takes audio focus and retunes
     * the last station. If it is not playing after 2.5 s: play on the session, then new attempts (1, 2, 4 s).
     */
    /**
     * 0.4.4 (from SWI68 1.0.4, point C1): at power-on the tuner may not be ready yet. First it
     * waits for the radio service to be connected and its session ready (up to 20 s, checking every second), then it
     * starts with new checks for about 49 s (1+2+3+5+8+10+10+10). At power-on the Radio app is never opened.
     * If the user picks another source meanwhile, the resume stops.
     */
    // upstream 0.4.8 (point 12): instead of 8 attempts at fixed times, 2 close attempts and then wait for the radio to be
    // ready (service connected with a current station), up to 4 rounds. Initial wait up to 60 s.
    private static final long[] RESUME_WAIT_MS = {2000, 3000};
    private static final long RADIO_READY_MAX_MS = 60_000;

    /**
     * upstream 0.4.8: radio ready = service connected, session ready and a current station.
     * upstream 0.4.9 (radio NOT_INITIALIZED): only a tuner answer arrived AFTER the last connection to the radio service
     * counts (current station from IRadioManager, or DAB list / station from the callback). The session metadata is no
     * longer enough: the session keeps the last station even with the tuner not opened yet ("ready after 0 s" was
     * followed by NOT_INITIALIZED).
     */
    private boolean radioReady() {
        return radio.binder() != null && radioMbs.ready() && radioReadyWhy() != null;
    }

    /** Where the readiness comes from (for the log), null if the tuner has not answered since the connection. */
    private String radioReadyWhy() {
        if (radioCurrentAt > radioLinkedAt) return "current station from the tuner";
        if (dabEventAt > radioLinkedAt) return "DAB station from the radio service";
        // fallback: if the tuner does not answer but the session has had a station for 10 s after the connection, try
        // anyway (as before) instead of waiting the full 60 s
        MediaController c = radioMbs.controller;
        if (c != null && radioMbs.meta() != null && SystemClock.uptimeMillis() - radioLinkedAt > 10_000)
            return "station in the session, tuner silent for 10 s";
        return null;
    }

    /** Last time the radio service gave the current station. */
    private volatile long radioCurrentAt = -100_000;
    /** upstream 0.4.9: last connection to the radio service (callbacks registered) and last DAB callback with data. */
    private volatile long radioLinkedAt = -50_000, dabEventAt = -100_000;
    private long radioStartAt, radioReadyWaited;
    private int radioTries;

    private void startRadio(String why, long generation) {
        if (!playbackIntent.isCurrent(generation)) return;
        markRadioByUser();
        chosen = SRC_RADIO;
        radioAttempt++;
        final int attempt = radioAttempt;
        radioStartAt = SystemClock.uptimeMillis();
        radioTries = 1;
        boolean power = why.contains("power-on");
        if (power) {
            radioRound = 0;
            waitRadioReady(why, attempt, generation);
            return;
        }
        boolean sent = radioSourceCommand();
        Diag.put("media.radio.start", why + ": command 32773 to the radio service " + (sent ? "sent" : "NOT sent"));
        radioStartCheck(why, attempt, generation, 0, RETRY_MS);
    }

    private void waitRadioReady(String why, int attempt, long generation) {
        if (!playbackIntent.isCurrent(generation) || attempt != radioAttempt || chosen != SRC_RADIO) return;
        long waited = SystemClock.uptimeMillis() - radioStartAt;
        boolean ready = radioReady();
        if (bg == null) return;
        if (ready || waited >= RADIO_READY_MAX_MS) {
            radioReadyWaited = waited;
            Diag.put("radio.ready", (ready ? "ready (" + radioReadyWhy() + ")" : "not ready yet, trying anyway") + " after " + Math.round(waited / 1000.0)
                    + " s (service " + (radio.binder() != null ? "connected" : "not connected") + ", session " + radioMbs.stateName() + ")");
            boolean sent = radioSourceCommand();
            Diag.put("media.radio.start", why + ": command 32773 to the radio service " + (sent ? "sent" : "NOT sent"));
            radioStartCheck(why, attempt, generation, 0, RESUME_WAIT_MS);
            return;
        }
        bg.postDelayed(() -> waitRadioReady(why, attempt, generation), 1000);
    }

    private void radioStartCheck(String why, int attempt, long generation, int n, long[] waits) {
        bg.postDelayed(() -> {
            if (!playbackIntent.isCurrent(generation) || attempt != radioAttempt) return;
            boolean power = waits == RESUME_WAIT_MS;
            if (power && chosen != SRC_RADIO) {
                Diag.put("radio.attempts", "RADIO start: cancelled, the user chose another source · attempts " + radioTries);
                return;
            }
            long total = SystemClock.uptimeMillis() - radioStartAt;
            if (radioMbs.isPlaying()) {
                Diag.put("media.radio.start", why + ": radio on air" + (n > 0 ? " (attempt " + (n + 1) + ")" : ""));
                if (power) Diag.put("radio.attempts", "RADIO start: succeeded · round " + (radioRound + 1) + " · service wait " + Math.round(radioReadyWaited / 1000.0)
                        + " s · attempts " + radioTries + " · total " + Math.round(total / 1000.0) + " s");
                poll();
                return;
            }
            MediaController.TransportControls tc = radioMbs.controls();
            if (tc != null) tc.play();
            else radioMbs.connect();
            radioTries++;
            if (n >= waits.length) {
                Diag.put("media.radio.start", why + ": the radio did not start after " + (n + 1) + " attempts (" + radioMbs.stateName() + ")");
                if (power) Diag.put("radio.attempts", "RADIO start: failed · round " + (radioRound + 1) + " · service wait "
                        + Math.round(radioReadyWaited / 1000.0) + " s · attempts " + radioTries + " · total " + Math.round(total / 1000.0) + " s");
                if (power && radioRound < RADIO_EXTRA_ROUNDS) {
                    // upstream 0.4.6 (point 5): another round when the radio service is ready, or anyway after 60 s
                    radioRound++;
                    Diag.put("radio.attempts", "RADIO start: new round " + (radioRound + 1) + " when the radio is ready (at most 60 s)");
                    waitRadioRound(why, attempt, generation, SystemClock.uptimeMillis());
                    return;
                }
                poll();
                return;
            }
            if (n == 1 || power && n % 3 == 2) radioSourceCommand();   // every now and then the source command is repeated too
            Diag.put("media.radio.start", why + ": not on air yet (" + radioMbs.stateName() + ") → play and new check in "
                    + (waits[n] / 1000) + " s");
            radioStartCheck(why, attempt, generation, n + 1, waits);
        }, n == 0 ? 2500 : waits[n - 1]);
    }

    private static final int RADIO_EXTRA_ROUNDS = 4;   // upstream 0.4.8: up to 4 rounds, each when the radio is ready
    private static final long RADIO_ROUND_MIN_MS = 5000, RADIO_ROUND_MAX_MS = 60_000;
    private int radioRound;

    /** upstream 0.4.6 (point 5): wait between two rounds: restart as soon as the radio is ready (after at least 5 s), at most after 60 s. */
    private void waitRadioRound(String why, int attempt, long generation, long since) {
        if (bg == null || !playbackIntent.isCurrent(generation) || attempt != radioAttempt) return;
        if (chosen != SRC_RADIO) {
            Diag.put("radio.attempts", "RADIO start: round " + (radioRound + 1) + " cancelled, the user chose another source");
            return;
        }
        long waited = SystemClock.uptimeMillis() - since;
        boolean ready = radioReady();
        if (ready && waited >= RADIO_ROUND_MIN_MS || waited >= RADIO_ROUND_MAX_MS) {
            radioStartAt = SystemClock.uptimeMillis();
            radioReadyWaited = waited;
            radioTries = 1;
            boolean sent = radioSourceCommand();
            Diag.put("media.radio.start", why + ": round " + (radioRound + 1) + ", command 32773 " + (sent ? "sent" : "NOT sent")
                    + " (radio " + (ready ? "ready" : "not ready") + " after " + Math.round(waited / 1000.0) + " s)");
            radioStartCheck(why, attempt, generation, 0, RESUME_WAIT_MS);
            return;
        }
        bg.postDelayed(() -> waitRadioRound(why, attempt, generation, since), 2000);
    }

    private boolean radioSourceCommand() {
        try {
            Intent i = new Intent().setComponent(new ComponentName(RADIO_PKG, "com.saicmotor.radio.service.RadioService")).setPackage(RADIO_PKG);
            i.putExtra("command", new com.saicmotor.common.CommandParcelable(com.saicmotor.common.CommandParcelable.SWITCH_SOURCE_PLAY,
                    0, "com.saicmotor.launcher"));
            return ctx.startService(i) != null;
        } catch (Exception e) {
            Diag.put("media.radio.start", "command to the radio service failed: " + e.getClass().getSimpleName());
            return false;
        }
    }

    // ---- 0.4.2 (point 11a): at power-on the last source actually used is resumed -----------------------------------

    private volatile boolean resuming;
    private int savedSrcLogged = -1;

    private void rememberSource(int active, int deviceType) {
        if (active == 0 || active == SRC_APP) return;   // upstream 0.4.8: the playing app is not resumed at power-on (the user opens it)
        int saved = sp.getInt("mediaLastSource", 0);
        if (saved != active) sp.edit().putInt("mediaLastSource", active).apply();
        if (savedSrcLogged != active) {
            savedSrcLogged = active;
            Diag.putQuiet("media.savedSource", sourceName(active));
        }
    }

    // ---- upstream 0.4.6 (point 0b): resume at EVERY power-on, whatever path the start takes --------------------------
    private static volatile MediaClient instanceNow;
    private static volatile String systemPowerOn;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final long SYSTEM_WAIT_MS = 4 * 60_000L;
    private volatile String pendingPowerOn;
    /** Not 0: with Android started less than 30 s ago the first power-on looked "double" and was dropped. */
    private volatile long lastPowerOn = Long.MIN_VALUE / 2;
    private volatile String lastPowerOnWhy = "";

    /**
     * Power-on seen by the system (accessibility service or Android boot), even if the launcher screen has not been
     * created yet: the resume starts as soon as the media services are started. If they do not start within 4 minutes,
     * media.start says so anyway ("not done").
     */
    public static void powerOnFromSystem(String why) {
        MediaClient m = instanceNow;
        if (m != null && m.bg != null && m.started) {
            m.resumeLastSource(why);
            return;
        }
        if (systemPowerOn != null) return;
        systemPowerOn = why;
        MAIN.postDelayed(() -> {
            String w = systemPowerOn;
            if (w == null) return;
            systemPowerOn = null;
            Diag.put("media.start", "resume not done: launcher media services not started within 4 min (" + w + ") · " + clock());
        }, SYSTEM_WAIT_MS);
    }

    private static String takeSystemPowerOn() {
        String w = systemPowerOn;
        systemPowerOn = null;
        return w;
    }

    /** Power-on where the resume is not done: media.start says so anyway, with the reason. */
    public static void powerOnSkipped(String why) {
        if (systemPowerOn != null) return;   // a system power-on is waiting: the resume will start from there
        MediaClient m = instanceNow;
        if (m != null && SystemClock.uptimeMillis() - m.lastPowerOn < 5 * 60_000L) return;
        Diag.put("media.start", "resume not done: " + why + " · " + clock());
    }

    private static String clock() {
        return new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
    }

    /**
     * To call when the launcher starts and when the car wakes up. upstream 0.5.0: the power-on is only marked; the
     * resume starts only if the car is really on (READY/ignition), once per trip (powerWatch). If nothing is already
     * playing it resumes the last source used; if unavailable, the radio.
     */
    public void resumeLastSource(String why) {
        long now = SystemClock.uptimeMillis();
        if (now - lastPowerOn < 30_000) {
            Diag.putQuiet("media.startDouble", "\"" + why + "\" ignored: resume already started " + (now - lastPowerOn) / 1000 + " s ago (" + lastPowerOnWhy + ")");
            return;
        }
        wakeGeneration = playbackIntent.change();
        lastPowerOn = now;
        lastPowerOnWhy = why;
        if (bg == null || !started) {
            pendingPowerOn = why;   // the services start after the first draw: the resume restarts from start()
            lastPowerOn = Long.MIN_VALUE / 2;
            return;
        }
        bg.post(() -> wakeWhy = why);
        bg.removeCallbacks(powerWatch);
        bg.postDelayed(powerWatch, 8000);
    }

    // ---- upstream 0.5.0: resume only with the car on, once per trip ---------------------------------------------------

    private volatile VehicleClient vehicle;
    private volatile long wakeGeneration;
    /** Power-on seen (Android boot, launcher start, screen wake-up) waiting for the car to be on. Only on bg. */
    private String wakeWhy;
    /**
     * Trip state: -1 not read yet, 0 car off, 1 car on. Static, i.e. of the process and not of the screen: if the home
     * is recreated (Home key, theme, home update) the new MediaClient knows the trip is already in progress and does
     * not resume the source a second time.
     */
    private static volatile int tripState = -1;
    private static volatile int tripNo;
    private static volatile boolean offLogged;
    /** Source started by the launcher in this trip (0 = none): stopped when the car is switched off. */
    private volatile int launcherStartedSrc;
    private static final String K_TRIP = "tripNumber";
    private static final long POWER_EVERY_MS = 10_000;

    public void setVehicle(VehicleClient v) {
        vehicle = v;
    }

    /**
     * Every 10 s, on the bg thread (also with the launcher behind): reads whether the car is on and follows the trip.
     * off → on = new trip (the resume can start once); on → off = end of the trip (what the launcher started is
     * stopped). At the first read after the process start, "on" counts as the start of a trip only if there is a marked
     * power-on (wakeWhy): a launcher restart in the middle of a trip resumes nothing.
     */
    private final Runnable powerWatch = new Runnable() {
        @Override
        public void run() {
            try {
                watchPower();
            } catch (Throwable e) {
                Diag.error("media.resume", e.getClass().getSimpleName());
            }
            if (bg != null && started && instanceNow == MediaClient.this) bg.postDelayed(this, POWER_EVERY_MS);
        }
    };

    private void tripLog(String line) {
        Diag.put("media.resume", line + " · " + clock());
    }

    private void watchPower() {
        VehicleClient v = vehicle;
        int on = v == null ? -1 : v.carOnNow();
        if (on < 0) return;   // services not ready: retried at the next round
        if (on == 1 && tripState == 1 && wakeWhy != null) {
            // "power-on" seen with a trip already in progress (home recreated, screen on again): no resume, only a line
            tripLog("trip " + tripNo + " in progress · " + wakeWhy + " · skipped: resume already done in this trip");
            wakeWhy = null;
            return;
        }
        if (on == 1 && tripState != 1) {
            boolean fresh = tripState == 0 || wakeWhy != null;
            tripState = 1;
            offLogged = false;
            if (fresh) {
                tripNo = sp.getInt(K_TRIP, 0) + 1;
                sp.edit().putInt(K_TRIP, tripNo).apply();
                // TODO(phase DriveProfiles): upstream notifies the trip start here (MediaClient.setTripHook)
                String why = wakeWhy != null ? wakeWhy : "car switched on again";
                wakeWhy = null;
                if (!playbackIntent.isCurrent(wakeGeneration)) {
                    tripLog("trip " + tripNo + " · resume cancelled: playback intent changed");
                    return;
                }
                tripLog("trip " + tripNo + " · car on (" + VehicleClient.powerText() + ") · " + why + " · resume");
                resumeAfterPowerOn(why);
            } else {
                // first check after a launcher restart in the middle of a trip: no resume
                tripNo = sp.getInt(K_TRIP, 0);
                tripLog("trip " + tripNo + " in progress (launcher restarted) · skipped: resume already done at power-on");
            }
        } else if (on == 0 && tripState != 0) {
            boolean wasOn = tripState == 1;
            tripState = 0;
            if (wakeWhy != null && !offLogged) {
                // infotainment on with the car off (night wake-up, charging): nothing is started
                offLogged = true;
                Diag.put("media.start", "car off (" + VehicleClient.powerText() + ") · nothing started · " + wakeWhy + " · " + clock());
            }
            if (wasOn) stopLauncherAudio();
        }
    }

    /** End of the trip: if the source started by the launcher is still playing, it is stopped (pause on its session). */
    private void stopLauncherAudio() {
        // Cancel old trip callbacks and arm the next ON even without a screen wake.
        // Any subsequent manual command still advances the token and vetoes resume.
        wakeGeneration = playbackIntent.change();
        int src = launcherStartedSrc;
        launcherStartedSrc = 0;
        if (src == 0) {
            tripLog("trip " + tripNo + " finished (car off) · nothing to stop");
            return;
        }
        Browser b = src == SRC_RADIO ? radioMbs : browserFor(src);
        boolean playing = src == SRC_CARPLAY || src == SRC_AAUTO ? remote.isPlaying() : b != null && b.isPlaying();
        if (!playing) {
            tripLog("trip " + tripNo + " finished (car off) · " + sourceName(src) + " already stopped");
            return;
        }
        String res = "stopped";
        try {
            if (src == SRC_CARPLAY || src == SRC_AAUTO) remotePlay(false);
            else {
                MediaController.TransportControls tc = b.controls();
                if (tc == null) res = "not stopped (session not connected)";
                else tc.pause();
            }
        } catch (Exception e) {
            res = "not stopped: " + e.getClass().getSimpleName();
        }
        tripLog("trip " + tripNo + " finished (car off) · " + sourceName(src) + " started by the launcher " + res);
    }

    /** Resume of the saved source, once per trip (from watchPower, on the bg thread). */
    private void resumeAfterPowerOn(String why) {
        {
            final long generation = wakeGeneration;
            if (!playbackIntent.isCurrent(generation)) return;
            int saved = sp.getInt("mediaLastSource", SRC_RADIO);
            State st = last;
            boolean anyPlaying = radioMbs.isPlaying() || bt.isPlaying() || usb.isPlaying() || usb2.isPlaying() || online.isPlaying()
                    || (remote.isPlaying() && st.deviceType != 0);
            String startInfo = "car on (" + VehicleClient.powerText() + ") · trip " + tripNo + " · saved " + sourceName(saved)
                    + " · " + why + " · " + clock();
            if (anyPlaying) {
                Diag.put("media.start", startInfo + " · not needed: already playing " + sourceName(prevActive) + " · attempts 0");
                return;
            }
            // upstream 0.5.0: with CarPlay/Android Auto already connected the radio (or USB, online) is never started over
            // the phone: the phone decides the source
            if (st.deviceType != 0 && saved != SRC_CARPLAY && saved != SRC_AAUTO && saved != SRC_BT) {
                Diag.put("media.start", startInfo + " · resume skipped: " + (st.deviceType == DEV_AAUTO ? "Android Auto" : "CarPlay")
                        + " already connected");
                return;
            }
            resuming = true;
            bg.postDelayed(() -> resuming = false, 20_000);
            int target = saved;
            String note = "";
            if (target == SRC_BT) {
                // 0.4.3 (point 4): at power-on the phone reconnects after a few seconds: wait for A2DP/AVRCP
                // (Bluetooth notice + check every second, at most 30 s), then press play
                Diag.put("media.start", startInfo + " · resuming BLUETOOTH: waiting for the phone to connect");
                chosen = SRC_BT;
                launcherStartedSrc = SRC_BT;
                btWaitConnected(startInfo, generation);
                return;
            } else if ((target == SRC_CARPLAY || target == SRC_AAUTO) && st.deviceType == 0) {
                // upstream 0.4.8 (point 12): at power-on the phone is not connected yet. Wait up to 90 s WITHOUT starting
                // the radio; the radio starts only if the phone does not arrive.
                Diag.put("media.start", startInfo + " · waiting for " + sourceName(target) + " (phone not connected yet), radio off");
                chosen = target;
                waitPhone(startInfo, target, SystemClock.uptimeMillis(), ++phoneWaitGen, wakeGeneration);
                return;
            } else if (target == SRC_ONLINE && !(online.ready() && onlineAvailable())) {
                target = SRC_RADIO;
                note = " (online music unavailable)";
            }
            Diag.put("media.start", startInfo + " · resuming " + sourceName(target) + note);
            chosen = target;
            launcherStartedSrc = target;
            try {
                switch (target) {
                    case SRC_BT:
                        startBt("power-on", generation);
                        break;
                    case SRC_USB: {
                        Intent i = new Intent().setComponent(new ComponentName(MEDIA_PKG, "com.saicmotor.media.service.MediaService")).setPackage(MEDIA_PKG);
                        i.putExtra("command", new com.saicmotor.common.CommandParcelable(com.saicmotor.common.CommandParcelable.SWITCH_SOURCE_PLAY, 0, "com.saicmotor.launcher"));
                        boolean ok = ctx.startService(i) != null;
                        bg.postDelayed(() -> {
                            if (!playbackIntent.isCurrent(generation)) return;
                            if (!usb.isPlaying()) {
                                MediaController.TransportControls tc = usb.controls();
                                if (tc != null) tc.play();
                            }
                            Diag.put("media.start", startInfo + " · resuming USB · " + (usb.isPlaying() ? "succeeded" : "waiting (" + usb.stateName() + ")"));
                        }, 2500);
                        if (!ok) Diag.put("media.start", startInfo + " · USB: Media service not found");
                        break;
                    }
                    case SRC_ONLINE: {
                        MediaController.TransportControls tc = online.controls();
                        if (tc != null) tc.play();
                        break;
                    }
                    case SRC_USB2: {
                        MediaController.TransportControls tc = usb2.controls();
                        if (tc != null) tc.play();
                        Diag.put("media.start", startInfo + " · resuming USB 2 · " + (tc == null ? "session not connected" : "play sent"));
                        break;
                    }
                    case SRC_CARPLAY:
                    case SRC_AAUTO:
                        remotePlay(true);
                        break;
                    default:
                        startRadio("power-on", generation);
                        break;
                }
            } catch (Exception e) {
                Diag.error("media.start", e.toString());
            }
            poll();
        }
    }

    // ---- upstream 0.4.8 (point 12): CarPlay/Android Auto at power-on, wait for the phone up to 90 s -------------------
    private static final long PHONE_WAIT_MS = 90_000, PHONE_LATE_MS = 5 * 60_000L;
    /** Changes when the user chooses a source: the wait for the phone stops. */
    private volatile int phoneWaitGen;
    /** Radio started because the phone (AA/CarPlay) did not arrive: if it arrives later, the radio stops (0 = no). */
    private volatile long radioInsteadOfPhoneAt;
    private volatile long radioInsteadOfPhoneGeneration;

    private void waitPhone(String head, int saved, long since, int gen, long generation) {
        if (bg == null || !started || !playbackIntent.isCurrent(generation)) return;
        long waited = SystemClock.uptimeMillis() - since;
        if (gen != phoneWaitGen) {
            Diag.put("media.start", head + " · wait for " + sourceName(saved) + " cancelled: the user chose another source · waited "
                    + waited / 1000 + " s");
            return;
        }
        if (last.deviceType != 0) {
            try {
                remotePlay(true);
                launcherStartedSrc = saved;   // upstream 0.5.0: started by the launcher in this trip
                Diag.put("media.start", head + " · resuming " + sourceName(saved) + " · phone arrived after " + waited / 1000 + " s");
            } catch (Exception e) {
                Diag.put("media.start", head + " · phone arrived but the command failed (" + e.getClass().getSimpleName() + "): radio");
                chosen = SRC_RADIO;
                startRadio("phone arrived, command failed", generation);
            }
            return;
        }
        if (waited >= PHONE_WAIT_MS) {
            radioInsteadOfPhoneAt = SystemClock.uptimeMillis();
            radioInsteadOfPhoneGeneration = generation;
            Diag.put("media.start", head + " · resuming RADIO: 90 s passed without the phone");
            chosen = SRC_RADIO;
            launcherStartedSrc = SRC_RADIO;   // upstream 0.5.0: stopped if the car is switched off while it plays
            resuming = true;
            bg.postDelayed(() -> resuming = false, 20_000);
            startRadio("phone did not arrive in 90 s", generation);
            return;
        }
        bg.postDelayed(() -> waitPhone(head, saved, since, gen, generation), 2000);
    }

    /** upstream 0.4.8 (point 12): AA/CarPlay arrived after the radio started in its place → the radio stops. */
    private void phoneArrivedLate(State s) {
        long at = radioInsteadOfPhoneAt;
        if (at == 0 || s.deviceType == 0 || !playbackIntent.isCurrent(radioInsteadOfPhoneGeneration)) return;
        radioInsteadOfPhoneAt = 0;
        long late = SystemClock.uptimeMillis() - at;
        if (late > PHONE_LATE_MS || chosen != SRC_RADIO) return;   // too late or the user already chose something else
        try {
            MediaController.TransportControls tc = radioMbs.controls();
            if (tc != null && radioMbs.isPlaying()) tc.pause();
            remotePlay(true);
            chosen = s.deviceType == DEV_AAUTO ? SRC_AAUTO : SRC_CARPLAY;
            Diag.put("media.start", "radio stopped because " + (s.deviceType == DEV_AAUTO ? "Android Auto" : "CarPlay")
                    + " arrived later (" + late / 1000 + " s after the radio) · " + clock());
        } catch (Exception e) {
            Diag.error("media.start", "radio to stop: " + e.getClass().getSimpleName());
        }
    }

    // ---- 0.4.3 (point 4): Bluetooth at power-on, wait for the connection before play ---------------------------
    private static final long BT_WAIT_MAX_MS = 30_000, BT_WAIT_STEP_MS = 1000, BT_AVRCP_GRACE_MS = 3000;
    /** Car-side Bluetooth profiles (hidden BluetoothProfile constants): A2DP sink 11, AVRCP controller 12. */
    private static final int PROFILE_A2DP_SINK = 11, PROFILE_AVRCP_CTRL = 12;
    private int btWaitGen;
    private volatile long btWaitSince;
    private long btWaitA2dpAt;
    private String btWaitWhy = "";
    private long btWaitIntent;
    private android.content.BroadcastReceiver btWaitReceiver;

    private void btWaitConnected(String why, long generation) {
        if (!playbackIntent.isCurrent(generation)) return;
        btWaitIntent = generation;
        btWaitGen++;
        btWaitSince = SystemClock.uptimeMillis();
        btWaitA2dpAt = -1;
        btWaitWhy = why;
        final int gen = btWaitGen;
        try {
            if (btWaitReceiver == null) {
                btWaitReceiver = new android.content.BroadcastReceiver() {
                    @Override
                    public void onReceive(Context c, Intent i) {
                        post(() -> btWaitStep(btWaitGen, "notice " + i.getAction().replaceAll(".*\\.(a2dp-sink|avrcp-controller).*", "$1")));
                    }
                };
                android.content.IntentFilter f = new android.content.IntentFilter("android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED");
                f.addAction("android.bluetooth.avrcp-controller.profile.action.CONNECTION_STATE_CHANGED");
                ctx.registerReceiver(btWaitReceiver, f);
            }
        } catch (Throwable e) {
            btWaitReceiver = null;
        }
        btWaitStep(gen, "check");
    }

    private void btWaitStep(int gen, String trigger) {
        if (gen != btWaitGen || btWaitSince == 0 || !playbackIntent.isCurrent(btWaitIntent)) return;
        long now = SystemClock.uptimeMillis();
        int a2dp = profileState(PROFILE_A2DP_SINK), avrcp = profileState(PROFILE_AVRCP_CTRL);
        boolean a2dpOk = a2dp == 2;
        if (a2dpOk && btWaitA2dpAt < 0) btWaitA2dpAt = now;
        boolean avrcpOk = avrcp == 2 || avrcp < 0 || btWaitA2dpAt >= 0 && now - btWaitA2dpAt >= BT_AVRCP_GRACE_MS;
        long waited = now - btWaitSince;
        String states = "A2DP " + profileTxt(a2dp) + " · AVRCP " + profileTxt(avrcp);
        if (a2dpOk && avrcpOk) {
            btWaitDone();
            Diag.put("media.bt.wait", "waited " + Math.round(waited / 1000.0) + " s · connected (" + trigger + ") · " + states);
            resuming = true;
            bg.postDelayed(() -> resuming = false, 20_000);
            startBt("power-on, after " + Math.round(waited / 1000.0) + " s of waiting", btWaitIntent);
            return;
        }
        if (waited >= BT_WAIT_MAX_MS) {
            btWaitDone();
            radioInsteadOfPhoneGeneration = btWaitIntent;
            Diag.put("media.bt.wait", "waited " + (BT_WAIT_MAX_MS / 1000) + " s · phone not connected: switching to radio · " + states);
            Diag.put("media.start", btWaitWhy + " · resuming RADIO (Bluetooth phone not connected after 30 s)");
            chosen = SRC_RADIO;
            startRadio("Bluetooth not connected at power-on", btWaitIntent);
            return;
        }
        bg.removeCallbacks(btWaitTick);
        bg.postDelayed(btWaitTick, BT_WAIT_STEP_MS);
    }

    private final Runnable btWaitTick = () -> btWaitStep(btWaitGen, "check");

    private void btWaitDone() {
        btWaitSince = 0;
        bg.removeCallbacks(btWaitTick);
        if (btWaitReceiver != null) {
            try {
                ctx.unregisterReceiver(btWaitReceiver);
            } catch (Throwable ignored) {
            }
            btWaitReceiver = null;
        }
    }

    /** State of a Bluetooth profile: 2 connected, 0 disconnected, -1 not readable. */
    private static int profileState(int profile) {
        try {
            android.bluetooth.BluetoothAdapter ad = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (ad == null) return -1;
            if (!ad.isEnabled()) return 0;
            return ad.getProfileConnectionState(profile);
        } catch (Throwable e) {
            return -1;
        }
    }

    private static String profileTxt(int st) {
        switch (st) {
            case 2: return "connected";
            case 1: return "connecting";
            case 0: return "disconnected";
            case 3: return "disconnecting";
            default: return "unreadable";
        }
    }

    // ---- 0.4.3 (point 5): second USB port and steering-wheel buttons -------------------------------------------

    /** true when both ports are connected (the labels become "USB 1" and "USB 2"). */
    public static volatile boolean usbBoth;
    private String usbLog = "";

    /** The Media app writes "usb2AvailableStatus" = 1 in Settings.System when there is music on the second port. */
    private boolean usb2Available() {
        try {
            return android.provider.Settings.System.getInt(ctx.getContentResolver(), "usb2AvailableStatus", 0) == 1;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * Steering-wheel next/previous with USB 2 playing (even when started from the original Media app): the system sends them
     * to the playing session; if the track has not changed after 0.9 s, the launcher sends them to the USB 2 session.
     * This way it never skips twice.
     */
    private volatile long lastStdSkipAt = -1;

    /** Process of the MG home alive (its SwcManager runs 297–300 by itself). */
    private boolean mgHomeAlive() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            for (android.app.ActivityManager.RunningAppProcessInfo p : am.getRunningAppProcesses()) {
                if (BootWatcher.MG_HOME.equals(p.processName)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private final WheelKeys.Listener wheel = (code, down, lp) -> {
        if (down || lp || !WheelKeys.isSkip(code)) return;
        Handler h = bg;
        if (h == null) return;
        boolean fwd = WheelKeys.direction(code) > 0;
        if (WheelKeys.standard(code)) lastStdSkipAt = SystemClock.uptimeMillis();
        // upstream 0.4.6 (point 15): non-Android codes (299/300 of the EH32 home): the system may not run them; after
        // 1.5 s, if the track/station has not changed, the launcher does next/previous
        if (!WheelKeys.standard(code) && !MediaClient.this.usb2.isPlaying()) {
            State st0 = last;
            String what0 = (fwd ? "next" : "previous") + " (code " + code + ")";
            // CarPlay/AA: the keys are handled by the AllGo app; 299/300: handled by the MG home if it is alive
            if (st0.source == SRC_CARPLAY || st0.source == SRC_AAUTO) {
                Diag.put("media.wheelKeys.skip", what0 + ": CarPlay/AA source, handled by AllGo");
                return;
            }
            if (mgHomeAlive()) {
                Diag.put("media.wheelKeys.skip", what0 + ": MG home code, home alive: it runs it");
                return;
            }
            String before0 = st0.title + "|" + st0.radioKhz + "|" + st0.source;
            long pressAt = SystemClock.uptimeMillis();
            h.postDelayed(() -> {
                State st = last;
                if (lastStdSkipAt >= pressAt - 300) {
                    Diag.put("media.wheelKeys.skip", what0 + ": the Android code (87/88) arrived too, the system runs it");
                    return;
                }
                if (!before0.equals(st.title + "|" + st.radioKhz + "|" + st.source)) {
                    Diag.put("media.wheelKeys.skip", what0 + ": already done by the system");
                    return;
                }
                skip(fwd);
                Diag.put("media.wheelKeys.skip", what0 + ": done by the launcher on source " + sourceName(st.source));
            }, 1500);   // the radio seek can take more than 1 s: wait longer so it never skips twice
            return;
        }
        if (!MediaClient.this.usb2.isPlaying()) return;
        String before = trackKey(MediaClient.this.usb2);
        h.postDelayed(() -> {
            String what = fwd ? "forward" : "back";
            if (!MediaClient.this.usb2.isPlaying()) return;
            if (!before.equals(trackKey(MediaClient.this.usb2))) {
                Diag.put("media.wheelKeys.usb2", what + ": already handled by the system");
                return;
            }
            MediaController.TransportControls tc = MediaClient.this.usb2.controls();
            if (tc == null) return;
            if (fwd) tc.skipToNext();
            else tc.skipToPrevious();
            Diag.put("media.wheelKeys.usb2", what + ": sent to the USB 2 session");
        }, 900);
    };

    private static String trackKey(Browser b) {
        MediaController c = b.controller;
        MediaMetadata m = c == null ? null : c.getMetadata();
        PlaybackState ps = c == null ? null : c.getPlaybackState();
        return (m == null ? "" : nz(m.getString(MediaMetadata.METADATA_KEY_TITLE)) + "|" + m.getLong(MediaMetadata.METADATA_KEY_DURATION))
                + "|" + (ps == null ? -1 : ps.getActiveQueueItemId());
    }

    // ---- 0.4.3 (point 10): reads for the Feature check (read only, no commands) ----------------------------

    public boolean radioLinked() {
        return radio.binder() != null;
    }

    public boolean mediaLinked() {
        return usb.ready();
    }

    /** Where the Bluetooth title and artist come from (last read). */
    public static volatile String btMetaSource = "";

    public boolean btLinked() {
        return bt.ready();
    }

    /** null = CarPlay/Android Auto (Allgo) not installed on this car. */
    public Boolean projectionLinked() {
        try {
            ctx.getPackageManager().getPackageInfo("com.allgo.rui", 0);
        } catch (Exception e) {
            return null;
        }
        return rui.binder() != null;
    }

    /** Bluetooth audio phone state: 2 = connected (A2DP), 0 = no, -1 if unreadable. */
    public int btState() {
        int a = profileState(PROFILE_A2DP_SINK);
        return a == 2 ? 2 : a < 0 ? -1 : 0;
    }

    /** USB ports with the session connected and the state (for the Feature check). */
    public List<String> usbPortsSeen() {
        List<String> out = new ArrayList<>();
        out.add("USB 1 " + (usb.ready() ? usb.stateName() : "session not connected"));
        out.add("USB 2 " + (usb2.ready() ? usb2.stateName() : "session not connected") + (usb2Available() ? " · music present" : ""));
        return out;
    }

    public boolean usb2Linked() {
        return usb2.ready();
    }

    /** Phone connected via Bluetooth audio (A2DP sink, profile 11)? */
    private boolean btConnected() {
        try {
            android.bluetooth.BluetoothAdapter a = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (a == null || !a.isEnabled()) return false;
            return a.getProfileConnectionState(11) == android.bluetooth.BluetoothProfile.STATE_CONNECTED
                    || bt.ready() && bt.controller != null && bt.controller.getMetadata() != null;
        } catch (Throwable e) {
            return bt.ready();
        }
    }

    /**
     * Changes band (FM / DAB) like the Radio app: the session's "next/previous source" action,
     * which resumes the last station listened to on that band. Band order: DAB, FM, AM.
     */
    // --- automatic resume: after a notification the system sometimes puts the radio back in place of the music ---
    private static final long HIJACK_WINDOW_MS = 2500, RESUME_DELAY_MS = 2500, RADIO_USER_MS = 6000;
    private int prevActive;                    // source playing on the previous round
    private int lastMedia;                     // last music source playing (BT, USB, Online)
    private long lastMediaAt;                  // when it was still playing
    private volatile long radioUserAt;         // last radio command given by the user from the launcher
    private boolean resumePending;
    private final java.util.ArrayDeque<Long> resumes = new java.util.ArrayDeque<>();

    private Browser musicBrowser(int src) {
        return src == SRC_BT ? bt : src == SRC_USB ? usb : src == SRC_USB2 ? usb2 : src == SRC_ONLINE ? online : null;
    }

    /** The user chose or controlled the radio from the launcher: in that case the radio must never be "corrected". */
    private void markRadioByUser() {
        radioUserAt = android.os.SystemClock.uptimeMillis();
    }

    /** Called on every poll() round, on the worker thread. */
    private void checkHijack(int active) {
        long now = android.os.SystemClock.uptimeMillis();
        if (active == SRC_BT || active == SRC_USB || active == SRC_USB2 || active == SRC_ONLINE) {
            lastMedia = active;          // also applies if the music was started from the system app
            lastMediaAt = now;
        }
        boolean radioJustStarted = active == SRC_RADIO && prevActive != SRC_RADIO;
        prevActive = active;
        if (!radioJustStarted || resumePending || lastMedia == 0) return;
        Browser b = musicBrowser(lastMedia);
        if (b == null) return;
        // the music was playing a moment ago, now it is paused and the radio started without a command from the launcher
        if (now - lastMediaAt > HIJACK_WINDOW_MS) return;
        if (now - radioUserAt < RADIO_USER_MS) return;
        if (chosen == SRC_RADIO && now - radioUserAt < 60_000) return;
        final int src = lastMedia;
        final long generation = playbackIntent.current();
        resumePending = true;
        bg.postDelayed(() -> resumeIfStillHijacked(src, generation), RESUME_DELAY_MS);
    }

    private void resumeIfStillHijacked(int src, long generation) {
        resumePending = false;
        if (!playbackIntent.isCurrent(generation)) return;
        Browser b = musicBrowser(src);
        String what = sourceName(ctx, src) + " after switch to RADIO";
        if (b == null || !radioMbs.isPlaying() || !b.isPaused()) return;   // resolved by itself or changed by the user
        if (android.os.SystemClock.uptimeMillis() - radioUserAt < RADIO_USER_MS) return;
        long now = android.os.SystemClock.uptimeMillis();
        while (!resumes.isEmpty() && now - resumes.peekFirst() > 60_000) resumes.pollFirst();
        if (resumes.size() >= 2) {
            Diag.put("media.autoResume", what + " (skipped: already 2 resumes in the last minute)");
            return;
        }
        resumes.addLast(now);
        MediaController.TransportControls tc = b.controls();
        if (tc == null) {
            Diag.put("media.autoResume", what + " (failed: session not connected)");
            return;
        }
        // Bluetooth: command to the Media app as in selectSource(); other sources: play on the session
        if (!playbackIntent.isCurrent(generation)) return;
        if (src != SRC_BT || !btSwitchCommand(com.saicmotor.common.CommandParcelable.SWITCH_SOURCE_PLAY)) {
            if (!playbackIntent.isCurrent(generation)) return;
            tc.play();
        }
        if (!playbackIntent.isCurrent(generation)) return;
        chosen = src;
        Diag.put("media.autoResume", what + " (sent)");
        bg.postDelayed(() -> {
            if (!playbackIntent.isCurrent(generation)) return;
            Diag.put("media.autoResume", what + (b.isPlaying() ? " (succeeded)" : " (failed)"));
            poll();
        }, 3000);
    }

    public void switchBand(int band) {
        final long generation = playbackIntent.change();
        chosen = SRC_RADIO;
        markRadioByUser();
        post(() -> radioRetry("band", 0, generation, () -> {
            {
                int cur = last.radioBand;
                MediaController.TransportControls tc = radioMbs.controls();
                if (tc == null) throw new RemoteException("radio session unavailable");
                if (cur == band) {
                    tc.play();
                } else {
                    String action;
                    if (band == BAND_FM) action = cur == BAND_DAB ? ACTION_NEXT_BAND : ACTION_PREV_BAND;
                    else action = cur == BAND_FM ? ACTION_PREV_BAND : ACTION_NEXT_BAND;
                    tc.sendCustomAction(action, null);
                    bandFromCallback = band;
                }
                Diag.put("radio.band.chosen", cur + " → " + band);
            }
        }));
    }

    /** Tunes a favorite station and switches to the radio. */
    public void tune(Station st) {
        requestTune(st);
    }

    private void unresolvedDab() {
        Diag.put("radio.tune", "unknown or ambiguous DAB service: not tuned");
        main.post(() -> {
            if (started) android.widget.Toast.makeText(ctx, com.mg4.launcher.L.s(R.string.rd_dab_unknown),
                    android.widget.Toast.LENGTH_LONG).show();
        });
    }

    private long requestTune(Station st) {
        if (st.forTune(dabList) == null) {
            unresolvedDab();
            return -1;
        }
        final long generation = playbackIntent.change();
        tuneAt = SystemClock.uptimeMillis();
        chosen = SRC_RADIO;
        markRadioByUser();
        queueTune(st, generation);
        return generation;
    }

    private void queueTune(Station st, long generation) {
        post(() -> radioRetry("tune", 0, generation, () -> {
            IBinder b = radio.binder();
            if (b == null) throw new RemoteException("radio service not connected");
            if (st.band == BAND_DAB) {
                Station d = st.forTune(dabList);
                if (!playbackIntent.isCurrent(generation)) return;
                if (d == null) {
                    unresolvedDab();
                    return;
                }
                Rpc.call(b, RAD, RAD_DAB_TUNE, p -> writeDabStation(p, d));
            } else {
                Rpc.call(b, RAD, RAD_TUNE, p -> {
                    p.writeInt(1);             // not null
                    p.writeInt(st.khz);
                    p.writeInt(0);
                    p.writeInt(st.band);
                    p.writeString(null);       // RadioRds absent
                });
            }
            bandFromCallback = st.band;
            Diag.put("radio.tune", st.label());
        }));
    }

    // ---- station list ------------------------------------------------------------------------

    /**
     * A "name" that is only a frequency ("FM 100.40", "100,4 MHz", "87.5"): the radio session's placeholder when the
     * station sends no RDS name. It must not be saved as the station name, nor used to look up a logo.
     */
    public static boolean freqLike(String n) {
        return n != null && n.trim().matches("(?i)((FM|AM|MW|LW|UKW)\\s*)?[0-9]{2,5}([.,][0-9]{1,3})?\\s*(MHz|kHz)?");
    }

    private int nameKhz;
    private String nameSeen = "";
    private long nameSince;

    /**
     * Name to remember for a frequency: only after it has been the same for 3 s on that frequency, so a title left
     * over from the previous station while tuning never becomes the name of the new one.
     */
    private String stableName(int khz, String name) {
        long now = SystemClock.uptimeMillis();
        if (khz != nameKhz || !name.equals(nameSeen)) {
            nameKhz = khz;
            nameSeen = name;
            nameSince = now;
            return "";
        }
        return now - nameSince >= 3000 ? name : "";
    }

    /**
     * upstream 0.4.8 (point 18): unreadable RDS names like "〱‶䵋䱅": the radio service read the RDS bytes as UTF-16. The
     * bytes are rebuilt (low byte first, then high: "〱‶䵋䱅" → "106 KMEL") and read as Latin-1. If the result is not
     * readable text the name is left empty: the frequency is shown and no logo is looked up with that name.
     */
    static String rdsName(String name) {
        if (name == null || name.isEmpty()) return "";
        boolean wide = false;
        for (int i = 0; i < name.length(); i++) if (name.charAt(i) >= 0x2000) wide = true;
        if (!wide) return name;
        StringBuilder sb = new StringBuilder(name.length() * 2);
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch < 0x2000 && ch >= 0x20) {   // character already normal in the middle of the name
                sb.append(ch);
                continue;
            }
            int lo = ch & 0xFF, hi = (ch >> 8) & 0xFF;
            if (lo != 0) sb.append((char) lo);
            if (hi != 0) sb.append((char) hi);
        }
        String out = sb.toString().replaceAll("^ +| +$", "");   // only spaces: a control byte stays and makes it unreadable
        if (out.isEmpty()) return "";
        for (int i = 0; i < out.length(); i++) {
            char ch = out.charAt(i);
            boolean ok = ch >= 0x20 && ch <= 0x7E || ch >= 0xC0 && ch <= 0xFF;
            if (!ok) return "";
        }
        return out;
    }

    private List<Station> loadList(String key) {
        List<Station> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                Station st = Station.fromJson(a.getJSONObject(i));
                if (st.band != BAND_DAB && freqLike(st.name)) st.name = "";   // saved by 0.5.1 and older ("FM 100.40")
                st.key = StationLogos.key(st.band, st.sid, st.khz, st.name);
                out.add(st);
            }
        } catch (Exception e) {
            Diag.error("radio.list", e.toString());
        }
        return out;
    }

    private void saveList(String key, List<Station> list) {
        JSONArray a = new JSONArray();
        try {
            for (Station st : list) a.put(st.toJson());
        } catch (Exception e) {
            Diag.error("radio.list.save", e.toString());
        }
        sp.edit().putString(key, a.toString()).apply();
    }

    // ---- old shared folder MG4/radio (upstream 0.6.3, shared with the separate MG4 Radio app) --------------------
    // MG4 Radio is now built into the launcher: favourites and the DAB list live only in the launcher preferences
    // ("radioFavorites", "radioDabList"). What the shared folder holds (written by MG4 Radio or by launcher 0.5.0) is
    // imported once, checked entry by entry, and the folder is no longer written.

    /** File names written by MG4 Radio and launcher 0.5.0. */
    static java.io.File sharedFavFile() {
        return new java.io.File(SharedMg4.radio(), "preferiti.json");
    }

    static java.io.File sharedDabFile() {
        return new java.io.File(SharedMg4.radio(), "dab-elenco.json");
    }

    /**
     * Same station for the launcher and MG4 Radio: DAB by sid (or name if missing), FM/AM by frequency. Fields of the
     * shared file = those of the SWI69 launcher (band, khz, sid, eid, index, pty, type, channel, name, ensemble).
     */
    static String stationId(JSONObject o) {
        int band = o.optInt("band", BAND_FM);
        if (band == BAND_DAB) {
            long sid = o.optLong("sid");
            return sid != 0 ? "dab:" + Long.toHexString(sid) : "dab:" + o.optString("name", "").trim().toLowerCase(java.util.Locale.ROOT);
        }
        return (band == BAND_AM ? "am:" : "fm:") + o.optInt("khz");
    }

    /**
     * The shared folder is on shared storage, where any app with storage access can write: every entry read from it
     * is checked (band, frequency range, ids, text lengths, list size) and the bad ones are dropped.
     */
    private static JSONArray sane(JSONArray a, String what) {
        JSONArray out = new JSONArray();
        int dropped = 0;
        for (int i = 0; i < a.length() && out.length() < 300; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && saneStation(o)) out.put(o);
            else dropped++;
        }
        dropped += Math.max(0, a.length() - 300 - dropped);
        if (dropped > 0) Diag.put("radio.shared.rejected", what + ": " + dropped + " entries ignored (not a valid station)");
        return out;
    }

    private static boolean saneStation(JSONObject o) {
        int band = o.optInt("band", BAND_FM), khz = o.optInt("khz", 0);
        long sid = o.optLong("sid", 0);
        if (o.optString("name", "").length() > 64 || o.optString("ensemble", "").length() > 64) return false;
        if (sid < 0 || sid > 0xFFFFFFFFL) return false;
        switch (band) {
            case BAND_FM: return khz >= 64_000 && khz <= 108_000;
            case BAND_AM: return khz >= 100 && khz <= 30_000;
            case BAND_DAB: return khz == 0 || khz >= 170_000 && khz <= 1_500_000;
            default: return false;
        }
    }

    private static List<Station> stations(JSONArray a) {
        List<Station> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Station st = Station.fromJson(o);
            if (st.band != BAND_DAB && freqLike(st.name)) st.name = "";
            st.key = StationLogos.key(st.band, st.sid, st.khz, st.name);
            out.add(st);
        }
        return out;
    }

    /**
     * At startup (bg thread), once: favourites and DAB list found in the old shared folder are merged into the launcher
     * lists (same station = same id, the launcher entry wins). Every entry is validated ({@link #sane}). Retried at the
     * next start only if the folder exists but cannot be read. Log radio.shared.import.
     */
    void importSharedListsOnce() {
        if (sp.getBoolean("sharedRadioImportDone", false)) return;
        java.io.File ff = sharedFavFile(), fd = sharedDabFile();
        if (!ff.isFile() && !fd.isFile()) {
            sp.edit().putBoolean("sharedRadioImportDone", true).apply();
            Diag.put("radio.shared.import", "nothing to import (no shared MG4/radio lists)");
            return;
        }
        SharedMg4.grantStorage(ctx);
        if (!ff.canRead() && !fd.canRead()) {
            Diag.put("radio.shared.import", "shared lists present but not readable: retried at the next start");
            return;
        }
        int nf = favorites.size(), nd = dabList.size();
        List<Station> fav = merge(favorites, stations(sane(SharedMg4.readStations(ff), "favourites")));
        List<Station> dab = merge(dabList, stations(sane(SharedMg4.readStations(fd), "DAB list")));
        java.util.Collections.sort(dab, (x, y) -> x.name.compareToIgnoreCase(y.name));
        if (fav.size() > nf) saveFavorites(fav);
        if (dab.size() > nd) {
            dabList = dab;
            saveList("radioDabList", dab);
        }
        sp.edit().putBoolean("sharedRadioImportDone", true).apply();
        Diag.put("radio.shared.import", "favourites " + nf + " → " + favorites.size() + " · DAB list " + nd + " → " + dabList.size()
                + " (from " + SharedMg4.radio().getPath() + ", no longer written)");
    }

    /** Launcher list plus the imported stations it does not have yet (same id as the shared files). */
    private static List<Station> merge(List<Station> mine, List<Station> imported) {
        List<Station> out = new ArrayList<>(mine);
        java.util.Set<String> have = new java.util.HashSet<>();
        try {
            for (Station st : mine) have.add(stationId(st.toJson()));
            for (Station st : imported) if (have.add(stationId(st.toJson())) && out.size() < 300) out.add(st);
        } catch (Exception e) {
            Diag.error("radio.shared.import", e.getClass().getSimpleName());
        }
        return out;
    }

    /** Merges FM stations into the list (same frequency = same station); replace = result of a full search. */
    private void mergeFm(List<Station> found, boolean replace) {
        java.util.Map<Integer, Station> byKhz = new java.util.TreeMap<>();
        if (!replace) for (Station st : fmList) byKhz.put(st.khz, st);
        for (Station st : found) {
            if (st.khz <= 0 || st.band == BAND_DAB) continue;
            Station old = byKhz.get(st.khz);
            if (old != null && st.name.isEmpty()) st.name = old.name;
            if (replace && old == null) {
                for (Station prev : fmList) if (prev.khz == st.khz && st.name.isEmpty()) st.name = prev.name;
            }
            if (st.name.isEmpty()) st.name = fmUserName(st.khz);
            st.band = BAND_FM;
            st.key = StationLogos.key(BAND_FM, 0, st.khz, st.name);
            byKhz.put(st.khz, st);
        }
        List<Station> out = new ArrayList<>(byKhz.values());
        fmList = out;
        saveList("radioFmList", out);
        Diag.put("radio.fm.list", out.size() + " stations");
    }

    /** Every FM station listened to with its RDS name enters the list (even without a search). */
    private void rememberFm(int khz, String name) {
        for (Station st : fmList) {
            if (st.khz == khz) {
                if (st.name.isEmpty() && !name.isEmpty()) {
                    st.name = name;
                    st.key = StationLogos.key(BAND_FM, 0, khz, name);
                    saveList("radioFmList", fmList);
                }
                return;
            }
        }
        if (name.isEmpty()) return;
        Station st = new Station();
        st.band = BAND_FM;
        st.khz = khz;
        st.name = name;
        List<Station> one = new ArrayList<>();
        one.add(st);
        mergeFm(one, false);
    }

    /**
     * 0.4.4 (EH32: SWI69, SWI131, SWI132): the R45 radio service never sends the DAB list to external clients
     * (DabTunerCallback.onDabStationListInfoChanged only saves it in its RadioStorage, without
     * notifyDabStationListInfoChanged) and the pre-scanned FM list stays in the Radio app's private database. So
     * the launcher builds the list by itself: every tuned DAB station (notifyDabMainInfoChanged) enters
     * the list and is remembered, as already happens for FM (stations with an RDS name + search results).
     */
    private void rememberDab(Station d) {
        if (d == null || d.name.trim().isEmpty() || d.sid == 0) return;
        List<Station> cur = dabList;
        String identity = d.identityKey();
        for (Station st : cur) if (identity.equals(st.identityKey())) return;
        List<Station> out = new ArrayList<>(cur);
        out.add(d);
        java.util.Collections.sort(out, (x, y) -> x.name.compareToIgnoreCase(y.name));
        if (out.size() > 300) return;
        dabList = out;
        saveList("radioDabList", out);
        if (!sp.contains("radioDabSource")) sp.edit().putString("radioDabSource", "DAB stations listened to").apply();
        radioListWhy = "new DAB station listened to";
    }

    private volatile String radioListWhy = "startup", radioListLog = "";
    /** upstream 0.6.5: reason of the last re-read (radioListWhy may change meanwhile). */
    private volatile String refreshWhy = "";

    /**
     * 0.4.3 (point 6): re-reads the station list (return to the launcher, e.g. from the Radio app). On the SWI69 R45
     * the radio service gives the full DAB list (queryDabStationList → callback) and the FM list only with the
     * search-finished callback (even when the Radio app runs the search): the pre-scanned FM list stays inside the Radio app.
     */
    public void refreshRadioLists(String why) {
        radioListWhy = why;   // upstream 0.6.5: only a re-read of what is already there (see radioRefresh)
        refreshWhy = why;
        Handler h = bg;
        if (h == null) return;
        h.removeCallbacks(radioRefresh);
        h.postDelayed(radioRefresh, 500);
    }

    /**
     * upstream 0.6.5: back in the home the service is NO longer asked to rebuild the DAB list (RAD_DAB_QUERY_LIST): with
     * the radio on air the tuner went through the other stations of the ensemble and the station changed at every Home
     * press. What the launcher already has is used: service events and the current station (code 16). Plus the
     * "Home without station change" check.
     */
    private final Runnable radioRefresh = () -> {
        radioListLog = "";
        if (running) poll();
        homeReturnCheck(this.refreshWhy);
    };

    // ---- upstream 0.6.5: "Home without station change" check (only reads already done, no extra calls) ---------------

    private String homeStationBefore = "";
    private int homeReturns, homeChanges;
    private String homeChangeLast = "";

    private static String stationId(State st) {
        if (st == null || st.source != SRC_RADIO) return "";
        return st.radioBand + ":" + (st.stationKey.isEmpty() ? st.radioFreq + " " + st.title : st.stationKey);
    }

    /** Back in the home: station before, then the same after 3 s (the change used to arrive at ~1.5 s). */
    private void homeReturnCheck(String why) {
        Handler h = bg;
        String before = stationId(last);
        if (h == null || before.isEmpty() || !"back in the launcher".equals(why)) return;
        homeStationBefore = before;
        h.postDelayed(() -> {
            String after = stationId(last);
            if (after.isEmpty() || homeStationBefore.isEmpty()) return;
            homeReturns++;
            if (!after.equals(homeStationBefore)) {
                homeChanges++;
                homeChangeLast = homeStationBefore + " → " + after;
            }
            Diag.put("radio.homeReturn", homeReturns + " returns with the radio on air · station changed " + homeChanges
                    + (homeChanges > 0 ? " (last: " + homeChangeLast + ")" : ""));
        }, 3000);
    }

    // ---- upstream 0.6.7: tap on the list and search -----------------------------------------------------------------

    /** upstream 0.6.7: the search lasts at most 60 s (before: 120 s); without an answer from the service in 10 s it did not start. */
    static final long SCAN_TIMEOUT_MS = 60_000, SCAN_START_MS = 10_000, TAP_CHECK_MS = 2000;
    private volatile long tuneAt, scanRequestedAt;
    private volatile boolean scanStartedSeen;
    private volatile int scanBand = -1, scanFailures, tapSeq;
    private volatile String tapLast = "";
    private volatile long dabEventsAtScan;

    /**
     * upstream 0.6.7: tap on a row of the station list. Exactly that station is tuned (same FM frequency, same DAB
     * service); 2 s later the station on air is read again: if it is not that one, it retries ONCE with the same
     * direct tune (RAD_TUNE / RAD_DAB_TUNE) and then leaves it. Log radio.tap.
     */
    public void tuneFromList(Station st, int row, int rows) {
        final int seq = ++tapSeq;
        final String asked = st.band == BAND_DAB ? "DAB " + st.label() + " (service " + st.sid + ")"
                : String.format(java.util.Locale.ROOT, "FM %s %.2f MHz (%d)", st.label(), st.khz / 1000f, st.khz);
        tapLast = asked + " · row " + (row + 1) + " of " + rows;
        Diag.put("radio.tap", "tapped " + tapLast + " · tune sent");
        final long generation = requestTune(st);
        if (generation < 0) return;
        Handler h = bg;
        if (h != null) h.postDelayed(() -> tapCheck(st, seq, generation, false), TAP_CHECK_MS);
    }

    /** Station on air read from the service (FM: frequency; DAB: service) and equal/different from the tapped one. */
    private void tapCheck(Station st, int seq, long generation, boolean retried) {
        if (seq != tapSeq || !playbackIntent.isCurrent(generation)) return;   // another intent/tap meanwhile: the last one wins
        String now;
        boolean same;
        if (st.band == BAND_DAB) {
            Station d = dabCurrent;
            Station target = st.forTune(dabList);
            if (target == null) return;
            same = d != null && d.identityKey().equals(target.identityKey());
            now = d == null ? "no DAB station" : "DAB " + d.name + " (service " + d.sid + ")";
        } else {
            Station cur = null;
            IBinder b = radio.binder();
            try {
                if (b != null) cur = Rpc.call(b, RAD, RAD_CURRENT, Rpc.NONE, p -> Rpc.readNullable(p, MediaClient::readRadioStation));
            } catch (Exception e) {
                Diag.putQuiet("radio.tap.read", e.getClass().getSimpleName());
            }
            if (cur != null) fmCurrent = cur;
            Station f = fmCurrent;
            same = f != null && f.identityKey().equals(st.identityKey());
            now = f == null ? "not read" : String.format(java.util.Locale.ROOT, "FM %.2f MHz (%d)", f.khz / 1000f, f.khz);
        }
        // The tuner read can block while the driver selects another source.
        if (seq != tapSeq || !playbackIntent.isCurrent(generation)) return;
        String line = "tapped " + tapLast + " · on air after 2 s: " + now + " · same " + (same ? "yes" : "no") + " · retried "
                + (retried ? "yes" : "no");
        if (!same && !retried) {
            Diag.put("radio.tap", line + " → retrying once with the direct tune");
            queueTune(st, generation);
            Handler h = bg;
            if (h != null) h.postDelayed(() -> tapCheck(st, seq, generation, true), TAP_CHECK_MS);
            return;
        }
        Diag.put("radio.tap", line);
        post(this::poll);
    }

    /** FM: full station search (Radio app scan). DAB: refreshes the list from the service. */
    public void searchStations() {
        searchStations(last.radioBand);
    }

    /** Search on the given band (built-in radio screen: the band shown there, also when the home shows another source). */
    public void searchStations(int band) {
        final long generation = playbackIntent.change();
        markRadioByUser();
        // upstream 0.6.7: it is a user tap: the search is always sent to the service, even with the radio on air (the
        // 0.6.5 rule is for automatic requests). The "search in progress" label lasts at most 60 s.
        scanBand = band;
        scanRequestedAt = SystemClock.uptimeMillis();
        scanUntil = scanRequestedAt + SCAN_TIMEOUT_MS;
        scanStartedSeen = false;
        dabEventsAtScan = dabEventAt;
        scanning = true;
        post(() -> radioRetry("search", 0, generation, () -> {
            try {
                IBinder b = radio.binder();
                if (b == null) throw new RemoteException("radio service not connected");
                radioListWhy = "user: search / refresh list";   // upstream 0.6.5: the only path that asks for the list with the radio on air
                lastAsk = "user";
                // the line before the call: the service answer (onScanStarted) may arrive already during the call
                if (band == BAND_DAB) {
                    Diag.put("radio.search", "DAB request (user) · sent to the service (code 46)");
                    Rpc.call(b, RAD, RAD_DAB_QUERY_LIST, Rpc.NONE);
                } else {
                    Diag.put("radio.search", "FM request (user) · sent to the service (code 8)");
                    Rpc.call(b, RAD, RAD_SCAN, Rpc.NONE);
                }
            } catch (Exception e) {
                if (!retryable(e)) scanEnd(0, "not sent: " + e.getClass().getSimpleName(), true);
                throw e;
            }
        }));
    }

    /**
     * upstream 0.6.7: search deadlines, at every round. FM without an answer from the service (onScanStarted) in 10 s:
     * it did not start (on the R45 scan() does nothing if the tuner is already searching or has no audio focus). No
     * result in 60 s: expired. DAB: the R45 does not send the list to external clients; it closes at 30 s, successful if
     * meanwhile the DAB tuner showed signs of life (stations tuned and remembered).
     */
    private void scanTimeouts() {
        if (!scanning) return;
        long now = SystemClock.uptimeMillis();
        if (scanBand == BAND_DAB) {
            if (now - scanRequestedAt > 30_000) {
                boolean alive = dabEventAt > dabEventsAtScan;
                scanEnd(alive ? 1 : 0, alive ? "finished: list not sent by the service (R45), " + dabList.size()
                        + " DAB stations known (tuned and remembered)" : "expired: no answer from the DAB tuner in 30 s", !alive);
            }
        } else if (!scanStartedSeen && now - scanRequestedAt > SCAN_START_MS && scanRequestedAt > 0) {
            scanEnd(0, "did not start: no answer from the service in 10 s (search already running or radio without audio focus)", true);
        } else if (now > scanUntil) {
            scanEnd(0, "expired: no result in 60 s", true);
        }
    }

    /** upstream 0.6.7: end of the search (1 = finished, 0 = failed, -1 = interrupted by a tune: does not count). */
    private void scanEnd(int result, String why, boolean warn) {
        scanning = false;
        scanUntil = 0;
        List<Station> list = scanBand == BAND_DAB ? dabList : fmList;
        String src = scanBand == BAND_DAB ? sp.getString("radioDabSource", "DAB stations listened to") : sp.getString("radioFmSource", "stations listened to");
        String line = why + " · list re-read: " + list.size() + " stations (source " + src + ")";
        if (warn) scanFailures++;
        Diag.put("radio.search", line + (warn ? " · \"Search failed\" notice" : ""));
        radioListLog = "";   // the radio.list line is rewritten at the next round
        post(this::poll);
    }

    // ---- names given by the user to FM stations that send no RDS name (e.g. Antena 3 on some transmitters) --------

    private org.json.JSONObject fmNames;

    private synchronized org.json.JSONObject fmNames() {
        if (fmNames == null) {
            try {
                fmNames = new org.json.JSONObject(sp.getString("radioFmNames", "{}"));
            } catch (Exception e) {
                fmNames = new org.json.JSONObject();
            }
        }
        return fmNames;
    }

    /** Name the user gave to this FM frequency ("" if none). */
    public String fmUserName(int khz) {
        return fmNames().optString(String.valueOf(khz), "");
    }

    /**
     * Gives a name to an FM frequency without RDS (empty = remove it): the logo is looked up with that name. The lists
     * and favourites of that frequency are updated in the background thread.
     */
    public void setFmUserName(int khz, String name) {
        String n = name == null ? "" : name.replaceAll("\\s+", " ").trim();
        if (n.length() > 40) n = n.substring(0, 40);
        final String fn = freqLike(n) ? "" : n;
        synchronized (this) {
            org.json.JSONObject o = fmNames();
            try {
                if (fn.isEmpty()) o.remove(String.valueOf(khz));
                else o.put(String.valueOf(khz), fn);
            } catch (Exception ignored) {
            }
            sp.edit().putString("radioFmNames", o.toString()).apply();
        }
        Diag.put("radio.fm.userName", (khz / 1000f) + " MHz → " + (fn.isEmpty() ? "removed" : fn));
        post(() -> {
            for (Station st : fmList) {
                if (st.band == BAND_DAB || st.khz != khz) continue;
                st.name = fn;
                st.key = StationLogos.key(BAND_FM, 0, khz, fn);
                st.logo = null;
            }
            saveList("radioFmList", fmList);
            List<Station> fav = new ArrayList<>(favorites);
            for (Station st : fav) {
                if (st.band == BAND_DAB || st.khz != khz) continue;
                st.name = fn;
                st.key = StationLogos.key(BAND_FM, 0, khz, fn);
                st.logo = null;
            }
            saveFavorites(fav);
            poll();
        });
    }

    /** Adds or removes a list station from the favorites. @return true if it is now among the favorites */
    public boolean toggleFavorite(Station st) {
        List<Station> list = new ArrayList<>(favorites);
        if (st.removeFrom(list)) {
            saveFavorites(list);
            post(this::poll);
            return false;
        }
        Station c = new Station();
        c.band = st.band;
        c.khz = st.khz;
        c.sid = st.sid;
        c.eid = st.eid;
        c.index = st.index;
        c.pty = st.pty;
        c.type = st.type;
        c.channel = st.channel;
        c.name = st.name;
        c.ensemble = st.ensemble;
        c.key = st.key;
        c.logo = st.logo;
        list.add(c);
        saveFavorites(list);
        post(this::poll);
        return true;
    }

    /** true if the list station is already among the favorites. */
    public boolean isFavorite(Station st) {
        for (Station f : favorites) {
            if (f.identityKey().equals(st.identityKey())) return true;
        }
        return false;
    }

    // ---- launcher radio favorites ----------------------------------------------------------

    private void loadFavorites() {
        List<Station> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString("radioFavorites", "[]"));
            for (int i = 0; i < a.length(); i++) {
                Station st = Station.fromJson(a.getJSONObject(i));
                if (st.band != BAND_DAB && freqLike(st.name)) st.name = "";   // saved by 0.5.1 and older ("FM 100.40")
                st.key = StationLogos.key(st.band, st.sid, st.khz, st.name);
                out.add(st);
            }
        } catch (Exception e) {
            Diag.error("radio.favourites", e.toString());
        }
        favorites = out;
    }

    private void saveFavorites(List<Station> list) {
        JSONArray a = new JSONArray();
        try {
            for (Station st : list) a.put(st.toJson());
        } catch (Exception e) {
            Diag.error("radio.favourites.save", e.toString());
        }
        sp.edit().putString("radioFavorites", a.toString()).apply();
        favorites = list;
        Diag.put("radio.favourites", list.size() + " stations");
    }

    /**
     * Adds the station on air to the favorites, or removes it if already there.
     * @return true if it is now among the favorites, false if it was removed, null if there is no valid station
     */
    public Boolean toggleCurrentFavorite() {
        State s = last;
        if (s.source != SRC_RADIO || s.radioStation == null) return null;
        return toggleFavorite(s.radioStation);
    }

    public void removeFavorite(Station st) {
        List<Station> list = new ArrayList<>(favorites);
        if (!st.removeFrom(list)) return;
        saveFavorites(list);
        post(this::poll);
    }

    private void refreshLogosSoon() {
        post(this::poll);
    }

    // ---- play / pause / skip -------------------------------------------------------------------

    private static boolean supportsSeek(PlaybackState ps) {
        return ps != null && (ps.getActions() & PlaybackState.ACTION_SEEK_TO) != 0;
    }

    /** Dispatch once on release, only to the same track and session that accepted the gesture. */
    public void seekTo(State track, long ms) {
        if (track == null || !track.canSeek()) return;
        final long generation = playbackIntent.change();
        post(() -> {
            if (!playbackIntent.isCurrent(generation)) return;
            if (!track.sameTrack(last)) return;
            MediaController c = track.seekSession;
            if (c != browserFor(track.source).controller && c != allgoWatch.controller) return;
            try {
                if (!supportsSeek(c.getPlaybackState())) return;
                c.getTransportControls().seekTo(Math.max(0, Math.min(ms, track.durationMs)));
                bg.postDelayed(this::poll, 250);
            } catch (RuntimeException e) {
                Diag.error("media.seek", e.getClass().getSimpleName());
            }
        });
    }

    public void playPause() {
        final long generation = playbackIntent.change();
        if (last.source == SRC_RADIO) markRadioByUser();
        post(() -> {
            if (!playbackIntent.isCurrent(generation)) return;
            State s = last;
            try {
                if (s.source == SRC_CARPLAY || s.source == SRC_AAUTO) {
                    remotePlay(!remote.isPlaying());
                } else if (s.source == SRC_APP) {
                    if (s.playing) appControls().pause();
                    else appControls().play();
                } else {
                    Browser b = browserFor(s.source);
                    MediaController.TransportControls tc = b == null ? null : b.controls();
                    if (s.source == SRC_RADIO && !s.playing) {
                        // 0.4.2 (point 11b): Play on the radio = same real start as the source (not just play)
                        startRadio("Play button", generation);
                    } else if (s.source == SRC_BT && !s.playing) {
                        // Bluetooth resume like the original home: audio focus and A2DP are handled by the Media app
                        startBt("Play button", generation);
                        btCommandResult("play", true);
                    } else if (tc != null) {
                        if (s.playing) tc.pause();
                        else tc.play();
                        if (s.source == SRC_BT) btCommandResult(s.playing ? "pause" : "play", !s.playing);
                    } else if (s.source == SRC_BT) {
                        Diag.put("media.bt.commands", (s.playing ? "pause" : "play") + ": Bluetooth session not connected");
                    }
                }
            } catch (Exception e) {
                Diag.error("media.play", e.toString());
            }
            poll();
        });
    }

    public void skip(boolean forward) {
        if (last.source == SRC_RADIO) markRadioByUser();
        post(() -> {
            State s = last;
            try {
                if (s.source == SRC_APP) {
                    if (forward) appControls().skipToNext();
                    else appControls().skipToPrevious();
                } else if (s.source == SRC_CARPLAY || s.source == SRC_AAUTO) {
                    // CarPlay / Android Auto: always the RemoteUI service keys, like the original home
                    if (!remoteKey(forward ? "forward" : "back", forward ? 7 : 8, forward ? 11 : 12)) {
                        MediaController.TransportControls tc = remote.controls();
                        if (tc != null) {
                            if (forward) tc.skipToNext();
                            else tc.skipToPrevious();
                            Diag.put("carplay.button", (forward ? "forward" : "back") + " · RemoteUI not connected: MediaController");
                        }
                    }
                } else {
                    Browser b = browserFor(s.source);
                    MediaController.TransportControls tc = b == null ? null : b.controls();
                    if (tc != null) {
                        String before = s.title;
                        if (forward) tc.skipToNext();
                        else tc.skipToPrevious();
                        if (s.source == SRC_BT) {
                            String what = forward ? "forward" : "back";
                            bg.postDelayed(() -> Diag.put("media.bt.commands", what + ": sent · "
                                    + (last.title.equals(before) ? "title unchanged after 2 s (the phone may not send the data)" : "succeeded")), 2000);
                        }
                    } else if (s.source == SRC_BT) {
                        Diag.put("media.bt.commands", (forward ? "forward" : "back") + ": Bluetooth session not connected");
                    }
                }
            } catch (Exception e) {
                Diag.error("media.skip", e.toString());
            }
            poll();
        });
    }

    /**
     * Play or pause for CarPlay / Android Auto. Like the original home (CPAAModel.mediaControlCPAA) the RemoteUI
     * service key is always sent: 20 pressed / 21 released, a single key that toggles. So it is pressed only if
     * the current session state differs from the desired one (otherwise choosing the CarPlay source the music
     * would pause). Android's MediaController is used only if the RemoteUI service is not connected: many
     * wireless adapters (e.g. AutoKit) ignore it.
     */
    private void remotePlay(boolean play) throws RemoteException {
        boolean playingNow = remote.isPlaying();
        if (playingNow == play) {
            Diag.put("carplay.button", (play ? "play" : "pause") + " · already " + remote.stateName() + ": no key");
            return;
        }
        if (remoteKey(play ? "play" : "pause", 20, 21)) return;
        MediaController.TransportControls tc = remote.controls();
        if (tc != null) {
            if (play) tc.play();
            else tc.pause();
            Diag.put("carplay.button", (play ? "play" : "pause") + " · RemoteUI not connected: MediaController");
        } else {
            Diag.put("carplay.button", (play ? "play" : "pause") + " · neither RemoteUI nor session connected");
        }
    }

    /** RemoteUI service media key (sendMediaPlayControlKey, transaction 18): pressed then released. */
    private boolean remoteKey(String what, int down, int up) {
        IBinder r = rui.binder();
        if (r == null) return false;
        try {
            Integer a = Rpc.call(r, RUI, RUI_MEDIA_KEY, p -> p.writeInt(down), Parcel::readInt);
            Integer b = Rpc.call(r, RUI, RUI_MEDIA_KEY, p -> p.writeInt(up), Parcel::readInt);
            Diag.put("carplay.button", what + " · sendMediaPlayControlKey " + down + "/" + up + " → " + a + "/" + b);
            return true;
        } catch (Exception e) {
            Diag.error("carplay.button", what + ": " + e);
            return false;
        }
    }

    /** AllGo screen of CarPlay or Android Auto (the same one opened full screen). */
    public static ComponentName projectionComponent(int deviceType) {
        return deviceType == DEV_AAUTO ? new ComponentName("com.allgo.app.androidauto", "com.allgo.app.androidauto.ProjectionActivity")
                : new ComponentName("com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayActivity");
    }

    /** Opens CarPlay or Android Auto full screen. */
    public boolean openProjection() {
        AaConnect.userOpened();   // phase 4: opened by the user: no automatic panel on connection
        // phase 4: if AA/CarPlay is in the right panel (virtual display) it is released first, so it really opens full
        // screen and does not stay attached to the panel's display
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
            com.mg4.launcher.ui.NavWindow.releaseActive("AA/CarPlay opened full screen");
        int type = last.deviceType;
        Intent i = new Intent(Intent.ACTION_MAIN);
        if (type == DEV_AAUTO) {
            i.setComponent(new ComponentName("com.allgo.app.androidauto", "com.allgo.app.androidauto.ProjectionActivity"));
        } else {
            i.setComponent(new ComponentName("com.allgo.carplay.service", "com.allgo.carplay.service.CarPlayActivity"));
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            Diag.error("carplay.open", e.toString());
            return false;
        }
    }

    /** Opens the CarPlay/AA navigation app (launchApp 2, device type). */
    public void openRemoteNavigation() {
        int type = last.deviceType;
        post(() -> {
            try {
                Rpc.call(rui.binder(), RUI, RUI_LAUNCH_APP, p -> {
                    p.writeInt(2);
                    p.writeInt(type);
                }, Parcel::readInt);
            } catch (Exception e) {
                Diag.error("carplay.navigation", e.toString());
            }
        });
    }

    // ------------------------------------------------------------------------------------------
    // CarPlay / Android Auto: navigation directions from the remote session
    // ------------------------------------------------------------------------------------------

    private MediaController.Callback remoteCallback(MediaController owner) {
        return new MediaController.Callback() {
            @Override public void onSessionEvent(String event, Bundle extras) {
                if (owner == remote.controller) readDirections(extras, false);
            }

            @Override public void onExtrasChanged(Bundle extras) {
                if (owner == remote.controller) readDirections(extras, false);
            }

            @Override public void onPlaybackStateChanged(PlaybackState state) {
                if (owner == remote.controller) post(MediaClient.this::poll);
            }

            @Override public void onMetadataChanged(MediaMetadata metadata) {
                if (owner == remote.controller) post(MediaClient.this::poll);
            }

        };
    }
}
