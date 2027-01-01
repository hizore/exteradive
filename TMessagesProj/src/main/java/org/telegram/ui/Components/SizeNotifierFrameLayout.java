/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.ui.Components;
import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.lerp;
import org.telegram.utils.glass.source.GlassSourceBitmap;
import java.util.HashSet;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.DispatchQueue;
import android.graphics.RenderNode;
import android.graphics.RenderEffect;
import android.graphics.Region;
import android.graphics.RecordingCanvas;
import android.graphics.Path;
import android.graphics.Paint;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.Color;
import android.graphics.BitmapShader;
import android.graphics.Bitmap;
import android.animation.ValueAnimator;
import android.animation.AnimatorListenerAdapter;
import android.animation.Animator;

import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.text.MeasuredText;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AdjustPanLayoutHelper;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ChatBackgroundDrawable;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;

import java.util.ArrayList;

import xyz.nextalone.nagram.NaConfig;

public class SizeNotifierFrameLayout extends FrameLayout implements Theme.Colorable {
    public boolean DRAW_USING_RENDERNODE() {
        return Build.VERSION.SDK_INT >= 31 && SharedConfig.useNewBlur;
    }

    private Rect rect = new Rect();
    private Drawable backgroundDrawable;
    private boolean backgroundMotion;
    private Drawable oldBackgroundDrawable;
    private boolean oldBackgroundMotion;

    protected int keyboardHeight;
    private int bottomClip;
    protected SizeNotifierFrameLayoutDelegate delegate;
    protected final ArrayList<SizeNotifierFrameLayoutDelegate> delegates = new ArrayList<>();
    private boolean occupyStatusBar = true;
    private WallpaperParallaxEffect parallaxEffect;
    private float translationX;
    private float translationY;
    private float bgAngle;
    private float parallaxScale = 1.0f;
    private int backgroundTranslationY;
    private boolean paused = true;
    private INavigationLayout parentLayout;
    public AdjustPanLayoutHelper adjustPanLayoutHelper;
    private int emojiHeight;
    private float emojiOffset;
    private boolean animationInProgress;
    private boolean skipBackgroundDrawing;
    SnowflakesEffect snowflakesEffect;
    public View backgroundView;
    private GiftContainer giftContainer;
    private GiftView giftView;
    boolean attached;

    // Legacy renderer for fork screens still backed by SizeNotifierFrameLayout.
    public boolean needBlur;
    public boolean needBlurBottom;
    public boolean blurIsRunning;
    public boolean blurGeneratingTuskIsRunning;
    BlurBitmap currentBitmap;
    BlurBitmap prevBitmap;
    public ArrayList<BlurBitmap> unusedBitmaps = new ArrayList<>(10);
    public ArrayList<View> blurBehindViews = new ArrayList<>();

    Matrix matrix = new Matrix();
    Matrix matrix2 = new Matrix();
    public Paint blurPaintTop = new Paint();
    public Paint blurPaintTop2 = new Paint();
    public Paint blurPaintBottom = new Paint();
    public Paint blurPaintBottom2 = new Paint();
    private Paint selectedBlurPaint;
    private Paint selectedBlurPaint2;

    public float blurCrossfadeProgress;
    private final float DOWN_SCALE = 12f;
    private final int TOP_CLIP_OFFSET = (int) (10 + DOWN_SCALE * 2);
    private static DispatchQueue blurQueue;
    ValueAnimator blurCrossfade;
    public boolean invalidateBlur;
    private float themeAnimationValue = 1f;

    public void invalidateBlur() {
        if (!SharedConfig.chatBlurEnabled()) {
            return;
        }
        invalidateBlur = true;
        if (!blurIsRunning || blurGeneratingTuskIsRunning) {
            return;
        }
        if (DRAW_USING_RENDERNODE()) {
            invalidateBlurredViews();
        }
        invalidate();
    }

    public void invalidateBackground() {
        if (backgroundView != null) {
            backgroundView.invalidate();
        }
    }

    public int getBottomPadding() {
        return 0;
    }


    public interface SizeNotifierFrameLayoutDelegate {
        void onSizeChanged(int keyboardHeight, boolean isWidthGreater);
    }

    public SizeNotifierFrameLayout(Context context) {
        this(context, null);
    }

    public SizeNotifierFrameLayout(Context context, INavigationLayout layout) {
        super(context);
        setWillNotDraw(false);
        parentLayout = layout;
        adjustPanLayoutHelper = createAdjustPanLayoutHelper();
    }

    private class BackgroundView extends View {
        public BackgroundView(Context context) {
            super(context);
        }

        @Override
        public void setVisibility(int visibility) {
            super.setVisibility(visibility);
            if (giftContainer != null) {
                giftContainer.updateVisibility();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (backgroundDrawable == null || skipBackgroundDrawing) {
                if (giftContainer != null) {
                    giftContainer.hide();
                }
                return;
            }
            Drawable newDrawable = getNewDrawable();
            boolean newMotion = getNewDrawableMotion();
            if (newDrawable != backgroundDrawable && newDrawable != null) {
                if (Theme.isAnimatingColor()) {
                    oldBackgroundDrawable = backgroundDrawable;
                    oldBackgroundMotion = backgroundMotion;
                }
                if (backgroundDrawable instanceof MotionBackgroundDrawable) {
                    // the gift view draws the gift of the new wallpaper; the old one fades out without its gift
                    ((MotionBackgroundDrawable) backgroundDrawable).setGiftView(null);
                }
                if (newDrawable instanceof MotionBackgroundDrawable) {
                    MotionBackgroundDrawable motionBackgroundDrawable = (MotionBackgroundDrawable) newDrawable;
                    motionBackgroundDrawable.setParentView(backgroundView);
                    motionBackgroundDrawable.setOnStaticChangedListener(staticChangedListener);
                    motionBackgroundDrawable.setGiftView(giftView);
                }
                if (backgroundDrawable instanceof MotionBackgroundDrawable && oldBackgroundDrawable != backgroundDrawable) {
                    ((MotionBackgroundDrawable) backgroundDrawable).setOnStaticChangedListener(null);
                }
                backgroundDrawable = newDrawable;
                if (attached && backgroundDrawable instanceof ChatBackgroundDrawable) {
                    ((ChatBackgroundDrawable) backgroundDrawable).onAttachedToWindow(this);
                }
                if (attached && backgroundDrawable instanceof MotionBackgroundDrawable) {
                    ((MotionBackgroundDrawable) backgroundDrawable).onAttachedToWindow();
                }
                backgroundMotion = newMotion;
                themeAnimationValue = 0f;
                onUpdateBackgroundDrawable(backgroundDrawable);
                checkMotion();
            } else if (backgroundMotion != newMotion) {
                backgroundMotion = newMotion;
                checkMotion();
            }
            themeAnimationValue = Utilities.clamp(themeAnimationValue + AndroidUtilities.screenRefreshTime / 200, 1f, 0);
            for (int a = 0; a < 2; a++) {
                Drawable drawable = a == 0 ? oldBackgroundDrawable : backgroundDrawable;
                if (drawable == null) {
                    continue;
                }
                if (a == 1 && oldBackgroundDrawable != null && parentLayout != null) {
                    drawable.setAlpha((int) (255 * themeAnimationValue));
                } else {
                    drawable.setAlpha(255);
                }
                float parallaxScale;
                float translationX;
                float translationY;
                boolean drawMotion = a == 0 ? oldBackgroundMotion : backgroundMotion;
                if (drawMotion) {
                    parallaxScale = SizeNotifierFrameLayout.this.parallaxScale;
                    translationX = SizeNotifierFrameLayout.this.translationX;
                    translationY = SizeNotifierFrameLayout.this.translationY;
                } else {
                    parallaxScale = 1.0f;
                    translationX = 0;
                    translationY = 0;
                }
                if (drawable instanceof MotionBackgroundDrawable) {
                    MotionBackgroundDrawable motionBackgroundDrawable = (MotionBackgroundDrawable) drawable;
                    if (motionBackgroundDrawable.hasPattern()) {
                        int actionBarHeight = (isActionBarVisible() ? ActionBar.getCurrentActionBarHeight() : 0) + (isStatusBarVisible() && occupyStatusBar ? AndroidUtilities.statusBarHeight : 0);
                        int viewHeight = useRootView() ? getRootView().getMeasuredHeight() - actionBarHeight : getHeight();
                        float scaleX = (float) getMeasuredWidth() / (float) drawable.getIntrinsicWidth();
                        float scaleY = (float) (viewHeight) / (float) drawable.getIntrinsicHeight();
                        float scale = Math.max(scaleX, scaleY);
                        int width = (int) Math.ceil(drawable.getIntrinsicWidth() * scale * parallaxScale);
                        int height = (int) Math.ceil(drawable.getIntrinsicHeight() * scale * parallaxScale);
                        // the pattern starts at the left edge, where the wallpaper has always drawn it
                        int x = (int) translationX;
                        int y = backgroundTranslationY + (viewHeight - height) / 2 + actionBarHeight + (int) translationY;
                        canvas.save();
                        canvas.clipRect(0, actionBarHeight, width, getMeasuredHeight() - bottomClip);
                        drawable.setBounds(x, y, x + width, y + height);
                        oeRecordWallpaperBounds(x, y, x + width, y + height);
                        drawable.draw(canvas);
                        checkSnowflake(canvas);
                        canvas.restore();
                        if (a == 1) {
                            placeGift(motionBackgroundDrawable);
                        }
                    } else {
                        if (a == 1 && giftContainer != null) {
                            giftContainer.hide();
                        }
                        if (bottomClip != 0) {
                            canvas.save();
                            canvas.clipRect(0, 0, getMeasuredWidth(), getRootView().getMeasuredHeight() - bottomClip);
                        }
                        // the background is moved by its bounds: the drawable never draws outside them
                        int bottom = (int) (getRootView().getMeasuredHeight() - backgroundTranslationY + translationY);
                        drawable.setBounds(0, backgroundTranslationY, getMeasuredWidth(), backgroundTranslationY + bottom);
                        oeRecordWallpaperBounds(0, backgroundTranslationY, getMeasuredWidth(), backgroundTranslationY + bottom);
                        drawable.draw(canvas);
                        if (bottomClip != 0) {
                            canvas.restore();
                        }
                    }
                } else if (drawable instanceof ColorDrawable) {
                    if (bottomClip != 0) {
                        canvas.save();
                        canvas.clipRect(0, 0, getMeasuredWidth(), getMeasuredHeight() - bottomClip);
                    }
                    drawable.setBounds(0, 0, getMeasuredWidth(), getRootView().getMeasuredHeight());
                    drawable.draw(canvas);
                    checkSnowflake(canvas);
                    if (bottomClip != 0) {
                        canvas.restore();
                    }
                } else if (drawable instanceof GradientDrawable) {
                    if (bottomClip != 0) {
                        canvas.save();
                        canvas.clipRect(0, 0, getMeasuredWidth(), getRootView().getMeasuredHeight() - bottomClip);
                    }
                    drawable.setBounds(0, backgroundTranslationY, getMeasuredWidth(), backgroundTranslationY + getRootView().getMeasuredHeight());
                    oeRecordWallpaperBounds(0, 0, getMeasuredWidth(), getRootView().getMeasuredHeight());
                    drawable.draw(canvas);
                    checkSnowflake(canvas);
                    if (bottomClip != 0) {
                        canvas.restore();
                    }
                } else if (drawable instanceof BitmapDrawable) {
                    BitmapDrawable bitmapDrawable = (BitmapDrawable) drawable;
                    if (bitmapDrawable.getTileModeX() == Shader.TileMode.REPEAT) {
                        canvas.save();
                        float scale = 2.0f / AndroidUtilities.density;
                        canvas.scale(scale, scale);
                        drawable.setBounds(0, 0, (int) Math.ceil(getMeasuredWidth() / scale), (int) Math.ceil(getRootView().getMeasuredHeight() / scale));
                        oeRecordWallpaperBounds(0, 0, (int) (getMeasuredWidth() * scale), (int) (getRootView().getMeasuredHeight() * scale));
                        drawable.draw(canvas);
                        checkSnowflake(canvas);
                        canvas.restore();
                    } else {
                        int actionBarHeight = (isActionBarVisible() ? ActionBar.getCurrentActionBarHeight() : 0) + (isStatusBarVisible() && occupyStatusBar ? AndroidUtilities.statusBarHeight : 0);
                        int viewHeight = useRootView() ? getRootView().getMeasuredHeight() - actionBarHeight : getHeight();
                        float scaleX = (float) getMeasuredWidth() / (float) drawable.getIntrinsicWidth();
                        float scaleY = (float) (viewHeight) / (float) drawable.getIntrinsicHeight();
                        float scale = Math.max(scaleX, scaleY);
                        int width = (int) Math.ceil(drawable.getIntrinsicWidth() * scale * parallaxScale);
                        int height = (int) Math.ceil(drawable.getIntrinsicHeight() * scale * parallaxScale);
                        int x = (getMeasuredWidth() - width) / 2 + (int) translationX;
                        int y = backgroundTranslationY + (viewHeight - height) / 2 + actionBarHeight + (int) translationY;
                        canvas.save();
                        canvas.clipRect(0, actionBarHeight, width, getMeasuredHeight() - bottomClip);
                        drawable.setBounds(x, y, x + width, y + height);
                        oeRecordWallpaperBounds(x, y, x + width, y + height);
                        drawable.draw(canvas);
                        checkSnowflake(canvas);
                        canvas.restore();
                    }
                } else {
                    if (bottomClip != 0) {
                        canvas.save();
                        canvas.clipRect(0, 0, getMeasuredWidth(), getRootView().getMeasuredHeight() - bottomClip);
                    }
                    if (drawable instanceof ChatBackgroundDrawable) {
                        ((ChatBackgroundDrawable) drawable).setParent(this);
                    }
                    float x = -getMeasuredWidth() * (parallaxScale - 1f) / 2f + translationX;
                    float y = -getRootView().getMeasuredHeight() * (parallaxScale - 1f) / 2f + translationY;
                    drawable.setBounds(
                            (int) x,
                            (int) (backgroundTranslationY + y),
                            (int) (getMeasuredWidth() * parallaxScale + x),
                            (int) (backgroundTranslationY + getRootView().getMeasuredHeight() * parallaxScale + y)
                    );
                    oeRecordWallpaperBounds(
                            (int) x,
                            (int) (backgroundTranslationY + y),
                            (int) (getMeasuredWidth() * parallaxScale + x),
                            (int) (backgroundTranslationY + getRootView().getMeasuredHeight() * parallaxScale + y)
                    );

                    drawable.draw(canvas);
                    checkSnowflake(canvas);
                    if (bottomClip != 0) {
                        canvas.restore();
                    }
                }
                if (a == 1 && giftContainer != null) {
                    if (!(drawable instanceof MotionBackgroundDrawable)) {
                        giftContainer.hide();
                    }
                    giftContainer.setAlpha(oldBackgroundDrawable != null && parentLayout != null ? themeAnimationValue : 1f);
                }
                if (a == 0 && oldBackgroundDrawable != null && themeAnimationValue >= 1.0f) {
                    if (attached && oldBackgroundDrawable instanceof ChatBackgroundDrawable) {
                        ((ChatBackgroundDrawable) oldBackgroundDrawable).onDetachedFromWindow(backgroundView);
                    }
                    if (attached && oldBackgroundDrawable instanceof MotionBackgroundDrawable) {
                        ((MotionBackgroundDrawable) oldBackgroundDrawable).onDetachedFromWindow();
                    }
                    oldBackgroundDrawable = null;
                    oldBackgroundMotion = false;
                    checkMotion();
                    backgroundView.invalidate();
                    AndroidUtilities.runOnUIThread(staticChangedListener);
                }
            }
            if (themeAnimationValue != 1f) {
                backgroundView.invalidate();
            }
        }

        @Override
        public void invalidate() {
            super.invalidate();
            onBackgroundViewInvalidate();
        }
    }

    protected void onBackgroundViewInvalidate() {

    }

    private final MotionBackgroundDrawable.GiftPlacement giftPlacement = new MotionBackgroundDrawable.GiftPlacement();

    /** Moves the gift view to the gift of the current wallpaper, whose bounds are set. */
    private void placeGift(MotionBackgroundDrawable drawable) {
        if (giftContainer == null) {
            return;
        }
        if (!drawable.getGiftPlacement(giftPlacement)) {
            giftContainer.hide();
            return;
        }
        giftContainer.place(giftPlacement);
    }

    /** The views that draw the wallpaper: they stay in place when the content moves. */
    public boolean isBackgroundChild(View child) {
        return child != null && (child == backgroundView || child == giftContainer);
    }

    /** The index right above the wallpaper's views, for content that lies on the wallpaper under everything else. */
    public int getIndexAboveBackground() {
        int index = 0;
        while (index < getChildCount() && isBackgroundChild(getChildAt(index))) {
            index++;
        }
        return index;
    }

    /**
     * The animated gift of a gift wallpaper, over the background view but not in it: the gift invalidates only
     * its own area, and the wallpaper under it can be kept in a layer. The container is the gift's bounding box
     * and clips to it: the chat's content view does not clip its children, so without it an invalidated gift
     * would damage the whole window. It is moved to the gift with translation, in the background view's
     * coordinates whatever the parent's layout does; the gift inside is rotated around the container's center.
     */
    private final class GiftContainer extends FrameLayout {
        final GiftView gift;
        private float centerX, centerY;
        private boolean placed;

        GiftContainer(Context context) {
            super(context);
            setVisibility(INVISIBLE);
            gift = new GiftView(context);
            addView(gift, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.LEFT));
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            applyPosition();
        }

        void place(MotionBackgroundDrawable.GiftPlacement p) {
            final int w = Math.max(1, (int) Math.ceil(p.width));
            final int h = Math.max(1, (int) Math.ceil(p.height));
            final double angle = Math.toRadians(p.rotation);
            final float cos = (float) Math.abs(Math.cos(angle)), sin = (float) Math.abs(Math.sin(angle));
            // the rotated gift's bounding box, one pixel wider on each side for the antialiased edges
            final int cw = (int) Math.ceil(p.width * cos + p.height * sin) + 2;
            final int ch = (int) Math.ceil(p.width * sin + p.height * cos) + 2;
            resize(this, cw, ch);
            resize(gift, w, h);
            gift.setScaleX(p.width / w);
            gift.setScaleY((p.mirrored ? -1 : 1) * p.height / h);
            gift.setRotation(p.rotation);
            gift.setTranslationX((cw - w) / 2f);
            gift.setTranslationY((ch - h) / 2f);
            centerX = p.centerX;
            centerY = p.centerY;
            applyPosition();
            placed = true;
            updateVisibility();
        }

        void hide() {
            placed = false;
            updateVisibility();
        }

        void updateVisibility() {
            final int visibility = placed && backgroundView != null ? backgroundView.getVisibility() : INVISIBLE;
            setVisibility(visibility == VISIBLE ? VISIBLE : INVISIBLE);
        }

        private void applyPosition() {
            if (backgroundView == null) {
                return;
            }
            setTranslationX(backgroundView.getLeft() + centerX - (getLeft() + getWidth() / 2f));
            setTranslationY(backgroundView.getTop() + centerY - (getTop() + getHeight() / 2f));
        }
    }

    /**
     * Sets a view's size at once, without waiting for a layout pass. The parent's next pass measures the same
     * size: the layout params say it, and requestLayout drops the sizes the view cached for earlier measure specs.
     */
    private static void resize(View view, int width, int height) {
        final ViewGroup.LayoutParams lp = view.getLayoutParams();
        if (lp.width == width && lp.height == height && view.getWidth() == width && view.getHeight() == height) {
            return;
        }
        lp.width = width;
        lp.height = height;
        view.requestLayout();
        view.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
        view.layout(view.getLeft(), view.getTop(), view.getLeft() + width, view.getTop() + height);
    }

    /** Draws the gift of the current wallpaper into its own bounds. */
    private final class GiftView extends View {
        GiftView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (!(backgroundDrawable instanceof MotionBackgroundDrawable) || backgroundView == null) {
                return;
            }
            ((MotionBackgroundDrawable) backgroundDrawable).drawGift(canvas, getWidth(), getHeight());
        }
    }

    public void onUpdateBackgroundDrawable(Drawable drawable) {

    }


    public void setBackgroundImage(Drawable bitmap, boolean motion) {
        if (backgroundDrawable == bitmap) {
            return;
        }
        if (backgroundView == null) {
            addView(backgroundView = new BackgroundView(getContext()), 0, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
            addView(giftContainer = new GiftContainer(getContext()), 1, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.LEFT));
            giftView = giftContainer.gift;
            checkLayerType();
        }
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).setOnStaticChangedListener(null);
            ((MotionBackgroundDrawable) backgroundDrawable).setGiftView(null);
        }
        if (bitmap instanceof MotionBackgroundDrawable) {
            MotionBackgroundDrawable motionBackgroundDrawable = (MotionBackgroundDrawable) bitmap;
            motionBackgroundDrawable.setParentView(backgroundView);
            motionBackgroundDrawable.setOnStaticChangedListener(staticChangedListener);
            motionBackgroundDrawable.setGiftView(giftView);
        }
        if (attached && backgroundDrawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) backgroundDrawable).onDetachedFromWindow(backgroundView);
        }
        backgroundDrawable = bitmap;
        if (attached && backgroundDrawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) backgroundDrawable).onAttachedToWindow(backgroundView);
        }
        if (attached && backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).onDetachedFromWindow();
        }
        if (attached && backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).onAttachedToWindow();
        }
        onUpdateBackgroundDrawable(backgroundDrawable);
        checkMotion();
        backgroundView.invalidate();
        checkLayerType();
    }

    private void checkMotion() {
        boolean motion = oldBackgroundMotion || backgroundMotion;
        if (motion) {
            if (parallaxEffect == null) {
                parallaxEffect = new WallpaperParallaxEffect(getContext());
                parallaxEffect.setCallback((offsetX, offsetY, angle) -> {
                    translationX = offsetX;
                    translationY = offsetY;
                    bgAngle = angle;
                    if (backgroundView != null) {
                        backgroundView.invalidate();
                    }
                });
                if (getMeasuredWidth() != 0 && getMeasuredHeight() != 0) {
                    parallaxScale = parallaxEffect.getScale(getMeasuredWidth(), getMeasuredHeight());
                }
            }
            if (!paused) {
                parallaxEffect.setEnabled(true);
            }
        } else if (parallaxEffect != null) {
            parallaxEffect.setEnabled(false);
            parallaxEffect = null;
            parallaxScale = 1.0f;
            translationX = 0;
            translationY = 0;
        }
        AndroidUtilities.runOnUIThread(staticChangedListener);
    }

    private final Runnable staticChangedListener = this::checkLayerType;

    /**
     * A static wallpaper drawn in two passes is kept in a hardware layer: the passes run once, every frame of
     * the window then draws the layer. Not while the wallpaper animates, moves with the parallax, cross-fades
     * between themes or the holiday effect draws over it. An animated gift is drawn by its own view, over the layer.
     */
    private void checkLayerType() {
        if (backgroundView == null) {
            return;
        }
        final boolean cache = backgroundDrawable instanceof MotionBackgroundDrawable
            && ((MotionBackgroundDrawable) backgroundDrawable).isStatic()
            && parallaxEffect == null
            && oldBackgroundDrawable == null
            && snowflakesEffect == null;
        final int type = cache ? LAYER_TYPE_HARDWARE : LAYER_TYPE_NONE;
        if (backgroundView.getLayerType() != type) {
            backgroundView.setLayerType(type, null);
        }
    }

    public Drawable getBackgroundImage() {
        return backgroundDrawable;
    }

    public void setDelegate(SizeNotifierFrameLayoutDelegate delegate) {
        this.delegate = delegate;
    }
    public void addDelegate(SizeNotifierFrameLayoutDelegate delegate) {
        this.delegates.add(delegate);
    }
    public void removeDelegate(SizeNotifierFrameLayoutDelegate delegate) {
        this.delegates.remove(delegate);
    }


    public void setOccupyStatusBar(boolean value) {
        occupyStatusBar = value;
    }

    public void onPause() {
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(false);
        }
        paused = true;
    }

    public void onResume() {
        if (parallaxEffect != null) {
            parallaxEffect.setEnabled(true);
        }
        paused = false;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        notifyHeightChanged();
    }

    public int measureKeyboardHeight() {
        View rootView = getRootView();
        getWindowVisibleDisplayFrame(rect);
        if (rect.bottom == 0 && rect.top == 0) {
            return 0;
        }
        int usableViewHeight = rootView.getHeight() - (rect.top != 0 ? AndroidUtilities.statusBarHeight : 0) - AndroidUtilities.getViewInset(rootView);
        return keyboardHeight = Math.max(0, usableViewHeight - (rect.bottom - rect.top));
    }

    public int getKeyboardHeight() {
        return keyboardHeight;
    }

    public void notifyHeightChanged() {
        if (parallaxEffect != null) {
            parallaxScale = parallaxEffect.getScale(getMeasuredWidth(), getMeasuredHeight());
        }
        if (delegate != null || !delegates.isEmpty()) {
            keyboardHeight = measureKeyboardHeight();
            final boolean isWidthGreater = AndroidUtilities.displaySize.x > AndroidUtilities.displaySize.y;
            post(() -> {
                if (delegate != null) {
                    delegate.onSizeChanged(keyboardHeight, isWidthGreater);
                }
                for (int i = 0; i < delegates.size(); ++i) {
                    delegates.get(i).onSizeChanged(keyboardHeight, isWidthGreater);
                }
            });
        }
    }

    public void setBottomClip(int value) {
        if (value != bottomClip) {
            bottomClip = value;
            if (backgroundView != null) {
                backgroundView.invalidate();
            }
        }
    }

    public void setBackgroundTranslation(int translation) {
        if (translation != backgroundTranslationY) {
            backgroundTranslationY = translation;
            if (backgroundView != null) {
                backgroundView.invalidate();
            }
        }
    }

    public int getBackgroundTranslationY() {
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            return backgroundTranslationY;
        } else if (backgroundDrawable instanceof ChatBackgroundDrawable) {
            return backgroundTranslationY;
        }
        return 0;
    }

    /**
     * Where this layout lays the wallpaper's gradient over an area of a size, the motion offset left out: service
     * elements fill from the same place. A pattern's place starts at the left edge, as onDraw draws it.
     */
    public static GlassSourceBitmap.Placement servicePlacement(@NonNull MotionBackgroundDrawable drawable) {
        return new GlassSourceBitmap.Placement() {
            @Override
            public void getMatrix(int bitmapWidth, int bitmapHeight, float width, float height, @NonNull Matrix out) {
                if (drawable.hasPattern()) {
                    final float patternWidth = drawable.getIntrinsicWidth(), patternHeight = drawable.getIntrinsicHeight();
                    final float scale = Math.max(width / patternWidth, height / patternHeight);
                    final float top = (height - patternHeight * scale) / 2;
                    drawable.getGradientMatrix(bitmapWidth, bitmapHeight, 0, top, patternWidth * scale, top + patternHeight * scale, out);
                } else {
                    drawable.getGradientMatrix(bitmapWidth, bitmapHeight, 0, 0, width, height, out);
                }
            }

            @Override
            public long getGenerationId() {
                return drawable.getPatternGeneration();
            }
        };
    }

    public int getBackgroundSizeY() {
        int offset = 0;
        if (backgroundDrawable instanceof ChatBackgroundDrawable) {
            offset = backgroundTranslationY;
        }
        return getMeasuredHeight() - offset;
    }

    public int getHeightWithKeyboard() {
        return keyboardHeight + getMeasuredHeight();
    }

    public void setEmojiKeyboardHeight(int height) {
        if (emojiHeight != height) {
            emojiHeight = height;
            if (backgroundView != null) {
                backgroundView.invalidate();
            }
        }
    }

    public void setEmojiOffset(boolean animInProgress, float offset) {
        if (emojiOffset != offset || animationInProgress != animInProgress) {
            emojiOffset = offset;
            animationInProgress = animInProgress;
            if (backgroundView != null) {
                backgroundView.invalidate();
            }
        }
    }

    private void checkSnowflake(Canvas canvas) {
        if (((backgroundView != null && Theme.canStartHolidayAnimation() && LiteMode.isEnabled(LiteMode.FLAG_CHAT_BACKGROUND)) || NaConfig.INSTANCE.getChatDecoration().Int() == 1) && NaConfig.INSTANCE.getChatDecoration().Int() != 2) {
            if (snowflakesEffect == null) {
                snowflakesEffect = new SnowflakesEffect(1);
                snowflakesEffect.setForcedColor(0xFFFFFFFF);
            }
            snowflakesEffect.onDraw(backgroundView, canvas);
        }
    }

    protected boolean useRootView() {
        return true;
    }

    protected boolean isActionBarVisible() {
        return true;
    }

    protected boolean isStatusBarVisible() {
        return true;
    }

    protected AdjustPanLayoutHelper createAdjustPanLayoutHelper() {
        return null;
    }

    public void setSkipBackgroundDrawing(boolean skipBackgroundDrawing) {
        if (this.skipBackgroundDrawing != skipBackgroundDrawing) {
            this.skipBackgroundDrawing = skipBackgroundDrawing;
            if (backgroundView != null) {
                backgroundView.invalidate();
            }
        }
    }

    protected Drawable getNewDrawable() {
        return Theme.getCachedWallpaperNonBlocking();
    }

    protected boolean getNewDrawableMotion() {
        return Theme.isWallpaperMotion();
    }

    @Override
    protected boolean verifyDrawable(Drawable who) {
        return who == getBackgroundImage() || super.verifyDrawable(who);
    }

    public void startBlur() {
        if (!blurIsRunning || blurGeneratingTuskIsRunning || !invalidateBlur || !SharedConfig.chatBlurEnabled() || DRAW_USING_RENDERNODE()) {
            return;
        }

        int blurAlpha = Color.alpha(Theme.getColor(Theme.key_chat_BlurAlphaSlow));
        if (blurAlpha == 255) {
            return;
        }
        int lastW = getMeasuredWidth();
        int lastH = ActionBar.getCurrentActionBarHeight() + AndroidUtilities.statusBarHeight + dp(100);
        if (lastW < DOWN_SCALE || lastH < DOWN_SCALE) {
            return;
        }

        invalidateBlur = false;
        blurGeneratingTuskIsRunning = true;

        int bitmapH = (int) (lastH / DOWN_SCALE) + TOP_CLIP_OFFSET;
        int bitmapW = (int) (lastW / DOWN_SCALE);
        BlurBitmap bitmap = null;
        if (!unusedBitmaps.isEmpty()) {
            bitmap = unusedBitmaps.remove(unusedBitmaps.size() - 1);
            if (bitmap.topBitmap.getWidth() != bitmapW || bitmap.topBitmap.getHeight() != bitmapH || needBlurBottom && bitmap.bottomBitmap == null) {
                bitmap.recycle();
                bitmap = null;
            }
        }
        if (bitmap == null) {
            bitmap = new BlurBitmap();
            bitmap.topBitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888);
            bitmap.topCanvas = new SimplerCanvas(bitmap.topBitmap);
            if (needBlurBottom) {
                bitmap.bottomBitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888);
                bitmap.bottomCanvas = new SimplerCanvas(bitmap.bottomBitmap);
            }
        } else {
            bitmap.topBitmap.eraseColor(Color.TRANSPARENT);
            if (bitmap.bottomBitmap != null) {
                bitmap.bottomBitmap.eraseColor(Color.TRANSPARENT);
            }
        }

        float sX = (float) bitmapW / lastW;
        float sY = (float) (bitmapH - TOP_CLIP_OFFSET) / lastH;
        bitmap.pixelFixOffset = getScrollOffset() % (int) (DOWN_SCALE * 2);
        int saveCount = bitmap.topCanvas.save();
        bitmap.topCanvas.clipRect(1, 10 * sY, bitmapW, bitmapH - 1);
        bitmap.topCanvas.scale(sX, sY);
        bitmap.topCanvas.translate(0, 10 * sY + bitmap.pixelFixOffset);
        bitmap.topScaleX = 1f / sX;
        bitmap.topScaleY = 1f / sY;
        drawList(bitmap.topCanvas, true, null);
        bitmap.topCanvas.restoreToCount(saveCount);

        bitmap.needBlurBottom = needBlurBottom;
        if (needBlurBottom) {
            bitmap.bottomOffset = getBottomOffset() - lastH;
            bitmap.drawnListTranslationY = getBottomOffset();
            saveCount = bitmap.bottomCanvas.save();
            bitmap.bottomCanvas.clipRect(1, 10 * sY, bitmapW, bitmapH - 1);
            bitmap.bottomCanvas.scale(sX, sY);
            bitmap.bottomCanvas.translate(0, 10 * sY - bitmap.bottomOffset + bitmap.pixelFixOffset);
            bitmap.bottomScaleX = 1f / sX;
            bitmap.bottomScaleY = 1f / sY;
            drawList(bitmap.bottomCanvas, false, null);
            bitmap.bottomCanvas.restoreToCount(saveCount);
        }

        if (blurQueue == null) {
            blurQueue = new DispatchQueue("BlurQueue");
        }
        final BlurBitmap captured = bitmap;
        final int radius = (int) (Math.max(6, Math.max(lastH, lastW) / 180) * 2.5f);
        blurQueue.postRunnable(() -> {
            Utilities.stackBlurBitmap(captured.topBitmap, radius);
            if (captured.needBlurBottom) {
                Utilities.stackBlurBitmap(captured.bottomBitmap, radius);
            }
            AndroidUtilities.runOnUIThread(() -> setBlurBitmap(captured));
        });
    }

    private void setBlurBitmap(BlurBitmap bitmap) {
        if (!blurIsRunning) {
            bitmap.recycle();
            blurGeneratingTuskIsRunning = false;
            return;
        }
        if (blurCrossfade != null) {
            blurCrossfade.cancel();
        }
        final BlurBitmap oldBitmap = prevBitmap = currentBitmap;
        currentBitmap = bitmap;
        blurPaintTop2.setShader(blurPaintTop.getShader());
        blurPaintBottom2.setShader(blurPaintBottom.getShader());
        blurPaintTop.setShader(new BitmapShader(bitmap.topBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        blurPaintBottom.setShader(bitmap.needBlurBottom ? new BitmapShader(bitmap.bottomBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) : null);
        blurCrossfadeProgress = 0;
        blurCrossfade = ValueAnimator.ofFloat(0, 1f);
        blurCrossfade.addUpdateListener(animation -> {
            blurCrossfadeProgress = (float) animation.getAnimatedValue();
            invalidateBlurredViews();
        });
        blurCrossfade.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                blurCrossfadeProgress = 1f;
                if (oldBitmap != null) {
                    unusedBitmaps.add(oldBitmap);
                }
                prevBitmap = null;
                blurPaintTop2.setShader(null);
                blurPaintBottom2.setShader(null);
                invalidateBlurredViews();
            }
        });
        blurCrossfade.setDuration(50);
        blurCrossfade.start();
        invalidateBlurredViews();

        AndroidUtilities.runOnUIThread(() -> {
            blurGeneratingTuskIsRunning = false;
            startBlur();
        }, 16);
    }

    public void updateBlurContent() {
        if (DRAW_USING_RENDERNODE() && needBlur) {
            invalidateBlurredViews();
        }
    }

    public void invalidateBlurredViews() {
        blurNodeInvalidated[0] = true;
        blurNodeInvalidated[1] = true;
        for (int i = 0; i < blurBehindViews.size(); i++) {
            blurBehindViews.get(i).invalidate();
        }
    }

    protected float getBottomOffset() {
        return getMeasuredHeight();
    }

    protected float getListTranslationY() {
        return 0f;
    }

    protected Theme.ResourcesProvider getResourceProvider() {
        return null;
    }

    protected void drawList(Canvas blurCanvas, boolean top, ArrayList<IViewWithInvalidateCallback> views) {
    }

    protected int getScrollOffset() {
        return 0;
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (blurIsRunning) {
            blurNodeInvalidatedThisFrame[0] = false;
            blurNodeInvalidatedThisFrame[1] = false;
            startBlur();
        }
        super.dispatchDraw(canvas);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).setOnStaticChangedListener(staticChangedListener);
            checkLayerType();
        }
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).setOnStaticChangedListener(staticChangedListener);
            checkLayerType();
            invalidateBlurredViews();
        }
        if (backgroundDrawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) backgroundDrawable).onAttachedToWindow(backgroundView);
        }
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).onAttachedToWindow();
        }
        if (oldBackgroundDrawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) oldBackgroundDrawable).onAttachedToWindow(backgroundView);
        }
        if (oldBackgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) oldBackgroundDrawable).onAttachedToWindow();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        attached = false;
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).setOnStaticChangedListener(null);
        }
        blurIsRunning = false;
        if (blurCrossfade != null) {
            blurCrossfade.cancel();
            blurCrossfade = null;
        }
        blurPaintTop.setShader(null);
        blurPaintTop2.setShader(null);
        blurPaintBottom.setShader(null);
        blurPaintBottom2.setShader(null);
        if (currentBitmap != null) {
            currentBitmap.recycle();
            currentBitmap = null;
        }
        for (BlurBitmap bitmap : unusedBitmaps) {
            bitmap.recycle();
        }
        unusedBitmaps.clear();
        blurNodes = null;
        for (IViewWithInvalidateCallback view : views) {
            view.listenInvalidate(null);
        }
        views.clear();
        lastViews.clear();
        if (backgroundDrawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) backgroundDrawable).onDetachedFromWindow(backgroundView);
        }
        if (oldBackgroundDrawable instanceof ChatBackgroundDrawable) {
            ((ChatBackgroundDrawable) oldBackgroundDrawable).onDetachedFromWindow(backgroundView);
        }
        if (backgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) backgroundDrawable).onDetachedFromWindow();
        }
        if (oldBackgroundDrawable instanceof MotionBackgroundDrawable) {
            ((MotionBackgroundDrawable) oldBackgroundDrawable).onDetachedFromWindow();
        }
    }

    // exteradive: точная геометрия обоев на экране (обновляется при каждом их рисовании,
    // включая параллакс и сдвиг при скролле) — стекло баблов строится по ней.
    public final Rect oeWallpaperDrawBounds = new Rect();

    public boolean oeHasWallpaperBounds() {
        return !oeWallpaperDrawBounds.isEmpty();
    }

    public void oeRecordWallpaperBounds(int left, int top, int right, int bottom) {
        oeWallpaperDrawBounds.set(left, top, right, bottom);
    }

    public boolean blurWasDrawn() {
        return SharedConfig.chatBlurEnabled() && (DRAW_USING_RENDERNODE() || currentBitmap != null);
    }

    // exteradive: «стекло» баблов — заблюренная копия текущих обоев чата.
    // Блюр заметно чётче, чем у панели-навбара (~1/3 ширины), чтобы обои
    // динамически проглядывали сквозь прозрачность.
    private Bitmap oeCachedBlurredWallpaper;
    private Bitmap oeCachedBlurSource;
    private Bitmap oeCachedStrongBlurredWallpaper;
    private Bitmap oeStrongCachedBlurSource;

    public Bitmap oeGetBlurredWallpaper() {
        if (!SharedConfig.bubbleBlur) {
            oeCachedBlurredWallpaper = null;
            oeCachedBlurSource = null;
            return null;
        }
        return oeBuildWallpaperFrost(1);
    }

    /**
     * exteradive: мороз для приподнятого сообщения и панелей над чатом —
     * те же обои, но радиус второй проходки втрое больше «блюра сообщений».
     * Не зависит от тумблера Blur Messages: у панелей свои настройки.
     */
    public Bitmap oeGetStrongBlurredWallpaper() {
        return oeBuildWallpaperFrost(3);
    }

    private Bitmap oeResolveWallpaperSource() {
        Drawable drawable = backgroundDrawable;
        if (drawable == null) {
            drawable = oldBackgroundDrawable;
        }
        if (drawable == null) {
            return null;
        }
        if (drawable instanceof ChatBackgroundDrawable) {
            drawable = ((ChatBackgroundDrawable) drawable).getDrawable(false);
        }
        if (drawable instanceof BitmapDrawable) {
            return ((BitmapDrawable) drawable).getBitmap();
        } else if (drawable instanceof MotionBackgroundDrawable) {
            return ((MotionBackgroundDrawable) drawable).getBitmap();
        }
        // Сплошной цвет без файла обоев — блюр невозможен и не нужен.
        return null;
    }

    private Bitmap oeBuildWallpaperFrost(int strength) {
        Bitmap source = oeResolveWallpaperSource();
        if (source == null || source.isRecycled()) {
            return null;
        }
        Bitmap cached = strength == 1 ? oeCachedBlurredWallpaper : oeCachedStrongBlurredWallpaper;
        Bitmap cachedSource = strength == 1 ? oeCachedBlurSource : oeStrongCachedBlurSource;
        if (source == cachedSource && cached != null && !cached.isRecycled()) {
            return cached;
        }
        // Блюрим до ~1/3 разрешения: детали обоев остаются различимы сквозь бабл.
        try {
            float maxDim = Math.max(source.getWidth(), source.getHeight());
            float scaleFactor = Math.max(1f, maxDim / (float) AndroidUtilities.dp(240));
            Bitmap blurred = Utilities.stackBlurBitmapWithScaleFactor(source, scaleFactor);
            if (blurred != null && !blurred.isRecycled() && blurred != source) {
                // Вторая проходка с явным сильным радиусом: первое размытие (radius
                // зажат снизу 10px) давало едва заметный мороз, читавшийся только
                // при полной непрозрачности стекла. Сила умножается на коэффициент:
                // база — «блюр сообщений», х3 — приподнятое сообщение и панели.
                int strongRadius = strength * Math.max(10, Math.max(blurred.getWidth(), blurred.getHeight()) / 12);
                Utilities.stackBlurBitmap(blurred, strongRadius);
                blurred.setHasAlpha(false);
                if (strength == 1) {
                    oeCachedBlurSource = source;
                    oeCachedBlurredWallpaper = blurred;
                } else {
                    oeStrongCachedBlurSource = source;
                    oeCachedStrongBlurredWallpaper = blurred;
                }
                return blurred;
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
        return null;
    }

    private float lastDrawnBottomBlurOffset;
    private float drawnBottomOffset;
    private RenderNode[] blurNodes;
    private boolean[] blurNodeInvalidatedThisFrame = new boolean[2];
    private boolean[] blurNodeInvalidated = new boolean[2];
    public static boolean drawingBlur;

    private final ArrayList<IViewWithInvalidateCallback> lastViews = new ArrayList<>();
    private final ArrayList<IViewWithInvalidateCallback> views = new ArrayList<>();

    private void drawListWithCallbacks(Canvas canvas, boolean top) {
        if (!invalidateOptimized()) {
            drawList(canvas, top, null);
        } else {
            lastViews.clear();
            lastViews.addAll(views);
            views.clear();
            drawList(canvas, top, views);
            for (IViewWithInvalidateCallback view : lastViews) {
                view.listenInvalidate(null);
            }
            for (IViewWithInvalidateCallback view : views) {
                view.listenInvalidate(this::updateBlurContent);
            }
        }
    }

    protected boolean invalidateOptimized() {
        return false;
    }

    public static float getRenderNodeScale() {
        switch (SharedConfig.getDevicePerformanceClass()) {
            case SharedConfig.PERFORMANCE_CLASS_HIGH:
                return AndroidUtilities.density;
            case SharedConfig.PERFORMANCE_CLASS_AVERAGE:
                return dp(12);
            default:
            case SharedConfig.PERFORMANCE_CLASS_LOW:
                return dp(15);
        }
    }

    public static float getBlurRadius() {
        switch (SharedConfig.getDevicePerformanceClass()) {
            case SharedConfig.PERFORMANCE_CLASS_HIGH:
                return 60;
            case SharedConfig.PERFORMANCE_CLASS_AVERAGE:
                return 4;
            default:
            case SharedConfig.PERFORMANCE_CLASS_LOW:
                return 3;
        }
    }

    protected float getBlurRadiusInternal() {
        return getBlurRadius();
    }

    public void drawBlurRect(Canvas canvas, float y, Rect rectTmp, Paint blurScrimPaint, boolean top) {
        int blurAlpha = Color.alpha(Theme.getColor(DRAW_USING_RENDERNODE() && SharedConfig.getDevicePerformanceClass() == SharedConfig.PERFORMANCE_CLASS_HIGH ? Theme.key_chat_BlurAlpha : Theme.key_chat_BlurAlphaSlow, getResourceProvider()));
        drawBlurRect(canvas, y, rectTmp, blurScrimPaint, top, blurAlpha);
    }

    public void drawBlurRect(Canvas canvas, float y, Rect rectTmp, Paint blurScrimPaint, boolean top, float alpha) {
        int blurAlpha = Color.alpha(Theme.getColor(DRAW_USING_RENDERNODE() && SharedConfig.getDevicePerformanceClass() == SharedConfig.PERFORMANCE_CLASS_HIGH ? Theme.key_chat_BlurAlpha : Theme.key_chat_BlurAlphaSlow, getResourceProvider()));
        drawBlurRect(canvas, y, rectTmp, blurScrimPaint, top, lerp(0xFF, blurAlpha, alpha));
    }

    public void drawBlurRect(Canvas canvas, float y, Rect rectTmp, Paint blurScrimPaint, boolean top, int blurAlpha) {
        if (!SharedConfig.chatBlurEnabled()) {
            canvas.drawRect(rectTmp, blurScrimPaint);
            return;
        }
        if (DRAW_USING_RENDERNODE()) {
            if (!canvas.isHardwareAccelerated()) {
                canvas.drawRect(rectTmp, blurScrimPaint);
                return;
            }
            if (blurNodes == null) {
                blurNodes = new RenderNode[2];
            }
            final float scale = getRenderNodeScale();
            final int a = top ? 0 : 1;
            if (!top && !blurNodeInvalidated[a] && Math.abs(getBottomOffset() - lastDrawnBottomBlurOffset) > 0.1f) {
                blurNodeInvalidated[a] = true;
            }
            int pad = (int) dp(12 * 3);
            if (blurAlpha < 255 && blurNodeInvalidated[a] && !blurNodeInvalidatedThisFrame[a]) {
                if (blurNodes[a] == null) {
                    blurNodes[a] = new RenderNode("blurNode" + a);
                    ColorMatrix colorMatrix = new ColorMatrix();
                    colorMatrix.setSaturation(2f);
                    blurNodes[a].setRenderEffect(RenderEffect.createChainEffect(
                            RenderEffect.createBlurEffect(getBlurRadiusInternal(), getBlurRadiusInternal(), Shader.TileMode.DECAL),
                            RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(colorMatrix))
                    ));
                }
                int lastW = getMeasuredWidth();
                int lastH = ActionBar.getCurrentActionBarHeight() + AndroidUtilities.statusBarHeight + dp(100);
                blurNodes[a].setPosition(0, 0, (int) (lastW / scale), (int) ((lastH + 2 * pad) / scale));
                RecordingCanvas recordingCanvas = blurNodes[a].beginRecording();
                drawingBlur = true;
                recordingCanvas.scale(1f / scale, 1f / scale);
                recordingCanvas.drawPaint(blurScrimPaint);
                recordingCanvas.translate(0, pad);
                if (!top) {
                    recordingCanvas.translate(0, -(drawnBottomOffset = (lastDrawnBottomBlurOffset = getBottomOffset()) - lastH));
                }
                drawListWithCallbacks(recordingCanvas, top);
                drawingBlur = false;
                blurNodes[a].endRecording();
                blurNodeInvalidatedThisFrame[a] = true;
                blurNodeInvalidated[a] = false;
            }

            if (!invalidateOptimized()) {
                blurNodeInvalidated[a] = true;
                invalidateBlurredViews();
            }

            canvas.save();
            canvas.drawRect(rectTmp, blurScrimPaint);
            canvas.clipRect(rectTmp);
            if (blurNodes[a] != null && blurAlpha < 255) {
                blurNodes[a].setAlpha(1f - blurAlpha / 255f);
                if (top) {
                    canvas.translate(0, -y - getTranslationY());
                } else {
                    canvas.translate(0, -y + drawnBottomOffset - (lastDrawnBottomBlurOffset - (getBottomOffset() + getListTranslationY())));
                }
                canvas.translate(0, -pad);
                canvas.scale(scale, scale);
                canvas.drawRenderNode(blurNodes[a]);
            }
            canvas.restore();
            return;
        }
        if (currentBitmap == null) {
            canvas.drawRect(rectTmp, blurScrimPaint);
            return;
        }

        updateBlurShaderPosition(y, top);
        blurScrimPaint.setAlpha(255);
        if (blurCrossfadeProgress != 1f && selectedBlurPaint2.getShader() != null) {
            canvas.drawRect(rectTmp, blurScrimPaint);
            canvas.drawRect(rectTmp, selectedBlurPaint2);
            canvas.saveLayerAlpha(rectTmp.left, rectTmp.top, rectTmp.right, rectTmp.bottom, (int) (blurCrossfadeProgress * 255), Canvas.ALL_SAVE_FLAG);
            canvas.drawRect(rectTmp, blurScrimPaint);
            canvas.drawRect(rectTmp, selectedBlurPaint);
            canvas.restore();
        } else {
            canvas.drawRect(rectTmp, blurScrimPaint);
            canvas.drawRect(rectTmp, selectedBlurPaint);
        }

        blurScrimPaint.setAlpha(blurAlpha);
        canvas.drawRect(rectTmp, blurScrimPaint);
    }

    public void drawBlurCircle(Canvas canvas, float viewY, float cx, float cy, float radius, Paint blurScrimPaint, boolean top) {
        int blurAlpha = Color.alpha(Theme.getColor(DRAW_USING_RENDERNODE() ? Theme.key_chat_BlurAlpha : Theme.key_chat_BlurAlphaSlow));
        if (currentBitmap == null || !SharedConfig.chatBlurEnabled()) {
            canvas.drawCircle(cx, cy, radius, blurScrimPaint);
            return;
        }
        updateBlurShaderPosition(viewY, top);
        blurScrimPaint.setAlpha(255);
        if (blurCrossfadeProgress != 1f && selectedBlurPaint2.getShader() != null) {
            canvas.drawCircle(cx, cy, radius, blurScrimPaint);
            canvas.drawCircle(cx, cy, radius, selectedBlurPaint2);
            canvas.saveLayerAlpha(cx - radius, cy - radius, cx + radius, cy + radius, (int) (blurCrossfadeProgress * 255), Canvas.ALL_SAVE_FLAG);
            canvas.drawCircle(cx, cy, radius, blurScrimPaint);
            canvas.drawCircle(cx, cy, radius, selectedBlurPaint);
            canvas.restore();
        } else {
            canvas.drawCircle(cx, cy, radius, blurScrimPaint);
            canvas.drawCircle(cx, cy, radius, selectedBlurPaint);
        }

        blurScrimPaint.setAlpha(blurAlpha);
        canvas.drawCircle(cx, cy, radius, blurScrimPaint);
    }

    private void updateBlurShaderPosition(float viewY, boolean top) {
        selectedBlurPaint = top ? blurPaintTop : blurPaintBottom;
        selectedBlurPaint2 = top ? blurPaintTop2 : blurPaintBottom2;

        if (top) {
            viewY += getTranslationY();
        }

        if (selectedBlurPaint.getShader() != null) {
            matrix.reset();
            matrix2.reset();
            if (!top) {
                float y1 = -viewY + currentBitmap.bottomOffset - currentBitmap.pixelFixOffset - TOP_CLIP_OFFSET - (currentBitmap.drawnListTranslationY - (getBottomOffset() + getListTranslationY()));
                matrix.setTranslate(0, y1);
                matrix.preScale(currentBitmap.bottomScaleX, currentBitmap.bottomScaleY);

                if (prevBitmap != null) {
                    y1 = -viewY + prevBitmap.bottomOffset - prevBitmap.pixelFixOffset - TOP_CLIP_OFFSET - (prevBitmap.drawnListTranslationY - (getBottomOffset() + getListTranslationY()));
                    matrix2.setTranslate(0, y1);
                    matrix2.preScale(prevBitmap.bottomScaleX, prevBitmap.bottomScaleY);
                }
            } else {
                matrix.setTranslate(0, -viewY - currentBitmap.pixelFixOffset - TOP_CLIP_OFFSET);
                matrix.preScale(currentBitmap.topScaleX, currentBitmap.topScaleY);

                if (prevBitmap != null) {
                    matrix2.setTranslate(0, -viewY - prevBitmap.pixelFixOffset - TOP_CLIP_OFFSET);
                    matrix2.preScale(prevBitmap.topScaleX, prevBitmap.topScaleY);
                }
            }

            selectedBlurPaint.getShader().setLocalMatrix(matrix);
            if (selectedBlurPaint2.getShader() != null) {
                selectedBlurPaint2.getShader().setLocalMatrix(matrix);
            }
        }
    }

    protected float getBottomTranslation() {
        return 0;
    }

    private static class BlurBitmap {
        public boolean needBlurBottom;
        int pixelFixOffset;
        Canvas topCanvas;
        Bitmap topBitmap;
        float topScaleX, topScaleY;
        float bottomScaleX, bottomScaleY;
        float bottomOffset;
        float drawnListTranslationY;

        Canvas bottomCanvas;
        Bitmap bottomBitmap;

        public void recycle() {
            topBitmap.recycle();
            if (bottomBitmap != null) {
                bottomBitmap.recycle();
            }
        }
    }

    public static class SimplerCanvas extends Canvas {
        public SimplerCanvas(Bitmap bitmap) {
            super(bitmap);
        }

        // all calls to render text for blur should be replaced with drawRect using SpoilerEffect.layoutDrawMaybe

        @Override
        public void drawText(@NonNull char[] text, int index, int count, float x, float y, @NonNull Paint paint) {
            // NOP
//            super.drawText(text, index, count, x, y, paint);
        }

        @Override
        public void drawText(@NonNull String text, int start, int end, float x, float y, @NonNull Paint paint) {
            // NOP
//            super.drawText(text, start, end, x, y, paint);
        }

        @Override
        public void drawText(@NonNull String text, float x, float y, @NonNull Paint paint) {
            // NOP
//            super.drawText(text, x, y, paint);
        }

        @Override
        public void drawText(@NonNull CharSequence text, int start, int end, float x, float y, @NonNull Paint paint) {
            // NOP
//            super.drawText(text, start, end, x, y, paint);
        }

        @Override
        public void drawTextRun(@NonNull CharSequence text, int start, int end, int contextStart, int contextEnd, float x, float y, boolean isRtl, @NonNull Paint paint) {
            // NOP
//            super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint);
        }

        @Override
        public void drawTextRun(@NonNull MeasuredText text, int start, int end, int contextStart, int contextEnd, float x, float y, boolean isRtl, @NonNull Paint paint) {
            // NOP
//            super.drawTextRun(text, start, end, contextStart, contextEnd, x, y, isRtl, paint);
        }

        @Override
        public void drawTextRun(@NonNull char[] text, int index, int count, int contextIndex, int contextCount, float x, float y, boolean isRtl, @NonNull Paint paint) {
            // NOP
//            super.drawTextRun(text, index, count, contextIndex, contextCount, x, y, isRtl, paint);
        }

        @Override
        public void drawTextOnPath(@NonNull char[] text, int index, int count, @NonNull Path path, float hOffset, float vOffset, @NonNull Paint paint) {
            // NOP
//            super.drawTextOnPath(text, index, count, path, hOffset, vOffset, paint);
        }

        @Override
        public void drawTextOnPath(@NonNull String text, @NonNull Path path, float hOffset, float vOffset, @NonNull Paint paint) {
            // NOP
//            super.drawTextOnPath(text, path, hOffset, vOffset, paint);
        }

        @Override
        public boolean clipPath(@NonNull Path path) {
            // NOP
            return false;
//            return super.clipPath(path);
        }

        @Override
        public boolean clipPath(@NonNull Path path, @NonNull Region.Op op) {
            // NOP
            return false;
//            return super.clipPath(path, op);
        }
    }

    @Override
    public void updateColors() {

    }
}
