package com.mg4.launcher.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Stationary horizon behind the vehicle, scaled with its available space. */
final class OrbitalSurface extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path ridge = new Path();
    private final boolean day;
    private RadialGradient sky;
    private LinearGradient sun;

    OrbitalSurface(Context context, boolean day) {
        super(context);
        this.day = day;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        if (w == 0 || h == 0) return;
        sky = new RadialGradient(w * .53f, h * .53f, w * .51f,
                day ? new int[]{0xFFFFF1CF, 0xFFFADCC7, 0xFFBDD9EE, 0xFFD4E0EF, 0xFFD4E0EF}
                        : new int[]{0xFFFFAA82, 0xFF916593, 0xFF384569, 0xFF101A2D, 0xFF091220},
                new float[]{0, .28f, .52f, .85f, 1}, Shader.TileMode.CLAMP);
        sun = new LinearGradient(0, h * .09f, 0, h * .65f, 0xFFFFE6B7, 0xFFFF815F, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        paint.setShader(sky);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(sun);
        canvas.drawCircle(w * .53f, h * .41f, Math.min(w * .21f, h * .32f), paint);
        paint.setShader(null);
        for (int layer = 0; layer < 5; layer++) {
            ridge.rewind();
            ridge.moveTo(0, h);
            for (int x = 0; x <= w + 3; x += 4) {
                double u = (double) x / w;
                double wave = Math.sin(u * 11 + layer * 1.8) * .049 + Math.cos(u * 23 + layer) * .025
                        + Math.sin(u * 61 + layer * 8) * .009;
                ridge.lineTo(x, (float) (h * (.56 + .075 * layer - .46 * Math.abs(u - .5) + wave)));
            }
            ridge.lineTo(w, h);
            ridge.close();
            paint.setColor(day ? android.graphics.Color.rgb(166 - layer * 14, 190 - layer * 12, 214 - layer * 8)
                    : android.graphics.Color.rgb(92 - layer * 20, 72 - layer * 13, 118 - layer * 20));
            canvas.drawPath(ridge, paint);
        }
        paint.setColor(day ? 0xFFD4E0EF : 0xFF091220);
        canvas.drawRect(0, h * .94f, w, h, paint);
        if (!day) canvas.drawColor(0x77061124);
    }
}
