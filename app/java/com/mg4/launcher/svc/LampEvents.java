package com.mg4.launcher.svc;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Turn signal lever read as an event straight from the car: {@code CarLampManager}, property {@code 0x21409326}
 * (0 off, 1 left, 2 right, 3 hazard). Event based, no polling, so it is also safe while driving.
 * <p>
 * Ported from upstream 0.6.5. Fork: several listeners (upstream allowed one); the connection to CarService opens with
 * the first listener and closes with the last. Everything by reflection ({@code android.car} is not in the SDK).
 * Log key "lights.lampEvents".
 */
public final class LampEvents {

    private static final int TURN_PROP_ID = 0x21409326;
    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Listener {
        /** Lever value (0 off, 1 left, 2 right, 3 hazard), on the main thread. */
        void onLamp(int value);
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static Context app;
    private static Object car, lamp, callback;
    private static Class<?> callbackClass;
    private static boolean started, active;
    /** Bumped at every new connection: a late thread from an older one (remove + add in quick succession) gives up. */
    private static int gen;
    private static volatile int lastValue = -1;
    private static volatile long lastAt;

    private LampEvents() {
    }

    public static void add(Context context, Listener l) {
        boolean connect;
        int myGen;
        synchronized (LOCK) {
            if (!LISTENERS.contains(l)) LISTENERS.add(l);
            app = context.getApplicationContext();
            connect = !started;
            started = true;
            if (connect) gen++;
            myGen = gen;
        }
        if (!connect) return;
        Thread thread = new Thread(() -> connect(myGen), "lamp-events");
        thread.setDaemon(true);
        thread.start();
    }

    public static void remove(Listener l) {
        Object oldCar, oldLamp, oldCallback;
        Class<?> oldClass;
        synchronized (LOCK) {
            LISTENERS.remove(l);
            if (!LISTENERS.isEmpty() || !started) return;
            started = false;
            active = false;
            oldCar = car;
            oldLamp = lamp;
            oldCallback = callback;
            oldClass = callbackClass;
            car = null;
            lamp = null;
            callback = null;
            callbackClass = null;
        }
        if (oldLamp != null && oldCallback != null && oldClass != null) {
            try {
                oldLamp.getClass().getMethod("unregisterCallback", oldClass).invoke(oldLamp, oldCallback);
            } catch (Throwable ignored) {
            }
        }
        if (oldCar != null) {
            try {
                oldCar.getClass().getMethod("disconnect").invoke(oldCar);
            } catch (Throwable ignored) {
            }
        }
    }

    /** True while the callback is registered (events arrive). */
    public static boolean active() {
        synchronized (LOCK) {
            return active;
        }
    }

    /** Last lever value received (-1 none yet) and when (uptime ms). */
    public static int lastValue() {
        return lastValue;
    }

    public static long lastAt() {
        return lastAt;
    }

    private static void connect(int myGen) {
        Context ctx;
        synchronized (LOCK) {
            if (!started || gen != myGen) return;
            ctx = app;
        }
        try {
            Class<?> carClass = Class.forName("android.car.Car");
            ServiceConnection connection = new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    register(myGen);
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    synchronized (LOCK) {
                        if (gen == myGen) active = false;
                    }
                    Diag.put("lights.lampEvents", "CarService disconnected · polling fallback");
                }
            };
            Object instance = carClass.getMethod("createCar", Context.class, ServiceConnection.class)
                    .invoke(null, ctx, connection);
            if (instance == null) throw new IllegalStateException("createCar null");
            synchronized (LOCK) {
                if (!started || gen != myGen) {
                    try {
                        carClass.getMethod("disconnect").invoke(instance);
                    } catch (Throwable ignored) {
                    }
                    return;
                }
                car = instance;
            }
            carClass.getMethod("connect").invoke(instance);
        } catch (Throwable t) {
            Diag.put("lights.lampEvents", "unavailable · " + cause(t) + " · polling fallback");
        }
    }

    private static void register(int myGen) {
        Object instance;
        synchronized (LOCK) {
            if (!started || active || gen != myGen) return;
            instance = car;
        }
        if (instance == null) return;
        try {
            Object manager = instance.getClass().getMethod("getCarManager", String.class).invoke(instance, "lamp");
            Class<?> iface = Class.forName("android.car.hardware.CarLampManager$CarLampEventCallback");
            InvocationHandler handler = (proxy, method, args) -> {
                if (method == null) return null;
                if (method.getDeclaringClass() == Object.class) {
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName())) return args != null && args.length > 0 && proxy == args[0];
                    return "CarLampEventCallback";
                }
                if ("onChangeEvent".equals(method.getName()) && args != null && args.length > 0 && args[0] != null) {
                    Object value = args[0];
                    int propertyId = (Integer) value.getClass().getMethod("getPropertyId").invoke(value);
                    if (propertyId == TURN_PROP_ID) {
                        Object raw = value.getClass().getMethod("getValue").invoke(value);
                        if (raw instanceof Integer) deliver((Integer) raw);
                    }
                }
                return null;
            };
            Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, handler);
            manager.getClass().getMethod("registerCallback", iface).invoke(manager, proxy);
            boolean keep;
            synchronized (LOCK) {
                keep = started && gen == myGen;
                if (keep) {
                    lamp = manager;
                    callback = proxy;
                    callbackClass = iface;
                    active = true;
                }
            }
            if (!keep) {
                try {
                    manager.getClass().getMethod("unregisterCallback", iface).invoke(manager, proxy);
                } catch (Throwable ignored) {
                }
                return;
            }
            Diag.put("lights.lampEvents", "registered · CarLampManager 0x21409326");
        } catch (Throwable t) {
            Diag.put("lights.lampEvents", "unavailable · " + cause(t) + " · polling fallback");
        }
    }

    private static void deliver(int value) {
        lastValue = value;
        lastAt = android.os.SystemClock.uptimeMillis();
        if (LISTENERS.isEmpty()) return;
        MAIN.post(() -> {
            for (Listener l : LISTENERS) l.onLamp(value);
        });
    }

    private static String cause(Throwable t) {
        Throwable c = t;
        while (c instanceof java.lang.reflect.InvocationTargetException && c.getCause() != null) c = c.getCause();
        String m = c.getMessage();
        return c.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : " (" + (m.length() > 80 ? m.substring(0, 80) : m) + ")");
    }
}
