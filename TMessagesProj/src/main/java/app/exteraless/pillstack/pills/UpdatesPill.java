package app.exteraless.pillstack.pills;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.LaunchActivity;

import app.exteraless.pillstack.PillType;

/** Ярлык ручной проверки обновлений; не опрашивает GitHub при показе. */
@SuppressLint("ViewConstructor")
public final class UpdatesPill extends BasePill {

    private final TextView label;

    public UpdatesPill(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context, resourcesProvider);

        String title = LocaleController.getString(R.string.OEUpdates);
        setContentDescription(title);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);

        label = new TextView(context);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        label.setLayoutDirection(LocaleController.isRTL ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
        label.setGravity(Gravity.CENTER);
        label.setMinimumWidth(dp(48));
        label.setPaddingRelative(dp(8), 0, dp(10), 0);
        label.setText(title);
        label.setTextSize(13);
        label.setTypeface(AndroidUtilities.bold());
        label.setIncludeFontPadding(false);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);

        Drawable icon = context.getDrawable(R.drawable.baseline_system_update_24);
        if (icon != null) {
            icon.setBounds(0, 0, dp(16), dp(16));
            label.setCompoundDrawablesRelative(icon, null, null, null);
            label.setCompoundDrawablePadding(dp(4));
        }
        addView(label, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 28, Gravity.CENTER));
        ScaleStateListAnimator.apply(label);
        updateColors();
    }

    @Override
    public int getPillId() {
        return PillType.UPDATES.id;
    }

    @Override
    public long getRefreshInterval() {
        return 0;
    }

    @Override
    public void onUpdateData(boolean force) {}

    @Override
    public void onPillClicked() {
        if (AndroidUtilities.findActivity(getContext()) instanceof LaunchActivity activity) {
            activity.checkAppUpdate(true, null);
        }
    }

    @Override
    public boolean onPillLongClicked() {
        return false;
    }

    // Expose the action without taking touch handling away from PillStackView.
    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Button.class.getName());
        info.setClickable(true);
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_CLICK) {
            onPillClicked();
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }

    @Override
    public void updateColors() {
        int color = getThemedColor(Theme.key_windowBackgroundWhiteBlackText, 0.75f);
        label.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(14),
                Theme.isCurrentThemeDark() ? getThemedColor(Theme.key_windowBackgroundWhite) : Theme.multAlpha(color, 0.09f),
                Theme.multAlpha(color, 0.1f)));
        label.setTextColor(color);
        label.setCompoundDrawableTintList(ColorStateList.valueOf(color));
    }
}
