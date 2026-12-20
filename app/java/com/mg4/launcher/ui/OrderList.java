package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;

/**
 * List with a switch per item and the order changed by dragging the "≡" handle on the left (ported from upstream
 * 0.6.0, "buttons under the car"). order = all items to show (already filtered on those the car has), on = the items
 * switched on, max = how many can be on. At every change the items switched on are saved in the list order.
 */
final class OrderList {

    interface OnOrder {
        void saved(java.util.List<String> visible);
    }

    private OrderList() {}

    static LinearLayout build(Context c, Theme t, java.util.List<String> order, java.util.Map<String, String> names,
                              java.util.Set<String> on, int max, OnOrder cb) {
        LinearLayout box = Ui.column(c);
        Runnable save = () -> {
            java.util.List<String> out = new java.util.ArrayList<>();
            for (int i = 0; i < box.getChildCount(); i++) {
                Object id = box.getChildAt(i).getTag();
                if (id instanceof String && on.contains(id)) out.add((String) id);
            }
            cb.saved(out);
        };
        for (String id : order) {
            LinearLayout r = Ui.row(c);
            r.setTag(id);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(Ui.tp(c, 84));
            r.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 28), Ui.dp(c, 6));
            r.setBackground(Ui.round(t.chip, 0));
            TextView handle = Ui.text(c, "≡", 34, t.sub, Ui.REGULAR);
            handle.setGravity(Gravity.CENTER);
            handle.setContentDescription(L.s(R.string.order_drag));
            r.addView(handle, Ui.lp(Ui.tp(c, 64), Ui.tp(c, 64)));
            TextView nm = Ui.text(c, names.get(id), 22, t.text, Ui.REGULAR);
            r.addView(nm, Ui.margins(Ui.lpWeight(0, -2, 1), Ui.dp(c, 8), 0, Ui.dp(c, 16), 0));
            Switch sw = new Switch(c, t, on.contains(id));
            sw.setContentDescription(names.get(id));
            sw.setOnClickListener(v -> {
                boolean want = !sw.on;
                if (want && on.size() >= max) {
                    android.widget.Toast.makeText(c, L.f(R.string.order_max, max), android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                sw.set(want);
                if (want) on.add(id);
                else on.remove(id);
                save.run();
            });
            r.addView(sw, Ui.lp(Ui.tp(c, 76), Ui.tp(c, 44)));
            handle.setOnTouchListener(dragger(c, box, r, save));
            box.addView(r, new LinearLayout.LayoutParams(-1, -2));
        }
        return box;
    }

    /**
     * Dragging a row: it follows the finger, the others move to make room; on release it goes to its new place (the
     * views move only when the gesture is over, so the touch is not interrupted).
     */
    private static View.OnTouchListener dragger(Context c, LinearLayout box, View row, Runnable save) {
        final float[] down = {0};
        final int[] start = {0}, target = {0};
        return (v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = e.getRawY();
                    start[0] = box.indexOfChild(row);
                    target[0] = start[0];
                    row.setElevation(Ui.dp(c, 8));
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dy = e.getRawY() - down[0];
                    int h = Math.max(1, row.getHeight());
                    row.setTranslationY(dy);
                    target[0] = Math.max(0, Math.min(box.getChildCount() - 1, start[0] + Math.round(dy / h)));
                    for (int i = 0; i < box.getChildCount(); i++) {
                        View o = box.getChildAt(i);
                        if (o == row) continue;
                        float shift = start[0] < i && i <= target[0] ? -h : target[0] <= i && i < start[0] ? h : 0;
                        o.setTranslationY(shift);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    for (int i = 0; i < box.getChildCount(); i++) box.getChildAt(i).setTranslationY(0);
                    row.setElevation(0);
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                    if (e.getActionMasked() == MotionEvent.ACTION_CANCEL) return true;
                    int to = target[0], from = start[0];
                    if (to != from) box.post(() -> {
                        box.removeView(row);
                        box.addView(row, to);
                        save.run();
                    });
                    return true;
                }
                default:
                    return true;
            }
        };
    }

    /** Switch drawn like the settings ones (on = text colour, off = track with a t.sub outline). */
    private static final class Switch extends View {
        private final Theme t;
        boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Switch(Context c, Theme t, boolean on) {
            super(c);
            this.t = t;
            this.on = on;
            setClickable(true);
        }

        void set(boolean v) {
            on = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight(), pad = h * 4f / 44f, d = h - 2 * pad;
            if (on) {
                r.set(0, 0, w, h);
                p.setStyle(Paint.Style.FILL);
                p.setColor(t.text);
                cv.drawRoundRect(r, h / 2, h / 2, p);
            } else {
                float sw = Ui.dp(getContext(), 2);
                r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2);
                p.setStyle(Paint.Style.FILL);
                p.setColor(t.chip);
                cv.drawRoundRect(r, h / 2, h / 2, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(sw);
                p.setColor(t.sub);
                cv.drawRoundRect(r, h / 2, h / 2, p);
                p.setStyle(Paint.Style.FILL);
            }
            p.setColor(on ? t.panel : t.sub);
            float cx = on ? w - pad - d / 2 : pad + d / 2;
            cv.drawCircle(cx, h / 2, d / 2, p);
        }
    }
}
