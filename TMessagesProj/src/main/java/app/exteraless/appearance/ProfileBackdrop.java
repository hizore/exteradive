package app.exteraless.appearance;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.LocaleController;

/** Screen-space wash shared by profiles and the account's settings screen. */
public final class ProfileBackdrop extends GradientDrawable {
    private final int[] tones = new int[4];
    private GradientStops custom;
    private int customBase, customForeground;
    private static final int SIDE = 96;
    private GradientField field;
    private Bitmap bitmap;
    private int[] pixels;
    private final Paint fieldPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Matrix matrix = new Matrix();
    private int pointInset, bottomColor;
    private int lastMuted, lastForeground, readableMuted;
    private boolean hasReadableMuted;
    private static final float REVEAL_INNER_RADIUS = .54f;
    private Paint revealPaint;
    private Matrix revealMatrix;
    private RadialGradient revealShade;
    private int revealBase;

    public ProfileBackdrop() {
        setOrientation(LocaleController.isRTL ? Orientation.TR_BL : Orientation.TL_BR);
        setDither(true);
    }

    /** Use the full profile gradient unless text drawn directly on it needs a quieter background. */
    public void setPalette(int base, int head, int accent, int edge, int peer1, int peer2, float peer, int textColor) {
        if (field != null) {
            hasReadableMuted = false;
            invalidateSelf();
        }
        custom = null;
        field = null;
        // blendARGB truncates its channels: even two opaque inputs can produce alpha 254.
        final int opacity = Color.alpha(base) == 255 || textColor != Color.TRANSPARENT ? 0xff000000 : 0;
        base |= opacity;
        final int primary = ColorUtils.blendARGB(accent, peer1, peer);
        final int secondary = ColorUtils.blendARGB(ColorUtils.blendARGB(accent, edge, .55f), peer2, peer);
        final int softBase = ColorUtils.blendARGB(base, Color.WHITE, .14f);
        final int start = ColorUtils.blendARGB(ColorUtils.blendARGB(head, accent, .48f), peer2, peer) | opacity;
        final int shoulder = ColorUtils.blendARGB(softBase, primary, .76f) | opacity;
        final int middle = ColorUtils.blendARGB(softBase, ColorUtils.blendARGB(primary, secondary, .45f), .58f) | opacity;
        final int end = ColorUtils.blendARGB(softBase, secondary, .70f) | opacity;
        if (textColor == Color.TRANSPARENT || readable(textColor, start, shoulder, middle, end)) {
            setTones(start, shoulder, middle, end);
            return;
        }
        for (int step = 7; step > 0; --step) {
            final float t = step / 8f;
            final int a = ColorUtils.blendARGB(base, start, t), b = ColorUtils.blendARGB(base, shoulder, t);
            final int c = ColorUtils.blendARGB(base, middle, t), d = ColorUtils.blendARGB(base, end, t);
            if (readable(textColor, a, b, c, d)) {
                setTones(a, b, c, d);
                return;
            }
        }
        setTones(base, base, base, base);
    }

    public void setCustomPalette(int base, GradientStops stops, int foreground) {
        if (stops.equals(custom) && customBase == base && customForeground == foreground) return;
        custom = stops;
        customBase = base;
        customForeground = foreground;
        hasReadableMuted = false;
        if (stops.size() == 1) {
            field = null;
            int[] colors = BackdropTint.tones(stops.seed(), base, foreground);
            setTones(colors[0], colors[1], colors[2], colors[3]);
        } else {
            field = new GradientField(stops, base, foreground);
            if (bitmap == null) {
                bitmap = Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888);
                pixels = new int[SIDE * SIDE];
                fieldPaint.setShader(new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                updateMatrix(getBounds());
            }
            for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) {
                pixels[y * SIDE + x] = field.sample(x / (float) (SIDE - 1), y / (float) (SIDE - 1));
            }
            bitmap.setPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE);
            bottomColor = field.sample(.5f, 1f);
        }
        invalidateSelf();
    }

    // In the editor the outermost stops leave room for the entire touch target inside the preview.
    void setPointInset(int inset) {
        pointInset = inset;
        updateMatrix(getBounds());
    }

    private void updateMatrix(Rect bounds) {
        if (bitmap == null || bounds.isEmpty()) return;
        float sx = Math.max(1, bounds.width() - 2 * pointInset) / (float) (SIDE - 1);
        float sy = Math.max(1, bounds.height() - 2 * pointInset) / (float) (SIDE - 1);
        matrix.setScale(sx, sy);
        matrix.postTranslate(bounds.left + pointInset - sx / 2, bounds.top + pointInset - sy / 2);
        fieldPaint.getShader().setLocalMatrix(matrix);
    }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        updateMatrix(bounds);
    }

    @Override public void draw(Canvas canvas) {
        if (field == null) { super.draw(canvas); return; }
        Rect b = getBounds();
        fieldPaint.setAlpha(getAlpha());
        canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, getCornerRadius(), getCornerRadius(), fieldPaint);
    }

    /** Uncover the existing wash from the avatar, with a feathered edge and no per-frame bitmap. */
    public void drawOpeningReveal(Canvas canvas, int base, float x, float y, float progress, int alpha) {
        final Rect b = getBounds();
        if (b.isEmpty() || alpha <= 0) return;
        if (progress >= 1f) {
            setAlpha(alpha);
            draw(canvas);
            return;
        }
        if (revealPaint == null) {
            revealPaint = new Paint(Paint.DITHER_FLAG);
            revealMatrix = new Matrix();
        }
        base |= 0xff000000;
        if (progress <= 0f) {
            revealPaint.setShader(null);
            revealPaint.setColor(ColorUtils.setAlphaComponent(base, alpha));
            canvas.drawRect(b, revealPaint);
            return;
        }

        if (revealShade == null || revealBase != base) {
            revealBase = base;
            revealShade = new RadialGradient(0, 0, 1f,
                    new int[] {base & 0xffffff, base & 0xffffff, ColorUtils.setAlphaComponent(base, 128), base},
                    new float[] {0f, REVEAL_INNER_RADIUS, .78f, 1f}, Shader.TileMode.CLAMP);
        }
        final float radius = openingRevealRadius(progress, Math.max(x - b.left, b.right - x), Math.max(y - b.top, b.bottom - y));
        revealMatrix.setScale(radius, radius);
        revealMatrix.postTranslate(x, y);
        revealShade.setLocalMatrix(revealMatrix);
        revealPaint.setShader(revealShade);
        revealPaint.setAlpha(255);

        // The chat-to-profile header can still be translucent. Apply its opacity to the composed wash, not twice.
        final int layer = alpha < 255 ? canvas.saveLayerAlpha(b.left, b.top, b.right, b.bottom, alpha) : -1;
        setAlpha(255);
        draw(canvas);
        canvas.drawRect(b, revealPaint);
        if (layer >= 0) canvas.restoreToCount(layer);
    }

    static float openingRevealRadius(float progress, float farX, float farY) {
        final float grow = progress * (.18f + .82f * progress);
        return Math.max(1f, (float) Math.hypot(farX, farY) * grow / REVEAL_INNER_RADIUS);
    }

    private void setTones(int start, int shoulder, int middle, int end) {
        if (tones[0] == start && tones[1] == shoulder && tones[2] == middle && tones[3] == end) return;
        hasReadableMuted = false;
        tones[0] = start;
        tones[1] = shoulder;
        tones[2] = middle;
        tones[3] = end;
        setColors(tones);
    }

    public int getBottomColor() {
        return field == null ? tones[3] : bottomColor;
    }

    private static boolean readable(int text, int a, int b, int c, int d) {
        return ColorUtils.calculateContrast(text, a) >= 4.5 && ColorUtils.calculateContrast(text, b) >= 4.5
                && ColorUtils.calculateContrast(text, c) >= 4.5 && ColorUtils.calculateContrast(text, d) >= 4.5;
    }

    public int getReadableTextColor(int muted, int foreground) {
        if (hasReadableMuted && lastMuted == muted && lastForeground == foreground) return readableMuted;
        lastMuted = muted;
        lastForeground = foreground;
        hasReadableMuted = true;
        // Keep secondary text muted unless an account's tint would make it hard to read.
        for (float emphasis = .25f; emphasis < 1f; emphasis += .25f) {
            final int candidate = ColorUtils.blendARGB(muted, foreground, emphasis);
            int[] c = field == null ? tones : field.colors;
            boolean ok = true;
            for (int color : c) {
                if (ColorUtils.calculateContrast(candidate, color) < 4.5) { ok = false; break; }
            }
            if (ok) return readableMuted = candidate;
        }
        return readableMuted = foreground;
    }
}
