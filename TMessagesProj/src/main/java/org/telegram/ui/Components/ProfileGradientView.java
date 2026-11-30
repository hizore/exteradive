package org.telegram.ui.Components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;

import app.exteraless.player.PlayerColors;

public final class ProfileGradientView extends ProfileTonalPill {
    private final Text label;
    private final Drawable icon;

    public ProfileGradientView(Context context, Theme.ResourcesProvider provider) {
        super(context, provider);
        String text = getString(R.string.OEGradient);
        label = new Text(text, 13, AndroidUtilities.bold());
        setContentDescription(text);
        icon = context.getDrawable(R.drawable.baseline_palette_24).mutate();
    }

    @Override public void setPalette(PlayerColors colors) {
        if (colors == palette) return;
        super.setPalette(colors);
        icon.setTint(colors.primary);
    }

    @Override protected float getContentWidth(float maxWidth) {
        label.ellipsize(Math.max(0, maxWidth - dp(16) - dp(36)));
        return dp(36) + label.getWidth();
    }

    @Override protected void drawContent(Canvas canvas, float alpha) {
        if (palette == null) return;
        boolean rtl = LocaleController.isRTL;
        float cy = getHeight() / 2f;
        int x = rtl ? Math.round(dp(18) + label.getWidth()) : 0, top = Math.round(cy - dp(18) / 2f);
        icon.setBounds(x, top, x + dp(18), top + dp(18));
        icon.setAlpha(Math.round(255 * alpha));
        icon.draw(canvas);
        label.draw(canvas, dp(rtl ? 12 : 24), cy, palette.onSurface, alpha);
        drawChevron(canvas, rtl ? dp(7) : label.getWidth() + dp(29), cy, alpha);
    }
}
