package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.AndroidUtilities.dpf2;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;

import app.exteraless.player.PlayerColors;

/** Connected-button styling shared by the profile media tabs and the emoji panel. */
final class Material3SegmentDrawable extends InsetDrawable {
    static final int LABEL_PADDING_DP = 14;
    static final int MIN_WIDTH_DP = 56;

    private final GradientDrawable fill;
    private final RippleDrawable ripple;
    private PlayerColors palette;
    private int surfaceAlpha;
    private float lastProgress = -1f;

    Material3SegmentDrawable(int horizontalInsetDp) {
        this(new GradientDrawable(), dp(horizontalInsetDp));
    }

    private Material3SegmentDrawable(GradientDrawable fill, int horizontalInset) {
        super(new RippleDrawable(ColorStateList.valueOf(Color.TRANSPARENT), fill, null),
                horizontalInset, dp(5), horizontalInset, dp(5));
        this.fill = fill;
        ripple = (RippleDrawable) getDrawable();
    }

    static void styleLabel(TextView label) {
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        label.setIncludeFontPadding(false);
        label.setSingleLine();
        label.setMaxLines(1);
        label.setEllipsize(TextUtils.TruncateAt.END);
    }

    void setPalette(PlayerColors palette, int surfaceAlpha) {
        if (this.palette != palette || this.surfaceAlpha != surfaceAlpha) {
            this.palette = palette;
            this.surfaceAlpha = surfaceAlpha;
            lastProgress = -1f;
            ripple.setColor(ColorStateList.valueOf(Theme.multAlpha(palette.onSurface, .12f * surfaceAlpha / 255f)));
        }
    }

    int setSelection(float progress) {
        if (progress != lastProgress) {
            lastProgress = progress;
            fill.setColor(ColorUtils.setAlphaComponent(ColorUtils.blendARGB(palette.surfaceLow, palette.primaryContainer, progress), surfaceAlpha));
            fill.setStroke(dp(1), ColorUtils.setAlphaComponent(ColorUtils.blendARGB(palette.outlineVariant, palette.primary, progress), surfaceAlpha));
            fill.setCornerRadius(dpf2(8f + 12f * progress));
        }
        return ColorUtils.blendARGB(palette.onSurfaceVariant, palette.onPrimaryContainer, progress);
    }
}
