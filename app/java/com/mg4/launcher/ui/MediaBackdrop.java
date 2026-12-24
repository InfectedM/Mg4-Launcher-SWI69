package com.mg4.launcher.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.TransitionDrawable;
import android.view.View;

/**
 * Background of the whole media panel: the cover, blurred, clearer on the left (around the sharp cover) and fading into
 * the theme colour behind the text. Without a cover, the soft gradient of the theme.
 */
final class MediaBackdrop {
    /** Side of the blurred copy: small on purpose, the enlargement adds to the blur and costs almost nothing. */
    private static final int SIZE = 64, RADIUS = 5, FADE_MS = 320;
    static final int DAY_BASE = 0xFFF4F8FC, NIGHT_BASE = 0xFF0D1929;
    /** Opacity of the theme colour over the cover: at the left edge, where the text starts and at the right edge. */
    static final float VEIL_LEFT = .30f, VEIL_TEXT = .86f, VEIL_RIGHT = .93f;
    /** Where the text starts, as a part of the panel width: phone player (large cover) and the other sources. */
    static final float PHONE_TEXT = .46f, STANDARD_TEXT = .24f;

    private final View host;
    private final Theme theme;
    private Bitmap art;
    private float textFrom;
    private Drawable shown;

    MediaBackdrop(View host, Theme theme) {
        this.host = host;
        this.theme = theme;
        shown = theme.mediaBackground();
        host.setBackground(shown);
    }

    /** Called on every track change; works only when the cover is another one. */
    void show(Bitmap next, float textFrom) {
        if (next == art && (next == null || textFrom == this.textFrom)) return;
        art = next;
        this.textFrom = textFrom;
        Bitmap soft = next == null ? null : soften(next, theme.day ? DAY_BASE : NIGHT_BASE, textFrom);
        Drawable to = soft == null ? theme.mediaBackground() : new Cover(soft);
        if (host.isShown()) {
            TransitionDrawable fade = new TransitionDrawable(new Drawable[]{shown, to});
            setBackground(fade);
            fade.startTransition(FADE_MS);
        } else setBackground(to);
        shown = to;
    }

    /** A new background may replace the padding of the view: keep it. */
    private void setBackground(Drawable d) {
        int l = host.getPaddingLeft(), t = host.getPaddingTop(), r = host.getPaddingRight(), b = host.getPaddingBottom();
        host.setBackground(d);
        host.setPadding(l, t, r, b);
    }

    private static Bitmap soften(Bitmap art, int base, float textFrom) {
        try {
            if (art.isRecycled()) return null;
            // hardware bitmaps cannot be read or drawn by the CPU
            Bitmap src = art.getConfig() == Bitmap.Config.HARDWARE ? art.copy(Bitmap.Config.ARGB_8888, false) : art;
            Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            canvas.drawColor(Color.BLACK);   // covers with transparency
            int side = Math.min(src.getWidth(), src.getHeight()), x = (src.getWidth() - side) / 2, y = (src.getHeight() - side) / 2;
            canvas.drawBitmap(src, new Rect(x, y, x + side, y + side), new Rect(0, 0, SIZE, SIZE), new Paint(Paint.FILTER_BITMAP_FLAG));
            int[] px = new int[SIZE * SIZE];
            out.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
            for (int i = 0; i < 2; i++) px = blur(blur(px, SIZE, RADIUS, true), SIZE, RADIUS, false);
            for (int i = 0; i < px.length; i++) px[i] = mix(px[i], base, veil((i % SIZE + .5f) / SIZE, textFrom));
            out.setPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
            return out;
        } catch (RuntimeException | OutOfMemoryError e) {
            com.mg4.launcher.svc.Diag.error("media.backdrop", e.toString());
            return null;
        }
    }

    /** One box blur pass over a square opaque image, along the rows or the columns; the edges repeat. */
    static int[] blur(int[] px, int size, int radius, boolean rows) {
        int[] out = new int[px.length];
        int n = 2 * radius + 1;
        for (int line = 0; line < size; line++) for (int i = 0; i < size; i++) {
            int r = 0, g = 0, b = 0;
            for (int k = i - radius; k <= i + radius; k++) {
                int at = Math.max(0, Math.min(size - 1, k));
                int p = rows ? px[line * size + at] : px[at * size + line];
                r += p >> 16 & 255;
                g += p >> 8 & 255;
                b += p & 255;
            }
            out[rows ? line * size + i : i * size + line] = 0xFF000000 | r / n << 16 | g / n << 8 | b / n;
        }
        return out;
    }

    /** Opacity of the theme colour at x (0 to 1): a soft start and end, so no edge shows, and never less behind the text. */
    static float veil(float x, float textFrom) {
        if (x >= textFrom) return VEIL_TEXT + (VEIL_RIGHT - VEIL_TEXT) * (x - textFrom) / (1 - textFrom);
        float k = Math.max(0, x) / textFrom;
        return VEIL_LEFT + (VEIL_TEXT - VEIL_LEFT) * k * k * (3 - 2 * k);
    }

    static int mix(int color, int over, float a) {
        int out = 0xFF000000;
        for (int shift = 0; shift <= 16; shift += 8)
            out |= Math.round((color >> shift & 255) * (1 - a) + (over >> shift & 255) * a) << shift;
        return out;
    }

    /** The veil is already in the picture: a single drawing, so the rounded corners of the panel stay clean. */
    private static final class Cover extends Drawable {
        private final Bitmap art;
        private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Rect source = new Rect();

        Cover(Bitmap art) {
            this.art = art;
        }

        @Override
        protected void onBoundsChange(Rect b) {
            if (b.isEmpty()) return;
            // always the full width, which carries the fade; the height is cropped at the centre
            int h = Math.max(1, Math.min(art.getHeight(), Math.round(art.getWidth() * b.height() / (float) b.width())));
            int y = (art.getHeight() - h) / 2;
            source.set(0, y, art.getWidth(), y + h);
        }

        @Override
        public void draw(Canvas canvas) {
            if (!getBounds().isEmpty()) canvas.drawBitmap(art, source, getBounds(), image);
        }

        @Override
        public void setAlpha(int a) {
            if (a == image.getAlpha()) return;
            image.setAlpha(a);
            invalidateSelf();
        }

        @Override
        public int getAlpha() {
            return image.getAlpha();
        }

        @Override
        public void setColorFilter(ColorFilter f) {
            image.setColorFilter(f);
        }

        @Override
        public int getOpacity() {
            return image.getAlpha() == 255 ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT;
        }
    }
}
