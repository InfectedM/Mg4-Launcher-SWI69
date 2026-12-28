package com.mg4.launcher.ui;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Debug;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;

/**
 * Phase 4 (ported from the original launcher, option off by default): an app inside the right panel, on a virtual
 * display of the launcher (like Android 9's ActivityView: PUBLIC + OWN_CONTENT_ONLY + DESTROY_CONTENT_ON_REMOVAL).
 * Two uses:
 * <ul>
 * <li>Android Auto / CarPlay (projection != null): the AllGo screen is started on a virtual display as big as the car
 * screen (AllGo always draws as if full screen) and shown scaled in the panel, without deformation; the empty band at
 * the top (and optionally the CarPlay shortcut column) is cut off after reading where the video really is.</li>
 * <li>the chosen navigation app, if its main screen is resizable: virtual display as big as the panel.</li>
 * </ul>
 * When the virtual display is released Android closes the activities on it (DESTROY_CONTENT_ON_REMOVAL), so nothing can
 * pop up full screen on its own over the home. With "Touch controls the app" (default) touches are forwarded to the
 * virtual display (InputManager.createInputForwarder, INJECT_EVENTS: platform signature) and a corner button opens the
 * app full screen; otherwise a tap opens it full screen. Diagnostic keys panel.*.
 */
public final class NavWindow extends FrameLayout implements TextureView.SurfaceTextureListener {
    /** DisplayManager.VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL (hidden in Android 9). */
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int DENSITY = 160;
    private static final long PAUSE_RELEASE_MS = 60_000;

    public interface Listener {
        /** Android refused (or nothing to show): the panel goes back to Media. */
        void refused();

        /** Open the app full screen (the panel has been released). */
        void openFull();

        /** Android Auto / CarPlay really started in the panel (first frame). */
        default void started() {
        }

        /** "Full screen" moved the projection to the main display: nothing to reopen (the caller checks). */
        default void movedToMain() {
            openFull();
        }
    }

    private final TextureView tv;
    private final Prefs prefs;
    private final Listener listener;
    /** AllGo screen to show (Android Auto / CarPlay); null = the navigation app. */
    private final ComponentName projection;
    private VirtualDisplay vd;
    private Surface surface;
    private int w, h;
    /** Virtual display size: the car screen for projections, the panel for apps. */
    private int vdW, vdH, vdDpi;
    /** The virtual display is only created once the panel size has been stable for SETTLE_MS. */
    static final long SETTLE_MS = 400;
    private final Runnable startSettled = this::start;
    private String pkg;
    /** Touch forwarding to the virtual display (null = not available: a tap opens full screen). */
    private Object forwarder;
    private java.lang.reflect.Method forwardEvent;
    private long startedAt, lastLauncherTouch;
    private Intent launchIntent;
    /** Jumps to full screen per app in this run of the launcher. */
    private static final java.util.Map<String, Integer> jumps = new java.util.HashMap<>();
    private static final long KEEP_ALIVE_MS = 3 * 60_000L, JUMP_CHECK_MS = 3000;
    private final Runnable pauseRelease = () -> release("launcher paused for more than 60 s");
    /** Maximum time for the first frame of Android Auto / CarPlay. */
    private static final long START_TIMEOUT_MS = 3000;
    private long startAt;
    private boolean firstFrame;
    private final Runnable noFrame = this::onNoFrame;
    /** Active panel (at most one). */
    private static java.lang.ref.WeakReference<NavWindow> current;

    public NavWindow(Context c, Theme t, Prefs prefs, Listener l, ComponentName projection) {
        super(c);
        this.prefs = prefs;
        this.listener = l;
        this.projection = projection;
        tv = new TextureView(c);
        tv.setSurfaceTextureListener(this);
        // the TextureView size is decided by fitContent() for apps and layoutProjection() for projections; the panel
        // background makes the bands in the theme colour (not plain black)
        addView(tv, new LayoutParams(-1, -1, Gravity.CENTER));
        setBackgroundColor(t.map);
        setClickable(true);
        setOnClickListener(v -> openFullNow(projection != null ? "tap: projection full screen" : "tap: navigator full screen"));
        if (projection == null && prefs.pipTouchControl()) {
            // the touches go to the app: a small corner button opens it full screen (bottom right: the top right of
            // the panel has the Bluetooth/Wi-Fi row in the original layout)
            android.widget.ImageView full = new android.widget.ImageView(c);
            full.setImageResource(R.drawable.ic_open);
            full.setColorFilter(t.text);
            int pad = Ui.dp(c, 12);
            full.setPadding(pad, pad, pad, pad);
            full.setBackground(Ui.round(t.overlay, Ui.dp(c, 14)));
            full.setContentDescription(L.s(R.string.pip_full));
            full.setOnClickListener(v -> openFullNow("button: full screen"));
            LayoutParams bl = new LayoutParams(Ui.dp(c, 56), Ui.dp(c, 56), Gravity.BOTTOM | Gravity.END);
            bl.setMargins(0, 0, Ui.dp(c, 12), Ui.dp(c, 12));
            addView(full, bl);
        }
    }

    public String pkg() {
        return pkg;
    }

    public boolean isProjection() {
        return projection != null;
    }

    private String nameOf() {
        return projection == null ? String.valueOf(pkg) : projection.flattenToShortString();
    }

    private void onNoFrame() {
        if (vd == null || firstFrame) return;
        Diag.put("panel.projection", "not started within 3 s (no frame) · " + nameOf() + " · " + w + "×" + h + " · back to Media");
        release("not started within 3 s");
        listener.refused();
    }

    boolean launchingProjection() {
        return projection != null && startAt > 0 && SystemClock.uptimeMillis() - startAt < START_TIMEOUT_MS;
    }

    void openFullNow(String why) {
        // the projection is moved to the main display instead of being closed with the virtual display (closed and
        // reopened it could stay black). If the move fails: as before
        if (projection != null && vd != null && moveToMain()) {
            release(why + " · moved to the main display");
            listener.movedToMain();
            return;
        }
        release(why);
        listener.openFull();
    }

    /**
     * Moves the stack with the projection from the virtual display to the main display (display 0), with the Android 9
     * API for system launchers (MANAGE_ACTIVITY_STACKS: platform signature). False if it fails.
     */
    private boolean moveToMain() {
        long t0 = SystemClock.uptimeMillis();
        try {
            int id = vd.getDisplay().getDisplayId();
            Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            java.util.List<?> stacks = (java.util.List<?>) am.getClass().getMethod("getAllStackInfos").invoke(am);
            Integer stackId = null;
            for (Object si : stacks) {
                int disp = si.getClass().getField("displayId").getInt(si);
                if (disp != id) continue;
                ComponentName top = (ComponentName) si.getClass().getField("topActivity").get(si);
                if (top == null || pkg == null || pkg.equals(top.getPackageName())) {
                    stackId = si.getClass().getField("stackId").getInt(si);
                    break;
                }
            }
            if (stackId == null) throw new IllegalStateException("no stack on display " + id);
            am.getClass().getMethod("moveStackToDisplay", int.class, int.class).invoke(am, stackId, 0);
            Diag.put("panel.projection", "full screen: " + nameOf() + " moved from display " + id + " to the main display (stack "
                    + stackId + ") · " + (SystemClock.uptimeMillis() - t0) + " ms");
            return true;
        } catch (Throwable e) {
            Throwable r = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            Diag.put("panel.projection", "full screen: move failed (" + r.getClass().getSimpleName()
                    + (r.getMessage() == null ? "" : ": " + r.getMessage()) + "): panel closed and projection opened full screen");
            return false;
        }
    }

    /**
     * With "touch controls the app" and the forwarder ready, touches go to the app in the panel, scaled to the virtual
     * display. A gesture that starts on the bands (or on the part cut off) stays out of the app entirely.
     */
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        Object f = forwarder;
        java.lang.reflect.Method m = forwardEvent;
        if (f != null && m != null && vd != null && prefs.pipTouchControl()) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) dropGesture = false;
            else if (dropGesture) return true;
            MotionEvent c = MotionEvent.obtain(e);
            c.offsetLocation(-tv.getLeft(), -tv.getTop());
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && (c.getX() < 0 || c.getY() < 0 || c.getX() >= tv.getWidth() || c.getY() >= tv.getHeight())) {
                c.recycle();
                dropGesture = true;
                return true;   // touch on the bands
            }
            // virtual display bigger than the panel (projections): same transformation as the picture, reversed
            if (vdW > 0 && tv.getWidth() > 0 && tv.getHeight() > 0 && (vdW != tv.getWidth() || vdH != tv.getHeight())) {
                android.graphics.Matrix mx = new android.graphics.Matrix();
                mx.setScale(vdW / (float) tv.getWidth(), vdH / (float) tv.getHeight());
                c.transform(mx);
            }
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && projection != null && !inShown(c.getX(), c.getY())) {
                c.recycle();
                dropGesture = true;
                return true;
            }
            try {
                m.invoke(f, c);
                touches++;
                return true;
            } catch (Throwable ex) {
                forwarder = null;
                Diag.put("panel.app", pkg + " · touch forwarding failed (" + ex.getClass().getSimpleName() + "): a tap opens full screen");
            } finally {
                c.recycle();
            }
        }
        return super.onTouchEvent(e);
    }

    private int touches;
    private boolean dropGesture;

    /** Closes the panel if exactly that app is in it (the user opens it full screen from somewhere else). */
    public static void releaseIfPkg(String p, String why) {
        NavWindow n = current == null ? null : current.get();
        if (n != null && p != null && p.equals(n.pkg) && n.vd != null) n.release(why);
    }

    /** Closes the panel, if any, before opening the same app full screen in another way. */
    public static void releaseActive(String why) {
        NavWindow n = current == null ? null : current.get();
        if (n != null) n.release(why);
    }

    /**
     * True if pkg is the app currently running on the panel's virtual display: its window events are not "in front"
     * on the car screen (floating climate button, start guard, reverse return).
     */
    public static boolean embedded(String p) {
        NavWindow n = current == null ? null : current.get();
        return n != null && n.vd != null && p != null && p.equals(n.pkg);
    }

    /** An app (or the projection) is running on the panel's virtual display. */
    public static boolean active() {
        NavWindow n = current == null ? null : current.get();
        return n != null && n.vd != null;
    }

    /** Touches on the launcher (outside the panel): no keep-alive of the app while the user uses the home. */
    public static void launcherTouched() {
        NavWindow n = current == null ? null : current.get();
        if (n != null) n.lastLauncherTouch = SystemClock.uptimeMillis();
    }

    /** Android Auto / CarPlay is in the panel with its first frame (for AaConnect). */
    public static boolean projectionRunning() {
        NavWindow n = current == null ? null : current.get();
        return n != null && n.projection != null && n.vd != null && n.firstFrame;
    }

    private void initForwarder(int displayId) {
        forwarder = null;
        forwardEvent = null;
        if (!prefs.pipTouchControl()) return;
        try {
            Class<?> imc = Class.forName("android.hardware.input.InputManager");
            Object im = imc.getMethod("getInstance").invoke(null);
            Object f = imc.getMethod("createInputForwarder", int.class).invoke(im, displayId);
            if (f == null) throw new IllegalStateException("null forwarder");
            forwardEvent = Class.forName("android.app.IInputForwarder").getMethod("forwardEvent", android.view.InputEvent.class);
            forwarder = f;
        } catch (Throwable e) {
            Throwable r = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            Diag.put("panel.app", pkg + " · touch forwarding not available (" + r.getClass().getSimpleName() + "): a tap opens full screen");
        }
    }

    /**
     * Periodic check of the app in the panel (apps only, not projections): jump to full screen, and keep-alive every
     * 3 minutes. Android reads in a separate thread.
     */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (vd == null || projection != null) return;
            final String p = pkg;
            android.os.AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
                String top = com.mg4.launcher.svc.StartGuard.topPackage(getContext());
                post(() -> afterWatch(p, top));
            });
        }
    };

    private void afterWatch(String p, String top) {
        if (vd == null || p == null || !p.equals(pkg)) return;
        long now = SystemClock.uptimeMillis();
        // only when the reading really concerns the main display (otherwise the app on the panel display would look in front)
        if (p.equals(top) && com.mg4.launcher.svc.StartGuard.topIsMainDisplay()) {
            // the app appeared full screen on the main display without being asked to
            int n = jumps.containsKey(p) ? jumps.get(p) + 1 : 1;
            jumps.put(p, n);
            Diag.put("panel.app", p + " · jumped to full screen after " + (now - startedAt) / 1000 + " s (time " + n + ")"
                    + (n >= 2 ? " · does not stay in the panel on this car: removed" : " · panel closed, will retry"));
            release("the app jumped to full screen");
            if (n >= 2) {
                prefs.setPipRefused(p);
                if (!available(getContext(), prefs)) prefs.setMapPanelWindow(false);
                android.widget.Toast.makeText(getContext(), L.s(R.string.pip_jumped), android.widget.Toast.LENGTH_LONG).show();
                listener.refused();
            }
            return;
        }
        if (now - startedAt >= KEEP_ALIVE_MS && now - lastKeepAlive >= KEEP_ALIVE_MS && now - lastLauncherTouch >= 20_000
                && getWindowVisibility() == VISIBLE) keepAlive(now);
        postDelayed(watch, JUMP_CHECK_MS);
    }

    private long lastKeepAlive;
    /** Pending return of the focus to the launcher after a keep-alive. */
    private Runnable focusBack;

    private static android.app.Activity activityOf(Context c) {
        while (c instanceof android.content.ContextWrapper) {
            if (c instanceof android.app.Activity) return (android.app.Activity) c;
            c = ((android.content.ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    /**
     * Android 9 keeps activities on unfocused displays paused: the app in the panel is brought to the front on its
     * display (onResume), then the focus goes back to the launcher.
     */
    private void keepAlive(long now) {
        // TODO(gestures): hold while the quick menu / top panel is open (MenuRapido.holdMs upstream)
        lastKeepAlive = now;
        Intent i = launchIntent;
        if (i == null || vd == null) return;
        long t0 = SystemClock.uptimeMillis();
        try {
            Intent again = new Intent(i).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchDisplayId(vd.getDisplay().getDisplayId());
            getContext().startActivity(again, o.toBundle());
            removeCallbacks(focusBack);
            focusBack = () -> {
                // meanwhile the driver may have engaged reverse or opened another app: it stays in front
                if (lastLauncherTouch > t0) return;   // touched meanwhile: the launcher has the focus, or is opening an app
                if (vd == null || getWindowVisibility() != VISIBLE || com.mg4.launcher.svc.RetroReturn.cameraActive()
                        || com.mg4.launcher.svc.RetroNet.inReverse()) {
                    Diag.put("panel.app", pkg + " · keep-alive: launcher not brought back (camera or another app in front)");
                    return;
                }
                try {
                    android.app.Activity a = activityOf(getContext());
                    if (a != null) {
                        android.app.ActivityManager am = (android.app.ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE);
                        am.moveTaskToFront(a.getTaskId(), 0);
                    }
                } catch (Throwable ignored) {
                }
                Diag.putQuiet("panel.app", pkg + " · keep-alive (every 3 min) · active for " + (now - startedAt) / 60_000 + " min · "
                        + (SystemClock.uptimeMillis() - t0) + " ms · touches forwarded " + touches);
            };
            postDelayed(focusBack, 1200);
        } catch (Throwable e) {
            Diag.put("panel.app", pkg + " · keep-alive failed: " + e.getClass().getSimpleName());
        }
    }

    /**
     * App to put in the panel: the navigation app chosen in the settings, if its main screen is resizable (resizeMode
     * not 0) and Android has not refused it. CarPlay/Android Auto (AllGo) are handled as projections, not here. null if
     * nothing can be used.
     */
    public static String target(Context c, Prefs p) {
        String nav = p.navApp();
        if (Prefs.NAV_AUTO.equals(nav) || Prefs.NAV_MG.equals(nav) || Prefs.NAV_PHONE.equals(nav) || nav.startsWith("com.allgo.")
                || p.pipRefused(nav)) return null;
        return com.mg4.launcher.svc.EmbedCheck.resizeable(c, nav) ? nav : null;
    }

    /** True if there is a navigation app to put in the panel. */
    public static boolean available(Context c, Prefs p) {
        return target(c, p) != null;
    }

    // ---- size of the content in the panel ---------------------------------------------------------------------------

    /** Last measurement (diagnostics): null = no panel with an app in this run. */
    private static volatile String lastMeasure;

    public static String lastMeasure() {
        return lastMeasure;
    }

    /**
     * Rectangle {x, y, width, height} of content cw×ch inside a panel fw×fh: same scale both ways (never deformed) and
     * all inside (never cut), centred; without a content size, the whole panel.
     */
    static int[] fit(int fw, int fh, int cw, int ch) {
        if (fw <= 0 || fh <= 0 || cw <= 0 || ch <= 0) return new int[]{0, 0, Math.max(0, fw), Math.max(0, fh)};
        double s = Math.min(fw / (double) cw, fh / (double) ch);
        int w = Math.min(fw, (int) Math.round(cw * s)), h = Math.min(fh, (int) Math.round(ch * s));
        return new int[]{(fw - w) / 2, (fh - h) / 2, w, h};
    }

    /** Car screen (real size of the main display): [width, height, density]. */
    private int[] screen() {
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            ((android.view.WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
            int a = Math.max(dm.widthPixels, dm.heightPixels), b = Math.min(dm.widthPixels, dm.heightPixels);
            return new int[]{a, b, dm.densityDpi > 0 ? dm.densityDpi : DENSITY};
        } catch (Throwable e) {
            return new int[]{0, 0, DENSITY};
        }
    }

    private int density = DENSITY;
    private int fitW, fitH;

    /** Apps: the real size of the panel (the TextureView fills it). */
    private void fitContent(int fw, int fh) {
        int[] r = fit(fw, fh, 0, 0);
        LayoutParams lp = (LayoutParams) tv.getLayoutParams();
        lp.width = r[2];
        lp.height = r[3];
        density = DENSITY;
        String m = "app " + target(getContext(), prefs) + " · panel " + fw + "×" + fh + " · given to the app " + r[2] + "×" + r[3]
                + " density " + density;
        lastMeasure = m;
        Diag.putQuiet("panel.size", m);
    }

    /**
     * The content size is decided here, before measuring the TextureView: the surface is born at the right size and
     * the virtual display is not created big and then resized.
     */
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int fw = MeasureSpec.getSize(widthSpec), fh = MeasureSpec.getSize(heightSpec);
        if (projection != null) {
            if (fw > 0 && fh > 0) layoutProjection(fw, fh);
        } else if (fw > 0 && fh > 0 && (fw != fitW || fh != fitH)) {
            fitW = fw;
            fitH = fh;
            fitContent(fw, fh);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        w = width;
        h = height;
        surface = new Surface(st);
        // start once the size is stable (the panel goes through 2-3 sizes in the first milliseconds)
        removeCallbacks(startSettled);
        postDelayed(startSettled, SETTLE_MS);
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        w = width;
        h = height;
        if (vd == null) {
            removeCallbacks(startSettled);
            postDelayed(startSettled, SETTLE_MS);
            return;
        }
        // new surface at every size change (and, for apps, the virtual display at the new size)
        try {
            if (projection == null) {
                vdW = width;
                vdH = height;
                vdDpi = density;
                vd.resize(width, height, density);
            }
            if (projection != null) st.setDefaultBufferSize(vdW, vdH);
            Surface old = surface;
            surface = new Surface(st);
            vd.setSurface(surface);
            if (old != null) old.release();
            if (projection != null && firstFrame && useful == null) {
                removeCallbacks(measureSurface);
                postDelayed(measureSurface, SURFACE_CHECK_MS);
            }
            Diag.putQuiet(projection != null ? "panel.projection.size" : "panel.app.size", "size changed · panel " + width + "×" + height
                    + " · virtual display " + vdW + "×" + vdH + " density " + vdDpi + " · new surface");
        } catch (Throwable e) {
            Diag.put(projection != null ? "panel.projection" : "panel.app", "size changed " + width + "×" + height
                    + ": resize failed (" + e.getClass().getSimpleName() + "), panel closed");
            release("resize failed");
            listener.refused();
        }
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        removeCallbacks(startSettled);
        release("surface destroyed");
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        // the first frame means Android Auto / CarPlay really started in the panel
        if (projection == null || firstFrame || vd == null) return;
        firstFrame = true;
        removeCallbacks(noFrame);
        Diag.put("panel.projection", "started · " + nameOf() + " · virtual display " + vdW + "×" + vdH
                + " · panel " + w + "×" + h + " · first frame after " + (SystemClock.uptimeMillis() - startAt) + " ms");
        listener.started();
        // after 1.5 s read where the app really draws the video in the virtual display
        removeCallbacks(measureSurface);
        postDelayed(measureSurface, SURFACE_CHECK_MS);
    }

    // ---- projection video surface -----------------------------------------------------------------------------------
    static final long SURFACE_CHECK_MS = 1500;
    private int surfaceChecks;
    private static volatile String lastSurface;
    private String lastLayers = "";

    public static String lastSurface() {
        return lastSurface;
    }

    /**
     * AllGo decides the video size and margins on the car screen at the start of the session and keeps them in the
     * virtual display: an empty band at the top (status bar) and, with some apps, a black area. Here the rectangle of
     * the SurfaceView in the virtual display is read once (dumpsys SurfaceFlinger, read only) and the panel shows just
     * that part; touches follow the same correction.
     */
    private final Runnable measureSurface = () -> {
        ComponentName pj = NavWindow.this.projection;
        if (pj == null || vd == null || surfaceChecks >= 3) return;
        surfaceChecks++;
        final String p = pj.getPackageName();
        final int dw = vdW, dh = vdH;
        new Thread(() -> {
            long t0 = SystemClock.uptimeMillis();
            String out = dumpService("SurfaceFlinger", 1500);
            long ms = SystemClock.uptimeMillis() - t0;
            int[][] r = out == null ? null : surfaceRect(out, p);
            String layers = out == null ? "" : layersOf(out, p);
            post(() -> {
                lastLayers = layers;
                applySurface(p, dw, dh, r, out == null ? "dumpsys SurfaceFlinger failed or took over 1.5 s" : null, ms);
            });
        }, "mg4-panel-surface").start();
    };

    /** Dump of a system service through a pipe (DUMP permission, read only), with a time limit; null on failure. */
    static String dumpService(String service, long maxMs) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            android.os.IBinder b = (android.os.IBinder) sm.getMethod("getService", String.class).invoke(null, service);
            if (b == null) return null;
            android.os.ParcelFileDescriptor[] p = android.os.ParcelFileDescriptor.createPipe();
            Thread wr = new Thread(() -> {
                try {
                    b.dump(p[1].getFileDescriptor(), new String[0]);
                } catch (Throwable ignored) {
                } finally {
                    try {
                        p[1].close();
                    } catch (Throwable ignored) {
                    }
                }
            }, "mg4-dump");
            wr.start();
            long until = SystemClock.uptimeMillis() + maxMs;
            StringBuilder sb = new StringBuilder();
            try (java.io.FileInputStream in = new java.io.FileInputStream(p[0].getFileDescriptor())) {
                byte[] buf = new byte[4096];
                while (SystemClock.uptimeMillis() < until) {
                    if (in.available() <= 0) {
                        if (!wr.isAlive() && in.available() <= 0) break;
                        Thread.sleep(5);
                        continue;
                    }
                    int n = in.read(buf);
                    if (n <= 0) break;
                    if (sb.length() < 400_000) sb.append(new String(buf, 0, n, "UTF-8"));
                }
            } finally {
                p[0].close();
            }
            if (wr.isAlive() || sb.indexOf("Permission Denial") >= 0) return null;
            return sb.toString();
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * From the SurfaceFlinger dump (Android 9): the first "SurfaceView - pkg/…" layer → {visible [l,t,r,b], full
     * [l,t,r,b] from pos, size and tr}. null if not found.
     */
    static int[][] surfaceRect(String dump, String pkg) {
        String[] lines = dump.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i];
            if (!(l.contains("SurfaceView") && l.contains(pkg) && l.trim().startsWith("+"))) continue;
            int[] vis = null, full = null;
            for (int j = i + 1; j < lines.length && j < i + 40; j++) {
                String m = lines[j];
                if (m.trim().startsWith("+")) break;
                if (vis == null && m.contains("visibleRegion") && j + 1 < lines.length) vis = box(lines[j + 1]);
                int pi = m.indexOf("pos=(");
                if (full == null && pi >= 0) {
                    try {
                        String[] pos = m.substring(pi + 5, m.indexOf(')', pi)).split(",");
                        int si = m.indexOf("size=(");
                        String[] size = m.substring(si + 6, m.indexOf(')', si)).split(",");
                        float sx = 1f, sy = 1f;
                        int ti = m.indexOf("tr=[");
                        if (ti >= 0) {
                            String tr = m.substring(ti + 4);
                            sx = Float.parseFloat(tr.substring(0, tr.indexOf(',')).trim());
                            int b2 = tr.indexOf('[');
                            String row2 = tr.substring(b2 + 1, tr.indexOf(']', b2));
                            sy = Float.parseFloat(row2.split(",")[1].trim());
                        }
                        int x = Math.round(Float.parseFloat(pos[0].trim())), y = Math.round(Float.parseFloat(pos[1].trim()));
                        int w = Math.round(Integer.parseInt(size[0].trim()) * (sx == 0 ? 1 : sx));
                        int h = Math.round(Integer.parseInt(size[1].trim()) * (sy == 0 ? 1 : sy));
                        full = new int[]{x, y, x + w, y + h};
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (vis != null || full != null) return new int[][]{vis, full};
        }
        return null;
    }

    /** "    [  0, 108, 1920, 828]" → {0,108,1920,828}. */
    static int[] box(String s) {
        try {
            String in = s.substring(s.indexOf('[') + 1, s.indexOf(']'));
            String[] p = in.split(",");
            return new int[]{Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()), Integer.parseInt(p[3].trim())};
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Layout of a projection in a panel fw×fh. The useful part [l,t,r,b] of the virtual display dw×dh is scaled with
     * the same scale both ways to fill the panel (bands only on the right or at the bottom, if needed) and its top-left
     * corner goes to the top-left corner of the panel. The TextureView is the whole virtual display at that scale,
     * moved up and left: what is outside (band at the top, bar cut off) is clipped by the panel. Returns {x, y, width,
     * height} of the TextureView, {shown width, height} and the scale ×1000.
     */
    static int[] place(int fw, int fh, int dw, int dh, int l, int t, int r, int b) {
        if (fw <= 0 || fh <= 0 || dw <= 0 || dh <= 0 || r - l <= 0 || b - t <= 0) return new int[]{0, 0, Math.max(0, fw), Math.max(0, fh), fw, fh, 1000};
        double s = Math.min(fw / (double) (r - l), fh / (double) (b - t));
        int tw = (int) Math.round(dw * s), th = (int) Math.round(dh * s);
        int x = -(int) Math.round(l * s), y = -(int) Math.round(t * s);
        int sw = Math.min(fw, tw + x), sh = Math.min(fh, th + y);
        return new int[]{x, y, tw, th, sw, sh, (int) Math.round(s * 1000)};
    }

    /** SurfaceFlinger layers of the app (short name, position and size), at most 6, to understand the layout. */
    static String layersOf(String dump, String pkg) {
        StringBuilder sb = new StringBuilder();
        String[] lines = dump.split("\n");
        int n = 0;
        for (int i = 0; i < lines.length && n < 6; i++) {
            String l = lines[i].trim();
            if (!l.startsWith("+") || !l.contains(pkg)) continue;
            int a = l.indexOf('('), z = l.lastIndexOf(')');
            String name = (a >= 0 && z > a ? l.substring(a + 1, z) : l).replace(pkg + "/", "").replace(pkg, "");
            String geo = "";
            for (int j = i + 1; j < lines.length && j < i + 12; j++) {
                String m = lines[j];
                if (m.trim().startsWith("+")) break;
                int pi = m.indexOf("pos=("), si = m.indexOf("size=(");
                if (pi >= 0 && si > pi) {
                    geo = m.substring(pi, Math.min(m.length(), m.indexOf(')', si) + 1)).replaceAll("\\s+", "");
                    break;
                }
            }
            sb.append(sb.length() == 0 ? "" : " | ").append(name).append(' ').append(geo);
            n++;
        }
        return sb.toString();
    }

    // ---- useful part and CarPlay shortcut column --------------------------------------------------------------------
    /** Maximum top margin: 1/3 of the height. Column on the left: at most 1/4 of the width. */
    static final float MAX_TOP_PART = 1f / 3f, MAX_BAR_PART = 0.25f;
    static final long BAR_CHECK_MS = 1200;
    /** Useful part of the video in the virtual display [l,t,r,b] (null = all); column cut on the left in px. */
    private int[] useful;
    private int barCut;

    /** Part shown of the virtual display [l,t,r,b]: the useful part without the column (all, if not measured). */
    private int[] shownRect() {
        int dw = vdW > 0 ? vdW : scW, dh = vdH > 0 ? vdH : scH;
        if (useful == null) return new int[]{barCut, 0, dw, dh};
        return new int[]{useful[0] + barCut, useful[1], useful[2], useful[3]};
    }

    /** Point of the virtual display inside the part shown (2 px margin). */
    private boolean inShown(float x, float y) {
        int[] u = shownRect();
        return x >= u[0] - 2 && y >= u[1] - 2 && x < u[2] + 2 && y < u[3] + 2;
    }

    private int scW, scH;
    private String lastPlace;

    /** TextureView size for projections (from onMeasure: changing the parameters is enough). */
    private void layoutProjection(int fw, int fh) {
        if (scW <= 0) {
            int[] sc = screen();
            scW = sc[0] > 0 ? sc[0] : 1920;
            scH = sc[1] > 0 ? sc[1] : 720;
        }
        int dw = vdW > 0 ? vdW : scW, dh = vdH > 0 ? vdH : scH;
        int[] u = shownRect();
        int[] p = place(fw, fh, dw, dh, u[0], u[1], u[2], u[3]);
        LayoutParams lp = (LayoutParams) tv.getLayoutParams();
        if (lp.width != p[2] || lp.height != p[3] || lp.leftMargin != p[0] || lp.topMargin != p[1] || lp.gravity != (Gravity.TOP | Gravity.LEFT)) {
            lp.width = p[2];
            lp.height = p[3];
            lp.gravity = Gravity.TOP | Gravity.LEFT;
            lp.leftMargin = p[0];
            lp.topMargin = p[1];
            lp.rightMargin = lp.bottomMargin = 0;
        }
    }

    /** Real and final size (after layout): only here panel.size is written for projections. */
    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (projection == null) return;
        int fw = right - left, fh = bottom - top;
        int[] u = shownRect();
        int dw = vdW > 0 ? vdW : scW, dh = vdH > 0 ? vdH : scH;
        int[] p = place(fw, fh, dw, dh, u[0], u[1], u[2], u[3]);
        boolean where = tv.getLeft() == p[0] && tv.getTop() == p[1] && tv.getWidth() == p[2] && tv.getHeight() == p[3];
        String bands = (fw - p[4] > 1 ? (fw - p[4]) + " px right" : "") + (fh - p[5] > 1 ? (fw - p[4] > 1 ? " and " : "") + (fh - p[5]) + " px bottom" : "");
        String m = "projection " + projection.getPackageName() + " (virtual display " + dw + "×" + dh + ") · panel " + fw + "×" + fh
                + " · part shown [" + u[0] + "," + u[1] + "][" + u[2] + "," + u[3] + "]"
                + (useful == null ? " (not measured yet: whole virtual display)" : "")
                + " · scale " + String.format(java.util.Locale.ROOT, "%.3f", p[6] / 1000.0) + " · picture " + p[2] + "×" + p[3]
                + " moved by " + p[0] + "," + p[1] + " · shown " + p[4] + "×" + p[5] + " top left · bands "
                + (bands.isEmpty() ? "none" : bands) + (where ? "" : " · TextureView NOT in place (" + tv.getLeft() + "," + tv.getTop() + " "
                + tv.getWidth() + "×" + tv.getHeight() + ")");
        lastMeasure = m;
        if (!m.equals(lastPlace)) {
            lastPlace = m;
            Diag.put("panel.size", m);
        }
    }

    /**
     * Right edge of the left column, from the picture colours: mean colour of each column in the useful part; the bar
     * is the zone on the left with the strongest colour jump between 3% and 25% of the width, and that jump must be
     * sharp (at least 3 times the mean jump) and unique. Returns the width in picture columns, 0 if no clear bar.
     */
    static int barEdge(int[] px, int w, int h) {
        if (w < 40 || h < 10) return 0;
        float[][] mean = new float[w][3];
        for (int x = 0; x < w; x++) {
            float r = 0, g = 0, b = 0;
            for (int y = 0; y < h; y++) {
                int c = px[y * w + x];
                r += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
            }
            mean[x][0] = r / h;
            mean[x][1] = g / h;
            mean[x][2] = b / h;
        }
        int from = Math.max(2, Math.round(w * 0.03f)), to = Math.round(w * MAX_BAR_PART);
        float best = 0, sum = 0;
        int bestX = 0, n = 0;
        for (int x = 1; x < w; x++) {
            float d = Math.abs(mean[x][0] - mean[x - 1][0]) + Math.abs(mean[x][1] - mean[x - 1][1]) + Math.abs(mean[x][2] - mean[x - 1][2]);
            sum += d;
            n++;
            if (x >= from && x <= to && d > best) {
                best = d;
                bestX = x;
            }
        }
        float avg = n == 0 ? 0 : sum / n;
        float second = 0;
        for (int x = Math.max(1, from); x <= to && x < w; x++) {
            if (Math.abs(x - bestX) <= 3) continue;
            float d = Math.abs(mean[x][0] - mean[x - 1][0]) + Math.abs(mean[x][1] - mean[x - 1][1]) + Math.abs(mean[x][2] - mean[x - 1][2]);
            if (d > second) second = d;
        }
        return best >= 12 && best >= 3 * avg && second < best / 2 ? bestX : 0;
    }

    /** Measures the column (main thread, once per connection) and cuts it off in the panel. */
    private final Runnable measureBar = () -> {
        ComponentName pj = NavWindow.this.projection;
        if (pj == null || vd == null || !NavWindow.this.prefs.projBarCrop()) return;
        String p = pj.getPackageName();
        int[] u = useful != null ? useful : new int[]{0, 0, vdW, vdH};
        int measured = 0;
        String how;
        try {
            android.graphics.Bitmap bm = NavWindow.this.tv.getBitmap(480, Math.max(1, Math.round(480f * vdH / vdW)));
            if (bm == null) throw new IllegalStateException("picture not available");
            int bw = bm.getWidth(), bh = bm.getHeight();
            int x0 = u[0] * bw / vdW, x1 = u[2] * bw / vdW, y0 = u[1] * bh / vdH, y1 = u[3] * bh / vdH;
            int cw = Math.max(1, x1 - x0), ch = Math.max(1, y1 - y0);
            int[] px = new int[cw * ch];
            bm.getPixels(px, 0, cw, x0, y0, cw, ch);
            bm.recycle();
            int e = barEdge(px, cw, ch);
            measured = Math.round(e * (u[2] - u[0]) / (float) cw);
            how = measured > 0 ? "measured from the colours: " + measured + " px" : "no clear column in the colours";
        } catch (Throwable ex) {
            how = "measurement failed (" + ex.getClass().getSimpleName() + ")";
        }
        int saved = NavWindow.this.prefs.projBarWidth(p);
        int use = measured > 0 ? measured : saved;
        if (measured > 0 && measured != saved) NavWindow.this.prefs.setProjBarWidth(p, measured);
        if (use <= 0 || use > (u[2] - u[0]) * MAX_BAR_PART) {
            barCut = 0;
            Diag.put("panel.bar", p + " · " + how + " · nothing cut");
            return;
        }
        barCut = use;
        useful = u;
        requestLayout();
        Diag.put("panel.bar", p + " · " + how + (measured <= 0 ? " · using the saved one: " + saved + " px" : "")
                + " · " + use + " px cut on the left in the panel only (full screen the column stays)");
    };

    /** Applies the correction (main thread) and writes panel.surface. */
    void applySurface(String p, int dw, int dh, int[][] r, String err, long ms) {
        if (vd == null || projection == null || !p.equals(projection.getPackageName())) return;
        String head = "projection " + p + " · virtual display " + dw + "×" + dh + " · read in " + ms + " ms";
        if (err != null || r == null) {
            // the first reading sometimes arrives before the app creates the video: retry after 1.5 s (max 3)
            boolean again = surfaceChecks < 3;
            if (again) {
                removeCallbacks(measureSurface);
                postDelayed(measureSurface, SURFACE_CHECK_MS);
            }
            lastSurface = head + " · " + (err != null ? err : "SurfaceView layer not found") + (again ? ": retry in 1.5 s" : ": no correction");
            Diag.put("panel.surface", lastSurface);
            return;
        }
        int[] full = r[1] != null ? r[1] : r[0];
        int l = Math.max(0, full[0]), t = Math.max(0, full[1]), rr = Math.min(dw, full[2]), b = Math.min(dh, full[3]);
        boolean outside = full[0] < -4 || full[1] < -4 || full[2] > dw + 4 || full[3] > dh + 4;
        String ignored = "";
        // a top margin over 1/3 of the height is not credible: ignored, the band stays
        if (t > dh * MAX_TOP_PART) {
            ignored = " · top margin of " + t + " px over 1/3 of the height: ignored";
            t = 0;
        }
        boolean same = Math.abs(l) <= 4 && Math.abs(t) <= 4 && Math.abs(rr - dw) <= 4 && Math.abs(b - dh) <= 4;
        String rect = "video [" + full[0] + "," + full[1] + "][" + full[2] + "," + full[3] + "] · useful part [" + l + "," + t + "][" + rr + "," + b + "]";
        useful = new int[]{l, t, rr, b};
        if (same || rr - l < 100 || b - t < 100) {
            useful = null;
            requestLayout();
            lastSurface = head + " · " + rect + (same ? " · same as the virtual display" : " · too small: no correction")
                    + (outside ? " · part of the video OUTSIDE the virtual display (cut by the app)" : "") + ignored;
        } else {
            requestLayout();
            lastSurface = head + " · " + rect + " · band removed: only the useful part in the panel (" + (rr - l) + "×" + (b - t) + ")"
                    + (outside ? " · part of the video OUTSIDE the virtual display: cut by the app, not recoverable" : "") + ignored;
        }
        lastPlace = null;
        if (!lastLayers.isEmpty()) lastSurface += " · layers: " + lastLayers;
        removeCallbacks(measureBar);
        if (prefs.projBarCrop()) postDelayed(measureBar, BAR_CHECK_MS);
        Diag.put("panel.surface", lastSurface);
    }

    private void start() {
        if (vd != null || surface == null || w <= 0 || h <= 0) return;
        if (projection != null) {
            startProjection();
            return;
        }
        long t0 = SystemClock.uptimeMillis();
        long pss0 = Debug.getPss();
        try {
            DisplayManager dm = (DisplayManager) getContext().getSystemService(Context.DISPLAY_SERVICE);
            vdW = w;
            vdH = h;
            vdDpi = density;
            pkg = target(getContext(), prefs);
            Intent i = pkg == null ? null : getContext().getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) throw new IllegalStateException("no navigation app to put in the panel");
            vd = dm.createVirtualDisplay("mg4-panel-app", w, h, density, surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                            | FLAG_DESTROY_CONTENT_ON_REMOVAL);
            int id = vd.getDisplay().getDisplayId();
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            launchIntent = new Intent(i);
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchDisplayId(id);
            current = new java.lang.ref.WeakReference<>(this);   // before the start: its window events are not "in front"
            getContext().startActivity(i, o.toBundle());
            startedAt = SystemClock.uptimeMillis();
            lastKeepAlive = startedAt;
            initForwarder(id);
            Diag.put("panel.app", pkg + " · virtual display " + id + " · " + w + "×" + h + " · touch "
                    + (prefs.pipTouchControl() ? (forwarder != null ? "controls the app (forwarder ready)" : "opens full screen (forwarder not available)")
                    : "opens full screen (chosen)") + " · " + (SystemClock.uptimeMillis() - t0) + " ms · active");
            removeCallbacks(watch);
            postDelayed(watch, JUMP_CHECK_MS);
            postDelayed(() -> Diag.put("panel.memory", "launcher PSS " + pss0 / 1024 + " → " + Debug.getPss() / 1024
                    + " MB · surface about " + (w * h * 4 * 3) / (1024 * 1024) + " MB (3 buffers of " + w + "×" + h + ")"), 5000);
        } catch (Throwable e) {
            Diag.put("panel.app", "refused · " + pkg + " (" + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage())
                    + ") · " + w + "×" + h + " · " + (SystemClock.uptimeMillis() - t0) + " ms");
            release("start refused");
            if (pkg != null) prefs.setPipRefused(pkg);
            if (!available(getContext(), prefs)) prefs.setMapPanelWindow(false);
            listener.refused();
        }
    }

    /** Android Auto / CarPlay in the panel. If no frame arrives within 3 s, or it fails: back to Media, with a log line. */
    private void startProjection() {
        long t0 = SystemClock.uptimeMillis();
        startAt = t0;
        firstFrame = false;
        try {
            DisplayManager dm = (DisplayManager) getContext().getSystemService(Context.DISPLAY_SERVICE);
            int[] sc = screen();
            boolean full = sc[0] > 0 && sc[1] > 0;
            vdW = full ? sc[0] : w;
            vdH = full ? sc[1] : h;
            vdDpi = full ? sc[2] : density;
            // The producer renders a full display. Let TextureView scale the entire buffer
            // rather than clipping the frame at the smaller panel dimensions.
            SurfaceTexture texture = tv.getSurfaceTexture();
            if (texture == null) return;
            texture.setDefaultBufferSize(vdW, vdH);
            pkg = projection.getPackageName();
            vd = dm.createVirtualDisplay("mg4-panel-projection", vdW, vdH, vdDpi, surface,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                            | FLAG_DESTROY_CONTENT_ON_REMOVAL);
            int id = vd.getDisplay().getDisplayId();
            Intent i = new Intent(Intent.ACTION_MAIN).setComponent(projection).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ActivityOptions o = ActivityOptions.makeBasic();
            o.setLaunchDisplayId(id);
            current = new java.lang.ref.WeakReference<>(this);   // before the start: its window events are not "in front"
            getContext().startActivity(i, o.toBundle());
            initForwarder(id);
            Diag.put("panel.projection", "starting · virtual display " + id + " " + vdW + "×" + vdH + " density " + vdDpi
                    + " · " + projection.flattenToShortString() + " · panel " + w + "×" + h + " · "
                    + (SystemClock.uptimeMillis() - t0) + " ms · waiting for the first frame (3 s)");
            removeCallbacks(noFrame);
            postDelayed(noFrame, START_TIMEOUT_MS);
        } catch (Throwable e) {
            Diag.put("panel.projection", "error · " + projection.flattenToShortString() + " · " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : ": " + e.getMessage()) + " · " + w + "×" + h + " · back to Media");
            release("start error");
            listener.refused();
        }
    }

    /** Releases the virtual display: the app on it closes with it, it does not go full screen. */
    public void release(String why) {
        removeCallbacks(pauseRelease);
        removeCallbacks(noFrame);
        removeCallbacks(measureSurface);
        removeCallbacks(measureBar);
        removeCallbacks(watch);
        removeCallbacks(focusBack);
        surfaceChecks = 0;
        if (projection != null && (useful != null || barCut != 0)) requestLayout();
        useful = null;
        barCut = 0;
        lastPlace = null;
        forwarder = null;
        if (vd == null) return;
        try {
            vd.release();
        } catch (Throwable ignored) {
        }
        vd = null;
        Diag.put(projection != null ? "panel.projection" : "panel.app", "panel closed: " + why);
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            removeCallbacks(pauseRelease);
            if (vd == null && surface != null) {
                removeCallbacks(startSettled);
                postDelayed(startSettled, SETTLE_MS);
            }
        } else {
            postDelayed(pauseRelease, PAUSE_RELEASE_MS);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(startSettled);
        release("panel removed from the home");
        super.onDetachedFromWindow();
    }
}
