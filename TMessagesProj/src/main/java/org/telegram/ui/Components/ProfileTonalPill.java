package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;

import org.telegram.messenger.LocaleController;
import org.telegram.ui.ActionBar.Theme;

import app.exteraless.player.PlayerColors;

/** Matching profile actions: a 32dp tonal surface, with a 48dp tap target. */
public abstract class ProfileTonalPill extends ProfileMusicView {
    public static final int ROW_HEIGHT_DP = 48;
    protected final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected PlayerColors palette;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path();

    protected ProfileTonalPill(Context context, Theme.ResourcesProvider provider) {
        super(context, provider);
        setFocusable(true);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(dpf2(1.7f));
        arrow.moveTo(0, -dpf2(3.33f));
        arrow.lineTo(dpf2(3.16f), 0);
        arrow.lineTo(0, dpf2(3.33f));
    }

    public void setPalette(PlayerColors colors) {
        if (palette != colors) { palette = colors; invalidate(); }
    }

    @Override protected int getPillHeightDp() { return 32; }

    @Override protected boolean containsButton(RectF bounds, float x, float y) {
        return x >= bounds.left && x < bounds.right && y >= bounds.top - dp(8) && y < bounds.bottom + dp(8);
    }

    @Override protected void drawPillBackground(Canvas canvas, RectF bounds, float alpha) {
        if (palette == null) return;
        fill.setColor(Theme.multAlpha(palette.surfaceHigh, alpha));
        float radius = bounds.height() / 2f;
        canvas.drawRoundRect(bounds, radius, radius, fill);
    }

    protected void drawChevron(Canvas canvas, float x, float cy, float alpha) {
        canvas.save();
        canvas.translate(x, cy);
        if (LocaleController.isRTL) canvas.scale(-1, 1);
        stroke.setColor(Theme.multAlpha(palette.onSurfaceVariant, alpha));
        canvas.drawPath(arrow, stroke);
        canvas.restore();
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Button.class.getName());
        RectF pill = new RectF();
        getButtonBoundsOnScreen(pill);
        if (!pill.isEmpty()) {
            pill.inset(0, -dp(8));
            Rect bounds = new Rect();
            pill.roundOut(bounds);
            info.setBoundsInScreen(bounds);
        }
    }
}
