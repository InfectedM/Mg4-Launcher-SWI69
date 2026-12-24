package com.mg4.launcher.climate;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;

/** Optional CarService speed for the climate self-test. Unknown speed is always NaN. */
final class Speed {
    private static final int PERF_VEHICLE_SPEED = 291504647;
    private final Context ctx;
    private volatile Connection current;

    Speed(Context c) {
        ctx = c;
    }

    /** Each bind gets its own callback. A late notification cannot revive a previous manager. */
    private static final class Connection implements ServiceConnection {
        Object car;
        volatile Object manager;
        volatile boolean connected;

        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
            connected = true;
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
            connected = false;
            manager = null;
        }
    }

    synchronized void connect() {
        if (current != null) return;
        Connection connection = new Connection();
        try {
            Class<?> type = Class.forName("android.car.Car");
            connection.car = type.getMethod("createCar", Context.class, ServiceConnection.class).invoke(null, ctx, connection);
            if (connection.car == null) return;
            current = connection;
            type.getMethod("connect").invoke(connection.car);
        } catch (Throwable ignored) {
            disconnect();
        }
    }

    synchronized void disconnect() {
        Connection old = current;
        if (old == null) return;
        current = null;
        old.connected = false;
        old.manager = null;
        try {
            old.car.getClass().getMethod("disconnect").invoke(old.car);
        } catch (Throwable ignored) {
        }
    }

    /** Do not hold the lifecycle lock during a property read. */
    float kmh() {
        Connection c = current;
        if (c == null || !c.connected) return Float.NaN;
        try {
            Object pm = c.manager;
            if (pm == null) {
                pm = c.car.getClass().getMethod("getCarManager", String.class).invoke(c.car, "property");
                if (pm == null || current != c || !c.connected) return Float.NaN;
                c.manager = pm;
            }
            Object v = pm.getClass().getMethod("getFloatProperty", int.class, int.class).invoke(pm, PERF_VEHICLE_SPEED, 0);
            return current == c && c.connected && c.manager == pm && v instanceof Float
                    ? Math.abs((Float) v) * 3.6f : Float.NaN;
        } catch (Throwable e) {
            return Float.NaN;
        }
    }
}
