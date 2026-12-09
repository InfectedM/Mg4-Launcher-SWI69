package com.mg4.launcher.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.Diag;
import com.mg4.launcher.svc.VehicleClient;

/**
 * "Turn off the car" (ported from upstream 0.4.6): Settings → Car and, if chosen, a button in the bottom bar.
 * Only in P and stopped: the gear is checked before showing the confirmation and {@link VehicleClient#powerOff} reads
 * it again right before the command. The confirmation sits in a box at the bottom; if nothing is touched, after 8
 * seconds it counts as "Cancel".
 */
public final class PowerOff {
    private static final long CONFIRM_MS = 8_000, NOTICE_MS = 4_000;
    /** Warning red already used by the launcher (✗ in the function check). */
    static final int DANGER = 0xFFE5484D;

    private PowerOff() {}

    public static void ask(FrameLayout root, Theme t, VehicleClient v) {
        if (v == null || root == null) return;
        VehicleClient.State s = v.last();
        boolean parked = s.gear == VehicleClient.GEAR_P && !Float.isNaN(s.speedKmh) && Math.abs(s.speedKmh) < 1f;
        if (!parked) {
            Diag.put("car.powerOff", "requested · gear " + VehicleClient.gearName(s.gear) + " · speed "
                    + (Float.isNaN(s.speedKmh) ? "not read" : String.valueOf(Math.round(s.speedKmh))) + " · not in P or moving: no confirmation shown");
            bottom(root, t, L.s(R.string.power_off_not_p), "", null, null, NOTICE_MS, null);
            return;
        }
        bottom(root, t, L.s(R.string.power_off_q), L.s(R.string.power_off_msg), L.s(R.string.btn_cancel),
                L.s(R.string.power_off_btn), CONFIRM_MS, () -> v.powerOff(res -> {
                    if (VehicleClient.POWER_SENT.equals(res)) return;
                    int msg = VehicleClient.POWER_NOT_P.equals(res) ? R.string.power_off_not_p
                            : VehicleClient.POWER_UNAVAILABLE.equals(res) ? R.string.power_off_unavailable : R.string.power_off_failed;
                    if (root.isAttachedToWindow()) bottom(root, t, L.s(msg), "", null, null, NOTICE_MS, null);
                }));
    }

    /**
     * Confirmation in a box at the bottom, for car commands that cannot be undone. Red main button; if nothing is
     * touched within timeoutMs it counts as "Cancel". ok = null: only a message that closes by itself.
     */
    static void bottom(FrameLayout root, Theme t, String title, String msg, String cancel, String ok, long timeoutMs, Runnable onOk) {
        Context c = root.getContext();
        FrameLayout dim = new FrameLayout(c);
        dim.setBackgroundColor(t.day ? 0x66000000 : 0xB3000000);
        dim.setClickable(true);
        Runnable close = () -> {
            if (dim.getParent() != null) ((ViewGroup) dim.getParent()).removeView(dim);
        };
        dim.setOnClickListener(v -> close.run());
        LinearLayout card = Ui.row(c);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(Ui.round(t.panel, Ui.dp(c, 28)));
        card.setPadding(Ui.dp(c, 36), Ui.dp(c, 26), Ui.dp(c, 28), Ui.dp(c, 26));
        card.setClickable(true);
        LinearLayout texts = Ui.column(c);
        texts.addView(Ui.text(c, title, Ui.ts(26), t.text, Ui.MEDIUM));
        if (msg != null && !msg.isEmpty()) {
            TextView m = Ui.text(c, msg, Ui.ts(18), t.sub, Ui.REGULAR);
            texts.addView(m, Ui.margins(new LinearLayout.LayoutParams(-1, -2), 0, Ui.dp(c, 6), 0, 0));
        }
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        if (cancel != null) {
            card.addView(button(c, t, cancel, t.chip, t.text, v -> close.run()), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 24), 0, 0, 0));
        }
        if (ok != null) {
            card.addView(button(c, t, ok, DANGER, 0xFFFFFFFF, v -> {
                close.run();
                onOk.run();
            }), Ui.margins(Ui.lp(-2, Ui.tp(c, 60)), Ui.dp(c, 12), 0, 0, 0));
        }
        dim.addView(card, Ui.margins(new FrameLayout.LayoutParams(Ui.dp(c, 1180), -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL),
                0, 0, 0, Ui.dp(c, 40)));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        dim.postDelayed(close, timeoutMs);
    }

    private static TextView button(Context c, Theme t, String text, int bg, int fg, View.OnClickListener l) {
        TextView b = Ui.text(c, text, Ui.ts(20), fg, Ui.MEDIUM);
        b.setGravity(Gravity.CENTER);
        b.setPadding(Ui.tp(c, 28), 0, Ui.tp(c, 28), 0);
        b.setBackground(Ui.pressable(c, bg, 16 * Ui.K, t));
        b.setClickable(true);
        b.setOnClickListener(l);
        return b;
    }
}
