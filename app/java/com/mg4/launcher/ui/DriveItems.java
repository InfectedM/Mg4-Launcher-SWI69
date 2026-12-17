package com.mg4.launcher.ui;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.VehicleClient;

/**
 * Driving group of the bar (upstream 0.5.3 / 0.6.0): which items the car has, which ones the user chose to show
 * ({@link Prefs#driveItemsHidden()}), the indicator dots of the group button and the battery heating command.
 */
public final class DriveItems {
    /** Battery heating on: red tile and red dot (upstream warning red). */
    public static final int HEAT_RED = 0xFFE5484D;

    private static boolean heatBusy;

    private DriveItems() {}

    /** The car has this item (its state was read). */
    public static boolean available(VehicleClient.State s, String id) {
        switch (id) {
            case Prefs.DRV_LKA: return s.lka >= 0;
            case Prefs.DRV_OPD: return s.opd >= 0;
            case Prefs.DRV_ACC: return s.accTja >= 0;
            case Prefs.DRV_PEDAL: return s.pedal >= 0;
            case Prefs.DRV_MODE: return s.driveMode >= 0;
            case Prefs.DRV_REGEN: return s.regen >= 0;
            case Prefs.DRV_BAT_HEAT: return s.batHeat >= 0;
            // phase 5: Custom items only while the car is in Custom; profiles once at least one is saved
            case Prefs.DRV_CUSTOM: return s.driveMode == VehicleClient.MODE_CUSTOM && (s.powertrain >= 0 || s.steering >= 0);
            case Prefs.DRV_PROFILES: return com.mg4.launcher.svc.DriveProfiles.count() > 0;
            default: return false;
        }
    }

    /** The car has the item and the user did not hide it. */
    public static boolean shown(Prefs prefs, VehicleClient.State s, String id) {
        return available(s, id) && prefs.driveItemShown(id);
    }

    /** Mode and regeneration have dedicated controls outside the driving panel. */
    public static boolean hasPanelItems(Prefs prefs, VehicleClient.State s) {
        java.util.Set<String> hidden = prefs.driveItemsHidden();
        for (String id : Prefs.DRV_ALL) {
            if (Prefs.DRV_MODE.equals(id) || Prefs.DRV_REGEN.equals(id)) continue;
            if (!hidden.contains(id) && available(s, id)) return true;
        }
        return false;
    }

    /** Group button dots: one white dot per aid on (LKA, OPD, ACC/TJA), the 4th red one for battery heating. */
    public static void styleDots(LinearLayout dots, Prefs prefs, VehicleClient.State s) {
        java.util.Set<String> hidden = prefs.driveItemsHidden();
        int aids = (s.lka == 1 && !hidden.contains(Prefs.DRV_LKA) ? 1 : 0) + (s.opd == 1 && !hidden.contains(Prefs.DRV_OPD) ? 1 : 0)
                + ((s.accTja == 1 || s.accTja == 2) && !hidden.contains(Prefs.DRV_ACC) ? 1 : 0);
        boolean heat = s.batHeat == 1 && !hidden.contains(Prefs.DRV_BAT_HEAT);
        for (int i = 0; i < dots.getChildCount(); i++) {
            boolean on = i < 3 ? i < aids : heat;
            dots.getChildAt(i).setVisibility(on ? View.VISIBLE : View.GONE);
        }
    }

    /** Name of an item in the settings. */
    public static String name(String id) {
        switch (id) {
            case Prefs.DRV_LKA: return L.s(R.string.tile_lka) + " (LKA)";
            case Prefs.DRV_OPD: return "One Pedal";
            case Prefs.DRV_ACC: return L.s(R.string.tile_acc);
            case Prefs.DRV_PEDAL: return L.s(R.string.tile_pedal);
            case Prefs.DRV_MODE: return L.s(R.string.tile_drive_mode);
            case Prefs.DRV_REGEN: return L.s(R.string.tile_regen);
            case Prefs.DRV_CUSTOM: return L.s(R.string.prf_custom_items);
            case Prefs.DRV_PROFILES: return L.s(R.string.prf_title);
            default: return L.s(R.string.tile_bat_heat);
        }
    }

    /**
     * Battery heating tile (upstream 0.5.3): also while driving. One command at a time; the message tells the truth
     * when the car does not accept it. The launcher never turns it on by itself.
     */
    public static void toggleBatteryHeat(Context c, VehicleClient vehicle, String from) {
        if (vehicle == null || heatBusy) return;
        int cur = vehicle.last().batHeat;
        if (cur < 0) return;
        boolean want = cur != 1;
        heatBusy = true;
        Diag.put("battery.heating.tap", from + " · state " + (cur == 1 ? "on" : "off") + " · requested " + (want ? "on" : "off"));
        Context app = c.getApplicationContext();
        vehicle.setBatteryHeat(want, (state, result) -> {
            heatBusy = false;
            if (result == VehicleClient.HEAT_REFUSED)
                Toast.makeText(app, L.s(R.string.heat_refused), Toast.LENGTH_LONG).show();
            else if (result == VehicleClient.HEAT_OK && state == 1)
                Toast.makeText(app, L.s(R.string.bat_heat_on_hint), Toast.LENGTH_LONG).show();
        });
    }
}
