/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.ui.Cells;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ContextMenuMotion;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.Switch;

public class TextCheckCell2 extends FrameLayout {

    private static final int SWITCH_AREA_WIDTH = 76;
    private static final int COLLAPSE_ARROW_SIZE = 16;
    private static final int COLLAPSE_GAP = 8;
    private static final int COLLAPSE_TITLE_MIN_WIDTH = 48;
    private static final int TEXT_START_MARGIN = 21;
    private static final int TEXT_END_MARGIN = 64;

    public int id;
    private TextView textView;
    private TextView valueTextView;
    private Switch checkBox;
    private boolean needDivider;
    private boolean isMultiline;

    private FrameLayout collapseViewContainer;
    private AnimatedTextView animatedTextView;
    private View collapsedArrow;
    private View checkBoxClickArea;
    private boolean collapseArrowInitialized;
    private boolean collapseArrowTarget;

    public void setCollapseArrow(String text, boolean collapsed, Runnable onCheckClick) {
        setCollapseArrow(text, collapsed, true, onCheckClick);
    }

    public void setCollapseArrow(String text, boolean collapsed, boolean animated, Runnable onCheckClick) {
        if (collapseViewContainer == null) {
            final boolean rtl = LocaleController.isRTL;
            final int start = rtl ? Gravity.RIGHT : Gravity.LEFT;
            final int end = rtl ? Gravity.LEFT : Gravity.RIGHT;
            collapseViewContainer = new FrameLayout(getContext()) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    // The counter yields to the arrow and the title in a very narrow pane.
                    final int width = getCollapseBadgeWidthLimit(MeasureSpec.getSize(widthMeasureSpec));
                    super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), heightMeasureSpec);
                }
            };
            animatedTextView = new CollapseCounterView(getContext());
            animatedTextView.setTextSize(dp(14));
            animatedTextView.getDrawable().setAllowCancel(true);
            ThemeBind.textColor(animatedTextView, Theme.key_windowBackgroundWhiteBlackText);
            animatedTextView.setTypeface(AndroidUtilities.bold());
            animatedTextView.setGravity(start);
            animatedTextView.setAnimationProperties(.3f, 0, 240, ContextMenuMotion.OPACITY_IN);
            collapseViewContainer.addView(animatedTextView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 20,
                    start | Gravity.CENTER_VERTICAL, rtl ? COLLAPSE_ARROW_SIZE : 0, 0, rtl ? 0 : COLLAPSE_ARROW_SIZE, 0));

            collapsedArrow = new View(getContext());
            Drawable drawable = getContext().getResources().getDrawable(R.drawable.arrow_more).mutate();
            ThemeBind.drawableColorFilter(this, drawable, Theme.key_windowBackgroundWhiteBlackText, PorterDuff.Mode.MULTIPLY);
            collapsedArrow.setBackground(drawable);
            collapseViewContainer.addView(collapsedArrow, LayoutHelper.createFrame(COLLAPSE_ARROW_SIZE, COLLAPSE_ARROW_SIZE, end | Gravity.CENTER_VERTICAL));
            addView(collapseViewContainer, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    end | Gravity.CENTER_VERTICAL, rtl ? SWITCH_AREA_WIDTH + COLLAPSE_GAP : TEXT_START_MARGIN,
                    0, rtl ? TEXT_START_MARGIN : SWITCH_AREA_WIDTH + COLLAPSE_GAP, 0));

            checkBoxClickArea = new View(getContext()) {
                @Override
                protected void onDraw(Canvas canvas) {
                    super.onDraw(canvas);
                    int x = LocaleController.isRTL ? getWidth() - 1 : 1;
                    canvas.drawLine(x, dp(14), x, getHeight() - dp(14), Theme.dividerPaint);
                }
            };
            checkBoxClickArea.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), 2));
            addView(checkBoxClickArea, LayoutHelper.createFrame(SWITCH_AREA_WIDTH, LayoutHelper.MATCH_PARENT,
                    LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT));
        }
        collapseViewContainer.setVisibility(View.VISIBLE);
        checkBoxClickArea.setVisibility(View.VISIBLE);
        final boolean animate = canAnimateCollapse(animated);
        if (!animate) {
            animatedTextView.cancelAnimation();
        }
        animatedTextView.setText(text, animate);
        updateCollapseRotation(collapsed, animate);
        checkBoxClickArea.setOnClickListener(v -> onCheckClick.run());
    }

    public void setCollapsed(boolean collapsed) {
        if (collapsedArrow == null || collapseViewContainer.getVisibility() != VISIBLE) {
            return;
        }
        updateCollapseRotation(collapsed, canAnimateCollapse(true));
    }

    private boolean canAnimateCollapse(boolean animated) {
        return animated && collapseArrowInitialized && isAttachedToWindow() && isLaidOut() && ContextMenuMotion.enabled();
    }

    private void updateCollapseRotation(boolean collapsed, boolean animated) {
        if (animated && collapseArrowTarget == collapsed) {
            return;
        }
        collapseArrowInitialized = true;
        collapseArrowTarget = collapsed;
        collapsedArrow.animate().cancel();
        final float rotation = collapsed ? 0f : 180f;
        if (animated) {
            collapsedArrow.animate().rotation(rotation).setDuration(280).setInterpolator(ContextMenuMotion.OPEN).start();
        } else {
            collapsedArrow.setRotation(rotation);
        }
    }

    public View getCollapseContainer() {
        return collapseViewContainer;
    }

    public void hideCollapseArrow() {
        if (collapseViewContainer != null) {
            resetCollapseAnimations();
            collapseViewContainer.setVisibility(View.GONE);
        }
        if (checkBoxClickArea != null) {
            checkBoxClickArea.setOnClickListener(null);
            checkBoxClickArea.setClickable(false);
            checkBoxClickArea.setVisibility(View.GONE);
        }
    }

    private void resetCollapseAnimations() {
        if (collapsedArrow != null) {
            collapseArrowInitialized = false;
            collapsedArrow.animate().cancel();
            collapsedArrow.setRotation(collapseArrowTarget ? 0f : 180f);
            animatedTextView.cancelAnimation();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        resetCollapseAnimations();
        super.onDetachedFromWindow();
    }

    public TextCheckCell2(Context context) {
        this(context, null);
    }

    public TextCheckCell2(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);

        textView = new TextView(context);
        textView.setTypeface(AndroidUtilities.regular());
        ThemeBind.textColor(textView, Theme.key_windowBackgroundWhiteBlackText, resourcesProvider);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        textView.setLines(1);
        textView.setMaxLines(1);
        textView.setSingleLine(true);
        textView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        addView(textView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT, (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP, LocaleController.isRTL ? TEXT_END_MARGIN : TEXT_START_MARGIN, 0, LocaleController.isRTL ? TEXT_START_MARGIN : TEXT_END_MARGIN, 0));

        valueTextView = new TextView(context);
        valueTextView.setTypeface(AndroidUtilities.regular());
        ThemeBind.textColor(valueTextView, Theme.key_windowBackgroundWhiteGrayText2, resourcesProvider);
        valueTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        valueTextView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
        valueTextView.setLines(1);
        valueTextView.setMaxLines(1);
        valueTextView.setSingleLine(true);
        valueTextView.setPadding(0, 0, 0, 0);
        valueTextView.setEllipsize(TextUtils.TruncateAt.END);
        addView(valueTextView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP, LocaleController.isRTL ? TEXT_END_MARGIN : TEXT_START_MARGIN, 35, LocaleController.isRTL ? TEXT_START_MARGIN : TEXT_END_MARGIN, 0));

        checkBox = new Switch(context);
        checkBox.setDrawIconType(1);
        addView(checkBox, LayoutHelper.createFrame(37, 40, (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL, 22, 0, 22, 0));
    }

    /**
     * Обычные цвета переключателя вместо «разрешительных».
     *
     * Switch по умолчанию красит выключенное состояние в key_fill_RedNormal и
     * рисует иконку замка (drawIconType 1) — это стиль экрана прав участника,
     * где красный означает «запрещено». В обычных настройках он читается как
     * ошибка: у сворачиваемых групп заголовок горел красным просто потому, что
     * внутри ничего не выбрано.
     */
    public void useStandardSwitchColors() {
        checkBox.setDrawIconType(0);
        checkBox.setColors(Theme.key_switchTrack, Theme.key_switchTrackChecked,
                Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundWhite);
    }

    private static int getCollapseBadgeWidthLimit(int availableWidth) {
        return Math.min(availableWidth, Math.max(dp(COLLAPSE_ARROW_SIZE), availableWidth - dp(COLLAPSE_TITLE_MIN_WIDTH) - dp(COLLAPSE_GAP)));
    }

    private static final class CollapseCounterView extends AnimatedTextView {
        CollapseCounterView(Context context) {
            super(context, false, true, true);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            // AnimatedTextView's internal layout can be wider than a tight (or zero) AT_MOST spec.
            setMeasuredDimension(Math.min(getMeasuredWidth(), MeasureSpec.getSize(widthMeasureSpec)), getMeasuredHeight());
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (getWidth() > 0) {
                super.onDraw(canvas);
            }
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int widthSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY);
        final int heightSpec = isMultiline ? MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                : MeasureSpec.makeMeasureSpec(dp(valueTextView.getVisibility() == VISIBLE ? 64 : 50) + (needDivider ? 1 : 0), MeasureSpec.EXACTLY);
        int endMargin = dp(TEXT_END_MARGIN);
        if (collapseViewContainer != null && collapseViewContainer.getVisibility() == VISIBLE) {
            measureChildWithMargins(collapseViewContainer, widthSpec, 0, heightSpec, 0);
            endMargin = dp(SWITCH_AREA_WIDTH + COLLAPSE_GAP) + collapseViewContainer.getMeasuredWidth() + dp(COLLAPSE_GAP);
        }
        setTextEndMargin(textView, endMargin);
        setTextEndMargin(valueTextView, endMargin);
        super.onMeasure(widthSpec, heightSpec);
    }

    private void setTextEndMargin(TextView view, int margin) {
        LayoutParams params = (LayoutParams) view.getLayoutParams();
        if (LocaleController.isRTL) {
            params.leftMargin = margin;
        } else {
            params.rightMargin = margin;
        }
    }

    public void setTextAndCheck(String text, boolean checked, boolean divider) {
        setTextAndCheck(text, checked, divider, false);
    }

    public void setTextAndCheck(String text, boolean checked, boolean divider, boolean animated) {
        if (!TextUtils.equals(textView.getText(), text)) {
            resetCollapseAnimations();
        }
        textView.setText(text);
        isMultiline = false;
        checkBox.setChecked(checked, animated);
        needDivider = divider;
        valueTextView.setVisibility(GONE);
        LayoutParams layoutParams = (LayoutParams) textView.getLayoutParams();
        layoutParams.height = LayoutParams.MATCH_PARENT;
        layoutParams.topMargin = 0;
        textView.setLayoutParams(layoutParams);
        setWillNotDraw(!divider);
    }

    public void setTextAndValueAndCheck(CharSequence text, CharSequence value, boolean checked, boolean multiline, boolean divider) {
        if (!TextUtils.equals(textView.getText(), text)) {
            resetCollapseAnimations();
        }
        textView.setText(text);
        valueTextView.setText(value);
        checkBox.setChecked(checked, false);
        needDivider = divider;
        valueTextView.setVisibility(VISIBLE);
        isMultiline = multiline;
        if (multiline) {
            valueTextView.setLines(0);
            valueTextView.setMaxLines(0);
            valueTextView.setSingleLine(false);
            valueTextView.setEllipsize(null);
            valueTextView.setPadding(0, 0, 0, dp(11));
        } else {
            valueTextView.setLines(1);
            valueTextView.setMaxLines(1);
            valueTextView.setSingleLine(true);
            valueTextView.setEllipsize(TextUtils.TruncateAt.END);
            valueTextView.setPadding(0, 0, 0, 0);
        }
        LayoutParams layoutParams = (LayoutParams) textView.getLayoutParams();
        layoutParams.height = LayoutParams.WRAP_CONTENT;
        layoutParams.topMargin = dp(10);
        textView.setLayoutParams(layoutParams);
        setWillNotDraw(!divider);
    }

    @Override
    public void setEnabled(boolean value) {
        super.setEnabled(value);
        textView.clearAnimation();
        valueTextView.clearAnimation();
        checkBox.clearAnimation();
        if (value) {
            textView.setAlpha(1.0f);
            valueTextView.setAlpha(1.0f);
            checkBox.setAlpha(1.0f);
            if (animatedTextView != null) {
                animatedTextView.setAlpha(1.0f);
            }
            if (collapsedArrow != null) {
                collapsedArrow.setAlpha(1.0f);
            }
        } else {
            checkBox.setAlpha(0.5f);
            textView.setAlpha(0.5f);
            valueTextView.setAlpha(0.5f);
            if (animatedTextView != null) {
                animatedTextView.setAlpha(0.6f);
            }
            if (collapsedArrow != null) {
                collapsedArrow.setAlpha(0.6f);
            }
        }
    }

    public void setEnabled(boolean value, boolean animated) {
        super.setEnabled(value);
        if (animated) {
            textView.clearAnimation();
            valueTextView.clearAnimation();
            checkBox.clearAnimation();
            textView.animate().alpha(value ? 1 : .5f).start();
            valueTextView.animate().alpha(value ? 1 : .5f).start();
            checkBox.animate().alpha(value ? 1 : .5f).start();
        } else {
            if (value) {
                textView.setAlpha(1.0f);
                valueTextView.setAlpha(1.0f);
                checkBox.setAlpha(1.0f);
            } else {
                checkBox.setAlpha(0.5f);
                textView.setAlpha(0.5f);
                valueTextView.setAlpha(0.5f);
            }
        }
    }

    public void setChecked(boolean checked) {
        checkBox.setChecked(checked, true);
    }

    public void setIcon(int icon) {
        checkBox.setIcon(icon);
    }

    public boolean hasIcon() {
        return checkBox.hasIcon();
    }

    public boolean isChecked() {
        return checkBox.isChecked();
    }

    public Switch getCheckBox() {
        return checkBox;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (needDivider) {
            canvas.drawLine(LocaleController.isRTL ? 0 : dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - (LocaleController.isRTL ? dp(20) : 0), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(checkBox.isChecked());
    }
}
