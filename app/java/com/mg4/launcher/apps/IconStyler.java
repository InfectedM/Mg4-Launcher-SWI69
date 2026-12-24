package com.mg4.launcher.apps;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.util.LruCache;

/** Original app artwork at a fixed resolution, bounded to 96 icons (about 3.4 MiB). */
public final class IconStyler {
    private static final int SIZE = 96;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(96);

    private IconStyler() {}

    public static void clearCache() {
        CACHE.evictAll();
    }

    /** Package changes can also replace artwork without changing the version code. */
    public static void invalidate(String pkg) {
        if (pkg == null) {
            clearCache();
            return;
        }
        String prefix = pkg + "/";
        for (String key : CACHE.snapshot().keySet()) if (key.startsWith(prefix)) CACHE.remove(key);
    }

    public static Bitmap cached(String key) {
        return CACHE.get(key);
    }

    /** Called on a drawer worker. Never hold the cache lock while loading a package or drawing. */
    public static Bitmap load(String key, AppCatalog catalog, AppCatalog.App app) {
        Bitmap cached = cached(key);
        if (cached != null) return cached;
        Drawable icon = catalog.originalIcon(app);
        if (icon == null) return null;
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
