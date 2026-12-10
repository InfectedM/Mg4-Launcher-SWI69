package com.mg4.launcher.energy;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;

import java.util.Locale;

/**
 * Reading of the charging data on a worker thread (from MG4 Energia, Auto). Every 2 s with the energy screen open;
 * with the screen closed every 2 s in DC, every 10 s in AC and every 30 s otherwise, for the charging log
 * ({@link ChargeLog}) and the consumption history (the original app keeps them in its own database).
 */
final class EnergyReader {
    interface Listener {
        /** On the main thread. */
        void onState(EnergyState s);
    }

    private static volatile EnergyReader instance;

    /** The instance if it exists already, without taking the lock (for the diagnostics). */
    static EnergyReader peek() {
        return instance;
    }

    static synchronized EnergyReader get(Context c) {
        if (instance == null) instance = new EnergyReader(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final EnergyCar car;
    private final Handler work, main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;
    private volatile EnergyState last = new EnergyState();
    private boolean started;
    private float lastPerKm = Float.NaN;
    private String lastLine = "";

    private EnergyReader(Context c) {
        ctx = c;
        car = new EnergyCar(c);
        HandlerThread t = new HandlerThread("mg4-energy-reader");
        t.start();
        work = new Handler(t.getLooper());
    }

    String backendName() {
        return car.name();
    }

    EnergyCar car() {
        return car;
    }

    Handler work() {
        return work;
    }

    EnergyState last() {
        return last;
    }

    synchronized void start() {
        if (started) return;
        started = true;
        car.start();
        work.postDelayed(tick, 800);
    }

    void setListener(Listener l) {
        listener = l;
        if (l != null) {
            work.removeCallbacks(tick);
            work.post(tick);
        }
    }

    /** Immediate re-read (after a command). */
    void refresh() {
        work.removeCallbacks(tick);
        work.post(tick);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                EnergyState s = readNow();
                Listener l = listener;
                if (l != null) main.post(() -> l.onState(s));
            } catch (Throwable e) {
                EnergyStore.event(ctx, "reading: error " + e);
            }
            work.postDelayed(this, listener != null ? 2000 : ChargeLog.pollMs(last));
        }
    };

    /** Reads now (worker thread). */
    EnergyState readNow() {
        EnergyState s = car.read();
        if (s.history == null) s.history = ownHistory(s);
        last = s;
        String line = s.line();
        if (!line.equals(lastLine)) {
            lastLine = line;
            EnergyStore.diag(line);
        }
        try {
            ChargeLog.onState(ctx, s);   // charging log and DC curve
        } catch (Throwable e) {
            EnergyStore.event(ctx, "charges: error " + e);
        }
        return s;
    }

    /**
     * The original app saves the per-km consumption in its database at every new value; the same is done here (at
     * most 50 values).
     */
    private float[] ownHistory(EnergyState s) {
        String h = EnergyStore.history(ctx);
        if (!Float.isNaN(s.perKm) && s.perKm > 0 && (Float.isNaN(lastPerKm) || Math.abs(s.perKm - lastPerKm) > 0.001f)) {
            boolean first = Float.isNaN(lastPerKm);
            lastPerKm = s.perKm;
            String[] old = h.isEmpty() ? new String[0] : h.split(";");
            // at the first value after start no duplicate of the last saved one is added
            boolean dup = first && old.length > 0 && old[old.length - 1].equals(fmt(s.perKm));
            if (!dup) {
                StringBuilder b = new StringBuilder();
                int from = Math.max(0, old.length - 49);
                for (int k = from; k < old.length; k++) b.append(old[k]).append(';');
                b.append(fmt(s.perKm));
                h = b.toString();
                EnergyStore.setHistory(ctx, h);
            }
        }
        if (h.isEmpty()) return null;
        String[] p = h.split(";");
        float[] out = new float[p.length];
        for (int k = 0; k < p.length; k++) {
            try {
                out[k] = Float.parseFloat(p[k]);
            } catch (NumberFormatException e) {
                out[k] = 0;
            }
        }
        return out;
    }

    private static String fmt(float v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }
}
