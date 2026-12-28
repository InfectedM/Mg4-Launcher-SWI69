package com.mg4.launcher;

import android.content.Context;

import com.mg4.launcher.svc.ConnClient;
import com.mg4.launcher.svc.DongleWatch;
import com.mg4.launcher.svc.DriveProfiles;
import com.mg4.launcher.svc.MediaClient;
import com.mg4.launcher.svc.RetroNet;
import com.mg4.launcher.svc.SelfCheck;
import com.mg4.launcher.svc.VehicleClient;
import com.mg4.launcher.svc.Updater;
import com.mg4.launcher.svc.WirelessCharge;

/**
 * Process-owned connections shared with the built-in radio, energy screen and background
 * monitors. Only the current home owns the UI listeners. All lifecycle calls are on main.
 */
public final class LauncherServices {
    private static LauncherServices instance;

    static LauncherServices get(Context context) {
        if (instance == null) instance = new LauncherServices(context.getApplicationContext());
        return instance;
    }

    final VehicleClient vehicle;
    final MediaClient media;
    final ConnClient conn;
    final Updater updater;
    private final Context app;
    private Object owner;
    private boolean started;
    private boolean visible;

    private LauncherServices(Context app) {
        this.app = app;
        vehicle = early != null ? early : new VehicleClient(app);
        conn = new ConnClient(app);
        updater = new Updater(app);
        media = new MediaClient(app); // owns the single StationLogos worker and LogoPacks listener
        media.setVehicle(vehicle);
        SelfCheck.bind(vehicle, media);
        WirelessCharge.start(vehicle);
        RetroNet.start(app, vehicle);
        DriveProfiles.start(app, vehicle);
    }

    /** HOME and an explicit launch can coexist in separate Android tasks. */
    boolean claim(Object token) {
        if (owner == token) return false;
        owner = token;
        updater.setHomeAttached(true);
        return true;
    }

    boolean owns(Object token) {
        return owner == token;
    }

    /** Defer the initial connections until the view has attached. Never replay power-on on recreation. */
    boolean startOnce(Object token) {
        if (owner != token || !visible || started) return false;
        started = true;
        vehicle.start();
        conn.start();
        media.start();
        DongleWatch.get(app, media).start();
        return true;
    }

    /** Vehicle connection made by {@link #background}, taken over by the home when it opens. */
    private static VehicleClient early;

    /**
     * The launcher restarted while another app is in use: the home stays closed, but closing the windows, the reverse gear
     * safety net and automatic brightness must go on. Only the vehicle is connected: no music, phone or start profile,
     * which would act by themselves in the middle of a trip. Main thread; does nothing if the home is there.
     */
    public static void background(Context context) {
        if (instance != null || early != null) return;
        Context c = context.getApplicationContext();
        com.mg4.launcher.ui.Prefs prefs = new com.mg4.launcher.ui.Prefs(c);
        com.mg4.launcher.L.init(c, prefs.language());   // texts of the window warnings
        early = new VehicleClient(c);
        RetroNet.start(c, early);
        early.start();
        early.pause();   // one reading when connected, then no polling: as with the home covered
        com.mg4.launcher.svc.Windows.get(c).start();
        com.mg4.launcher.svc.AutoBrightness.get(c);
        com.mg4.launcher.svc.Diag.put("startup.background", "launcher restarted behind another app: vehicle connected without the home");
    }

    void resume(Object token) {
        if (owner != token) return;
        visible = true;
        vehicle.resume();
        conn.resume();
        media.resume();
        WirelessCharge.resume();
    }

    void pause(Object token) {
        if (owner != token) return;
        visible = false;
        vehicle.pause();
        conn.pause();
        media.pause(); // the radio screen may still need polling
        WirelessCharge.pause();
    }

    boolean release(Object token) {
        if (owner != token) return false;
        pause(token);
        vehicle.setListener(null);
        conn.setListener(null);
        media.setListener(null);
        updater.setHomeAttached(false);
        owner = null;
        return true;
    }
}
