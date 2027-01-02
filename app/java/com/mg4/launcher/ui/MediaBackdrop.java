package com.mg4.launcher.ui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.TransitionDrawable;
import android.view.View;

/**
 * Background of the whole media panel, like tinted glass: the cover, blurred and with strong colours, clearer on the left
 * (around the sharp cover), and a soft light from above. Behind the text the glass is never too bright (night) or too
 * dark (day). Without a cover, the soft gradient of the theme under the same light.
 */
final class MediaBackdrop {
    /** Side of the blurred copy: small on purpose, the enlargement adds to the blur and costs almost nothing. */
    private static final int SIZE = 64, RADIUS = 5, FADE_MS = 320;
    /** Side of the tinted copy: finer, so the fade to the text shows no steps. */
    private static final int OUT = 2 * SIZE;
    static final int DAY_BASE = 0xFFF4F8FC, NIGHT_BASE = 0xFF0D1929;
    /** Opacity of the theme colour over the cover: at the left edge, where the text starts and at the right edge. */
    static final float VEIL_LEFT = .18f, VEIL_TEXT = .52f, VEIL_RIGHT = .62f;
    /** Luminance (0 to 1) of the glass behind the text, whatever the cover: at least this by day, at most this by night. */
    static final float DAY_MIN = .72f, NIGHT_MAX = .036f;
    /** More colour than the cover has: the veil takes some away. */
    private static final float VIVID = 1.4f;
    /** Opacity of the white light at the top edge; gone at half the height. */
    static final int DAY_LIGHT = 0x66, NIGHT_LIGHT = 0x14;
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
        shown = lit(theme.mediaBackground());
        host.setBackground(shown);
    }

    /** Called on every track change; works only when the cover is another one. */
    void show(Bitmap next, float textFrom) {
        if (next == art && (next == null || textFrom == this.textFrom)) return;
        art = next;
        this.textFrom = textFrom;
        Bitmap soft = next == null ? null : soften(next, theme.day, textFrom);
        Drawable to = lit(soft == null ? theme.mediaBackground() : new Cover(soft));
        if (host.isShown()) {
            TransitionDrawable fade = new TransitionDrawable(new Drawable[]{shown, to});
            setBackground(fade);
            fade.startTransition(FADE_MS);
            // the transition keeps drawing the old cover below the new one, and it would show on the rounded corners
            host.postDelayed(() -> {
                if (shown == to) setBackground(to);
            }, FADE_MS + 80);
        } else setBackground(to);
        shown = to;
    }

    /** The light of the glass: only from above and without a line around the panel. */
    private Drawable lit(Drawable base) {
        int white = (theme.day ? DAY_LIGHT : NIGHT_LIGHT) << 24 | 0xFFFFFF;
        return new LayerDrawable(new Drawable[]{base, new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{white, 0x00FFFFFF, 0x00FFFFFF})});
    }

    /** A new background may replace the padding of the view: keep it. */
    private void setBackground(Drawable d) {
        int l = host.getPaddingLeft(), t = host.getPaddingTop(), r = host.getPaddingRight(), b = host.getPaddingBottom();
        host.setBackground(d);
        host.setPadding(l, t, r, b);
    }

    private static Bitmap soften(Bitmap art, boolean day, float textFrom) {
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
            out.setPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
            Bitmap glass = Bitmap.createBitmap(OUT, OUT, Bitmap.Config.ARGB_8888);
            new Canvas(glass).drawBitmap(out, null, new Rect(0, 0, OUT, OUT), new Paint(Paint.FILTER_BITMAP_FLAG));
            px = new int[OUT * OUT];
            glass.getPixels(px, 0, OUT, 0, 0, OUT, OUT);
            for (int i = 0; i < px.length; i++) px[i] = tint(px[i], (i % OUT + .5f) / OUT, textFrom, day);
            glass.setPixels(px, 0, OUT, 0, 0, OUT, OUT);
            return glass;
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

    /** Colour of the glass at x (0 to 1) over this colour of the cover. */
    static int tint(int cover, float x, float textFrom, boolean day) {
        int glass = mix(vivid(cover), day ? DAY_BASE : NIGHT_BASE, veil(x, textFrom));
        float limit = rise(x, textFrom);
        // by night a white cover must not glare at the left edge either
        return mix(glass, readable(glass, day), day ? limit : .4f + .6f * limit);
    }

    /** 0 at the left edge, 1 from the start of the text: a soft start and end, so no edge shows. */
    private static float rise(float x, float textFrom) {
        float k = Math.max(0, Math.min(1, x / textFrom));
        return k * k * (3 - 2 * k);
    }

    /** Opacity of the theme colour at x (0 to 1), never less behind the text. */
    static float veil(float x, float textFrom) {
        if (x >= textFrom) return VEIL_TEXT + (VEIL_RIGHT - VEIL_TEXT) * (x - textFrom) / (1 - textFrom);
        return VEIL_LEFT + (VEIL_TEXT - VEIL_LEFT) * rise(x, textFrom);
    }

    private static int vivid(int c) {
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        float grey = .2126f * r + .7152f * g + .0722f * b;
        return pack(grey + (r - grey) * VIVID, grey + (g - grey) * VIVID, grey + (b - grey) * VIVID);
    }

    /** The same hue within the luminance limit of the theme: by night with less light, by day closer to white. */
    static int readable(int c, boolean day) {
        float r = LINEAR[c >> 16 & 255], g = LINEAR[c >> 8 & 255], b = LINEAR[c & 255];
        float light = .2126f * r + .7152f * g + .0722f * b;
        if (day ? light >= DAY_MIN : light <= NIGHT_MAX) return c;
        if (!day) {
            // the strongest channel leads as the light goes down: yellow turns to amber, not to olive
            float lead = .85f * (1 - NIGHT_MAX / light), top = Math.max(r, Math.max(g, b));
            r *= 1 - lead + lead * r * r / (top * top);
            g *= 1 - lead + lead * g * g / (top * top);
            b *= 1 - lead + lead * b * b / (top * top);
            float k = NIGHT_MAX / (.2126f * r + .7152f * g + .0722f * b);
            return pack(encode(r * k), encode(g * k), encode(b * k));
        }
        float k = (DAY_MIN - light) / (1 - light);
        return pack(encode(r + (1 - r) * k), encode(g + (1 - g) * k), encode(b + (1 - b) * k));
    }

    /** sRGB channel to linear light, and back (0 to 255). */
    private static final float[] LINEAR = new float[256], ENCODED = new float[8193];
    static {
        for (int i = 0; i < 256; i++) {
            double v = i / 255.0;
            LINEAR[i] = (float) (v <= .04045 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4));
        }
        for (int i = 0; i < ENCODED.length; i++) {
            double v = i / (double) (ENCODED.length - 1);
            ENCODED[i] = (float) (255 * (v <= .0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - .055));
        }
    }

    private static float encode(float v) {
        return ENCODED[Math.max(0, Math.min(ENCODED.length - 1, Math.round(v * (ENCODED.length - 1))))];
    }

    private static int pack(float r, float g, float b) {
        return 0xFF000000 | channel(r) << 16 | channel(g) << 8 | channel(b);
    }

    private static int channel(float v) {
        return Math.max(0, Math.min(255, Math.round(v)));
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
