package app.exteraless.appearance;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Components.LayoutHelper;

/** Connected rows in the group and channel editors. Rights and asynchronously loaded chat info determine the visible ends. */
public final class ChatEditSection extends LinearLayout {
    public enum Surface {
        PROFILE(Theme.key_featuredStickers_addButton, .14f, 28),
        FIELD(Theme.key_featuredStickers_addButton, .03f, 16),
        ACTION(Theme.key_featuredStickers_addButton, .22f, 28),
        ROW(Theme.key_featuredStickers_addButton, .06f, 20),
        DESTRUCTIVE(Theme.key_text_RedRegular, .12f, 20);

        private final int tint, radius;
        private final float amount;
        private final ThemeBind.Spec fill;

        Surface(int tint, float amount, int radius) {
            this.tint = tint;
            this.amount = amount;
            this.radius = radius;
            fill = ThemeBind.blend(Theme.key_windowBackgroundWhite, tint, amount);
        }

        public void apply(View view, Theme.ResourcesProvider provider) {
            apply(view, radius, radius, provider);
        }

        private void apply(View view, int top, int bottom, Theme.ResourcesProvider provider) {
            int color = ColorUtils.blendARGB(Theme.getColor(Theme.key_windowBackgroundWhite, provider), Theme.getColor(tint, provider), amount);
            int ripple = Theme.getColor(Theme.key_listSelector, provider);
            ThemeBind.selectorBackground(view, Theme.createRadSelectorDrawable(color, ripple, top, bottom),
                    fill, ThemeBind.of(Theme.key_listSelector), provider);
        }
    }

    private final Theme.ResourcesProvider provider;
    private final TextView heading;
    private View firstRow, lastRow;
    private int styledCount = -1;

    public ChatEditSection(Context context, int title, Theme.ResourcesProvider provider) {
        super(context);
        this.provider = provider;
        setOrientation(VERTICAL);
        heading = new TextView(context);
        heading.setText(getString(title));
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        heading.setTypeface(AndroidUtilities.bold());
        heading.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        heading.setPadding(dp(16), dp(18), dp(16), dp(8));
        ThemeBind.textColor(heading, Theme.key_windowBackgroundWhiteBlueHeader, provider);
        ViewCompat.setAccessibilityHeading(heading, true);
        addView(heading, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        View first = null, last = null;
        int count = getChildCount();
        for (int i = 1; i < count; i++) {
            View row = getChildAt(i);
            if (row.getVisibility() == GONE) continue;
            if (first == null) first = row;
            last = row;
        }
        heading.setVisibility(first == null ? GONE : VISIBLE);
        if (first != firstRow || last != lastRow || count != styledCount) {
            firstRow = first;
            lastRow = last;
            styledCount = count;
            for (int i = 1; i < count; i++) {
                View row = getChildAt(i);
                ((LayoutParams) row.getLayoutParams()).topMargin = row == first ? 0 : dp(2);
                Surface.ROW.apply(row, row == first ? Surface.ROW.radius : 4, row == last ? Surface.ROW.radius : 4, provider);
                if (row instanceof TextCell) {
                    TextCell cell = (TextCell) row;
                    cell.heightDp = 56;
                    cell.setDividersAllowed(false);
                }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
