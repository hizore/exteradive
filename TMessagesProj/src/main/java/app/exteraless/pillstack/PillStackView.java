package app.exteraless.pillstack;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.ui.Components.CubicBezierInterpolator;

import java.util.ArrayList;
import java.util.List;

import app.exteraless.pillstack.PillStackPages.Axis;
import app.exteraless.pillstack.pills.BasePill;

/** A paging strip with one pill or a row of pills on each page. */
public class PillStackView extends FrameLayout {

    private static final PillStackPages EMPTY = new PillStackPages(new int[0], 0, 0, false);

    private final List<BasePill> pills = new ArrayList<>();
    private final float touchSlop;
    private final int gap;
    private boolean horizontalScrolling;
    private boolean multiplePillsInRow;
    private PillStackPages measuredPages = EMPTY;
    private PillStackPages pages = EMPTY;

    private int currentIndex;
    private int selectedStart;
    private int selectedEnd;
    private ValueAnimator currentAnimator;
    private Axis swipeAxis = Axis.NONE;
    private int swipeNextPage;
    private boolean swipeForward;
    private float swipeProgress;
    private BasePill touchPill;
    private boolean pillPressed;
    private boolean touchMoved;
    private boolean longClickPerformed;
    private float startX;
    private float startY;
    private float visibilityFactor = -1f;
    private boolean stackOnScreen = true;

    private final Runnable longPressRunnable = () -> {
        BasePill pill = touchPill;
        if (pill == null || touchMoved) {
            return;
        }
        if (pill.onPillLongClicked() && touchPill == pill) {
            longClickPerformed = true;
            rememberPill(pill);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }
    };

    public PillStackView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        gap = AndroidUtilities.dp(4);
        horizontalScrolling = PillStackConfig.horizontalScrolling.Bool();
        multiplePillsInRow = PillStackConfig.multiplePillsInRow.Bool();
        setClipChildren(false);
    }

    void setLayoutOptions(boolean horizontalScrolling, boolean multiplePillsInRow) {
        if (this.horizontalScrolling == horizontalScrolling && this.multiplePillsInRow == multiplePillsInRow) {
            return;
        }
        this.horizontalScrolling = horizontalScrolling;
        this.multiplePillsInRow = multiplePillsInRow;
        cancelInteraction();
        showSelectedPage();
        requestLayout();
    }

    public boolean showsMultiplePillsInRow() {
        return multiplePillsInRow;
    }

    public int getPillsCount() {
        return pills.size();
    }

    public void addPill(BasePill pill) {
        pill.setVisibility(INVISIBLE);
        pills.add(pill);
        pill.onStackVisibilityChanged(stackOnScreen);
        addView(pill);
        if (pills.size() == 1) {
            showSelectedPage();
        }
    }

    public void clearPills() {
        ValueAnimator animator = currentAnimator;
        currentAnimator = null;
        if (animator != null) {
            animator.cancel();
        }
        resetSwipeState();
        if (!pills.isEmpty() && currentIndex < pills.size()) {
            pills.get(currentIndex).onPillUnselected();
        }
        pills.clear();
        removeAllViews();
        pages = measuredPages = EMPTY;
        selectedStart = selectedEnd = 0;
        currentIndex = 0;
    }

    private void resetSwipeState() {
        removeCallbacks(longPressRunnable);
        swipeAxis = Axis.NONE;
        swipeProgress = 0f;
    }

    

    public void setCurrentIndex(int index) {
        if (index < 0 || index >= pills.size() || index == currentIndex) {
            return;
        }
        cancelInteraction();
        currentIndex = index;
        showSelectedPage();
    }

    public void updateColors() {
        for (BasePill pill : pills) {
            pill.updateColors();
        }
    }

    /** 0 — полоса скрыта, 1 — показана целиком. */
    public void setVisibilityFactor(float factor) {
        if (visibilityFactor == factor) {
            return;
        }
        visibilityFactor = factor;
        if (factor <= 0.01f) {
            setVisibility(GONE);
            return;
        }
        if (getVisibility() != VISIBLE) {
            setVisibility(VISIBLE);
        }
        setAlpha(factor);
        setScaleX(AndroidUtilities.lerp(0.6f, 1f, factor));
        setScaleY(AndroidUtilities.lerp(0.6f, 1f, factor));
    }

    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (stackOnScreen == isVisible) {
            return;
        }
        stackOnScreen = isVisible;
        if (!isVisible) {
            settleInteraction();
        }
        for (BasePill pill : pills) {
            pill.onStackVisibilityChanged(isVisible);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        settleInteraction();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int horizontalPadding = getPaddingLeft() + getPaddingRight();
        int verticalPadding = getPaddingTop() + getPaddingBottom();
        int maxWidth = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
                ? MEASURED_SIZE_MASK : Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - horizontalPadding);
        int[] widths = new int[pills.size()];
        int height = 0;
        for (int i = 0; i < pills.size(); i++) {
            BasePill pill = pills.get(i);
            LayoutParams lp = (LayoutParams) pill.getLayoutParams();
            int margins = lp.leftMargin + lp.rightMargin;
            int childWidthSpec = getChildMeasureSpec(widthMeasureSpec, horizontalPadding + margins, lp.width);
            int childLimit = Math.max(0, maxWidth - margins);
            if (MeasureSpec.getSize(childWidthSpec) > childLimit) {
                childWidthSpec = MeasureSpec.makeMeasureSpec(childLimit, MeasureSpec.getMode(childWidthSpec));
            }
            pill.measure(childWidthSpec, getChildMeasureSpec(heightMeasureSpec,
                    verticalPadding + lp.topMargin + lp.bottomMargin, lp.height));
            widths[i] = Math.min(maxWidth, Math.max(0, pill.getMeasuredWidth() + margins));
            height = Math.max(height, pill.getMeasuredHeight() + lp.topMargin + lp.bottomMargin);
        }
        measuredPages = new PillStackPages(widths, maxWidth, gap, multiplePillsInRow);
        // Keep the strip's bounds stable as the user moves between different-width pages.
        setMeasuredDimension(resolveSize(Math.max(getSuggestedMinimumWidth(), measuredPages.widest + horizontalPadding), widthMeasureSpec),
                resolveSize(Math.max(getSuggestedMinimumHeight(), height + verticalPadding), heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        if (!pages.hasSameGroups(measuredPages)) {
            cancelInteraction();
        }
        pages = measuredPages;
        boolean rtl = LocaleController.isRTL;
        int innerWidth = getWidth() - getPaddingLeft() - getPaddingRight();
        int innerHeight = getHeight() - getPaddingTop() - getPaddingBottom();
        for (int page = 0; page < pages.count; page++) {
            int offset = 0;
            for (int i = pages.start(page); i < pages.end(page); i++) {
                BasePill pill = pills.get(i);
                LayoutParams lp = (LayoutParams) pill.getLayoutParams();
                int width = pill.getMeasuredWidth();
                int height = pill.getMeasuredHeight();
                int leading = rtl ? lp.rightMargin : lp.leftMargin;
                int x = getPaddingLeft() + PillStackPages.childLeft(innerWidth, pages.width(page), offset + leading, width, rtl);
                int y = getPaddingTop() + lp.topMargin + (innerHeight - height - lp.topMargin - lp.bottomMargin) / 2;
                pill.layout(x, y, x + width, y + height);
                offset += width + lp.leftMargin + lp.rightMargin + gap;
            }
        }
        if (swipeAxis == Axis.NONE) {
            showSelectedPage();
        } else {
            applySwipeProgress();
        }
    }

    @Override
    protected void dispatchDraw(@NonNull Canvas canvas) {
        int save = canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        super.dispatchDraw(canvas);
        canvas.restoreToCount(save);
    }

    private void showSelectedPage() {
        if (pills.isEmpty()) {
            return;
        }
        int page = pages.pageOf(currentIndex);
        int start = page < 0 ? currentIndex : pages.start(page);
        int end = page < 0 ? currentIndex + 1 : pages.end(page);
        for (int i = 0; i < pills.size(); i++) {
            BasePill pill = pills.get(i);
            pill.setVisibility(i >= start && i < end ? VISIBLE : INVISIBLE);
            transform(pill, 0f, 1f, 1f);
        }
        int previousStart = selectedStart;
        int previousEnd = selectedEnd;
        selectedStart = start;
        selectedEnd = end;
        for (int i = previousStart; i < previousEnd; i++) {
            if (i < start || i >= end) {
                pills.get(i).onPillUnselected();
            }
        }
        for (int i = start; i < end; i++) {
            if (i < previousStart || i >= previousEnd) {
                pills.get(i).onPillSelected();
            }
        }
    }

    private BasePill findPillAt(float x) {
        for (int i = selectedStart; i < selectedEnd; i++) {
            BasePill pill = pills.get(i);
            if (x >= pill.getLeft() && x < pill.getRight()) {
                return pill;
            }
        }
        return null;
    }

    private void rememberPill(BasePill pill) {
        int index = pills.indexOf(pill);
        if (index >= selectedStart && index < selectedEnd) {
            currentIndex = index;
            PillStackConfig.saveLastActivePillId(pill.getPillId());
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                settleInteraction();
                touchPill = findPillAt(event.getX());
                startX = event.getRawX();
                startY = event.getRawY();
                if (touchPill != null && getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                break;
            case MotionEvent.ACTION_MOVE:
                // A plugin child may handle its own clicks, but the strip owns a page swipe.
                return touchPill != null && updateDrag(event);
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                resetTouch();
                break;
        }
        return false;
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        BasePill pill = touchPill;
        if (pill == null) {
            return super.onTouchEvent(event);
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pillPressed = true;
                pill.setPressed(true);
                pill.drawableHotspotChanged(event.getX() - pill.getLeft(), event.getY() - pill.getTop());
                postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout());
                break;
            case MotionEvent.ACTION_MOVE:
                updateDrag(event);
                break;
            case MotionEvent.ACTION_UP: {
                updateDrag(event);
                boolean tap = !touchMoved && !longClickPerformed;
                resetTouch();
                if (swipeAxis != Axis.NONE) {
                    float threshold = swipeAxis == Axis.HORIZONTAL ? Math.min(0.25f, AndroidUtilities.dp(48) / swipeExtent()) : 0.25f;
                    animateSwipe(swipeNextPage >= 0 && swipeProgress > threshold);
                } else if (tap) {
                    rememberPill(pill);
                    pill.onPillClicked();
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                resetTouch();
                if (swipeAxis != Axis.NONE) {
                    animateSwipe(false);
                }
                break;
        }
        return true;
    }

    private boolean updateDrag(MotionEvent event) {
        if (longClickPerformed) {
            return false;
        }
        float dx = event.getRawX() - startX;
        float dy = event.getRawY() - startY;
        if (!touchMoved && Math.max(Math.abs(dx), Math.abs(dy)) > touchSlop) {
            touchMoved = true;
            releasePress();
            if (pages.count > 1) {
                swipeAxis = PillStackPages.dragAxis(dx, dy, touchSlop, horizontalScrolling);
            }
        }
        if (swipeAxis == Axis.NONE) {
            return false;
        }
        float delta = swipeAxis == Axis.HORIZONTAL ? dx : dy;
        swipeForward = delta * PillStackPages.forwardSign(swipeAxis, LocaleController.isRTL) > 0;
        swipeNextPage = pages.adjacent(pages.pageOf(currentIndex), swipeForward, PillStackConfig.infiniteScrolling());
        float progress = Math.max(0f, Math.abs(delta) - touchSlop) / swipeExtent();
        swipeProgress = swipeNextPage >= 0 ? Math.min(1f, progress) : progress;
        applySwipeProgress();
        return true;
    }

    private float swipeExtent() {
        return Math.max(1, swipeAxis == Axis.HORIZONTAL ? getWidth() : getHeight());
    }

    private void applySwipeProgress() {
        float extent = swipeExtent();
        int direction = PillStackPages.forwardSign(swipeAxis, LocaleController.isRTL) * (swipeForward ? 1 : -1);
        float offset = direction * extent * (swipeNextPage >= 0 ? swipeProgress : 1f - 1f / (swipeProgress * 0.18f + 1f));
        int currentPage = pages.pageOf(currentIndex);
        for (int i = 0; i < pills.size(); i++) {
            BasePill pill = pills.get(i);
            int page = pages.pageOf(i);
            if (page == currentPage) {
                float fade = swipeNextPage >= 0 ? swipeProgress : 0f;
                transform(pill, offset, 1f - fade, swipeAxis == Axis.VERTICAL ? 1f - 0.2f * fade : 1f);
                pill.setVisibility(VISIBLE);
            } else if (swipeNextPage >= 0 && page == swipeNextPage && swipeProgress > 0f) {
                transform(pill, offset - direction * extent, swipeProgress,
                        swipeAxis == Axis.VERTICAL ? 0.8f + 0.2f * swipeProgress : 1f);
                pill.setVisibility(VISIBLE);
            } else {
                pill.setVisibility(INVISIBLE);
            }
        }
    }

    private void transform(BasePill pill, float offset, float alpha, float scale) {
        pill.setTranslationX(swipeAxis == Axis.HORIZONTAL ? offset : 0f);
        pill.setTranslationY(swipeAxis == Axis.VERTICAL ? offset : 0f);
        pill.setAlpha(alpha);
        pill.setScaleX(scale);
        pill.setScaleY(scale);
    }

    private void animateSwipe(boolean advance) {
        int newIndex = advance ? pages.start(swipeNextPage) : -1;
        ValueAnimator animator = ValueAnimator.ofFloat(swipeProgress, advance ? 1f : 0f);
        currentAnimator = animator;
        animator.setDuration(advance ? 250 : 200);
        animator.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
        animator.addUpdateListener(animation -> {
            swipeProgress = (float) animation.getAnimatedValue();
            applySwipeProgress();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (currentAnimator != animation) {
                    return;
                }
                currentAnimator = null;
                swipeAxis = Axis.NONE;
                if (newIndex >= 0) {
                    currentIndex = newIndex;
                    PillStackConfig.saveLastActivePillId(pills.get(newIndex).getPillId());
                }
                showSelectedPage();
            }
        });
        animator.start();
    }

    private void releasePress() {
        removeCallbacks(longPressRunnable);
        if (pillPressed && touchPill != null) {
            touchPill.setPressed(false);
        }
        pillPressed = false;
    }

    private void resetTouch() {
        releasePress();
        touchPill = null;
        touchMoved = false;
        longClickPerformed = false;
    }

    private void settleInteraction() {
        resetTouch();
        if (currentAnimator != null) {
            currentAnimator.end();
        } else if (swipeAxis != Axis.NONE) {
            swipeAxis = Axis.NONE;
            showSelectedPage();
        }
    }

    private void cancelInteraction() {
        resetTouch();
        if (currentAnimator != null) {
            ValueAnimator animator = currentAnimator;
            currentAnimator = null;
            animator.cancel();
        }
        swipeAxis = Axis.NONE;
    }
}
