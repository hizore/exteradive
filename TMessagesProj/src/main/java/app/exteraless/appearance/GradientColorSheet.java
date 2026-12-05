package app.exteraless.appearance;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ColorPicker;
import org.telegram.ui.Components.LayoutHelper;

import java.util.Locale;

import app.exteraless.player.PlayerColors;

/** Local to the viewer and the profile/settings screen. Only Apply commits the draft. */
public final class GradientColorSheet extends BottomSheet {
    public enum Target {
        PROFILE("oeProfileGradientSeed", R.string.OEProfileGradient), SETTINGS("oeSettingsGradientSeed", R.string.OESettingsGradient);

        private final String key;
        private final int title;

        Target(String key, int title) {
            this.key = key;
            this.title = title;
        }

        public GradientStops read(int account, long profileId) {
            SharedPreferences prefs = MessagesController.getMainSettings(account);
            String key = keyFor(account, profileId);
            return GradientStops.decode(prefs.getString(key + "_points", null), prefs.getInt(key, 0));
        }

        private String keyFor(int account, long profileId) {
            long viewer = UserConfig.getInstance(account).getClientUserId();
            return key + "_" + viewer + (this == PROFILE && profileId != viewer ? "_" + profileId : "");
        }
    }

    private static final int[] PRESETS = {0xff578de8, 0xff9068db, 0xffdf659d, 0xffe9924e, 0xff55a966, 0xff39aeb9};
    private static final int[] NAMES = {R.string.ColorBlue, R.string.ColorViolet, R.string.ColorPink, R.string.ColorOrange, R.string.ColorGreen, R.string.ColorCyan};
    private final ImageView[] choices = new ImageView[PRESETS.length + 1];
    private final GradientDrawable pickerDisc = new GradientDrawable();
    private final LinearLayout body, footer;
    private final GradientPointEditor preview;
    private final TextView[] pointButtons = new TextView[GradientStops.MAX];
    private final TextView addPoint, removePoint;
    private final TextView export;
    private final PlayerColors colors;
    private final int base, foreground;
    private final GradientStops defaultPoints;
    private GradientStops draft, points;
    private int active;
    private ColorPicker picker;

    public static void show(BaseFragment owner, Target target, long profileId, int automaticSeed, Runnable onApply) {
        show(owner, target, profileId, automaticSeed, GradientStops.AUTO, onApply);
    }

    public static void show(BaseFragment owner, Target target, long profileId, int automaticSeed, GradientStops automatic, Runnable onApply) {
        if (owner.getParentActivity() != null) owner.showDialog(new GradientColorSheet(owner, target, profileId, automaticSeed, automatic, onApply));
    }

    private GradientColorSheet(BaseFragment owner, Target target, long profileId, int automaticSeed, GradientStops automatic, Runnable onApply) {
        super(owner.getParentActivity(), true, owner.getResourceProvider());
        Context context = getContext();
        currentAccount = owner.getCurrentAccount();
        final SharedPreferences prefs = MessagesController.getMainSettings(currentAccount);
        final String key = target.keyFor(currentAccount, profileId);
        draft = target.read(currentAccount, profileId);
        automaticSeed |= 0xff000000;
        base = owner.getThemedColor(Theme.key_windowBackgroundGray);
        foreground = owner.getThemedColor(Theme.key_windowBackgroundWhiteBlackText) | 0xff000000;
        defaultPoints = automatic.editable(automaticSeed, base, foreground, LocaleController.isRTL);
        points = draft.seed() == 0 ? defaultPoints : draft.editable(automaticSeed, base, foreground, LocaleController.isRTL);
        colors = PlayerColors.fromSeed(points.seed(), Theme.isCurrentThemeDark());
        setBackgroundColor(colors.surfaceContainer);
        fixNavigationBar(colors.surfaceContainer);
        setApplyTopPadding(false);
        setApplyBottomPadding(false);

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setLayoutDirection(LocaleController.isRTL ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        body.setPadding(dp(16), dp(8), dp(16), dp(16));
        body.setFocusableInTouchMode(true);
        scroll.addView(body);
        setCustomView(scroll);

        View handle = new View(context);
        handle.setBackground(Theme.createRoundRectDrawable(dp(2), colors.outlineVariant));
        body.addView(handle, LayoutHelper.createLinear(32, 4, Gravity.CENTER_HORIZONTAL));
        TextView title = text(context, getString(target.title), 22, colors.onSurface);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ViewCompat.setAccessibilityHeading(title, true);
        body.addView(title, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 4, 16, 4, 12));

        TextView hint = text(context, getString(R.string.OEGradientMove), 14, colors.onSurfaceVariant);
        hint.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        body.addView(hint, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 4, 0, 4, 8));
        preview = new GradientPointEditor(context, base, foreground, new GradientPointEditor.Listener() {
            @Override public void select(int i) { selectPoint(i); }
            @Override public void move(int i, int x, int y) {
                GradientStops next = points.move(i, x, y);
                if (next != points) {
                    draft = points = next;
                    updatePreview();
                }
            }
            @Override public void dragging(boolean value) { setCanDismissWithSwipe(!value && !pickerOpen()); }
        });
        body.addView(preview, LayoutHelper.createLinear(MATCH_PARENT, 146));

        LinearLayout controls = new LinearLayout(context);
        controls.setGravity(Gravity.CENTER);
        for (int i = 0; i < pointButtons.length; i++) {
            final int index = i;
            TextView button = pointButtons[i] = pointButton(context, String.valueOf(i + 1));
            button.setOnClickListener(v -> selectPoint(index));
            controls.addView(button, LayoutHelper.createLinear(0, 48, 1f));
        }
        addPoint = pointButton(context, "+");
        addPoint.setContentDescription(getString(R.string.OEGradientAddPoint));
        addPoint.setOnClickListener(v -> {
            draft = points = points.add(PRESETS[points.size()]);
            active = points.size() - 1;
            syncPoint();
        });
        controls.addView(addPoint, LayoutHelper.createLinear(48, 48));
        removePoint = pointButton(context, "−");
        removePoint.setContentDescription(getString(R.string.OEGradientRemovePoint));
        removePoint.setOnClickListener(v -> {
            draft = points = points.remove(active);
            active = Math.min(active, points.size() - 1);
            syncPoint();
        });
        controls.addView(removePoint, LayoutHelper.createLinear(48, 48));
        body.addView(controls, LayoutHelper.createLinear(MATCH_PARENT, 48, 0, 4, 0, 0));

        HorizontalScrollView scroller = new HorizontalScrollView(context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFillViewport(true);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER);
        scroller.addView(row);
        body.addView(scroller, LayoutHelper.createLinear(MATCH_PARENT, 48, 0, 8, 0, 8));
        for (int i = 0; i < choices.length; i++) {
            final int index = i;
            final int tint = i == 0 ? colors.secondaryContainer : PRESETS[i - 1];
            ImageView button = choices[i] = new ImageView(context);
            GradientDrawable disc = i == 0 ? pickerDisc : new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(tint);
            button.setBackground(new InsetDrawable(new RippleDrawable(ColorStateList.valueOf(colors.ripple()), disc, null), dp(5)));
            button.setScaleType(ImageView.ScaleType.CENTER);
            button.setFocusable(true);
            button.setContentDescription(getString(i == 0 ? R.string.OEGradientCustom : NAMES[i - 1]));
            if (i == 0) button.setImageResource(R.drawable.picker);
            button.setColorFilter(i == 0 ? colors.onSecondaryContainer : ColorUtils.calculateLuminance(tint) > .179 ? Color.BLACK : Color.WHITE);
            button.setOnClickListener(v -> {
                if (index == 0) openPicker(); else selectPreset(PRESETS[index - 1]);
            });
            row.addView(button, LayoutHelper.createLinear(48, 48));
        }

        footer = new LinearLayout(context);
        footer.setGravity(Gravity.CENTER);
        TextView reset = text(context, getString(R.string.Default), 14, colors.onSecondaryContainer);
        reset.setBackground(Theme.createRadSelectorDrawable(colors.secondaryContainer, colors.ripple(), 24, 24));
        reset.setOnClickListener(v -> {
            closePicker();
            draft = GradientStops.AUTO;
            points = defaultPoints;
            active = 0;
            updateSelection();
        });
        footer.addView(reset, LayoutHelper.createLinear(0, 48, 1f));
        TextView apply = text(context, getString(R.string.Apply), 14, colors.onPrimary);
        apply.setBackground(Theme.createRadSelectorDrawable(colors.primary, Theme.multAlpha(colors.onPrimary, .14f), 24, 24));
        apply.setOnClickListener(v -> {
            SharedPreferences.Editor edit = prefs.edit();
            if (draft.size() == 0) edit.remove(key).remove(key + "_points");
            else if (draft.size() >= 2) edit.putString(key + "_points", draft.encode()).remove(key);
            edit.apply();
            onApply.run();
            dismiss();
        });
        footer.addView(apply, LayoutHelper.createLinear(0, 48, 1f, 4, 0, 4, 0));
        body.addView(footer, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 4, 0, 0));

        if (target == Target.PROFILE && profileId > 0 && profileId == UserConfig.getInstance(currentAccount).getClientUserId()) {
            export = addPublicationButton(R.string.OEProfileGradientExport);
            export.setOnClickListener(v -> {
                if (draft.size() < 2) return;
                confirmCopy(R.string.OEProfileGradientExport, R.string.OEProfileGradientExportInfo,
                        ProfileGradientCatalogData.exportEntry(profileId, draft, base, foreground));
            });
            addPublicationButton(R.string.OEProfileGradientRevoke).setOnClickListener(v ->
                    confirmCopy(R.string.OEProfileGradientRevoke, R.string.OEProfileGradientRevokeInfo,
                            formatString(R.string.OEProfileGradientRevokeRequest, Long.toString(profileId))));
        } else {
            export = null;
        }
        updateSelection();
    }

    private TextView addPublicationButton(int label) {
        TextView button = text(getContext(), getString(label), 14, colors.onSecondaryContainer);
        button.setMinimumHeight(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setBackground(Theme.createRadSelectorDrawable(colors.secondaryContainer, colors.ripple(), 24, 24));
        body.addView(button, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 4, 8, 4, 0));
        return button;
    }

    private void confirmCopy(int title, int message, String value) {
        new AlertDialog.Builder(getContext(), resourcesProvider)
                .setTitle(getString(title))
                .setMessage(getString(message))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Copy), (dialog, which) -> {
                    if (AndroidUtilities.addToClipboard(value) && AndroidUtilities.shouldShowClipboardToast()) {
                        Toast.makeText(getContext(), getString(R.string.TextCopied), Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    private TextView pointButton(Context context, String label) {
        TextView button = text(context, label, 16, colors.onSecondaryContainer);
        button.setBackground(new InsetDrawable(Theme.createRadSelectorDrawable(colors.secondaryContainer, colors.ripple(), 16, 16), dp(2), dp(4), dp(2), dp(4)));
        button.setFocusable(true);
        return button;
    }

    private boolean pickerOpen() { return picker != null && picker.getVisibility() == View.VISIBLE; }

    private void selectPoint(int index) {
        if (active == index) return;
        active = index;
        syncPoint();
    }

    private void syncPoint() {
        if (pickerOpen()) picker.setColor(points.get(active).color(), 0);
        updateSelection();
    }

    private void closePicker() {
        if (pickerOpen()) {
            picker.hideKeyboard();
            body.requestFocus();
            picker.setVisibility(View.GONE);
            setCanDismissWithSwipe(true);
        }
    }

    private void selectPreset(int seed) {
        closePicker();
        draft = points = points.color(active, seed);
        updateSelection();
    }

    private void openPicker() {
        if (picker == null) {
            picker = ColorPicker.singleColorSpectrum(getContext(), colors.provider(resourcesProvider), (color, index, applyNow) -> {
                if (points.get(active).color() != color) {
                    draft = points = points.color(active, color);
                    updateSelection();
                }
            });
            picker.setBackground(Theme.createRoundRectDrawable(dp(20), colors.surfaceHigh));
            picker.setClipToOutline(true);
            body.addView(picker, body.indexOfChild(footer), LayoutHelper.createLinear(MATCH_PARENT, 282, 0, 0, 0, 8));
        }
        picker.setColor(points.get(active).color(), 0);
        picker.setVisibility(View.VISIBLE);
        setCanDismissWithSwipe(false);
        updateSelection();
    }

    private void updatePreview() {
        preview.set(points, draft.size() == 1 ? draft : points, active);
        if (export != null) {
            export.setEnabled(draft.size() >= 2);
            export.setAlpha(export.isEnabled() ? 1f : .38f);
        }
    }

    private void updateSelection() {
        updatePreview();
        for (int i = 0; i < pointButtons.length; i++) {
            TextView button = pointButtons[i];
            button.setVisibility(i < points.size() ? View.VISIBLE : View.GONE);
            if (i >= points.size()) continue;
            boolean selected = i == active;
            if (button.isSelected() != selected) {
                button.setSelected(selected);
                button.setTextColor(selected ? colors.onPrimary : colors.onSecondaryContainer);
                button.setBackground(new InsetDrawable(Theme.createRadSelectorDrawable(selected ? colors.primary : colors.secondaryContainer,
                        colors.ripple(), selected ? 24 : 16, selected ? 24 : 16), dp(2), dp(4), dp(2), dp(4)));
            }
            button.setContentDescription(LocaleController.formatString(R.string.OEGradientPoint, i + 1) + String.format(Locale.ROOT, ", #%06X", points.get(i).color() & 0xffffff));
        }
        addPoint.setEnabled(points.size() < GradientStops.MAX);
        addPoint.setAlpha(addPoint.isEnabled() ? 1f : .38f);
        removePoint.setEnabled(points.size() > 2);
        removePoint.setAlpha(removePoint.isEnabled() ? 1f : .38f);
        int pending = points.get(active).color();
        boolean custom = true;
        boolean picking = pickerOpen();
        for (int i = 1; i < choices.length; i++) {
            boolean matches = pending == PRESETS[i - 1];
            custom &= !matches;
            boolean selected = matches && !picking;
            if (choices[i].isSelected() != selected) {
                choices[i].setSelected(selected);
                choices[i].setImageResource(selected ? R.drawable.baseline_check_24 : 0);
            }
        }
        if (choices[0].isSelected() != (custom || picking)) {
            choices[0].setSelected(custom || picking);
            pickerDisc.setStroke(choices[0].isSelected() ? dp(2) : 0, colors.primary);
        }
    }

    private static TextView text(Context context, String label, int sp, int color) {
        TextView view = new TextView(context);
        view.setText(label);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setGravity(Gravity.CENTER);
        view.setTypeface(AndroidUtilities.bold());
        view.setTextColor(color);
        return view;
    }
}
