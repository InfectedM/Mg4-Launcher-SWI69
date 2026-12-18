package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.mg4.launcher.R;
import com.mg4.launcher.svc.VehicleClient;

/** Read-only overlays on the MG4 side profile. */
final class VehicleStatus extends View {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable plug;
    private final View chargingVideo;
    private boolean plugged, frontFog, rearFog;

    VehicleStatus(Context context, ChargeAnimView chargingVideo) {
        super(context);
        this.chargingVideo = chargingVideo;
        chargingVideo.setVisibilityListener(this::invalidate);
        plug = context.getDrawable(R.drawable.ic_plug).mutate();
        plug.setTint(0xffffffff);
        plug.setBounds(-24, -24, 24, 24);
    }

    void update(VehicleClient.State state, boolean cable) {
        boolean fog = state.connected && state.frontFog == 1;
        boolean tail = state.connected && state.rearFog == 1;
        if (cable == plugged && fog == frontFog && tail == rearFog) return;
        plugged = cable;
        frontFog = fog;
        rearFog = tail;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        if (!plugged && !frontFog && !rearFog) return;
        if (chargingVideo.getVisibility() != VISIBLE) {
            int w = getWidth(), h = getHeight() - getPaddingTop();
            float scale = CarView.photoScale(w, h);
            c.save();
            c.translate((w - 958 * scale) / 2f, getPaddingTop() + (h - 360 * scale) / 2f - .02f * h);
            c.scale(scale, scale);
            if (frontFog) lamp(c, 44, 248, 0xfffff1be);
            if (rearFog) lamp(c, 927, 256, 0xffff332b);
            if (plugged) {
                c.translate(839, 149);
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(0xff073c42);
                c.drawCircle(0, 0, 35, pen);
                pen.setStyle(Paint.Style.STROKE);
                pen.setColor(0xff79f4df);
                pen.setStrokeWidth(4);
                c.drawCircle(0, 0, 34, pen);
                plug.draw(c);
            }
            c.restore();
        }
    }

    private void lamp(Canvas c, float x, float y, int color) {
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(color);
        pen.setAlpha(70);
        c.drawCircle(x, y, 23, pen);
        pen.setColor(color);
        c.drawCircle(x, y, 10, pen);
    }
}
