package app.exteraless.player;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.LiteMode;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.ActionBar.Theme;

public class RingPlayButton extends View {

    private static final float TAU = (float) (Math.PI * 2);
    private static final long WAVE_FRAME_MS = 33;
    private static final int DISC_INSET_DP = 1;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RippleDrawable ripple;
    private final Runnable waveFrame = this::invalidate;
    private final PlayerIcon playIcon;
    private final PlayerIcon pauseIcon;
    private final Spring alt = new Spring(0, 520f, 0.6f, 0.002f);
    private final float preferredRadius;
    private final float maxAmplitude;
    private final int waves;
    private float discRadius, ringRadius;
    private int ringColor;
    private int iconColor;
    private MessageObject message;
    private boolean playing;
    private float amplitude;
    private float phase;
    private long lastFrame;
    private float drawnProgress = -1f;
    private boolean ringVisible = true;

    public RingPlayButton(Context context, int radiusDp, float strokeDp, int iconDp, float amplitudeDp, int waves) {
        super(context);
        preferredRadius = dpf2(radiusDp);
        maxAmplitude = dpf2(amplitudeDp);
        this.waves = waves;
        playIcon = PlayerIcon.fill(PlayerIcon.PLAY, iconDp);
        pauseIcon = PlayerIcon.fill(PlayerIcon.PAUSE, iconDp);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dpf2(strokeDp));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dpf2(strokeDp));
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        ringPaint.setStrokeJoin(Paint.Join.ROUND);
        ripple = (RippleDrawable) Theme.createSelectorDrawable(Color.TRANSPARENT, Theme.RIPPLE_MASK_CIRCLE_TO_BOUND_EDGE);
        setForeground(new InsetDrawable(ripple, dp(DISC_INSET_DP)));
    }

    public void setPalette(PlayerColors colors) {
        fillPaint.setColor(colors.primary);
        ringColor = iconColor = colors.onPrimary;
        trackPaint.setColor(ColorUtils.setAlphaComponent(colors.onPrimary, 72));
        ripple.setColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(colors.onPrimary, 0x24)));
        invalidate();
    }

    public void setMessage(MessageObject messageObject) {
        message = messageObject;
        invalidate();
    }

    public void setRingVisible(boolean visible) {
        if (ringVisible == visible) {
            return;
        }
        ringVisible = visible;
        lastFrame = 0;
        invalidate();
    }

    public void setPlaying(boolean value, boolean animated) {
        if (playing == value && alt.target == (value ? 1f : 0f)) {
            return;
        }
        playing = value;
        if (animated) {
            alt.target = value ? 1f : 0f;
        } else {
            alt.snap(value ? 1f : 0f);
        }
        lastFrame = 0;
        invalidate();
    }

    public void progressChanged() {
        if (!ringVisible || amplitude > 0f) {
            return;
        }
        MessageObject mo = message;
        float progress = mo != null ? Math.max(0f, Math.min(1f, mo.audioProgress)) : 0f;
        if (Math.abs(progress - drawnProgress) * TAU * ringRadius >= 1f) {
            invalidate();
        }
    }

    static float discRadius(int width, int height) {
        return Math.max(0f, Math.min(width, height) / 2f - dp(DISC_INSET_DP));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        discRadius = discRadius(w, h);
        // Keep the crest and its rounded stroke entirely inside the disc, at every phase.
        ringRadius = Math.max(0f, Math.min(preferredRadius,
                discRadius - maxAmplitude - ringPaint.getStrokeWidth() / 2f - dpf2(1.5f)));
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(waveFrame);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        long now = SystemClock.elapsedRealtime();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
        lastFrame = now;
        boolean animating = alt.step(dt);
        boolean drawRing = ringVisible && ringRadius > maxAmplitude;
        float targetAmp = drawRing && playing && !LiteMode.isPowerSaverApplied() ? maxAmplitude : 0f;
        amplitude += (targetAmp - amplitude) * (1f - (float) Math.pow(0.85, dt / 0.04f));
        if (Math.abs(amplitude - targetAmp) < dpf2(0.03f)) {
            amplitude = targetAmp;
        }
        if (amplitude > 0f) {
            phase = (phase + 6f * dt) % TAU;
        }
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float t = Math.max(0f, Math.min(1f, alt.value));
        canvas.drawCircle(cx, cy, discRadius, fillPaint);
        if (drawRing) {
            canvas.drawCircle(cx, cy, ringRadius, trackPaint);
        }
        MessageObject mo = message;
        float progress = mo != null ? Math.max(0f, Math.min(1f, mo.audioProgress)) : 0f;
        drawnProgress = progress;
        float sweep = drawRing ? 360f * progress : 0f;
        if (sweep > 0.5f) {
            path.rewind();
            boolean first = true;
            for (float deg = 0; ; deg += 3f) {
                boolean last = deg >= sweep;
                float d = last ? sweep : deg;
                double th = Math.toRadians(d - 90);
                float r = ringRadius + amplitude * (float) Math.sin(waves * Math.toRadians(d) + phase);
                float x = cx + r * (float) Math.cos(th);
                float y = cy + r * (float) Math.sin(th);
                if (first) {
                    path.moveTo(x, y);
                    first = false;
                } else {
                    path.lineTo(x, y);
                }
                if (last) {
                    break;
                }
            }
            ringPaint.setColor(ringColor);
            canvas.drawPath(path, ringPaint);
        }
        drawIcon(canvas, playIcon, 1f - t, 1f - 0.4f * alt.value);
        drawIcon(canvas, pauseIcon, t, 0.6f + 0.4f * alt.value);
        removeCallbacks(waveFrame);
        if (animating || targetAmp != amplitude) {
            postInvalidateOnAnimation();
        } else if (amplitude > 0f) {
            postDelayed(waveFrame, WAVE_FRAME_MS);
        } else {
            lastFrame = 0;
        }
    }

    private void drawIcon(Canvas canvas, PlayerIcon icon, float alpha, float scale) {
        if (alpha <= 0f) {
            return;
        }
        int size = icon.getIntrinsicWidth();
        int cx = getWidth() / 2;
        int cy = getHeight() / 2;
        icon.setColor(iconColor);
        icon.setAlpha((int) (255 * Math.min(1f, alpha)));
        icon.setBounds(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2);
        canvas.save();
        canvas.scale(scale, scale, cx, cy);
        icon.draw(canvas);
        canvas.restore();
    }
}
