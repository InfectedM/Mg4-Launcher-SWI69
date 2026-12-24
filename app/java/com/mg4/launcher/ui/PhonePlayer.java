package com.mg4.launcher.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.mg4.launcher.L;
import com.mg4.launcher.R;
import com.mg4.launcher.svc.MediaClient;

/** The larger phone artwork and timeline are independent of the radio's dial and favourites. */
final class PhonePlayer extends LinearLayout {
    private final Theme theme;
    private final MediaClient media;
    private final FrameLayout cover;
    private final ImageView current, previous;
    private final TextView source, artist, title, elapsed, total;
    private final LinearLayout details, timeline;
    private final SeekBar seek;
    private final Bars.Progress progress;
    private final View controls;
    private MediaClient.State track, dragging;
    private Bitmap artwork;
    private int layoutMode = -1;

    PhonePlayer(Context c, Theme t, MediaClient media, View controls, OnClickListener open) {
        super(c);
        theme = t;
        this.media = media;
        this.controls = controls;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(27), 0, dp(27), 0);
        cover = new FrameLayout(c);
        cover.setBackground(Ui.round(t.bg, dp(22)));
        cover.setClipToOutline(true);
        cover.setOnClickListener(open);
        current = image(c);
        previous = image(c);
        previous.setVisibility(GONE);
        addView(cover, Ui.lp(dp(328), dp(328)));

        details = Ui.column(c);
        addView(details, Ui.margins(Ui.lpWeight(0, -2, 1), dp(32), 0, 0, 0));
        source = Ui.oneLine(Ui.text(c, "", 17, t.day ? t.accent : 0xff9ddae9, Ui.MEDIUM));
        source.setLetterSpacing(.06f);
        details.addView(source, Ui.lp(-1, -2));
        int muted = t.day ? t.sub : 0xffc1d3e5;
        artist = Ui.oneLine(Ui.text(c, "", 28, muted, Ui.REGULAR));
        details.addView(artist, Ui.lp(-1, -2));
        title = Ui.text(c, "", 41, t.day ? t.text : 0xfff2f7fc, Ui.MEDIUM);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(title, Ui.margins(Ui.lp(-1, -2), 0, dp(5), 0, 0));

        timeline = Ui.column(c);
        // The same opaque track stays readable when a session provides time but no seek action.
        FrameLayout scrubber = new FrameLayout(c);
        progress = new Bars.Progress(c);
        progress.setColors(t.day ? t.track : 0xff647990, t.day ? t.accent : 0xff91e5f0);
        FrameLayout.LayoutParams line = new FrameLayout.LayoutParams(-1, dp(6), Gravity.CENTER_VERTICAL);
        line.leftMargin = line.rightMargin = dp(10);
        scrubber.addView(progress, line);
        seek = new SeekBar(c);
        seek.setMax(10000);
        seek.setSplitTrack(false);
        seek.setPadding(dp(10), 0, dp(10), 0);
        ColorStateList accent = ColorStateList.valueOf(t.day ? t.accent : 0xff91e5f0);
        seek.setProgressDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        seek.setThumbTintList(accent);
        scrubber.addView(seek, new FrameLayout.LayoutParams(-1, -1));
        seek.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && v.isEnabled())
                v.getParent().requestDisallowInterceptTouchEvent(true);
            if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) dragging = null;
            return false;
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { dragging = track; }
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                progress.setValue(value / (float) bar.getMax());
                if (!user || track == null || !track.canSeek()) return;
                elapsed.setText(HomeView.time(position(value)));
                // Accessibility and keyboard events do not begin a touch gesture.
                if (dragging == null && !bar.isPressed()) media.seekTo(track, position(value));
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (track != null && track.sameTrack(dragging)) media.seekTo(track, position(bar.getProgress()));
                dragging = null;
            }
        });
        timeline.addView(scrubber, Ui.lp(-1, dp(48)));
        LinearLayout times = Ui.row(c);
        times.setPadding(dp(10), 0, dp(10), 0);
        elapsed = Ui.text(c, "", 19, muted, Ui.REGULAR);
        total = Ui.text(c, "", 19, muted, Ui.REGULAR);
        times.addView(elapsed);
        times.addView(Ui.spacer(c));
        times.addView(total);
        timeline.addView(times, Ui.lp(-1, -2));
        details.addView(timeline, Ui.lp(-1, -2));
        details.addView(controls, Ui.lp(-1, -2));
    }

    private int dp(int value) { return Ui.dp(getContext(), value); }

    private ImageView image(Context c) {
        ImageView layer = new ImageView(c);
        layer.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        return layer;
    }

    @Override protected void onMeasure(int width, int height) {
        int h = MeasureSpec.getSize(height);
        int mode = h < dp(310) ? 2 : h < dp(390) ? 1 : 0;
        if (mode != layoutMode) {
            layoutMode = mode;
            artist.setTextSize(mode == 0 ? 28 : 23);
            title.setTextSize(mode == 0 ? 41 : 32);
            title.setMaxLines(mode == 2 ? 1 : 2);
            ((LayoutParams) artist.getLayoutParams()).topMargin = dp(mode == 0 ? 22 : 6);
            ((LayoutParams) controls.getLayoutParams()).topMargin = dp(mode == 0 ? 20 : 6);
            ((LayoutParams) timeline.getLayoutParams()).topMargin = dp(mode == 0 ? 8 : 0);
        }
        int size = Math.min(dp(Ui.K > 1.2f ? 266 : 328), Math.max(0, h - dp(26)));
        size = Math.min(size, Math.max(0, MeasureSpec.getSize(width) - dp(440)));
        cover.getLayoutParams().width = cover.getLayoutParams().height = size;
        super.onMeasure(width, height);
    }

    void setTitleColor(int color) { title.setTextColor(color); }

    private long position(int value) {
        return Math.round(track.durationMs * (double) value / seek.getMax());
    }

    void bind(MediaClient.State m, String label) {
        boolean bt = m.source == MediaClient.SRC_BT;
        cover.setClickable(bt);
        cover.setContentDescription(bt ? L.s(R.string.open_source_app) : null);
        source.setText(label.toUpperCase(L.locale()));
        String by = m.artist.isEmpty() ? m.subtitle : m.artist;
        artist.setVisibility(by.isEmpty() || by.equals(m.title) ? GONE : VISIBLE);
        artist.setText(by);
        title.setText(m.title);
        setArtwork(m.art);
        timeline.setVisibility(m.durationMs > 0 ? VISIBLE : GONE);
        if (!m.canSeek()) dragging = null;
        seek.setVisibility(m.canSeek() ? VISIBLE : INVISIBLE);
        seek.setContentDescription(m.title);
        if (m.durationMs > 0) total.setText(HomeView.time(m.durationMs));
    }

    void updatePosition(MediaClient.State m) {
        track = m;
        if (m.durationMs > 0 && dragging == null) {
            int value = (int) (Math.max(0, m.positionMs) * (double) seek.getMax() / m.durationMs);
            seek.setProgress(value);
            progress.setValue(value / (float) seek.getMax());
            elapsed.setText(m.positionMs < 0 ? "" : HomeView.time(m.positionMs));
        }
    }

    void clear() {
        if (track == null) return;
        track = dragging = null;
        artwork = null;
        previous.animate().cancel();
        previous.setImageDrawable(null);
        previous.setVisibility(GONE);
        current.setImageDrawable(null);
    }

    private void setArtwork(Bitmap next) {
        if (track != null && artwork == next) return;
        previous.animate().cancel();
        if (track != null && isShown()) {
            previous.setImageDrawable(current.getDrawable());
            previous.setVisibility(VISIBLE);
            previous.setAlpha(1f);
            previous.animate().alpha(0).setDuration(320).withEndAction(() -> {
                previous.setVisibility(GONE);
                previous.setImageDrawable(null);
            }).start();
        } else {
            previous.setVisibility(GONE);
            previous.setImageDrawable(null);
        }
        artwork = next;
        GradientDrawable backdrop = theme.mediaBackground();
        if (next == null) {
            current.setImageResource(R.drawable.phone_record);
        } else {
            current.setImageBitmap(next);
            int tint = sample(next);
            if (tint != Color.TRANSPARENT) {
                int base = theme.day ? 0xfff4f8fc : 0xff0d1929;
                backdrop.setColors(new int[]{blend(base, tint, .28f), blend(base, tint, .13f), base});
            }
        }
        backdrop.setCornerRadius(dp(18));
        setBackground(backdrop);
    }

    // Sample a small grid only on cover changes. Hardware bitmaps cannot be read on the CPU.
    private static int sample(Bitmap art) {
        if (art.isRecycled() || art.getConfig() == Bitmap.Config.HARDWARE) return Color.TRANSPARENT;
        int r = 0, g = 0, b = 0, count = 0;
        for (int y = 1; y < 16; y += 2) for (int x = 1; x < 16; x += 2) {
            int pixel = art.getPixel(x * art.getWidth() / 16, y * art.getHeight() / 16);
            if (Color.alpha(pixel) < 128) continue;
            r += Color.red(pixel);
            g += Color.green(pixel);
            b += Color.blue(pixel);
            count++;
        }
        return count == 0 ? Color.TRANSPARENT : Color.rgb(r / count, g / count, b / count);
    }

    private static int blend(int base, int tint, float ratio) {
        return Color.rgb((int) (Color.red(base) * (1-ratio) + Color.red(tint) * ratio),
                (int) (Color.green(base) * (1-ratio) + Color.green(tint) * ratio),
                (int) (Color.blue(base) * (1-ratio) + Color.blue(tint) * ratio));
    }
}
