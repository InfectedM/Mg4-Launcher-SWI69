package com.mg4.launcher.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.LampEvents;
import com.mg4.launcher.svc.TurnSignal;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Turn-signal camera inside the car panel (upstream 0.5.3 / 0.6.4, originally PR #56 by lukeet332).
 * <p>
 * While the lever is left or right, the whole panel content (clock, range, battery, car) fades into the side camera
 * image and comes back when the lever goes off. The camera is opened by a 360 app that already owns it: the launcher
 * lends it the surface of a {@link TextureView} as large as the panel and the app draws the requested side on it.
 * Two sources: the "preview tile" bridge of MG4 360 ({@code com.drivehub.kamera}, signature permission
 * {@code com.drivehub.kamera.permission.PREVIEW_TILE}, so it only works between platform-signed apps) and the
 * preview of MG4 Vista ({@code com.mg4.cam360}). With both installed the source is chosen in the settings
 * (automatic = MG4 Vista, unless it said "unavailable" in this power-on).
 * <p>
 * The clients are written only from the documented contracts (bridge: bind, getApiVersion first, then
 * attach/detach and frameAgeMs/isReady; Vista: VERSION/SHOW/HIDE/STATE). The fade starts only on the first
 * <b>new</b> frame, so a frozen frame of the previous turn or a black hole is never shown. If the service is busy,
 * frames stop or the camera is unavailable, the panel goes back to normal and the next signal retries.
 * <p>
 * At most one panel is active: {@link #releaseActive} closes it before reverse, the 360 button and the settings, so
 * the camera never stays on under another screen. Off by default ({@link Prefs#indicatorCam()}).
 * <p>
 * Names, transactions, parcels, status codes and camera indexes are interoperability data; no code of the 360 apps
 * was copied.
 */
public final class IndicatorCam extends FrameLayout implements TextureView.SurfaceTextureListener {

    // ---- MG4 360 preview-tile bridge (docs/PREVIEW_TILE_API.md) ----------------------------------------------
    private static final String BRIDGE_PACKAGE = "com.drivehub.kamera";
    private static final String BRIDGE_SERVICE = "com.drivehub.kamera.camera.PreviewTileService";
    private static final String BRIDGE_ACTION = "com.drivehub.kamera.action.BIND_PREVIEW_TILE";
    /** Interface descriptor: first word of every parcel. */
    private static final String DESCRIPTOR = "com.drivehub.kamera.camera.PreviewTileService";

    private static final int API_VERSION = 1;
    private static final int TX_ATTACH = 1, TX_DETACH = 2, TX_FRAME_AGE_MS = 3, TX_IS_READY = 4, TX_API_VERSION = 5;
    /** Side cameras: 16 = left (driver side), 14 = right (passenger side). */
    private static final int CAM_LEFT = 16, CAM_RIGHT = 14;

    private static final int STATUS_OK = 0;
    private static final int STATUS_INVALID_ARGUMENT = -1;
    private static final int STATUS_BUSY = -2;
    private static final int STATUS_BLOCKED = -3;
    private static final int STATUS_CAMERA_UNAVAILABLE = -4;
    private static final int STATUS_NOT_OWNER = -5;
    private static final int STATUS_PERMISSION_DENIED = -6;
    private static final int STATUS_INTERNAL_ERROR = -7;
    /** Ours only: bind failed, service missing or too old. */
    private static final int STATUS_BIND_FAILED = -100;
    /** Ours only: MG4 Vista said "unavailable" (result 2 or state 4): not retried in this power-on. */
    private static final int STATUS_VISTA_UNAVAILABLE = -101;

    // ---- MG4 Vista preview (com.mg4.cam360, docs/ANTEPRIMA_API.md version 1): every reply is readException, then values
    private static final String VISTA_PACKAGE = "com.mg4.cam360";
    private static final String VISTA_SERVICE = "com.mg4.cam360.Anteprima";
    private static final String VISTA_DESCRIPTOR = "com.mg4.vista.anteprima";
    private static final int VISTA_API = 1;
    private static final int VX_VERSION = 1, VX_SHOW = 2, VX_HIDE = 3, VX_STATE = 4;
    /** SHOW results. */
    private static final int VE_OK = 0, VE_BUSY = 1, VE_UNAVAILABLE = 2, VE_BAD_SIDE = 3, VE_BAD_SURFACE = 4;
    /** STATE values. */
    private static final int VS_READY = 2, VS_BUSY = 3, VS_UNAVAILABLE = 4, VS_ERROR = 5;
    /** SHOW sides. */
    private static final int VISTA_LEFT = 1, VISTA_RIGHT = 2;
    /** Power-on (boot id) in which MG4 Vista said "unavailable" or did not answer: there the other app is used. */
    private static volatile String vistaOffBoot;

    // ---- frame format of the bridge: 720x240 RGBA, not rotated, not mirrored ---------------------------------
    private static final int FRAME_W = 720, FRAME_H = 240;
    private static final float ROTATION_LEFT = 0f, ROTATION_RIGHT = 0f;
    /** true = fill the panel cropping the center, false = whole frame with bands. */
    private static final boolean COVER = true;

    // ---- timings ------------------------------------------------------------------------------------------------
    private static final long POLL_MS = 100;
    private static final long WATCH_MS = 500;
    private static final long FADE_IN_MS = 200;
    /** Short wait before going back to the panel: a blink is short and must not make the panel flicker. */
    private static final long HIDE_DELAY_MS = 400, MIN_ON_MS = 700;
    /** Retry while the lever stays on (service busy): growing wait. */
    private static final long RETRY_MS = 900;
    /** Error or giving up: the next attempt only with a new lever edge. */
    private static final long QUIET_ATTACH_MS = 15000;
    /** Service missing/old: do not insist at every loop. */
    private static final long BIND_QUIET_MS = 10000;
    private static final long RECONNECT_MS = 1500;
    /** Voluntary close (360 button): do not reopen right away. */
    private static final long ABORT_QUIET_MS = 30000;
    /** Active panel (at most one): the other cameras close it before opening. */
    private static java.lang.ref.WeakReference<IndicatorCam> current;
    private static boolean wasReverse;
    private static String lastPreview = "";

    private final Context app;
    private TextureView tv;
    /** All the panel content: it fades as a whole, not only the car. */
    private final View content;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Link link = new Link();

    private boolean started;
    /** Only the UI mutates a request. The worker checks its identity before queued calls. */
    private volatile IndicatorPreview session;

    /** Lever read in the last loop: used to detect the edge. */
    private int signal = TurnSignal.OFF;
    /** Side the panel should show now (0 = none). */
    private int neededSide;
    private long onSince;
    private int retryCount;
    private long nextAttachAt, quietUntil, lastEventAt;
    /** Same instance for add and remove: LampEvents keeps several listeners (car figure and camera). */
    private final LampEvents.Listener lampListener = this::onLampEvent;
    /** Detach in progress: the surface is released only after it. */
    private boolean detachPending;
    /** Frames drawn according to the last MG4 Vista STATE for this request. */
    private long vistaFrames = -1;

    private Surface surface;
    private int surfaceW, surfaceH;

    public IndicatorCam(Context c, View contentView) {
        super(c);
        app = c.getApplicationContext();
        content = contentView;
        tv = newPreviewView();
        addView(tv, new LayoutParams(-1, -1));
        setFocusable(false);
        setOnClickListener(v -> {
            // the camera covers the panel controls (charging): the touch must not reach them
        });
        setOnLongClickListener(v -> content.performLongClick());   // long press = settings, as before
        // with the normal panel touches go to the content; only while the camera is visible the veil takes them
        touchable(false);
        current = new java.lang.ref.WeakReference<>(this);
    }

    /**
     * Wraps the car panel with the indicator camera when the option is on and a 360 app with the preview is
     * installed; otherwise returns the panel unchanged (no extra view).
     */
    public static View wrap(Context c, View panel, Prefs prefs, int cornerRadius) {
        if (!prefs.indicatorCam() || !bridgeInstalled(c)) {
            Diag.put("indicator.camera", !prefs.indicatorCam() ? "off in the settings" : "no 360 app · off");
            return panel;
        }
        FrameLayout wrap = new FrameLayout(c);
        wrap.addView(panel, new LayoutParams(-1, -1));
        wrap.addView(new IndicatorCam(c, panel), new LayoutParams(-1, -1));
        wrap.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), cornerRadius);
            }
        });
        wrap.setClipToOutline(true);
        return wrap;
    }

    /** Gear from the vehicle loop: entering reverse closes the panel camera (the rear camera is another thing). */
    public static void onGear(int gear) {
        boolean rev = IndicatorPreview.reverse(wasReverse, gear);
        if (rev == wasReverse) return;
        wasReverse = rev;
        if (rev) releaseActive("reverse", 0);   // blocked for the entire time in R, regardless of timeout
        else {
            IndicatorCam c = current == null ? null : current.get();
            if (c != null && c.started) {
                c.lastEventAt = 0;
                c.ui.removeCallbacks(c.poll);
                c.ui.post(c.poll);
            }
        }
    }

    /** A 360 app with the preview is installed (MG4 360 bridge or MG4 Vista). */
    public static boolean bridgeInstalled(Context c) {
        return otherInstalled(c) || vistaInstalled(c);
    }

    /** Only the MG4 360 bridge app (com.drivehub.kamera). */
    public static boolean otherInstalled(Context c) {
        return Cam360.installed(c, BRIDGE_PACKAGE);
    }

    public static boolean vistaInstalled(Context c) {
        return Cam360.installed(c, VISTA_PACKAGE);
    }

    /** Name of the 360 app that will be used, as Android shows it (for the setting text). */
    public static String bridgeLabel(Context c) {
        return Cam360.label(c, useVista(c) ? VISTA_PACKAGE : BRIDGE_PACKAGE);
    }

    /** Names for the source choice: [MG4 Vista, other app]. */
    public static String[] sourceLabels(Context c) {
        return new String[]{Cam360.label(c, VISTA_PACKAGE), Cam360.label(c, BRIDGE_PACKAGE)};
    }

    /**
     * Use MG4 Vista? Automatic = MG4 Vista if installed (and it did not say "unavailable" in this power-on),
     * otherwise the other app. Chosen by hand: that one if installed, otherwise the other.
     */
    static boolean useVista(Context c) {
        boolean vista = vistaInstalled(c), other = otherInstalled(c);
        if (!vista) return false;
        if (!other) return true;
        String src = new Prefs(c).indicatorSource();
        if (Prefs.IND_OTHER.equals(src)) return false;
        if (Prefs.IND_VISTA.equals(src)) return true;
        return !vistaOffNow();
    }

    private static boolean vistaOffNow() {
        String b = vistaOffBoot;
        return b != null && b.equals(TurnSignal.bootId());
    }

    /** MG4 Vista must not be used in this power-on (unavailable, bind failed, API missing). */
    private static void vistaOff(String why) {
        vistaOffBoot = TurnSignal.bootId();
        Diag.put("indicator.vista", "not used in this power-on · " + why);
    }

    /** indicator.preview line only when source, version or result changes. */
    private static void preview(String pkg, int api, String what, long ageMs) {
        String key = pkg + "|" + api + "|" + what;
        if (key.equals(lastPreview)) return;
        lastPreview = key;
        Diag.put("indicator.preview", "source " + pkg + " · API " + (api < 0 ? "—" : String.valueOf(api)) + " · " + what
                + " · frame age " + (ageMs < 0 ? "—" : ageMs + " ms"));
    }

    /** Another camera opens (360 button, reverse, settings): closes the panel camera without reopening it soon. */
    public static void releaseActive(String why) {
        releaseActive(why, ABORT_QUIET_MS);
    }

    public static void releaseActive(String why, long quietMs) {
        IndicatorCam c = current == null ? null : current.get();
        if (c != null) c.abort(why, quietMs);
    }

    private void abort(String why, long quietMs) {
        quietUntil = Math.max(quietUntil, SystemClock.elapsedRealtime() + quietMs);
        signal = TurnSignal.OFF;
        if (started) Diag.put("indicator.camera", "closed for " + why);
        releaseIndication();
    }

    // ---- preview views ------------------------------------------------------------------------------------------

    /** New TextureView for every activation: a surface reused after detach is no longer writable. */
    private TextureView newPreviewView() {
        TextureView v = new TextureView(getContext());
        v.setAlpha(0f);
        v.setVisibility(VISIBLE);
        v.setSurfaceTextureListener(this);
        v.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    // ---- life cycle ---------------------------------------------------------------------------------------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        start();
    }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        link.shutdown();
        if (current != null && current.get() == this) current = null;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) start();
        else stop();
    }

    /** Panel visible: bind to the bridge and wait for the lever. */
    private void start() {
        if (started) return;
        started = true;
        if (!new Prefs(app).indicatorCam()) {
            Diag.put("indicator.camera", "off in the settings");
            return;
        }
        if (!bridgeInstalled(app)) {
            Diag.put("indicator.camera", "no 360 app · off");
            return;
        }
        if (link.isDisabled()) {
            Diag.put("indicator.camera", "side preview unavailable · off");
            return;
        }
        Diag.put("indicator.camera", "listening to the lever");
        // back on the home with the lever already on: the first loop must notice it
        signal = TurnSignal.OFF;
        quietUntil = 0;
        link.setWanted(true);
        lastEventAt = 0;
        ui.post(poll);
        LampEvents.add(app, lampListener);
    }

    /** Panel no longer visible: detach, unbind and give everything back to the panel. */
    private void stop() {
        if (!started) return;
        started = false;
        quietUntil = 0;
        lastEventAt = 0;
        LampEvents.remove(lampListener);
        releaseIndication();
        ui.removeCallbacks(poll);
        ui.removeCallbacks(watch);
        ui.removeCallbacks(hide);
        link.setWanted(false);
    }

    /** The lever is our source: events when available, otherwise a polling loop. */
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            if (wasReverse || !cardOnScreen()) {
                // Apps page or panel off screen: no camera that nobody sees
                if (neededSide != 0 || session != null) releaseIndication();
                signal = TurnSignal.OFF;
                lastEventAt = 0;
                ui.postDelayed(this, nextPollMs());
                return;
            }
            link.ensureBound();
            long now = SystemClock.elapsedRealtime();
            if (now < quietUntil) {
                ui.postDelayed(this, nextPollMs());
                return;
            }
            // with the CarLampManager callback events arrive at once; polling is only a fallback and a periodic check
            int lever = (LampEvents.active() && now - lastEventAt < 1500) ? signal : TurnSignal.read();
            Diag.putQuiet("indicator.lever", lever + " · " + (LampEvents.active() ? "CarLampManager events" : TurnSignal.source()));
            if (lever != signal) {
                signal = lever;
                try {
                    onSignal(lever);
                } catch (Throwable t) {
                    Diag.put("indicator.error", "lever: " + t);
                }
            } else if (neededSide != 0 && session == null && now >= nextAttachAt) {
                try {
                    attachNow();   // service bound later, or retry after BUSY/BLOCKED
                } catch (Throwable t) {
                    Diag.put("indicator.error", "attach: " + t);
                }
            }
            ui.postDelayed(this, nextPollMs());
        }
    };

    private long nextPollMs() {
        return LampEvents.active() ? 1000 : POLL_MS;
    }

    /** Event from CarLampManager: the latest wins and does not go through polling. */
    private void onLampEvent(int value) {
        if (!started || wasReverse || !cardOnScreen()) return;
        long now = SystemClock.elapsedRealtime();
        int lever = value < 0 || value > TurnSignal.HAZARD ? TurnSignal.OFF : value;
        lastEventAt = now;
        if (now < quietUntil) return;
        Diag.putQuiet("indicator.lever", "event=" + lever);
        if (lever == signal) return;
        signal = lever;
        try {
            onSignal(lever);
        } catch (Throwable t) {
            Diag.put("indicator.error", "event: " + t);
        }
    }

    private void onSignal(int lever) {
        if (lever == TurnSignal.HAZARD) {
            releaseIndication();
            return;
        }
        if (lever == TurnSignal.OFF) {
            if (session != null && session.shown()) scheduleHide();
            else releaseIndication();   // a late first frame must never open the panel after the signal ended
            return;
        }
        int side = lever == TurnSignal.LEFT ? CAM_LEFT : CAM_RIGHT;
        ui.removeCallbacks(hide);
        if (neededSide == side) return;
        // A change can arrive before attach returns, before the first frame or while showing the image.
        if (neededSide != 0 || session != null) releaseIndication();
        onSince = SystemClock.elapsedRealtime();
        retryCount = 0;
        nextAttachAt = 0;
        neededSide = side;
        Diag.put("indicator.camera", side == CAM_LEFT ? "left" : "right");
        attachNow();
    }

    /** The signal went off: keep the image a moment more (min-on), then back to the panel. */
    private void scheduleHide() {
        if (neededSide == 0) return;
        ui.removeCallbacks(hide);
        long waited = SystemClock.elapsedRealtime() - onSince;
        ui.postDelayed(hide, HIDE_DELAY_MS + Math.max(0, MIN_ON_MS - waited));
    }

    private final Runnable hide = new Runnable() {
        @Override
        public void run() {
            // the lever is still off here (a new onSignal would have removed this runnable)
            if (!started || neededSide == 0) return;
            releaseIndication();
        }
    };

    private void releaseIndication() {
        ui.removeCallbacks(hide);
        neededSide = 0;
        retirePreview(true, null);
    }

    /** Invalidate and hide synchronously. A previous writer must detach before the next attach or surface release. */
    private void retirePreview(boolean discardView, SurfaceTexture destroyed) {
        ui.removeCallbacks(watch);
        final boolean detach = session != null;
        session = null;
        hideCamera();
        final Surface old = surface;
        surface = null;
        surfaceW = surfaceH = 0;
        final TextureView obsolete = discardView ? tv : null;
        if (obsolete != null) {
            obsolete.setSurfaceTextureListener(null);
            tv = null;
        }
        Runnable dispose = () -> {
            if (old != null) old.release();
            if (destroyed != null) destroyed.release();
            if (obsolete != null && obsolete.getParent() == this) removeView(obsolete);
        };
        if (!detach) {
            dispose.run();
            return;
        }
        detachPending = true;
        link.detachAsync(() -> {
            dispose.run();
            detachPending = false;
            if (started && neededSide != 0) attachNow();
        });
    }

    /** Error or busy service: the panel goes back to normal and the next signal retries. */
    private void giveUp(String why) {
        Diag.put("indicator.camera", why + " · normal panel");
        quietUntil = SystemClock.elapsedRealtime() + QUIET_ATTACH_MS;
        releaseIndication();
    }

    /**
     * Temporary error while the lever is still on: back to the panel but keep retrying (no cooldown), so the
     * camera comes back by itself as soon as it is free again.
     */
    private void retryWhileIndicating(String why, long delayMs) {
        int want = signal == TurnSignal.LEFT ? CAM_LEFT : signal == TurnSignal.RIGHT ? CAM_RIGHT : 0;
        Diag.put("indicator.camera", why + " · retrying");
        releaseIndication();
        neededSide = want;
        if (want == 0) return;
        retryCount = Math.min(6, retryCount + 1);
        long wait = Math.max(delayMs, RETRY_MS * Math.min(6, retryCount));
        nextAttachAt = SystemClock.elapsedRealtime() + wait;
    }

    // ---- attach / detach ----------------------------------------------------------------------------------------

    private void attachNow() {
        if (!started || wasReverse || neededSide == 0 || session != null || detachPending || !cardOnScreen()) return;
        long now = SystemClock.elapsedRealtime();
        if (now < quietUntil || now < nextAttachAt) return;
        final int side = neededSide;
        if (!link.ready()) return;   // service/API not ready yet: the next loop takes care of it
        if (link.vista && vistaOffNow()) return;   // MG4 Vista already said "unavailable" in this power-on
        if (tv == null) {
            tv = newPreviewView();
            addView(tv, new LayoutParams(-1, -1));
            return;   // onSurfaceTextureAvailable creates the Surface and attaches again
        }
        if (tv.getVisibility() != VISIBLE) {
            tv.setVisibility(VISIBLE);
            if (surface == null) return;
        }
        Surface s = surface;
        int w = surfaceW, h = surfaceH;
        if (w <= 0 || h <= 0) {
            w = tv.getWidth();
            h = tv.getHeight();
        }
        if (s == null || !s.isValid() || w <= 0 || h <= 0) return;
        applyTransform(side);
        SurfaceTexture texture = tv.getSurfaceTexture();
        if (texture == null) return;
        session = new IndicatorPreview(side, texture, now);
        vistaFrames = -1;
        link.attachAsync(session, s, w, h);
        ui.removeCallbacks(watch);
        ui.postDelayed(watch, WATCH_MS);
    }

    private boolean current(IndicatorPreview request) {
        return started && tv != null && surface != null && surface.isValid()
                && request.current(session, neededSide, tv.getSurfaceTexture(), wasReverse);
    }

    private void onAttachResult(IndicatorPreview request, int status) {
        if (!current(request) || request.attached()) return;
        long now = SystemClock.elapsedRealtime();
        if (request.expired(now)) {
            retryWhileIndicating("late attach", RETRY_MS);
            return;
        }
        int side = request.side;
        long latency = now - request.sentAt;
        if (status != STATUS_OK) Diag.put("indicator.bridge", "attach " + side + " → " + status + " · " + latency + " ms");
        if (status == STATUS_OK) {
            request.attached(now);
            Diag.put("indicator.camera", (side == CAM_LEFT ? "left" : "right") + " attached · " + latency + " ms");
            return;
        }
        if (status == STATUS_VISTA_UNAVAILABLE) {
            // car without 360, preview off in MG4 Vista or engine blocked: once per power-on is enough; switch to the
            // other 360 app if installed
            vistaOff("unavailable");
            giveUp("MG4 Vista: preview unavailable");
            if (otherInstalled(app)) link.rebind();
            return;
        }
        if (status == STATUS_PERMISSION_DENIED) {
            giveUp("permission denied");
            stop();
            link.disable("signature permission denied · feature off");
            return;
        }
        if (status == STATUS_NOT_OWNER) {
            // stale attach state: detach and retry once
            if (retryCount < 1) {
                retryWhileIndicating("invalid attach state", RETRY_MS);
                return;
            }
            giveUp("invalid attach state");
            return;
        }
        if (status == STATUS_BUSY || status == STATUS_BLOCKED) {
            // the 360 app is showing its own preview (or the camera is busy): retry while the lever is on
            retryWhileIndicating(status == STATUS_BUSY ? "preview busy" : "camera busy", RETRY_MS);
            return;
        }
        if (status == STATUS_INVALID_ARGUMENT) {
            giveUp("invalid preview request");
            return;
        }
        if (status == STATUS_CAMERA_UNAVAILABLE) {
            retryWhileIndicating("side camera unavailable", 700);
            return;
        }
        if (status == STATUS_BIND_FAILED) {
            retryWhileIndicating("360 service lost", 900);
            return;
        }
        // -7 internal error of the service: temporary, keep retrying while the lever is on
        retryWhileIndicating("preview error (" + status + ")", 900);
    }

    // ---- frame watchdog -----------------------------------------------------------------------------------------

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (!started) return;
            long now = SystemClock.elapsedRealtime();
            IndicatorPreview request = session;
            if (request == null) return;
            if (!current(request) || request.expired(now)) {
                retryWhileIndicating("preview lost or timed out", RETRY_MS);
                return;
            }
            ui.postDelayed(this, WATCH_MS);
            if (request.attached()) link.queryAsync(request);
        }
    };

    /** MG4 Vista STATE reply ({state, side, age, frames}, null = no reply). */
    private void onVistaState(IndicatorPreview request, long[] st) {
        if (!current(request)) return;
        if (st == null) {
            onFrameQuery(request, -1L, false);
            return;
        }
        int vs = (int) st[0];
        if (vs == VS_ERROR) {
            giveUp("MG4 Vista: camera error");
            return;
        }
        if (vs == VS_BUSY) {
            giveUp("MG4 Vista busy");
            return;
        }
        if (vs == VS_UNAVAILABLE) {
            vistaOff("unavailable (state 4)");
            giveUp("MG4 Vista: preview unavailable");
            if (otherInstalled(app)) link.rebind();
            return;
        }
        int expected = request.side == CAM_LEFT ? VISTA_LEFT : VISTA_RIGHT;
        if (vs == VS_READY && st[1] != expected) {
            retryWhileIndicating("MG4 Vista: unexpected camera side", RETRY_MS);
            return;
        }
        boolean grew = st[3] > 0 && st[3] > vistaFrames;
        vistaFrames = st[3];
        onFrameQuery(request, st[2], vs == VS_READY && grew);
    }

    private void onFrameQuery(IndicatorPreview request, long ageMs, boolean ready) {
        if (!current(request)) return;
        long now = SystemClock.elapsedRealtime();
        switch (request.status(now, ready, ageMs)) {
            case SHOW:
                fadeCameraIn();
                Diag.put("indicator.camera.first", "first image · " + (now - request.sentAt) + " ms");
                break;
            case HIDE:
                retryWhileIndicating("preview unavailable or stale", RETRY_MS);
                break;
            default:
                break;
        }
    }

    // ---- fade and touches ---------------------------------------------------------------------------------------

    private void fadeCameraIn() {
        if (tv == null) return;
        tv.animate().cancel();
        content.animate().cancel();
        tv.setVisibility(VISIBLE);
        touchable(true);
        tv.animate().alpha(1f).setDuration(FADE_IN_MS).start();
        content.animate().alpha(0f).setDuration(FADE_IN_MS).start();
    }

    private void hideCamera() {
        touchable(false);
        content.animate().cancel();
        content.setAlpha(1f);
        if (tv != null) {
            tv.animate().cancel();
            tv.setAlpha(0f);
        }
    }

    /** Only while the camera is visible the veil takes the touches (charging controls are underneath). */
    private void touchable(boolean on) {
        setClickable(on);
        setLongClickable(on);
    }

    /** Is the panel really on screen? (Apps page or hidden panel: no). */
    private boolean cardOnScreen() {
        if (content.getVisibility() != VISIBLE || !content.isShown()) return false;
        int height = content.getHeight();
        Rect r = new Rect();
        if (!content.getGlobalVisibleRect(r)) return false;
        return height <= 0 || r.height() * 2 >= height;
    }

    // ---- panel surface ------------------------------------------------------------------------------------------

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        if (tv == null || st != tv.getSurfaceTexture()) return;
        if (surface != null) retirePreview(false, null);
        surfaceW = width;
        surfaceH = height;
        surface = new Surface(st);
        applyTransform(neededSide != 0 ? neededSide : CAM_RIGHT);
        if (started && neededSide != 0) attachNow();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        if (tv == null || st != tv.getSurfaceTexture() || width <= 0 || height <= 0) return;
        surfaceW = width;
        surfaceH = height;
        applyTransform(neededSide != 0 ? neededSide : CAM_RIGHT);
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        if (tv == null || st != tv.getSurfaceTexture()) return true;
        // Return ownership to TextureView unless the service still has a writer on this texture.
        boolean wait = session != null;
        retirePreview(false, wait ? st : null);
        return !wait;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (session != null) session.frame(st, SystemClock.elapsedRealtime());
    }

    /** Rotation and scale of the bridge frame (3:1); MG4 Vista already draws upright and fills the surface. */
    private void applyTransform(int side) {
        if (tv == null) return;
        if (link.vista) {
            tv.setTransform(null);
            return;
        }
        int vw = tv.getWidth(), vh = tv.getHeight();
        if (vw <= 0 || vh <= 0) return;
        float deg = side == CAM_LEFT ? ROTATION_LEFT : ROTATION_RIGHT;
        boolean quarter = Math.abs(deg % 360f) == 90f;
        float shownW = quarter ? FRAME_H : FRAME_W;
        float shownH = quarter ? FRAME_W : FRAME_H;
        float scale = COVER ? Math.max(vw / shownW, vh / shownH) : Math.min(vw / shownW, vh / shownH);
        Matrix m = new Matrix();
        // the TextureView stretches the frame to its bounds: back to frame coordinates, center, scale and rotate,
        // then back to the view center
        m.setScale(FRAME_W / (float) vw, FRAME_H / (float) vh);
        m.postTranslate(-FRAME_W / 2f, -FRAME_H / 2f);
        m.postScale(scale, scale);
        m.postRotate(deg);
        m.postTranslate(vw / 2f, vh / 2f);
        tv.setTransform(m);
    }

    // ---- connection to the 360 app service (manual Binder transactions; attach/detach run on a worker) ------------

    private final class Link implements ServiceConnection {
        private static final int BIND_NONE = 0, BIND_BINDING = 1, BIND_BOUND = 2;

        private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "mg4-indicator");
            t.setDaemon(true);
            return t;
        });
        private final IBinder deathToken = new Binder();   // the service watches it: if we die it releases the camera

        private volatile IBinder service;
        /** Bound to MG4 Vista (true) or the MG4 360 bridge (false); decided at every bind. */
        volatile boolean vista;
        private int apiSeen = -1;
        private int bindState = BIND_NONE;
        private boolean want, disabled, destroyed;
        private boolean apiOk;
        private int apiFailures;
        private long quietUntil;

        boolean ready() {
            return bindState == BIND_BOUND && apiOk && service != null;
        }

        boolean isDisabled() {
            return disabled;
        }

        void setWanted(boolean on) {
            want = on;
            if (on) ensureBound();
            else release();
        }

        /** Binds again if needed: called at every poll loop, with a quiet window. */
        void ensureBound() {
            if (!want || disabled || destroyed || bindState != BIND_NONE) return;
            long now = SystemClock.elapsedRealtime();
            if (now < quietUntil) return;
            vista = useVista(app);
            if (!vista && !otherInstalled(app)) return;   // MG4 Vista not usable now and no other app
            Intent i = vista ? new Intent().setComponent(new ComponentName(VISTA_PACKAGE, VISTA_SERVICE))
                    : new Intent(BRIDGE_ACTION).setComponent(new ComponentName(BRIDGE_PACKAGE, BRIDGE_SERVICE));
            try {
                if (!app.bindService(i, this, Context.BIND_AUTO_CREATE)) {
                    if (vista) {
                        // MG4 Vista without the service (old version): use the other app in this power-on
                        vistaOff("bind failed");
                        preview(VISTA_PACKAGE, -1, "bind failed", -1);
                        quietUntil = now + (otherInstalled(app) ? 0 : BIND_QUIET_MS);
                    } else {
                        quietUntil = now + BIND_QUIET_MS;
                        Diag.put("indicator.bridge", "MG4 360 preview service unavailable");
                    }
                    return;
                }
                bindState = BIND_BINDING;
            } catch (SecurityException denied) {
                if (vista) {
                    vistaOff("permission denied");
                    preview(VISTA_PACKAGE, -1, "permission denied", -1);
                    quietUntil = now + (otherInstalled(app) ? 0 : BIND_QUIET_MS);
                    return;
                }
                // 360 app installed but different signature or permission not declared: the feature stays off
                disable("MG4 360 preview permission missing (signature) · feature off");
            } catch (Throwable e) {
                quietUntil = now + BIND_QUIET_MS;
                Diag.put("indicator.bridge", "bind to the preview failed · " + e.getClass().getSimpleName());
            }
        }

        /** Detaches (if needed) and unbinds; the detach comes before the unbind. */
        void release() {
            want = false;
            if (bindState == BIND_NONE) return;
            if (bindState == BIND_BINDING) {
                unbindNow();
                return;
            }
            // releaseIndication already queued the session detach on this same executor.
            ioExecute(() -> ui.post(() -> {
                if (!want) unbindNow();
            }));
        }

        /** Final close (view destroyed): detach, unbind and stop the worker. */
        void shutdown() {
            destroyed = true;
            want = false;
            try {
                io.execute(() -> ui.post(() -> {
                    unbindNow();
                    io.shutdown();
                }));
            } catch (RejectedExecutionException e) {
                unbindNow();
                io.shutdown();
            }
        }

        /** Detach and unbind; the next loop binds to the right source (the other app). */
        void rebind() {
            if (bindState == BIND_NONE) return;
            ioExecute(() -> ui.post(this::unbindNow));
        }

        /** Turns the feature off for this process (missing permission): no more attempts. */
        void disable(String why) {
            disabled = true;
            Diag.put("indicator.bridge", why);
            release();
        }

        private void unbindNow() {
            boolean bound = bindState != BIND_NONE;
            bindState = BIND_NONE;
            apiOk = false;
            service = null;
            if (bound) {
                try {
                    app.unbindService(this);
                } catch (Throwable ignored) {
                }
            }
            if (want && !destroyed) ensureBound();
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (bindState != BIND_BINDING) {   // closed while binding
                try {
                    app.unbindService(this);
                } catch (Throwable ignored) {
                }
                return;
            }
            bindState = BIND_BOUND;
            service = binder;
            Diag.put("indicator.bridge", vista ? "bound to MG4 Vista" : "bound to MG4 360");
            checkApi(binder);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (bindState == BIND_NONE && service == null) return;   // already unbound by us
            service = null;
            apiOk = false;
            bindState = BIND_NONE;
            try {
                app.unbindService(this);
            } catch (Throwable ignored) {
            }
            quietUntil = SystemClock.elapsedRealtime() + RECONNECT_MS;
            Diag.put("indicator.bridge", "360 app disconnected");
            if (started) abort("360 service dropped", RECONNECT_MS);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            if (bindState == BIND_NONE && service == null) return;
            service = null;
            apiOk = false;
            Diag.put("indicator.bridge", "binding to the 360 app died");
            bindState = BIND_NONE;
            try {
                app.unbindService(this);
            } catch (Throwable ignored) {
            }
            quietUntil = SystemClock.elapsedRealtime() + RECONNECT_MS;
            if (started) abort("360 binding died", RECONNECT_MS);
            ensureBound();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            onBindingDied(name);
        }

        /** API version first: a 360 app without the preview must not be used. */
        private void checkApi(IBinder binder) {
            final boolean isVista = vista;
            ioExecute(() -> {
                int v = isVista ? vistaVersion(binder) : apiVersion(binder);
                ui.post(() -> {
                    if (binder != service || bindState != BIND_BOUND) return;
                    apiSeen = v;
                    if (isVista) {
                        if (v < VISTA_API) {
                            vistaOff("API " + v);
                            preview(VISTA_PACKAGE, v, "version missing or old", -1);
                            quietUntil = SystemClock.elapsedRealtime() + (otherInstalled(app) ? 0 : BIND_QUIET_MS);
                            unbindNow();
                            return;
                        }
                        apiOk = true;
                        preview(VISTA_PACKAGE, v, "bound", -1);
                        if (want && started && neededSide != 0) attachNow();
                        return;
                    }
                    if (v < API_VERSION) {
                        apiFailures++;
                        quietUntil = SystemClock.elapsedRealtime() + BIND_QUIET_MS;
                        Diag.put("indicator.bridge", "no preview in this MG4 360 (API " + v + ")");
                        if (apiFailures >= 3) disabled = true;
                        unbindNow();
                        return;
                    }
                    apiOk = true;
                    preview(BRIDGE_PACKAGE, v, "bound", -1);
                    if (want && started && neededSide != 0) attachNow();
                });
            });
        }

        void attachAsync(IndicatorPreview request, Surface target, int width, int height) {
            final int videoIndex = request.side;
            final IBinder binder = service;
            if (binder == null) {
                ui.post(() -> onAttachResult(request, STATUS_BIND_FAILED));
                return;
            }
            final boolean isVista = vista;
            final int api = apiSeen;
            ioExecute(() -> {
                if (session != request || binder != service) return;
                int status;
                if (isVista) {
                    int res = vistaShow(binder, videoIndex == CAM_LEFT ? VISTA_LEFT : VISTA_RIGHT, target, width, height);
                    preview(VISTA_PACKAGE, api, "SHOW result " + res, -1);
                    status = vistaStatus(res);
                } else {
                    status = attach(binder, videoIndex, width, height, target, deathToken);
                }
                ui.post(() -> onAttachResult(request, status));
            });
        }

        void detachAsync(Runnable after) {
            // A reconnect may replace the service before this reaches the head of the queue.
            final IBinder binder = service;
            final boolean isVista = vista;
            try {
                io.execute(() -> {
                    try {
                        detachOnce(binder, isVista);
                    } finally {
                        ui.post(after);
                    }
                });
            } catch (RejectedExecutionException e) {
                after.run();   // the worker and binding have already been shut down
            }
        }

        /** Light query for the watchdog: never on the UI thread. */
        void queryAsync(IndicatorPreview request) {
            final int videoIndex = request.side;
            final IBinder binder = service;
            if (binder == null) {
                ui.post(() -> onFrameQuery(request, -1L, false));
                return;
            }
            if (vista) {
                final int api = apiSeen;
                ioExecute(() -> {
                    if (session != request || binder != service) return;
                    long[] st = vistaState(binder);
                    preview(VISTA_PACKAGE, api, st == null ? "STATE no reply" : "state " + st[0], st == null ? -1 : st[2]);
                    ui.post(() -> onVistaState(request, st));
                });
                return;
            }
            ioExecute(() -> {
                if (session != request || binder != service) return;
                long age = frameAgeMs(binder, videoIndex);
                boolean ready = isReady(binder);
                ui.post(() -> onFrameQuery(request, age, ready));
            });
        }

        /** Synchronous on the worker: when it returns, the service no longer draws on our surface. */
        private void detachOnce(IBinder binder, boolean isVista) {
            if (binder == null) return;
            if (isVista) {
                int e = vistaHide(binder);
                preview(VISTA_PACKAGE, apiSeen, "HIDE result " + e, -1);
                return;
            }
            int status = detach(binder);
            if (status != STATUS_OK && status != STATUS_NOT_OWNER) Diag.put("indicator.bridge", "detach → " + status);
        }

        private void ioExecute(Runnable r) {
            if (destroyed) return;
            try {
                io.execute(r);
            } catch (RejectedExecutionException ignored) {
            }
        }
    }

    // ---- MG4 360 bridge transactions (hand-written parcels: the service has no AIDL) ------------------------------

    private static int apiVersion(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (!binder.transact(TX_API_VERSION, data, reply, 0)) return -1;
            return reply.readInt();
        } catch (RemoteException | RuntimeException e) {
            return -1;   // older service: the transaction does not exist
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int attach(IBinder binder, int videoIndex, int width, int height, Surface surface, IBinder deathToken) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(videoIndex);
            data.writeInt(width);
            data.writeInt(height);
            data.writeParcelable(surface, 0);
            data.writeStrongBinder(deathToken);
            if (!binder.transact(TX_ATTACH, data, reply, 0)) return STATUS_INTERNAL_ERROR;
            return reply.readInt();
        } catch (RemoteException | RuntimeException e) {
            return STATUS_INTERNAL_ERROR;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int detach(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (!binder.transact(TX_DETACH, data, reply, 0)) return STATUS_INTERNAL_ERROR;
            return reply.readInt();
        } catch (RemoteException | RuntimeException e) {
            return STATUS_INTERNAL_ERROR;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static long frameAgeMs(IBinder binder, int videoIndex) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            data.writeInt(videoIndex);
            if (!binder.transact(TX_FRAME_AGE_MS, data, reply, 0)) return -1;
            return reply.readLong();
        } catch (RemoteException | RuntimeException e) {
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean isReady(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESCRIPTOR);
            if (!binder.transact(TX_IS_READY, data, reply, 0)) return false;
            return reply.readInt() != 0;
        } catch (RemoteException | RuntimeException e) {
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    // ---- MG4 Vista transactions (version 1): readException, then the values --------------------------------------

    /** SHOW result → internal status. */
    private static int vistaStatus(int res) {
        switch (res) {
            case VE_OK: return STATUS_OK;
            case VE_BUSY: return STATUS_BUSY;
            case VE_UNAVAILABLE: return STATUS_VISTA_UNAVAILABLE;
            case VE_BAD_SIDE:
            case VE_BAD_SURFACE: return STATUS_INVALID_ARGUMENT;
            default: return STATUS_INTERNAL_ERROR;
        }
    }

    private static int vistaVersion(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(VISTA_DESCRIPTOR);
            if (!binder.transact(VX_VERSION, data, reply, 0)) return -1;
            reply.readException();
            return reply.readInt();
        } catch (RemoteException | RuntimeException e) {
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int vistaShow(IBinder binder, int side, Surface surface, int width, int height) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(VISTA_DESCRIPTOR);
            data.writeInt(side);
            if (surface != null) {
                data.writeInt(1);
                surface.writeToParcel(data, 0);
            } else {
                data.writeInt(0);
            }
            data.writeInt(width);
            data.writeInt(height);
            if (!binder.transact(VX_SHOW, data, reply, 0)) return -1;
            reply.readException();
            return reply.readInt();
        } catch (RemoteException | RuntimeException e) {
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int vistaHide(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(VISTA_DESCRIPTOR);
            if (!binder.transact(VX_HIDE, data, reply, 0)) return -1;
            reply.readException();
            return reply.readInt();
        } catch (RemoteException | RuntimeException e) {
            return -1;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    /** STATE: {state, side, age of the last frame in ms, frames drawn}; null if no reply. */
    private static long[] vistaState(IBinder binder) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(VISTA_DESCRIPTOR);
            if (!binder.transact(VX_STATE, data, reply, 0)) return null;
            reply.readException();
            long vs = reply.readInt();
            long side = reply.readInt();
            long age = reply.readLong();
            long frames = reply.readLong();
            return new long[]{vs, side, age, frames};
        } catch (RemoteException | RuntimeException e) {
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
