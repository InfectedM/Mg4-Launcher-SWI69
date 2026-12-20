package com.mg4.launcher.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/**
 * Side-by-side pages with horizontal scrolling (Home ↔ App). Vertical dragging is left to the children
 * (e.g. the app grid that scrolls vertically).
 */
public final class Pager extends ViewGroup {
    private final int slop;
    private final int minFling;
    private float downX, downY, lastX;
    private boolean dragging;
    private VelocityTracker vt;
    private int page;
    private float offset;          // 0 = page 0, width = page 1, ...
    private ValueAnimator anim;
    private Runnable prepareApps;

    public void setPrepareApps(Runnable prepare) {
        prepareApps = prepare;
    }

    public Pager(Context c) {
        super(c);
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop() * 2;
        minFling = vc.getScaledMinimumFlingVelocity() * 4;
    }

    public int page() {
        return page;
    }

    @Override
    protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws), h = MeasureSpec.getSize(hs);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).layout(i * w, 0, (i + 1) * w, b - t);
        // The asynchronous drawer may finish measuring halfway through a swipe.
        if (!dragging && (anim == null || !anim.isRunning())) offset = page * w;
        apply();
    }

    private void apply() {
        setScrollX(Math.round(offset));
    }

    private float maxOffset() {
        return Math.max(0, (getChildCount() - 1) * getWidth());
    }

    /** Goes to the given page, with animation. */
    public void show(int p, boolean animate) {
        p = Math.max(0, Math.min(getChildCount() - 1, p));
        if (p == 1 && prepareApps != null) prepareApps.run();
        page = p;
        float target = p * getWidth();
        if (anim != null) anim.cancel();
        if (!animate || getWidth() == 0 || Math.abs(offset - target) < 1) {
            offset = target;
            apply();
            layers(false);
        } else {
            // The drawer can finish loading while the hardware layers are moving.
            float frac = Math.min(1f, Math.abs(offset - target) / Math.max(1f, getWidth()));
            anim = ValueAnimator.ofFloat(offset, target);
            anim.setDuration(Math.max(160, Math.round(300 * frac)));
            anim.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
            anim.addUpdateListener(a -> {
                offset = (float) a.getAnimatedValue();
                apply();
            });
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override
                public void onAnimationCancel(android.animation.Animator a) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(android.animation.Animator a) {
                    if (cancelled) return;
                    layers(false);
                }
            });
            layers(true);
            anim.start();
        }
    }

    /** Hardware layers on the pages only during the movement (then released: RAM is scarce). */
    private boolean layered;

    private void layers(boolean on) {
        if (layered == on) return;
        layered = on;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.setLayerType(on ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE, null);
            if (on) v.buildLayer();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX();
                downY = e.getY();
                dragging = false;
                track(e, true);
                if (anim != null && anim.isRunning()) {
                    anim.cancel();
                    dragging = true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                track(e, false);
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    dragging = true;
                    if (page == 0 && dx < 0 && prepareApps != null) prepareApps.run();
                    layers(true);
                    lastX = e.getX();
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) recycle();
                break;
        }
        return dragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        track(e, false);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = lastX - e.getX();
                lastX = e.getX();
                offset = Math.max(0, Math.min(maxOffset(), offset + dx));
                apply();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                recycle();
                show(page, false);
                return true;
            case MotionEvent.ACTION_UP: {
                int target = page;
                if (vt != null) {
                    vt.computeCurrentVelocity(1000);
                    float v = vt.getXVelocity();
                    if (v < -minFling) target = page + 1;
                    else if (v > minFling) target = page - 1;
                    else target = Math.round(offset / Math.max(1, getWidth()));
                }
                dragging = false;
                recycle();
                show(target, true);
                return true;
            }
        }
        return true;
    }

    private void track(MotionEvent e, boolean reset) {
        if (vt == null || reset) {
            recycle();
            vt = VelocityTracker.obtain();
        }
        vt.addMovement(e);
    }

    private void recycle() {
        if (vt != null) {
            vt.recycle();
            vt = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        dragging = false;
        recycle();
        layers(false);
        super.onDetachedFromWindow();
    }

    @Override
    public boolean shouldDelayChildPressedState() {
        return false;
    }

    @Override
    public void addView(View child) {
        super.addView(child, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }
}
