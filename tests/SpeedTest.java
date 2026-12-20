package com.mg4.launcher.climate;

import android.car.Car;

public final class SpeedTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        Speed speed = new Speed(null);
        Car old = null;
        for (int i = 0; i < 20; i++) {
            speed.connect();
            speed.connect();
            check(Car.active == 1);
            if (old != null) old.service.onServiceConnected(null, null);
            check(Float.isNaN(speed.kmh()));
            Car car = Car.latest;
            car.service.onServiceConnected(null, null);
            if (old != null) old.service.onServiceDisconnected(null);
            check(speed.kmh() == 36f);
            car.service.onServiceDisconnected(null);
            check(Float.isNaN(speed.kmh()));
            car.service.onServiceConnected(null, null);
            check(speed.kmh() == 36f);
            speed.disconnect();
            speed.disconnect();
            car.service.onServiceConnected(null, null);
            check(Car.active == 0 && Float.isNaN(speed.kmh()));
            old = car;
        }
        Car.fail = true;
        speed.connect();
        check(Car.active == 0 && Float.isNaN(speed.kmh()));
        System.out.println("20 speed reader lifecycles, stale callbacks and failed binding passed");
    }
}
