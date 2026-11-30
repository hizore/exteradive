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
import org.telegram.ui.Wallet.GramWallet;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

public class ProfileBalanceView extends ProfileTonalPill {
    private final Drawable gramIcon;
    private final Text label;
    private Text amount;
    private float ejectProgress;
    private final DecimalFormat balanceFormat = new DecimalFormat("#,##0.#########", new DecimalFormatSymbols(Locale.US));

    public ProfileBalanceView(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context, resourcesProvider);
        gramIcon = context.getResources().getDrawable(R.drawable.profile_balance_gram).mutate();
        label = new Text(getString(R.string.StarsBalance), 13, AndroidUtilities.bold());
        setBalance(0);
    }

    public void setBalance(long nanograms) {
        final String formatted = balanceFormat.format(new BigDecimal(GramWallet.formatGramsBalance(nanograms, false)));
        amount = new Text(formatted, 13, AndroidUtilities.bold());
        setContentDescription(getString(R.string.StarsBalance) + ": " + formatted);
        invalidate();
    }

    /** Pushes the content up out of the pill, as if the wallet card is being ejected from it. */
    public void setEjectProgress(float progress) {
        if (ejectProgress == progress) return;
        ejectProgress = progress;
        invalidate();
    }

    private float badgePadding() {
        return 2 * dp(6) + dp(16) + dp(2);
    }

    @Override
    protected float getContentWidth(float maxWidth) {
        label.ellipsize(-1);
        amount.ellipsize(-1);
        final float fixed = badgePadding() + dp(6) + dp(12);
        final float available = Math.max(0, maxWidth - dp(16) - fixed);
        // Prefer the numeric balance when a translation or a large amount needs more room.
        label.ellipsize(Math.max(0, available - amount.getWidth()));
        amount.ellipsize(Math.max(0, available - label.getWidth()));
        return label.getWidth() + fixed + amount.getWidth();
    }

    @Override
    protected void drawContent(Canvas canvas, float alpha) {
        if (palette == null) return;
        final float cy = getHeight() / 2f;
        final boolean rtl = LocaleController.isRTL;
        final float badgeWidth = badgePadding() + amount.getWidth();
        final float badgeX = rtl ? dp(12) : label.getWidth() + dp(6);
        canvas.translate(0, -dp(getPillHeightDp()) * ejectProgress);
        if (label.getWidth() > 0) label.draw(canvas, rtl ? badgeX + badgeWidth + dp(6) : 0, cy, palette.onSurface, alpha);
        fill.setColor(Theme.multAlpha(palette.primaryContainer, alpha));
        canvas.drawRoundRect(badgeX, cy - dp(12), badgeX + badgeWidth, cy + dp(12), dp(12), dp(12), fill);
        final int size = dp(16);
        final int x = Math.round(rtl ? badgeX + badgeWidth - dp(6) - size : badgeX + dp(6));
        final int top = Math.round(cy - size / 2f);
        gramIcon.setBounds(x, top, x + size, top + size);
        gramIcon.setAlpha(Math.round(255 * alpha));
        gramIcon.draw(canvas);
        if (amount.getWidth() > 0) amount.draw(canvas, badgeX + dp(6) + (rtl ? 0 : size + dp(2)), cy, palette.onPrimaryContainer, alpha);
        drawChevron(canvas, rtl ? dp(7) : badgeX + badgeWidth + dp(5), cy, alpha);
    }
}
