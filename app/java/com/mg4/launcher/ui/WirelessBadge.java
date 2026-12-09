package com.mg4.launcher.ui;

import android.content.Context;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.WirelessCharge;

/**
 * Upstream 0.6.9/0.7.0: phone on the wireless charging pad, first icon of the status pill (before Bluetooth and Wi-Fi).
 * Shown only while the pad charges or warns; with a warning the icon is orange and a tap says why.
 */
final class WirelessBadge implements WirelessCharge.Listener {
    private final Context ctx;
    private final Theme t;
    private final ImageView icon;
    private final Runnable relayout;
    private int value = Integer.MIN_VALUE;

    /** relayout: called after the icon appears or disappears (the pill recomputes its margins). */
    WirelessBadge(Context c, Theme t, Runnable relayout) {
        ctx = c;
        this.t = t;
        this.relayout = relayout;
        icon = Ui.icon(c, R.drawable.ic_phone_charge, t.text, 22);
        icon.setVisibility(View.GONE);
        icon.setContentDescription(L.s(R.string.wl_icon_desc));
        icon.setOnClickListener(v -> {
            String why = reason(value);
            if (why != null) Toast.makeText(ctx, why, Toast.LENGTH_LONG).show();
        });
        icon.setClickable(false);
    }

    ImageView view() {
        return icon;
    }

    boolean shown() {
        return icon.getVisibility() == View.VISIBLE;
    }

    void attach() {
        WirelessCharge.setListener(this);
    }

    void detach() {
        WirelessCharge.clearListener(this);
    }

    @Override
    public void onWireless(int v) {
        value = v;
        int st = WirelessCharge.shownState(v);
        boolean warn = st == WirelessCharge.WARNING;
        icon.setImageResource(warn ? R.drawable.ic_phone_warn : R.drawable.ic_phone_charge);
        icon.setColorFilter(warn ? t.heat : t.text);
        icon.setClickable(warn);
        // foreign object: a short message once per process
        if (v == 5 && st == WirelessCharge.WARNING && WirelessCharge.takeFodToast())
            Toast.makeText(ctx, L.s(R.string.wl_fod), Toast.LENGTH_LONG).show();
        boolean show = st != WirelessCharge.HIDDEN;
        if (show == shown()) return;
        icon.setVisibility(show ? View.VISIBLE : View.GONE);
        relayout.run();
    }

    /** Reason of the warning (values 3-7), null if there is none. */
    static String reason(int v) {
        switch (v) {
            case 3: return L.s(R.string.wl_over_voltage);
            case 4: return L.s(R.string.wl_low_voltage);
            case 5: return L.s(R.string.wl_fod);
            case 6: return L.s(R.string.wl_over_temp);
            case 7: return L.s(R.string.wl_fault);
            default: return null;
        }
    }
}
