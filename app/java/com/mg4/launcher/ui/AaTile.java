package com.mg4.launcher.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.mg4.launcher.svc.Diag;

/**
 * Phase 4 (ported from the original launcher): panel that shows the picture drawn by MG4Link.
 * <p>
 * The launcher draws nothing here: it lends MG4Link's service a surface and its size in pixels, and the service draws
 * the Android Auto picture on it. The veil stays until the first frame, so a still frame of an older session is never
 * shown.
 * <p>
 * Protocol (MG4Link's public one, signature permission: valid for apps signed with the platform key, like this
 * launcher): transaction 1 = lend the surface (surface, reply binder, width and height in px), transaction 2 = take it
 * back, to be called before the surface is destroyed; the service answers on the binder with "picture present /
 * absent" and the size it uses.
 * <p>
 * Without the service (MG4Link missing or too old) the tile stays invisible and the panel keeps showing Media.
 */
public final class AaTile extends FrameLayout {

    /* Protocol facts: service, permission and message format. */
    private static final String SERVICE_PACKAGE = "com.allgo.app.androidauto";
    private static final String SERVICE_ACTION = "com.allgo.app.androidauto.PROJECTION_TILE";
    private static final String IFACE_CALL = "com.allgo.app.androidauto.IProjectionTile";
    private static final String IFACE_BACK = "com.allgo.app.androidauto.IProjectionTileClient";
    private static final int CALL_LEND = 1;      // IBinder.FIRST_CALL_TRANSACTION
    private static final int CALL_RECLAIM = 2;   // IBinder.FIRST_CALL_TRANSACTION + 1
    private static final int BACK_PICTURE = 1;   // IBinder.FIRST_CALL_TRANSACTION

    /** The service draws at the tile size: a layout change needs a new loan. */
    private static final long RESIZE_DEBOUNCE_MS = 320L;
    /** The binding died (MG4Link updated or stopped): retry shortly. */
    private static final long RECONNECT_MS = 1500L;
    /** Service missing: do not insist at every event. */
    private static final long QUIET_MS = 10000L;

    public interface Listener {
        /** Tap on the tile: open Android Auto full screen. */
        void openFull();
    }

    /** Does MG4Link really have the tile service? The package must declare a service for PROJECTION_TILE. */
    public static boolean available(Context c) {
        try {
            java.util.List<android.content.pm.ResolveInfo> l = c.getPackageManager().queryIntentServices(
                    new Intent(SERVICE_ACTION).setPackage(SERVICE_PACKAGE), 0);
            return l != null && !l.isEmpty();
        } catch (Throwable e) {
            return false;
        }
    }

    private final Context app;
    private final Listener listener;
    private final SurfaceView canvas;
    private final View veil;
    private final TextView veilLabel;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Link link;

    /** The tile must show the map (phone connected, panel visible). */
    private boolean wanted;
    /** Last state reported by the service, to avoid repeating the same log line. */
    private boolean picture;

    public AaTile(Context c, Theme t, Listener l) {
        super(c);
        app = c.getApplicationContext();
        listener = l;

        canvas = new SurfaceView(c);
        canvas.setVisibility(INVISIBLE);
        addView(canvas, new LayoutParams(-1, -1));

        veil = new View(c);
        veil.setBackgroundColor(t.map);
        addView(veil, new LayoutParams(-1, -1));

        veilLabel = Ui.text(c, "Android Auto", 24, t.sub, Ui.MEDIUM);
        veilLabel.setGravity(Gravity.CENTER);
        addView(veilLabel, new LayoutParams(-1, -1));

        setOnClickListener(v -> {
            if (listener != null) listener.openFull();
        });
        setVisibility(INVISIBLE);

        link = new Link();

        canvas.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                link.surfaceReady(true);
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
                link.surfaceResized(width, height);
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                link.surfaceReady(false);
            }
        });
    }

    /** The tile is on (it may still be waiting for the first picture). */
    public boolean wanted() {
        return wanted;
    }

    /** Turns the tile on or off: when off the service is left, not only hidden. */
    public void shown(boolean on) {
        if (on == wanted) return;
        wanted = on;
        if (on) {
            setVisibility(VISIBLE);
            canvas.setVisibility(VISIBLE);
            link.connect();
            link.lendIfPossible();
        } else {
            ui.removeCallbacks(relend);
            link.reclaim();
            canvas.setVisibility(INVISIBLE);
            link.disconnect();
            setVisibility(INVISIBLE);
        }
    }

    /** MG4Link has a picture on the surface: the veil is no longer needed. */
    private void picture(boolean present) {
        if (present != this.picture) Diag.put("panel.mg4link", present ? "Android Auto picture present" : "Android Auto picture absent");
        this.picture = present;
        veil.setVisibility(present ? GONE : VISIBLE);
        veilLabel.setVisibility(present ? GONE : VISIBLE);
    }

    private final Runnable relend = new Runnable() {
        @Override
        public void run() {
            if (!link.isLent()) return;
            link.reclaim();
            link.lendIfPossible();
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        shown(false);
        super.onDetachedFromWindow();
    }

    /** Binding to the service and surface exchange (the view decides what is visible, this what is lent). */
    private final class Link implements ServiceConnection {

        private IBinder service;
        private boolean connecting;
        private boolean surfaceUp;
        private boolean lent;
        private int lentW, lentH;
        private long quietUntil;

        private final IBinder backChannel = new Binder() {
            @Override
            protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
                if (code != BACK_PICTURE) return super.onTransact(code, data, reply, flags);
                try {
                    data.enforceInterface(IFACE_BACK);
                    final boolean present = data.readInt() != 0;
                    data.readInt();
                    data.readInt();
                    ui.post(() -> {
                        if (lent) picture(present);
                    });
                } catch (Throwable ignored) {
                }
                return true;
            }
        };

        void connect() {
            if (service != null || connecting) return;
            long now = SystemClock.elapsedRealtime();
            if (now < quietUntil) return;
            try {
                connecting = app.bindService(new Intent(SERVICE_ACTION).setPackage(SERVICE_PACKAGE), this, Context.BIND_AUTO_CREATE);
            } catch (Throwable e) {
                connecting = false;
            }
            if (!connecting) {
                quietUntil = now + QUIET_MS;
                Diag.put("panel.mg4link", "tile service not available");
                wanted = false;
                ui.removeCallbacks(relend);
                canvas.setVisibility(INVISIBLE);
                setVisibility(INVISIBLE);
                picture(false);
            }
        }

        void disconnect() {
            ui.removeCallbacks(retry);
            if (!connecting && service == null) return;
            connecting = false;
            service = null;
            lent = false;
            try {
                app.unbindService(this);
            } catch (Throwable ignored) {
            }
        }

        boolean isLent() {
            return lent;
        }

        void surfaceReady(boolean up) {
            surfaceUp = up;
            if (up) lendIfPossible();
            else reclaim();
        }

        void surfaceResized(int width, int height) {
            ui.removeCallbacks(relend);
            if (!lent || width <= 0 || height <= 0) return;
            if (width == lentW && height == lentH) return;
            ui.postDelayed(relend, RESIZE_DEBOUNCE_MS);
        }

        void lendIfPossible() {
            IBinder s = service;
            if (s == null || !surfaceUp || lent || !wanted) return;
            SurfaceHolder holder = canvas.getHolder();
            Surface surface = holder.getSurface();
            if (surface == null || !surface.isValid()) return;
            android.graphics.Rect frame = holder.getSurfaceFrame();
            int w = frame != null && frame.width() > 0 ? frame.width() : canvas.getWidth();
            int h = frame != null && frame.height() > 0 ? frame.height() : canvas.getHeight();
            if (w <= 0 || h <= 0) return;
            Parcel call = Parcel.obtain();
            Parcel answer = Parcel.obtain();
            try {
                call.writeInterfaceToken(IFACE_CALL);
                call.writeInt(1);
                surface.writeToParcel(call, 0);
                call.writeStrongBinder(backChannel);
                call.writeInt(w);
                call.writeInt(h);
                s.transact(CALL_LEND, call, answer, 0);
                lent = true;
                lentW = w;
                lentH = h;
                int present = answer.readInt();
                Diag.put("panel.mg4link", "surface lent " + w + "x" + h + ", answer " + present + " · panel " + getWidth() + "×" + getHeight()
                        + " · scale decided by MG4Link");
                picture(present == 1);
            } catch (Throwable e) {
                lent = false;
            } finally {
                call.recycle();
                answer.recycle();
            }
        }

        /** Synchronous: when it returns, MG4Link no longer draws on this surface. */
        void reclaim() {
            IBinder s = service;
            if (s == null || !lent) return;
            lent = false;
            Parcel call = Parcel.obtain();
            Parcel answer = Parcel.obtain();
            try {
                call.writeInterfaceToken(IFACE_CALL);
                s.transact(CALL_RECLAIM, call, answer, 0);
                answer.readInt();
            } catch (Throwable ignored) {
            } finally {
                call.recycle();
                answer.recycle();
            }
        }

        private final Runnable retry = new Runnable() {
            @Override
            public void run() {
                if (!wanted) return;
                disconnect();
                connect();
                lendIfPossible();
            }
        };

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = binder;
            connecting = true;
            lendIfPossible();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            service = null;
            lent = false;
            picture(false);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            ui.removeCallbacks(retry);
            ui.postDelayed(retry, RECONNECT_MS);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            ui.removeCallbacks(retry);
            ui.postDelayed(retry, RECONNECT_MS);
        }
    }
}
