package com.mg4.launcher.svc;

import android.content.Context;
import android.provider.Settings;

/**
 * Upstream 0.6.x (SWI68 1.0.8): car colour for the other MG4 apps (e.g. MG4 Energia). The English colour name, as in
 * Prefs.CAR_COLORS ("Arctic White", "Piccadilly Blue"…), is written to Settings.Global "mg4_car_color" (the key is shared
 * with the other apps: never rename it). Needs WRITE_SECURE_SETTINGS (platform signature). Written only when the system
 * value differs: at startup and on every colour change in the settings. Local only, nothing leaves the car. Log car.color.
 */
public final class CarColorShare {
    public static final String KEY = "mg4_car_color";

    private CarColorShare() {}

    public static void publish(Context ctx, String name) {
        if (name == null || name.isEmpty()) return;
        Context c = ctx.getApplicationContext();
        new Thread(() -> {
            try {
                String cur = Settings.Global.getString(c.getContentResolver(), KEY);
                if (name.equals(cur)) return;
                boolean ok = Settings.Global.putString(c.getContentResolver(), KEY, name);
                Diag.put("car.color", ok ? name + " written to the system" : "writing " + name + " failed");
            } catch (Throwable e) {
                Diag.put("car.color", "error: " + e.getClass().getSimpleName());
            }
        }, "mg4-car-color").start();
    }
}
