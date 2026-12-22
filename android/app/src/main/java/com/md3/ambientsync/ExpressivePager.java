package com.md3.ambientsync;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight zero-dependency horizontal workspace pager rendered BELOW the fixed top panel.
 * Supports 3 custom MD3 swipe transitions:
 * 1) SPRING_PARALLAX: elastic slide with depth scale + subtle parallax
 * 2) CUBE_3D: perspective 3D card fold rotation
 * 3) FADE_ZOOM: Material container scale-through + lift fade
 */
public final class ExpressivePager extends FrameLayout {
    public interface OnPageChangeListener {
        void onPageSelected(int position);
    }

    private final List<View> pages = new ArrayList<>();
    private final int touchSlop;
    private final int minFlingVel;
    private VelocityTracker velocityTracker;

    private WorkspaceConfig.SwipeAnimStyle animStyle = WorkspaceConfig.SwipeAnimStyle.SPRING_PARALLAX;
    private boolean animationsDisabled = false;
    private OnPageChangeListener pageChangeListener;

    private int currentPage = 0;
    private float scrollPos = 0f; // continuous page index (e.g. 0.0 .. count-1)
    private boolean dragging = false;
    private float downX = 0f;
    private float downY = 0f;
    private float dragStartPos = 0f;
    private ValueAnimator snapAnimator;

    public ExpressivePager(Context ctx) {
        super(ctx);
        ViewConfiguration vc = ViewConfiguration.get(ctx);
        this.touchSlop = vc.getScaledTouchSlop();
        this.minFlingVel = vc.getScaledMinimumFlingVelocity() * 2;
        setClipChildren(false);
        setClipToPadding(false);
    }

    public void setSwipeAnimStyle(WorkspaceConfig.SwipeAnimStyle style) {
        this.animStyle = style == null ? WorkspaceConfig.SwipeAnimStyle.SPRING_PARALLAX : style;
        layoutAndTransformPages();
    }

    public void setAnimationsDisabled(boolean disabled) {
        this.animationsDisabled = disabled;
        if (disabled && snapAnimator != null) snapAnimator.cancel();
    }

    public void setOnPageChangeListener(OnPageChangeListener listener) {
        this.pageChangeListener = listener;
    }

    public void setPages(List<View> views, int targetIndex) {
        if (snapAnimator != null) snapAnimator.cancel();
        removeAllViews();
        pages.clear();
        for (View v : views) {
            pages.add(v);
            v.setVisibility(INVISIBLE);
            addView(v, new LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        int clamped = pages.isEmpty() ? 0 : Math.max(0, Math.min(pages.size() - 1, targetIndex));
        currentPage = clamped;
        scrollPos = clamped;
        layoutAndTransformPages();
        if (pageChangeListener != null && !pages.isEmpty()) {
            pageChangeListener.onPageSelected(currentPage);
        }
    }

    public int getCurrentPage() {
        return currentPage;
    }

    public int getPageCount() {
        return pages.size();
    }

    public void setCurrentPage(int index, boolean animate) {
        if (pages.isEmpty()) return;
        final int target = Math.max(0, Math.min(pages.size() - 1, index));
        if (snapAnimator != null) snapAnimator.cancel();
        if (!animate || animationsDisabled || getWidth() <= 0) {
            currentPage = target;
            scrollPos = target;
            layoutAndTransformPages();
            if (pageChangeListener != null) pageChangeListener.onPageSelected(currentPage);
            return;
        }

        final float startPos = scrollPos;
        snapAnimator = ValueAnimator.ofFloat(0f, 1f);
        snapAnimator.setDuration(animStyle == WorkspaceConfig.SwipeAnimStyle.SPRING_PARALLAX ? 420L : 340L);
        snapAnimator.setInterpolator(animStyle == WorkspaceConfig.SwipeAnimStyle.SPRING_PARALLAX
                ? new OvershootInterpolator(0.85f)
                : new DecelerateInterpolator(1.5f));
        snapAnimator.addUpdateListener(anim -> {
            float t = (float) anim.getAnimatedValue();
            scrollPos = startPos + (target - startPos) * t;
            layoutAndTransformPages();
        });
        snapAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                currentPage = target;
                scrollPos = target;
                layoutAndTransformPages();
                if (pageChangeListener != null) pageChangeListener.onPageSelected(currentPage);
            }
        });
        currentPage = target;
        if (pageChangeListener != null) pageChangeListener.onPageSelected(currentPage);
        snapAnimator.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutAndTransformPages();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (pages.size() <= 1) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
            dragging = false;
            recycleTracker();
            return false;
        }

        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            dragStartPos = scrollPos;
            dragging = false;
            if (snapAnimator != null) snapAnimator.cancel();
            initOrResetTracker(ev);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (dragging) return true;
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                dragging = true;
                downX = ev.getX();
                dragStartPos = scrollPos;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
        }
        return dragging;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (pages.size() <= 1) return super.onTouchEvent(ev);
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        velocityTracker.addMovement(ev);

        int w = Math.max(1, getWidth());
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                dragStartPos = scrollPos;
                if (snapAnimator != null) snapAnimator.cancel();
                return true;

            case MotionEvent.ACTION_MOVE: {
                float dx = ev.getX() - downX;
                if (!dragging && Math.abs(dx) > touchSlop) {
                    dragging = true;
                    downX = ev.getX();
                    dx = 0f;
                    dragStartPos = scrollPos;
                }
                if (dragging) {
                    float nextPos = dragStartPos - (dx / (float) w);
                    // Rubber-band resist past first/last page
                    float maxPos = pages.size() - 1;
                    if (nextPos < 0f) nextPos *= 0.28f;
                    else if (nextPos > maxPos) nextPos = maxPos + (nextPos - maxPos) * 0.28f;
                    scrollPos = nextPos;
                    layoutAndTransformPages();
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                dragging = false;
                velocityTracker.computeCurrentVelocity(1000);
                float vx = velocityTracker.getXVelocity();
                recycleTracker();

                int target = Math.round(scrollPos);
                if (Math.abs(vx) > minFlingVel) {
                    if (vx < 0f) target = (int) Math.ceil(scrollPos);
                    else target = (int) Math.floor(scrollPos);
                }
                target = Math.max(0, Math.min(pages.size() - 1, target));
                setCurrentPage(target, true);
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }

    private void initOrResetTracker(MotionEvent ev) {
        if (velocityTracker == null) velocityTracker = VelocityTracker.obtain();
        else velocityTracker.clear();
        velocityTracker.addMovement(ev);
    }

    private void recycleTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }

    private void layoutAndTransformPages() {
        int w = getWidth();
        if (w <= 0 || pages.isEmpty()) return;
        float density = getResources().getDisplayMetrics().density;

        for (int i = 0; i < pages.size(); i++) {
            View page = pages.get(i);
            float offset = i - scrollPos; // 0 when centered, +1 to right, -1 to left

            if (Math.abs(offset) > 1.35f) {
                page.setVisibility(INVISIBLE);
                continue;
            }
            page.setVisibility(VISIBLE);

            // Reset common transform properties first
            page.setPivotX(w * 0.5f);
            page.setPivotY(getHeight() * 0.5f);
            page.setRotationY(0f);
            page.setTranslationY(0f);

            float abs = Math.min(1.25f, Math.abs(offset));
            switch (animStyle) {
                case SPRING_PARALLAX: {
                    page.setTranslationX(offset * w * 0.96f);
                    float scale = 1f - 0.10f * abs;
                    page.setScaleX(scale);
                    page.setScaleY(scale);
                    page.setAlpha(Math.max(0.15f, 1f - 0.45f * abs));
                    page.setTranslationY(abs * 10f * density);
                    break;
                }
                case CUBE_3D: {
                    page.setCameraDistance(8500f * density);
                    page.setPivotX(offset < 0f ? w : 0f);
                    page.setTranslationX(offset * w);
                    float angle = Math.max(-36f, Math.min(36f, offset * 28f));
                    page.setRotationY(angle);
                    float scale = 1f - 0.08f * abs;
                    page.setScaleX(scale);
                    page.setScaleY(scale);
                    page.setAlpha(Math.max(0.25f, 1f - 0.40f * abs));
                    break;
                }
                case FADE_ZOOM: {
                    page.setTranslationX(offset * w * 0.38f);
                    float scale = offset >= 0f
                            ? (1f - 0.16f * abs)
                            : (1f + 0.08f * abs);
                    page.setScaleX(scale);
                    page.setScaleY(scale);
                    page.setAlpha(Math.max(0f, 1f - abs * 1.15f));
                    page.setTranslationY(-abs * 12f * density);
                    break;
                }
            }
        }
    }
}
