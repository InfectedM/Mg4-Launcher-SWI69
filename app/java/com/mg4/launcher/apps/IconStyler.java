package com.mg4.launcher.apps;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.drawable.Drawable;

import java.util.HashMap;
import java.util.Map;

/** Cache installed apps at a consistent resolution, keeping their original artwork. */
public final class IconStyler {
    private static final int SIZE = 96;
    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    private IconStyler() {}

    public static synchronized void clearCache() {
        CACHE.clear();
    }

    public static synchronized Bitmap style(String key, Drawable icon) {
        Bitmap cached = CACHE.get(key);
        if (cached != null) return cached;
        Bitmap image = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        Path clip = new Path();
        clip.addRoundRect(0, 0, SIZE, SIZE, SIZE * .24f, SIZE * .24f, Path.Direction.CW);
        canvas.clipPath(clip);
        android.graphics.Rect bounds = icon.copyBounds();
        try {
            icon.setBounds(0, 0, SIZE, SIZE);
            icon.draw(canvas);
        } finally {
            icon.setBounds(bounds);
        }
        CACHE.put(key, image);
        return image;
    }
}
