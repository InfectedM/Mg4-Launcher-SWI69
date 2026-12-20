package android.car;

import android.content.Context;
import android.content.ServiceConnection;

/** Reflection target for the JVM climate test only. Never packaged in the launcher. */
public final class Car {
    public static int active;
    public static Car latest;
    public static boolean fail;
    public ServiceConnection service;

    public static Car createCar(Context context, ServiceConnection conn) {
        latest = new Car();
        latest.service = conn;
        return latest;
    }

    public void connect() {
        active++;
        if (fail) throw new IllegalStateException("service lost");
    }

    public void disconnect() { active--; }
    public Car getCarManager(String name) { return this; }
    public float getFloatProperty(int property, int area) { return 10f; }
}
