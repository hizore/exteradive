package org.telegram.ui.ActionBar;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.NinePatchDrawable;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.Components.MotionBackgroundDrawable;
import org.telegram.ui.Components.blur3.utils.NinePatchBuilder;
import org.telegram.ui.Components.SizeNotifierFrameLayout;

import java.nio.ByteBuffer;
import java.util.Arrays;

import app.exteraless.appearance.AppearanceConfig;
import app.exteraless.appearance.Md3ChatStyle;

public class MessageDrawable extends Drawable {

    private Shader gradientShader;
    private int currentBackgroundHeight;
    public Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Paint selectedPaint;
    private int currentColor;
    private int currentGradientColor1;
    private int currentGradientColor2;
    private int currentGradientColor3;
    private boolean currentAnimateGradient;

    private RectF rect = new RectF();
    private Matrix matrix = new Matrix();
    private int currentType;
    public boolean isSelected;
    private Path path;

    public Path getPath() {
        return path;
    }

    private Rect backupRect = new Rect();

    private Theme.ResourcesProvider resourcesProvider;
    private final boolean isOut;

    private int topY;
    private boolean isTopNear;
    private boolean isBottomNear;
    private boolean botButtonsBottom;
    public boolean themePreview;

    public static MotionBackgroundDrawable[] motionBackground = new MotionBackgroundDrawable[3];

    public Integer overrideColor = null;
    private int widgetBubbleColor;
    public boolean shadow = true;
    private int[] currentShadowDrawableRadius = new int[]{-1, -1, -1, -1};
    private Bitmap[] shadowDrawableBitmap = new Bitmap[4];
    private Drawable[] shadowDrawable = new Drawable[4];
    private int[] shadowDrawableColor = new int[]{0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff};

    private int[][] currentBackgroundDrawableRadius = new int[][]{
            {-1, -1, -1, -1},
            {-1, -1, -1, -1},
            {-1, -1, -1, -1},
            {-1, -1, -1, -1}
    };
    private Drawable[][] backgroundDrawable = new Drawable[4][4];
    private int[][] backgroundDrawableColor = new int[][]{
            {0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff},
            {0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff},
            {0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff},
            {0xffffffff, 0xffffffff, 0xffffffff, 0xffffffff}
    };
    private boolean[][] backgroundDrawableNoTail = new boolean[4][4];
    private final boolean[][] backgroundDrawableMd3 = new boolean[4][4];
    private final float[] md3Corners = new float[8];
    private int md3TintColor;
    private PorterDuffColorFilter md3TintFilter;

    public static final int TYPE_TEXT = 0;
    public static final int TYPE_MEDIA = 1;
    public static final int TYPE_PREVIEW = 2;

    Drawable transitionDrawable;
    int transitionDrawableColor;
    private int alpha;
    private boolean drawFullBubble;

    public MessageDrawable crossfadeFromDrawable;
    public float crossfadeProgress;
    public boolean isCrossfadeBackground;
    public boolean lastDrawWithShadow;
    private Bitmap crosfadeFromBitmap;
    private Shader crosfadeFromBitmapShader;

    PathDrawParams pathDrawCacheParams;
    private int overrideRoundRadius;
    private float overrideRounding;
    public boolean forceInvalidatePath;

    // exteradive: непрозрачность бабла (1 = как из темы) и «стекло» под полупрозрачным фоном.
    public float oeOpacityFactor = 1f;

    public interface oeGlassBitmapSource {
        Bitmap oeGetWallpaperBlurBitmap();

        /** Точный прямоугольник обоев на экране (те же bounds, что при их рисовании), или null для fallback на весь экран. */
        Rect oeGetWallpaperScreenBounds();

        /** Приподнятое сообщение: мороз берётся втрое сильнее обычного «блюра сообщений». */
        default boolean oeIsStrongGlass() {
            return false;
        }
    }

    public oeGlassBitmapSource oeGlassSource;

    public void setOEGlassSource(oeGlassBitmapSource source) {
        if (oeGlassSource != source) {
            oeGlassSource = source;
        }
    }

    public MessageDrawable(int type, boolean out, boolean selected) {
        this(type, out, selected, null);
    }

    /** TYPE_MEDIA bubbles have no tail inset: the body spans the bounds minus the padding on both sides */
    public boolean isMediaType() {
        return currentType == TYPE_MEDIA;
    }

    public MessageDrawable(int type, boolean out, boolean selected, Theme.ResourcesProvider resourcesProvider) {
        super();
        this.resourcesProvider = resourcesProvider;
        isOut = out;
        currentType = type;
        isSelected = selected;
        path = new Path();
        selectedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        alpha = 255;
    }

    // compact mode: incoming bubbles are not drawn, outgoing ones are a solid tint without gradient or shadow
    // the cached bubble bitmap is rendered through draw(), and must not be left empty by compact mode
    private boolean renderingBackgroundCache;

    private boolean isCompact() {
        return Theme.isCompactMode(resourcesProvider) && currentType != TYPE_PREVIEW && overrideColor == null && widgetBubbleColor == 0;
    }

    public boolean isMd3Bubble() {
        return currentType != TYPE_PREVIEW && overrideColor == null && AppearanceConfig.md3Chat();
    }

    private int md3ShapeKey() {
        return isMd3Bubble() ? 1 | (isOut ? 2 : 0) | (isTopNear ? 4 : 0) | (isBottomNear ? 8 : 0)
                | (botButtonsBottom ? 16 : 0) | (currentType == TYPE_MEDIA ? 32 : 0) : 0;
    }

    private int md3Surface(int color) {
        return widgetBubbleColor != 0 ? color : Md3ChatStyle.bubbleSurface(color, getColor(Theme.key_chat_messagePanelSend), isOut);
    }

    /** Already resolved by WidgetSandboxTheme so the embed and its chat bubble share a surface. */
    public void setWidgetBubbleColor(int color) {
        widgetBubbleColor = color;
    }

    private int solidBubbleColor(boolean selected) {
        if (overrideColor != null) return overrideColor;
        if (widgetBubbleColor != 0) return selected ? Theme.blendOver(widgetBubbleColor, getColor(Theme.key_chat_outBubbleGradientSelectedOverlay)) : widgetBubbleColor;
        if (isOut && isCompact()) return getCompactOutColor(selected);
        return getColor(isOut ? (selected ? Theme.key_chat_outBubbleSelected : Theme.key_chat_outBubble)
                : (selected ? Theme.key_chat_inBubbleSelected : Theme.key_chat_inBubble));
    }

    private int getCompactOutColor(boolean selected) {
        int color = getColor(Theme.key_chat_compact_outBackground);
        if (selected) {
            color = ColorUtils.setAlphaComponent(color, Math.min(0xFF, Color.alpha(color) * 2));
        }
        return ColorUtils.compositeColors(color, getColor(Theme.key_chat_compact_background));
    }

    public boolean hasGradient() {
        return gradientShader != null && Theme.shouldDrawGradientIcons;
    }

    public void applyMatrixScale() {
        if (gradientShader instanceof BitmapShader) {
            if (isCrossfadeBackground && crosfadeFromBitmap != null) {
                int num = currentType == TYPE_PREVIEW ? 1 : 0;
                float scaleW = (crosfadeFromBitmap.getWidth() / (float) motionBackground[num].getBounds().width());
                float scaleH = (crosfadeFromBitmap.getHeight() / (float) motionBackground[num].getBounds().height());
                float scale = 1.0f / Math.min(scaleW, scaleH);
                matrix.postScale(scale, scale);
            } else {
                int num;
                if (themePreview) {
                    num = 2;
                } else {
                    num = currentType == TYPE_PREVIEW ? 1 : 0;
                }
                Bitmap bitmap = motionBackground[num].getBitmap();
                float scaleW = (bitmap.getWidth() / (float) motionBackground[num].getBounds().width());
                float scaleH = (bitmap.getHeight() / (float) motionBackground[num].getBounds().height());
                float scale = 1.0f / Math.min(scaleW, scaleH);
                matrix.postScale(scale, scale);
            }
        }
    }

    public Shader getGradientShader() {
        return gradientShader;
    }

    public Matrix getMatrix() {
        return matrix;
    }

    protected int getColor(int key) {
        if (currentType == TYPE_PREVIEW) {
            return Theme.getColor(key);
        }
        if (resourcesProvider != null) {
            return resourcesProvider.getColor(key);
        }
        return Theme.getColor(key);
    }

    protected int getCurrentColor(int key) {
        if (currentType == TYPE_PREVIEW) {
            return Theme.getColor(key);
        }
        return resourcesProvider != null ? resourcesProvider.getCurrentColor(key) : Theme.getCurrentColor(key);
    }

    public void setBotButtonsBottom(boolean botButtonsBottom) {
        this.botButtonsBottom = botButtonsBottom;
    }

    public void setTop(int top, int backgroundWidth, int backgroundHeight, boolean topNear, boolean bottomNear) {
        setTop(top, backgroundWidth, backgroundHeight, backgroundHeight, 0, 0, topNear, bottomNear);
    }

    public void setTop(int top, int backgroundWidth, int backgroundHeight, int heightOffset, int blurredViewTopOffset, int blurredViewBottomOffset, boolean topNear, boolean bottomNear) {
        if (crossfadeFromDrawable != null) {
            crossfadeFromDrawable.setTop(top, backgroundWidth, backgroundHeight, heightOffset, blurredViewTopOffset, blurredViewBottomOffset, topNear, bottomNear);
        }
        int color;
        int gradientColor1;
        int gradientColor2;
        int gradientColor3;
        boolean animatedGradient;
        if (overrideColor != null || widgetBubbleColor != 0) {
            color = solidBubbleColor(isSelected);
            gradientColor1 = 0;
            gradientColor2 = 0;
            gradientColor3 = 0;
            animatedGradient = false;
        } else if (isOut && isCompact()) {
            color = getCompactOutColor(isSelected);
            gradientColor1 = 0;
            gradientColor2 = 0;
            gradientColor3 = 0;
            animatedGradient = false;
        } else if (isOut) {
            color = getColor(isSelected ? Theme.key_chat_outBubbleSelected : Theme.key_chat_outBubble);
            gradientColor1 = getCurrentColor(Theme.key_chat_outBubbleGradient1);
            gradientColor2 = getCurrentColor(Theme.key_chat_outBubbleGradient2);
            gradientColor3 = getCurrentColor(Theme.key_chat_outBubbleGradient3);
            animatedGradient = getCurrentColor(Theme.key_chat_outBubbleGradientAnimated) != 0;
        } else {
            color = getColor(isSelected ? Theme.key_chat_inBubbleSelected : Theme.key_chat_inBubble);
            gradientColor1 = 0;
            gradientColor2 = 0;
            gradientColor3 = 0;
            animatedGradient = false;
        }
        if (gradientColor1 != 0) {
            color = getColor(Theme.key_chat_outBubble);
        }
        if (widgetBubbleColor == 0 && isMd3Bubble()) {
            int accent = getColor(Theme.key_chat_messagePanelSend);
            color = Md3ChatStyle.bubbleSurface(color, accent, isOut);
            if (gradientColor1 != 0) {
                gradientColor1 = Md3ChatStyle.outgoingGradientStop(gradientColor1, accent);
                gradientColor2 = Md3ChatStyle.outgoingGradientStop(gradientColor2, accent);
                gradientColor3 = Md3ChatStyle.outgoingGradientStop(gradientColor3, accent);
            }
        }
        int num = 0;
        if (themePreview) {
            num = 2;
        } else {
            num = currentType == TYPE_PREVIEW ? 1 : 0;
        }
        if (!isCrossfadeBackground && gradientColor2 != 0 && animatedGradient && motionBackground[num] != null) {
            int[] colors = motionBackground[num].getColors();
            currentColor = colors[0];
            currentGradientColor1 = colors[1];
            currentGradientColor2 = colors[2];
            currentGradientColor3 = colors[3];
        }
        if (isCrossfadeBackground && gradientColor2 != 0 && animatedGradient) {
            if (backgroundHeight != currentBackgroundHeight || crosfadeFromBitmapShader == null || currentColor != color || currentGradientColor1 != gradientColor1 || currentGradientColor2 != gradientColor2 || currentGradientColor3 != gradientColor3 || currentAnimateGradient != animatedGradient) {
                if (crosfadeFromBitmap == null) {
                    crosfadeFromBitmap = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888);
                    crosfadeFromBitmap.setHasAlpha(false);
                    crosfadeFromBitmapShader = new BitmapShader(crosfadeFromBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                }
                if (motionBackground[num] == null) {
                    motionBackground[num] = new MotionBackgroundDrawable();
                    if (currentType != TYPE_PREVIEW) {
                        motionBackground[num].setPostInvalidateParent(true);
                    }
                    motionBackground[num].setRoundRadius(dp(1));
                }
                motionBackground[num].setColors(color, gradientColor1, gradientColor2, gradientColor3, crosfadeFromBitmap);
                crosfadeFromBitmapShader.setLocalMatrix(matrix);
            }
            gradientShader = crosfadeFromBitmapShader;
            paint.setShader(gradientShader);
            paint.setColor(0xffffffff);
            currentColor = color;
            currentAnimateGradient = animatedGradient;
            currentGradientColor1 = gradientColor1;
            currentGradientColor2 = gradientColor2;
            currentGradientColor3 = gradientColor3;
        } else if (gradientColor1 != 0 && (gradientShader == null || backgroundHeight != currentBackgroundHeight || currentColor != color || currentGradientColor1 != gradientColor1 || currentGradientColor2 != gradientColor2 || currentGradientColor3 != gradientColor3 || currentAnimateGradient != animatedGradient)) {
            if (gradientColor2 != 0 && animatedGradient) {
                if (motionBackground[num] == null) {
                    motionBackground[num] = new MotionBackgroundDrawable();
                    if (currentType != TYPE_PREVIEW) {
                        motionBackground[num].setPostInvalidateParent(true);
                    }
                    motionBackground[num].setRoundRadius(dp(1));
                }
                motionBackground[num].setColors(color, gradientColor1, gradientColor2, gradientColor3);
                gradientShader = motionBackground[num].getBitmapShader();
            } else {
                if (gradientColor2 != 0) {
                    if (gradientColor3 != 0) {
                        int[] colors = new int[]{gradientColor3, gradientColor2, gradientColor1, color};
                        gradientShader = new LinearGradient(0, blurredViewTopOffset, 0, backgroundHeight, colors, null, Shader.TileMode.CLAMP);
                    } else {
                        int[] colors = new int[]{gradientColor2, gradientColor1, color};
                        gradientShader = new LinearGradient(0, blurredViewTopOffset, 0, backgroundHeight, colors, null, Shader.TileMode.CLAMP);
                    }
                } else {
                    int[] colors = new int[]{gradientColor1, color};
                    gradientShader = new LinearGradient(0, blurredViewTopOffset, 0, backgroundHeight, colors, null, Shader.TileMode.CLAMP);
                }
            }
            paint.setShader(gradientShader);
            currentColor = color;
            currentAnimateGradient = animatedGradient;
            currentGradientColor1 = gradientColor1;
            currentGradientColor2 = gradientColor2;
            currentGradientColor3 = gradientColor3;
            paint.setColor(0xffffffff);
        } else if (gradientColor1 == 0) {
            if (gradientShader != null) {
                gradientShader = null;
                paint.setShader(null);
            }
            paint.setColor(color);
        }
        if (gradientShader instanceof BitmapShader) {
            motionBackground[num].setBounds(0, blurredViewTopOffset, backgroundWidth, backgroundHeight - heightOffset);
        }
        currentBackgroundHeight = backgroundHeight;

        topY = top - (gradientShader instanceof BitmapShader ? heightOffset : 0);
        isTopNear = topNear;
        isBottomNear = bottomNear;
    }

    public void setTopBottomNear(boolean topNear, boolean bottomNear) {
        isTopNear = topNear;
        isBottomNear = bottomNear;
    }

    public int getTopY() {
        return topY;
    }

    private int dp(float value) {
        if (currentType == TYPE_PREVIEW) {
            return (int) Math.ceil(3 * value);
        } else {
            return AndroidUtilities.dp(value);
        }
    }

    public Paint getPaint() {
        return paint;
    }

    public Drawable[] getShadowDrawables() {
        return shadowDrawable;
    }

    public Drawable getBackgroundDrawable() {
        int newRad;
        if (overrideRoundRadius != 0) {
            newRad = overrideRoundRadius;
        } else if (overrideRounding > 0) {
            newRad = 0;
        } else {
            newRad = dp(SharedConfig.bubbleRadius);
        }
        int idx;
        if (isTopNear && isBottomNear) {
            idx = 3;
        } else if (isTopNear) {
            idx = 2;
        } else if (isBottomNear) {
            idx = 1;
        } else {
            idx = 0;
        }
        int idx2;
        if (isSelected && botButtonsBottom) {
            idx2 = 3;
        } else if (isSelected) {
            idx2 = 1;
        } else if (botButtonsBottom) {
            idx2 = 2;
        } else {
            idx2 = 0;
        }
        final boolean md3 = isMd3Bubble();
        final int surface = solidBubbleColor(isSelected);
        final int color = md3 ? md3Surface(surface) : surface;
        boolean drawWithShadow = shadow && gradientShader == null && !isSelected && !isCrossfadeBackground && !isCompact() && !md3;
        int shadowColor = getColor(isOut ? Theme.key_chat_outBubbleShadow : Theme.key_chat_inBubbleShadow);
        boolean noTail = oeRemoveMessageTail();
        if (lastDrawWithShadow != drawWithShadow || currentBackgroundDrawableRadius[idx2][idx] != newRad || (drawWithShadow && shadowDrawableColor[idx] != shadowColor) || backgroundDrawableColor[idx2][idx] != color || backgroundDrawableNoTail[idx2][idx] != noTail || backgroundDrawableMd3[idx2][idx] != md3) {
            backupRect.set(getBounds());
            renderingBackgroundCache = true;
            try {
                // The stretch band must be inside the straight edges, even at the large expressive radius.
                Bitmap bitmap = Bitmap.createBitmap(dp(md3 ? 64 : 50), dp(md3 ? 52 : 40), Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);

                if (drawWithShadow) {
                    Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

                    LinearGradient gradientShader = new LinearGradient(0, 0, 0, dp(40), new int[]{0x155F6569, 0x295F6569}, null, Shader.TileMode.CLAMP);
                    shadowPaint.setShader(gradientShader);
                    shadowPaint.setColorFilter(new PorterDuffColorFilter(shadowColor, PorterDuff.Mode.MULTIPLY));

                    shadowPaint.setShadowLayer(2, 0, 1, 0xffffffff);
                    if (AndroidUtilities.density > 1) {
                        setBounds(-1, -1, bitmap.getWidth() + 1, bitmap.getHeight() + 1);
                    } else {
                        setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                    }
                    draw(canvas, shadowPaint);

                    if (AndroidUtilities.density > 1) {
                        shadowPaint.setColor(0);
                        shadowPaint.setShadowLayer(0, 0, 0, 0);
                        shadowPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
                        setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                        draw(canvas, shadowPaint);
                    }
                }

                Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                shadowPaint.setColor(color);
                setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                draw(canvas, shadowPaint);

                backgroundDrawable[idx2][idx] = new NinePatchDrawable(bitmap, getByteBuffer(bitmap.getWidth() / 2 - 1, bitmap.getWidth() / 2 + 1, bitmap.getHeight() / 2 - 1, bitmap.getHeight() / 2 + 1, color).array(), new Rect(), null);
                currentBackgroundDrawableRadius[idx2][idx] = newRad;
                if (drawWithShadow) {
                    shadowDrawableColor[idx] = shadowColor;
                }
                backgroundDrawableColor[idx2][idx] = color;
                backgroundDrawableNoTail[idx2][idx] = noTail;
                backgroundDrawableMd3[idx2][idx] = md3;
            } catch (Throwable ignore) {

            } finally {
                setBounds(backupRect);
            }
            renderingBackgroundCache = false;
        }
        lastDrawWithShadow = drawWithShadow;
        return backgroundDrawable[idx2][idx];
    }

    public Drawable getTransitionDrawable(int color) {
        if (transitionDrawable == null) {
            Bitmap bitmap = Bitmap.createBitmap(dp(50), dp(40), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);

            backupRect.set(getBounds());

            Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            shadowPaint.setColor(0xffffffff);
            setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
            draw(canvas, shadowPaint);

            transitionDrawable = new NinePatchDrawable(bitmap, getByteBuffer(bitmap.getWidth() / 2 - 1, bitmap.getWidth() / 2 + 1, bitmap.getHeight() / 2 - 1, bitmap.getHeight() / 2 + 1, Color.WHITE).array(), new Rect(), null);
            setBounds(backupRect);
        }
        if (transitionDrawableColor != color) {
            transitionDrawableColor = color;
            transitionDrawable.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY));
        }

        return transitionDrawable;
    }

    public MotionBackgroundDrawable getMotionBackgroundDrawable() {
        if (themePreview) {
            return motionBackground[2];
        }
        return motionBackground[currentType == TYPE_PREVIEW ? 1 : 0];
    }

    public Drawable getShadowDrawable() {
        if (isCrossfadeBackground || isCompact() || isMd3Bubble()) {
            return null;
        }
        if (gradientShader == null && !isSelected && crossfadeFromDrawable == null) {
            return null;
        }
        int newRad = dp(SharedConfig.bubbleRadius);
        int idx;
        if (isTopNear && isBottomNear) {
            idx = 3;
        } else if (isTopNear) {
            idx = 2;
        } else if (isBottomNear) {
            idx = 1;
        } else {
            idx = 0;
        }
        boolean forceSetColor = false;
        if (currentShadowDrawableRadius[idx] != newRad) {
            try {
                Bitmap bitmap = Bitmap.createBitmap(dp(50), dp(40), Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bitmap);

                Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

                LinearGradient gradientShader = new LinearGradient(0, 0, 0, dp(40), new int[]{0x155F6569, 0x295F6569}, null, Shader.TileMode.CLAMP);
                shadowPaint.setShader(gradientShader);

                shadowPaint.setShadowLayer(2, 0, 1, 0xffffffff);
                if (AndroidUtilities.density > 1) {
                    setBounds(-1, -1, bitmap.getWidth() + 1, bitmap.getHeight() + 1);
                } else {
                    setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                }
                draw(canvas, shadowPaint);

                int centralColorHint = NinePatchBuilder.NO_COLOR;
                if (AndroidUtilities.density > 1) {
                    centralColorHint = NinePatchBuilder.TRANSPARENT_COLOR;
                    shadowPaint.setColor(0);
                    shadowPaint.setShadowLayer(0, 0, 0, 0);
                    shadowPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
                    setBounds(0, 0, bitmap.getWidth(), bitmap.getHeight());
                    draw(canvas, shadowPaint);
                }

                Bitmap previousBitmap = shadowDrawableBitmap[idx];
                shadowDrawableBitmap[idx] = bitmap;
                shadowDrawable[idx] = new NinePatchDrawable(bitmap, getByteBuffer(bitmap.getWidth() / 2 - 1, bitmap.getWidth() / 2 + 1, bitmap.getHeight() / 2 - 1, bitmap.getHeight() / 2 + 1, centralColorHint).array(), new Rect(), null);
                currentShadowDrawableRadius[idx] = newRad;
                forceSetColor = true;
                if (previousBitmap != null) {
                    previousBitmap.recycle();
                }
            } catch (Throwable ignore) {

            }
        }
        int color = getColor(isOut ? Theme.key_chat_outBubbleShadow : Theme.key_chat_inBubbleShadow);
        if (shadowDrawable[idx] != null && (shadowDrawableColor[idx] != color || forceSetColor)) {
            shadowDrawable[idx].setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.MULTIPLY));
            shadowDrawableColor[idx] = color;
        }
        return shadowDrawable[idx];
    }

    @Override
    protected void finalize() throws Throwable {
        super.finalize();

        for (Bitmap bitmap : shadowDrawableBitmap) {
            if (bitmap != null) {
                bitmap.recycle();
            }
        }
        Arrays.fill(shadowDrawableBitmap, null);
        Arrays.fill(shadowDrawable, null);
        Arrays.fill(currentShadowDrawableRadius, -1);
    }

    private static ByteBuffer getByteBuffer(int x1, int x2, int y1, int y2, int centralColorHint) {
        return NinePatchBuilder.createNinePatchChunk(x1, x2, y1, y2, 0, 0, 0, 0, centralColorHint);
    }

    public void drawCached(Canvas canvas, PathDrawParams patchDrawCacheParams, Paint paintToUse) {
        drawCached(canvas, patchDrawCacheParams, paintToUse, isSelected ? 1f : 0f, 0);
    }

    /** Selection and send transitions change the fill in one pass, above a single glass layer. */
    public void drawMd3State(Canvas canvas, PathDrawParams cache, float selection, int tint) {
        drawCached(canvas, cache, null, selection, tint);
    }

    private void drawCached(Canvas canvas, PathDrawParams patchDrawCacheParams, Paint paintToUse, float selection, int tint) {
        this.pathDrawCacheParams = patchDrawCacheParams;
        if (crossfadeFromDrawable != null) {
            crossfadeFromDrawable.pathDrawCacheParams = patchDrawCacheParams;
        }
        draw(canvas, paintToUse, selection, tint);
        this.pathDrawCacheParams = null;
        if (crossfadeFromDrawable != null) {
            crossfadeFromDrawable.pathDrawCacheParams = null;
        }
    }

    public void drawCached(Canvas canvas, PathDrawParams patchDrawCacheParams) {
        drawCached(canvas, patchDrawCacheParams, null);
    }

    @Override
    public void draw(Canvas canvas) {
        if (crossfadeFromDrawable != null) {
            crossfadeFromDrawable.draw(canvas);
            setAlpha((int) (255 * crossfadeProgress));
            draw(canvas, null);
            setAlpha(255);
        } else {
            draw(canvas, null);
        }
    }

    public void draw(Canvas canvas, Paint paintToUse) {
        draw(canvas, paintToUse, isSelected ? 1f : 0f, 0);
    }

    private void draw(Canvas canvas, Paint paintToUse, float selection, int tint) {
        if (!isOut && isCompact() && !renderingBackgroundCache) {
            return;
        }
        Rect bounds = getBounds();
        // A short expressive bubble clamps its large corners to its actual height. A stretched
        // nine-patch would scale the two axes differently and leave a glass rim outside the fill.
        final boolean md3 = isMd3Bubble();
        if (!md3 && paintToUse == null && paint.getStyle() == Paint.Style.FILL && gradientShader == null && overrideRoundRadius == 0 && overrideRounding <= 0) {
            Drawable background = getBackgroundDrawable();
            if (background != null) {
                // exteradive: «стекло» под полупрозрачным баблом (текст не задевается).
                // Путь берём из makePath(): при drawCached актуальный путь лежит в
                // pathDrawCacheParams.path, а this.path устарел (иначе «стекло»
                // рисуется по геометрии чужого/старого бабла — бабл-призрак).
                // Клип по bounds: хвост пути in-бабла вылезает на ~5dp левее
                // ninepatch-бабла и подсвечивался стеклом.
                Paint oeGlass = oeBuildGlassPaint(canvas);
                if (oeGlass != null) {
                    oeGlassPath.reset();
                    oeGlassPath.addPath(makePath());
                    canvas.save();
                    canvas.clipRect(bounds);
                    canvas.drawPath(oeGlassPath, oeGlass);
                    canvas.restore();
                }
                background.setBounds(bounds);
                background.draw(canvas);
                return;
            }
        }

        int padding = dp(2);
        int rad;
        int nearRad;
        if (overrideRoundRadius != 0) {
            rad = overrideRoundRadius;
            nearRad = overrideRoundRadius;
        } else if (overrideRounding > 0) {
            rad = AndroidUtilities.lerp(dp(SharedConfig.bubbleRadius), Math.min(bounds.width(), bounds.height()) / 2, overrideRounding);
            nearRad = AndroidUtilities.lerp(dp(Math.min(6, SharedConfig.bubbleRadius)), Math.min(bounds.width(), bounds.height()) / 2, overrideRounding);
        } else if (currentType == TYPE_PREVIEW) {
            rad = dp(6);
            nearRad = dp(6);
        } else {
            rad = dp(SharedConfig.bubbleRadius);
            nearRad = dp(Math.min(6, SharedConfig.bubbleRadius));
        }
        int smallRad = dp(6);

        Paint p = paintToUse == null ? paint : paintToUse;
        if (md3 && paintToUse == null && gradientShader == null) {
            int surface = selection <= 0f ? solidBubbleColor(false) : selection >= 1f ? solidBubbleColor(true)
                    : ColorUtils.blendARGB(solidBubbleColor(false), solidBubbleColor(true), selection);
            p.setColor(Theme.multAlpha(md3Surface(surface), (alpha / 255f) * oeOpacityFactor));
        } else if (md3 && paintToUse == null && gradientShader != null && selection > 0f) {
            tint = Theme.multAlpha(getColor(Theme.key_chat_outBubbleGradientSelectedOverlay), selection);
        }

        if (paintToUse == null && gradientShader != null) {
            matrix.reset();
            applyMatrixScale();
            matrix.postTranslate(0, -topY);
            gradientShader.setLocalMatrix(matrix);
        }

        int top = Math.max(bounds.top, 0);
        boolean drawFullBottom, drawFullTop;
        if (pathDrawCacheParams != null && bounds.height() < currentBackgroundHeight) {
            drawFullBottom = true;
            drawFullTop = true;
        } else {
            drawFullBottom = true; //currentType == TYPE_MEDIA ? topY + bounds.bottom - smallRad * 2 < currentBackgroundHeight : topY + bounds.bottom - rad < currentBackgroundHeight;
            drawFullTop = true; // topY + rad * 2 >= 0;
        }
        Path path;
        boolean invalidatePath;
        if (pathDrawCacheParams != null) {
            path = pathDrawCacheParams.path;
            invalidatePath = pathDrawCacheParams.invalidatePath(bounds, drawFullBottom, drawFullTop, md3ShapeKey(), overrideRoundRadius, overrideRounding);
        } else {
            path = this.path;
            invalidatePath = true;
        }
        if (invalidatePath) {
            generatePath(path, bounds, padding, rad, smallRad, nearRad, top, drawFullBottom, drawFullTop, paintToUse != null);
        }

        // exteradive: «стекло» под полупрозрачным баблом — рисуется по тому же
        // path, каким ложится фон и текст, в отрисовке самой ячейки (статично).
        Paint oeGlass = paintToUse == null ? oeBuildGlassPaint(canvas) : null;
        if (oeGlass != null) {
            canvas.drawPath(path, oeGlass);
        }

        if (Color.alpha(tint) != 0) {
            if (md3TintFilter == null || md3TintColor != tint) {
                md3TintFilter = new PorterDuffColorFilter(md3TintColor = tint, PorterDuff.Mode.SRC_ATOP);
            }
            ColorFilter previous = p.getColorFilter();
            p.setColorFilter(md3TintFilter);
            canvas.drawPath(path, p);
            p.setColorFilter(previous);
        } else {
            canvas.drawPath(path, p);
        }
        if (!md3 && gradientShader != null && isSelected && paintToUse == null) {
            int color = getColor(Theme.key_chat_outBubbleGradientSelectedOverlay);
            selectedPaint.setColor(ColorUtils.setAlphaComponent(color, (int) (Color.alpha(color) * (alpha / 255f) * oeOpacityFactor)));
            canvas.drawPath(path, selectedPaint);
        }
    }

    /**
     * exteradive: «стекло» — заблюренные обои чата, отрисовываются в самой ячейке
     * (статично, без динамической пере-привязки к скроллу). Привязка к экрану —
     * один раз по матрице canvas этой отрисовки: никакие волатильные данные
     * (bounds обоев, поля чужих ячеек) в рендер не входят, поэтому мерцания нет.
     */
    private Paint oeGlassPaint;
    private BitmapShader oeGlassShader;
    private Bitmap oeGlassBitmap;
    private final Matrix oeGlassMatrix = new Matrix();
    private final Path oeGlassPath = new Path();

    private Paint oeBuildGlassPaint(Canvas canvas) {
        // При factor 0 бабла не видно вовсе, при 100% — обои скрыты: стекло не нужно.
        if (oeGlassSource == null || oeOpacityFactor < 0.001f || oeOpacityFactor >= 0.999f || alpha <= 0) {
            return null;
        }
        if (renderingBackgroundCache) {
            // Не запекаем стекло в ninepatch-шаблоны баблов и теней.
            return null;
        }
        if (canvas instanceof SizeNotifierFrameLayout.SimplerCanvas) {
            // Снимок для блюра за панелями рисуется без стекла, чтобы не складывать блюры.
            return null;
        }
        if (SharedConfig.bubbleBlurStrength <= 0) {
            return null;
        }
        Bitmap bitmap = oeGlassSource.oeGetWallpaperBlurBitmap();
        if (bitmap == null || bitmap.isRecycled()) {
            return null;
        }
        int bw = bitmap.getWidth();
        int bh = bitmap.getHeight();
        canvas.getMatrix(oeGlassMatrix);
        oeGlassMatrix.preScale(AndroidUtilities.displaySize.x / (float) bw, AndroidUtilities.displaySize.y / (float) bh);
        if (oeGlassPaint == null || oeGlassBitmap != bitmap) {
            oeGlassBitmap = bitmap;
            oeGlassShader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            if (oeGlassPaint == null) {
                oeGlassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            }
            oeGlassPaint.setShader(oeGlassShader);
        }
        oeGlassShader.setLocalMatrix(oeGlassMatrix);
        // Честная настройка блюра: заметность = кривая factor^0.65 * сила блюра.
        // 0% силы — стекла нет вовсе, 100% — максимум мороза.
        float strength01 = AndroidUtilities.lerp(0.15f, 1f, Math.max(0f, Math.min(100, SharedConfig.bubbleBlurStrength)) / 100f);
        if (oeGlassSource != null && oeGlassSource.oeIsStrongGlass()) {
            // exteradive: приподнятое сообщение — стекло втрое плотнее вместе с втрое
            // большим радиусом самого битмапа (oeGetStrongBlurredWallpaper).
            strength01 = Math.min(1f, strength01 * 3f);
        }
        oeGlassPaint.setAlpha((int) (Math.min(255, alpha) * (float) Math.pow(oeOpacityFactor, 0.65f) * strength01));
        return oeGlassPaint;
    }

    public Path makePath() {
        return makePath(pathDrawCacheParams);
    }

    public Path makePath(PathDrawParams pathDrawCacheParams) {
        Rect bounds = getBounds();
        int padding = dp(2);
        int rad;
        int nearRad;
        if (overrideRoundRadius != 0) {
            rad = overrideRoundRadius;
            nearRad = overrideRoundRadius;
        } else if (overrideRounding > 0) {
            rad = AndroidUtilities.lerp(dp(SharedConfig.bubbleRadius), Math.min(bounds.width(), bounds.height()) / 2, overrideRounding);
            nearRad = AndroidUtilities.lerp(dp(Math.min(6, SharedConfig.bubbleRadius)), Math.min(bounds.width(), bounds.height()) / 2, overrideRounding);
        } else if (currentType == TYPE_PREVIEW) {
            rad = dp(6);
            nearRad = dp(6);
        } else {
            rad = dp(SharedConfig.bubbleRadius);
            nearRad = dp(Math.min(6, SharedConfig.bubbleRadius));
        }
        int smallRad = dp(6);
        int top = Math.max(bounds.top, 0);
        boolean drawFullBottom, drawFullTop;
        if (pathDrawCacheParams != null && bounds.height() < currentBackgroundHeight) {
            drawFullBottom = true;
            drawFullTop = true;
        } else {
            drawFullBottom = currentType == TYPE_MEDIA ? topY + bounds.bottom - smallRad * 2 < currentBackgroundHeight : topY + bounds.bottom - rad < currentBackgroundHeight;
            drawFullTop = topY + rad * 2 >= 0;
        }
        Path path;
        boolean invalidatePath;
        if (pathDrawCacheParams != null) {
            path = pathDrawCacheParams.path;
            invalidatePath = pathDrawCacheParams.invalidatePath(bounds, drawFullBottom, drawFullTop, md3ShapeKey(), overrideRoundRadius, overrideRounding);
        } else {
            path = this.path;
            invalidatePath = true;
        }
        if (invalidatePath) {
            generatePath(path, bounds, padding, rad, smallRad, nearRad, top, drawFullBottom, drawFullTop, true);
        }
        return path;
    }

    private void generatePath(Path path, Rect bounds, int padding, int rad, int smallRad, int nearRad, int top, boolean drawFullBottom, boolean drawFullTop, boolean customPaint) {
        path.rewind();
        if (isMd3Bubble()) {
            int side = currentType == TYPE_MEDIA ? padding : dp(8);
            rect.set(bounds.left + (isOut ? padding : side), bounds.top + padding,
                    bounds.right - (isOut ? side : padding), bounds.bottom - padding);
            if (rect.isEmpty()) return;
            float half = Math.min(rect.width(), rect.height()) * .5f;
            Md3ChatStyle.bubbleCorners(md3Corners, isOut, isTopNear, isBottomNear, botButtonsBottom,
                    md3Radius(Md3ChatStyle.BUBBLE_RADIUS, half), md3Radius(Md3ChatStyle.JOIN_RADIUS, half),
                    md3Radius(Md3ChatStyle.END_RADIUS, half));
            path.addRoundRect(rect, md3Corners, Path.Direction.CW);
            return;
        }
        int heightHalf = (bounds.height() - padding) >> 1;
        if (rad > heightHalf) {
            rad = heightHalf;
        }
        final boolean oeNoTail = oeRemoveMessageTail();
        if (isOut) {
            // LEFT-BOTTOM <- RIGHT-BOTTOM
            if (drawFullBubble || currentType == TYPE_PREVIEW || customPaint || drawFullBottom) {
                int radToUse = botButtonsBottom ? nearRad : rad;
                if (currentType == TYPE_MEDIA || oeNoTail) {
                    path.moveTo(bounds.right - dp(8) - radToUse, bounds.bottom - padding);
                } else {
                    path.moveTo(bounds.right - dp(2.6f), bounds.bottom - padding);
                }
                path.lineTo(bounds.left + padding + radToUse, bounds.bottom - padding);
                rect.set(bounds.left + padding, bounds.bottom - padding - radToUse * 2, bounds.left + padding + radToUse * 2, bounds.bottom - padding);
                path.arcTo(rect, 90, 90, false);
            } else {
                path.moveTo(bounds.right - dp(8), top - topY + currentBackgroundHeight);
                path.lineTo(bounds.left + padding, top - topY + currentBackgroundHeight);
            }
            if (drawFullBubble || currentType == TYPE_PREVIEW || customPaint || drawFullTop) {
                // LEFT-BOTTOM -> LEFT-TOP
                path.lineTo(bounds.left + padding, bounds.top + padding + rad);
                rect.set(bounds.left + padding, bounds.top + padding, bounds.left + padding + rad * 2, bounds.top + padding + rad * 2);
                path.arcTo(rect, 180, 90, false);

                // LEFT-TOP -> RIGHT-TOP
                int radToUse = isTopNear ? nearRad : rad;
                if (currentType == TYPE_MEDIA) {
                    path.lineTo(bounds.right - padding - radToUse, bounds.top + padding);
                    rect.set(bounds.right - padding - radToUse * 2, bounds.top + padding, bounds.right - padding, bounds.top + padding + radToUse * 2);
                } else {
                    path.lineTo(bounds.right - dp(8) - radToUse, bounds.top + padding);
                    rect.set(bounds.right - dp(8) - radToUse * 2, bounds.top + padding, bounds.right - dp(8), bounds.top + padding + radToUse * 2);
                }
                path.arcTo(rect, 270, 90, false);
            } else {
                // LEFT-BOTTOM -> LEFT-TOP
                path.lineTo(bounds.left + padding, top - topY - dp(2));

                // LEFT-TOP -> RIGHT-TOP
                if (currentType == TYPE_MEDIA) {
                    path.lineTo(bounds.right - padding, top - topY - dp(2));
                } else {
                    path.lineTo(bounds.right - dp(8), top - topY - dp(2));
                }
            }
            // RIGHT-TOP -> RIGHT-BOTTOM
            if (currentType == TYPE_MEDIA) {
                if (customPaint || drawFullBottom) {
                    int radToUse = isBottomNear ? nearRad : rad;

                    path.lineTo(bounds.right - padding, bounds.bottom - padding - radToUse);
                    rect.set(bounds.right - padding - radToUse * 2, bounds.bottom - padding - radToUse * 2, bounds.right - padding, bounds.bottom - padding);
                    path.arcTo(rect, 0, 90, false);
                } else {
                    path.lineTo(bounds.right - padding, top - topY + currentBackgroundHeight);
                }
            } else {
                if (drawFullBubble || currentType == TYPE_PREVIEW || customPaint || drawFullBottom) {
                    if (oeNoTail) {
                        int radToUse = isBottomNear || botButtonsBottom ? nearRad : rad;
                        path.lineTo(bounds.right - dp(8), bounds.bottom - padding - radToUse);
                        rect.set(bounds.right - dp(8) - radToUse * 2, bounds.bottom - padding - radToUse * 2, bounds.right - dp(8), bounds.bottom - padding);
                        path.arcTo(rect, 0, 90, false);
                    } else {
                    path.lineTo(bounds.right - dp(8), bounds.bottom - padding - smallRad - dp(3));
                    rect.set(bounds.right - dp(8), bounds.bottom - padding - smallRad * 2 - dp(9), bounds.right - dp(7) + smallRad * 2, bounds.bottom - padding - dp(1));
                    path.arcTo(rect, 180, -83, false);
                    }
                } else {
                    path.lineTo(bounds.right - dp(8), top - topY + currentBackgroundHeight);
                }
            }
        } else {
            if (drawFullBubble || currentType == TYPE_PREVIEW || customPaint || drawFullBottom) {
                int radToUse = botButtonsBottom ? nearRad : rad;

                if (currentType == TYPE_MEDIA || oeNoTail) {
                    path.moveTo(bounds.left + dp(8) + radToUse, bounds.bottom - padding);
                } else {
                    path.moveTo(bounds.left + dp(2.6f), bounds.bottom - padding);
                }
                path.lineTo(bounds.right - padding - radToUse, bounds.bottom - padding);
                rect.set(bounds.right - padding - radToUse * 2, bounds.bottom - padding - radToUse * 2, bounds.right - padding, bounds.bottom - padding);
                path.arcTo(rect, 90, -90, false);
            } else {
                path.moveTo(bounds.left + dp(8), top - topY + currentBackgroundHeight);
                path.lineTo(bounds.right - padding, top - topY + currentBackgroundHeight);
            }
            if (drawFullBubble || currentType == TYPE_PREVIEW || customPaint || drawFullTop) {
                path.lineTo(bounds.right - padding, bounds.top + padding + rad);
                rect.set(bounds.right - padding - rad * 2, bounds.top + padding, bounds.right - padding, bounds.top + padding + rad * 2);
                path.arcTo(rect, 0, -90, false);

                int radToUse = isTopNear ? nearRad : rad;
                if (currentType == TYPE_MEDIA) {
                    path.lineTo(bounds.left + padding + radToUse, bounds.top + padding);
                    rect.set(bounds.left + padding, bounds.top + padding, bounds.left + padding + radToUse * 2, bounds.top + padding + radToUse * 2);
                } else {
                    path.lineTo(bounds.left + dp(8) + radToUse, bounds.top + padding);
                    rect.set(bounds.left + dp(8), bounds.top + padding, bounds.left + dp(8) + radToUse * 2, bounds.top + padding + radToUse * 2);
                }
                path.arcTo(rect, 270, -90, false);
            } else {
                path.lineTo(bounds.right - padding, top - topY - dp(2));
                if (currentType == TYPE_MEDIA) {
                    path.lineTo(bounds.left + padding, top - topY - dp(2));
                } else {
                    path.lineTo(bounds.left + dp(8), top - topY - dp(2));
                }
            }
            if (currentType == TYPE_MEDIA) {
                if (customPaint || drawFullBottom) {
                    int radToUse = isBottomNear || botButtonsBottom ? nearRad : rad;

                    path.lineTo(bounds.left + padding, bounds.bottom - padding - radToUse);
                    rect.set(bounds.left + padding, bounds.bottom - padding - radToUse * 2, bounds.left + padding + radToUse * 2, bounds.bottom - padding);
                    path.arcTo(rect, 180, -90, false);
                } else {
                    path.lineTo(bounds.left + padding, top - topY + currentBackgroundHeight);
                }
            } else {
                if (drawFullBubble || currentType == TYPE_PREVIEW || customPaint || drawFullBottom) {
                    if (oeNoTail) {
                        int radToUse = isBottomNear || botButtonsBottom ? nearRad : rad;
                        path.lineTo(bounds.left + dp(8), bounds.bottom - padding - radToUse);
                        rect.set(bounds.left + dp(8), bounds.bottom - padding - radToUse * 2, bounds.left + dp(8) + radToUse * 2, bounds.bottom - padding);
                        path.arcTo(rect, 180, -90, false);
                    } else {
                    path.lineTo(bounds.left + dp(8), bounds.bottom - padding - smallRad - dp(3));
                    rect.set(bounds.left + dp(7) - smallRad * 2, bounds.bottom - padding - smallRad * 2 - dp(9), bounds.left + dp(8), bounds.bottom - padding - dp(1));
                    path.arcTo(rect, 0, 83, false);
                    }
                } else {
                    path.lineTo(bounds.left + dp(8), top - topY + currentBackgroundHeight);
                }
            }
        }
        path.close();
    }

    private float md3Radius(int radiusDp, float half) {
        return overrideRoundRadius != 0 ? Math.min(half, overrideRoundRadius)
                : AndroidUtilities.lerp(Math.min(half, dp(radiusDp)), half, overrideRounding);
    }

    public void setDrawFullBubble(boolean drawFullBuble) {
        this.drawFullBubble = drawFullBuble;
    }

    @Override
    public void setAlpha(int alpha) {
        // exteradive: применяется фактор непрозрачности бабла; сам this.alpha
        // хранится в «сыром» виде (нужен перекрёстфейду и selected-оверлею).
        int oeFactorAlpha = (int) (alpha * oeOpacityFactor);
        if (this.alpha != alpha || this.paint.getAlpha() != oeFactorAlpha) {
            this.alpha = alpha;
            paint.setAlpha(oeFactorAlpha);
            if (isOut) {
                selectedPaint.setAlpha((int) (Color.alpha(getColor(Theme.key_chat_outBubbleGradientSelectedOverlay)) * (alpha / 255.0f) * oeOpacityFactor));
            }
        }
        if (gradientShader == null && !isMd3Bubble()) {
            Drawable background = getBackgroundDrawable();
            if (background != null && background.getAlpha() != oeFactorAlpha) {
                background.setAlpha(oeFactorAlpha);
            }
        }
    }

    @Override
    public void setColorFilter(int color, PorterDuff.Mode mode) {

    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {

    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSPARENT;
    }

    @Override
    public void setBounds(int left, int top, int right, int bottom) {
        super.setBounds(left, top, right, bottom);
        if (crossfadeFromDrawable != null) {
            crossfadeFromDrawable.setBounds(left, top, right, bottom);
        }
    }

    public void setRoundRadius(int radius) {
        this.overrideRoundRadius = radius;
    }

    public void setRoundingRadius(float rounding) {
        this.overrideRounding = rounding;
    }

    public void setResourceProvider(Theme.ResourcesProvider resourcesProvider) {
        this.resourcesProvider = resourcesProvider;
    }

    /** openExtera: убрать «хвостик» пузыря сообщения (ChatsConfig.removeMessageTail). */
    private static boolean oeRemoveMessageTail() {
        try {
            app.exteraless.chats.ChatsConfig.ensureLoaded();
            return app.exteraless.chats.ChatsConfig.removeMessageTail.Bool();
        } catch (Exception e) {
            return false;
        }
    }

    public static class PathDrawParams {
        Path path = new Path();
        Rect lastRect = new Rect();
        boolean lastDrawFullTop;
        boolean lastDrawFullBottom;
        /** openExtera: чтобы кэш пути сбрасывался при переключении «убрать хвостик». */
        boolean lastNoTail = oeRemoveMessageTail();

        private int lastShape;
        private int lastRadiusOverride;
        private float lastRounding;

        public boolean invalidatePath(Rect bounds, boolean drawFullBottom, boolean drawFullTop) {
            return invalidatePath(bounds, drawFullBottom, drawFullTop, 0, 0, 0f);
        }

        private boolean invalidatePath(Rect bounds, boolean drawFullBottom, boolean drawFullTop, int shape, int radiusOverride, float rounding) {
            boolean oeNoTail = oeRemoveMessageTail();
            boolean invalidate = lastShape != shape || lastRadiusOverride != radiusOverride || lastRounding != rounding
                    || lastNoTail != oeNoTail || !lastRect.equals(bounds) || lastRect.isEmpty()
                    || lastDrawFullTop != drawFullTop || lastDrawFullBottom != drawFullBottom || !drawFullTop || !drawFullBottom;
            lastShape = shape;
            lastRadiusOverride = radiusOverride;
            lastRounding = rounding;
            lastNoTail = oeNoTail;
            lastDrawFullTop = drawFullTop;
            lastDrawFullBottom = drawFullBottom;
            lastRect.set(bounds);
            return invalidate;
        }

        public Path getPath() {
            return path;
        }

        /** DiveLite: сброс кэша пути при пере-использовании ячейки; иначе декорация стекла рисует путь предыдущего сообщения. */
        public void oeResetForRebind() {
            path.rewind();
            lastRect.setEmpty();
            lastDrawFullTop = false;
            lastDrawFullBottom = false;
            lastNoTail = oeRemoveMessageTail();
        }
    }
}
