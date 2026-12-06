package app.exteraless.update;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.formatString;
import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.Components.LayoutHelper.MATCH_PARENT;
import static org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT;

import android.animation.Animator;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.BidiFormatter;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.pm.PackageInfoCompat;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.widget.NestedScrollView;
import androidx.graphics.shapes.Shapes_androidKt;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.shape.MaterialShapes;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;

import java.text.NumberFormat;
import java.util.ArrayList;

import app.exteraless.player.PlayerColors;

/** The OTA states share one window so the sheet never closes between steps. */
final class GithubUpdateSheet extends BottomSheet {
    private final PlayerColors colors;
    private final FrameLayout gripArea;
    private final NestedScrollView scroll;
    private final ImageView emblem;
    private final View emblemShape;
    private final TextView headline;
    private final TextView description;
    private final VersionComparison versions;
    private final LinearLayout notesGroup;
    private final LinearLayout notesList;
    private final TextView releaseInfo;
    private final LinearProgressIndicator progress;
    private final TextView progressLabel;
    private final MaterialButton primaryButton;
    private final MaterialButton secondaryButton;
    private final NumberFormat percentFormat = NumberFormat.getPercentInstance(LocaleController.getInstance().getCurrentLocale());
    private GithubRelease shownRelease;
    private boolean dragFromTop;

    GithubUpdateSheet(Context context) {
        super(context, true);
        colors = PlayerColors.fromSeed(PlayerColors.noCoverSeed(null), PlayerColors.isDark(null));
        setBackgroundColor(colors.surfaceContainer);
        shadowDrawable = rounded(colors.surfaceContainer, 32, 0);
        backgroundPaddingLeft = 0;
        backgroundPaddingTop = 1; // BottomSheet subtracts one pixel from its content inset.
        setApplyTopPadding(false);
        setApplyBottomPadding(false);
        setDimBehindAlpha(colors.dark ? 115 : 84);
        fixNavigationBar(colors.surfaceContainer);

        LinearLayout root = new LinearLayout(context) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                if (MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                    int height = MeasureSpec.getSize(heightSpec) - AndroidUtilities.statusBarHeight - dp(12);
                    heightSpec = MeasureSpec.makeMeasureSpec(Math.max(0, height), MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(LocaleController.isRTL ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        ViewCompat.setAccessibilityPaneTitle(root, getString(R.string.OEUpdates));
        setCustomView(root);

        gripArea = new FrameLayout(context);
        gripArea.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        View grip = new View(context);
        grip.setBackground(rounded(ColorUtils.blendARGB(colors.onSurfaceVariant, colors.outlineVariant, .55f), 2, 2));
        gripArea.addView(grip, LayoutHelper.createFrame(36, 4, Gravity.CENTER));
        root.addView(gripArea, LayoutHelper.createLinear(MATCH_PARENT, 28));

        scroll = new NestedScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 1f));
        LinearLayout body = column(context);
        body.setPadding(dp(20), dp(4), dp(20), dp(4));
        scroll.addView(body, LayoutHelper.createFrame(MATCH_PARENT, WRAP_CONTENT));

        LinearLayout hero = new LinearLayout(context);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setBaselineAligned(false);
        body.addView(hero, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        LinearLayout heroText = column(context);
        hero.addView(heroText, LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
        TextView wordmark = text(context, 11, colors.primary, true);
        wordmark.setLetterSpacing(.16f);
        wordmark.setText(getString(R.string.OEUpdateWordmark));
        heroText.addView(wordmark, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        headline = text(context, 28, colors.onSurface, true);
        ViewCompat.setAccessibilityHeading(headline, true);
        headline.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        heroText.addView(headline, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 4, 0, 0));
        FrameLayout badge = new FrameLayout(context);
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        badge.setPaddingRelative(dp(8), 0, 0, 0);
        emblemShape = new CookieShape(context, colors);
        badge.addView(emblemShape, LayoutHelper.createFrame(64, 64, Gravity.CENTER));
        emblem = new ImageView(context);
        emblem.setColorFilter(colors.onPrimaryContainer);
        badge.addView(emblem, LayoutHelper.createFrame(25, 25, Gravity.CENTER));
        hero.addView(badge, LayoutHelper.createLinear(72, 64));

        description = text(context, 15, colors.onSurfaceVariant, false);
        body.addView(description, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 8, 0, 0));

        versions = new VersionComparison(context);
        body.addView(versions, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 16, 0, 0));

        notesGroup = column(context);
        body.addView(notesGroup, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 18, 0, 0));
        TextView section = text(context, 17, colors.onSurface, true);
        section.setText(getString(R.string.OEUpdateWhatsNew));
        ViewCompat.setAccessibilityHeading(section, true);
        notesGroup.addView(section, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 2, 0, 2, 8));
        notesList = column(context);
        notesGroup.addView(notesList, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));

        releaseInfo = text(context, 12, colors.onSurfaceVariant, false);
        releaseInfo.setGravity(Gravity.CENTER);
        body.addView(releaseInfo, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 2, 12, 2, 0));

        Context materialContext = new ContextThemeWrapper(context, com.google.android.material.R.style.Theme_Material3_DayNight_NoActionBar);
        LinearLayout footer = column(context);
        footer.setPadding(dp(20), dp(12), dp(20), dp(16));
        root.addView(footer, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        progressLabel = text(context, 12, colors.onSurfaceVariant, true);
        progressLabel.setGravity(Gravity.END);
        footer.addView(progressLabel, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, 0, 0, 4));
        progress = new LinearProgressIndicator(materialContext);
        progress.setIndicatorColor(colors.primary);
        progress.setTrackColor(colors.surfaceHigh);
        progress.setTrackThickness(dp(4));
        progress.setTrackCornerRadius(dp(2));
        progress.setWaveAmplitude(dp(2));
        progress.setWavelength(dp(38));
        progress.setWaveSpeed(dp(14));
        progress.setIndicatorDirection(LinearProgressIndicator.INDICATOR_DIRECTION_START_TO_END);
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        footer.addView(progress, LayoutHelper.createLinear(MATCH_PARENT, 10, 0, 0, 0, 10));

        LinearLayout actions = new LinearLayout(context);
        actions.setBaselineAligned(false);
        footer.addView(actions, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT));
        secondaryButton = button(materialContext, colors.secondaryContainer, colors.onSecondaryContainer);
        primaryButton = button(materialContext, colors.primary, colors.onPrimary);
        LinearLayout.LayoutParams secondaryParams = LayoutHelper.createLinear(0, MATCH_PARENT, 1f);
        secondaryParams.setMarginEnd(dp(8));
        actions.addView(secondaryButton, secondaryParams);
        actions.addView(primaryButton, LayoutHelper.createLinear(0, MATCH_PARENT, 1.25f));
    }

    void showChecking() {
        showStatus(R.drawable.baseline_search_24, R.string.OEUpdates, getString(R.string.OEUpdateChecking));
        setProgressVisible(true, true);
        setActions(R.string.Cancel, 0, null, 0);
    }

    void showOffer(GithubRelease release, Runnable download) {
        setHeader(R.drawable.baseline_system_update_24, R.string.OEUpdateNewVersion, null);
        setRelease(release, true, true);
        setProgressVisible(false, false);
        setActions(R.string.OEUpdateDownload, R.drawable.baseline_file_download_24, download, R.string.OEUpdateLater);
    }

    void showDownloading(GithubRelease release) {
        setHeader(R.drawable.baseline_file_download_24, R.string.OEUpdateDownloading, null);
        setRelease(release, true, true);
        setProgressVisible(true, false);
        setDownloadProgress(0);
        setActions(R.string.Cancel, 0, null, 0);
    }

    void setDownloadProgress(int percent) {
        progress.setProgressCompat(percent, percent != 0);
        progressLabel.setText(percent == 100 ? getString(R.string.OEUpdateVerifying) : percentFormat.format(percent / 100.0));
    }

    void showReady(GithubRelease release, Runnable install) {
        setHeader(R.drawable.outline_shield_check, R.string.OEUpdateReady, getString(R.string.OEUpdateSystemInstaller));
        setRelease(release, true, false);
        setProgressVisible(false, false);
        setActions(R.string.OEUpdateInstallApk, R.drawable.baseline_system_update_24, install, R.string.OEUpdateLater);
    }

    void showUpToDate() {
        showStatus(R.drawable.baseline_check_24, R.string.OEUpdateUpToDate, getString(R.string.OEUpdateNoNewer));
        setRelease(null, true, false);
    }

    void showStatus(int icon, int title, CharSequence message) {
        showStatus(icon, title, message, null, R.string.Close, 0, null);
    }

    void showStatus(int icon, int title, CharSequence message, GithubRelease release, int action, int actionIcon, Runnable onAction) {
        setHeader(icon, title, message);
        setRelease(release, release != null, false);
        setProgressVisible(false, false);
        setActions(action, actionIcon, onAction, onAction == null ? 0 : R.string.Cancel);
    }

    private void setHeader(int icon, int title, CharSequence message) {
        emblem.setImageResource(icon);
        headline.setText(getString(title));
        description.setText(message);
        description.setVisibility(TextUtils.isEmpty(message) ? View.GONE : View.VISIBLE);
        scroll.scrollTo(0, 0);
    }

    private void setRelease(GithubRelease release, boolean showVersions, boolean showNotes) {
        versions.setVisibility(showVersions ? View.VISIBLE : View.GONE);
        notesGroup.setVisibility(showNotes ? View.VISIBLE : View.GONE);
        releaseInfo.setVisibility(release == null ? View.GONE : View.VISIBLE);
        if (shownRelease == release) {
            return;
        }
        shownRelease = release;
        versions.setTarget(release);
        notesList.removeAllViews();
        if (release == null) {
            return;
        }
        if (release.notes.isEmpty()) {
            addNote(getString(R.string.OEUpdateNoReleaseNotes), false, true, true);
        } else {
            for (int i = 0; i < release.notes.size(); i++) {
                addNote(release.notes.get(i), true, i == 0, i == release.notes.size() - 1);
            }
        }
        String abi = release.abi == GithubRelease.Abi.ARM64 ? "ARM64" : "ARMv7";
        releaseInfo.setText(formatString(R.string.OEUpdateReleaseInfo, BidiFormatter.getInstance(LocaleController.isRTL).unicodeWrap(abi),
                AndroidUtilities.formatFileSize(release.size)));
    }

    private void addNote(String value, boolean bullet, boolean first, boolean last) {
        Context context = getContext();
        LinearLayout row = new LinearLayout(context);
        row.setBaselineAligned(false);
        row.setPadding(dp(14), dp(9), dp(14), dp(9));
        row.setBackground(rounded(colors.surfaceHigh, first ? 20 : 5, last ? 20 : 5));
        if (bullet) {
            View mark = new View(context);
            mark.setBackground(rounded(colors.primary, 2, 2));
            mark.setRotation(45);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams markParams = LayoutHelper.createLinear(6, 6, Gravity.TOP);
            markParams.topMargin = dp(7);
            markParams.setMarginEnd(dp(11));
            row.addView(mark, markParams);
        }
        TextView note = text(context, 14, bullet ? colors.onSurface : colors.onSurfaceVariant, false);
        note.setText(value);
        note.setLineSpacing(dp(2), 1f);
        row.addView(note, LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
        notesList.addView(row, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT, 0, first ? 0 : 3, 0, 0));
    }

    private void setProgressVisible(boolean visible, boolean indeterminate) {
        progress.setVisibility(View.GONE);
        progressLabel.setVisibility(visible && !indeterminate ? View.VISIBLE : View.GONE);
        if (visible) {
            progress.setIndeterminate(indeterminate);
            progress.setVisibility(View.VISIBLE);
        }
    }

    private void setActions(int primary, int icon, Runnable action, int secondary) {
        primaryButton.setText(getString(primary));
        if (icon == 0) primaryButton.setIcon(null);
        else primaryButton.setIconResource(icon);
        primaryButton.setOnClickListener(v -> {
            if (action == null) dismiss();
            else action.run();
        });
        secondaryButton.setVisibility(secondary == 0 ? View.GONE : View.VISIBLE);
        if (secondary != 0) {
            secondaryButton.setText(getString(secondary));
            secondaryButton.setOnClickListener(v -> dismiss());
        }
    }

    @Override
    protected int getBottomSheetWidth(boolean isPortrait, int width, int height) {
        return Math.min(width, dp(520));
    }

    @Override
    protected boolean onContainerTouchEvent(MotionEvent event) {
        if (event != null && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            dragFromTop = event.getY() <= containerView.getY() + gripArea.getBottom() || !scroll.canScrollVertically(-1);
        }
        return false;
    }

    @Override
    protected boolean canDismissWithSwipe() {
        return dragFromTop;
    }

    @Override
    protected void appendOpenAnimator(boolean opening, ArrayList<Animator> animators) {
        if (opening) {
            ObjectAnimator unfold = ObjectAnimator.ofFloat(emblemShape, View.ROTATION, -24f, 0f);
            unfold.setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT);
            animators.add(unfold);
        }
    }

    private static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static TextView text(Context context, int sp, int color, boolean prominent) {
        TextView view = new TextView(context);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setGravity(Gravity.START);
        if (prominent) {
            view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        return view;
    }

    private static GradientDrawable rounded(int color, int top, int bottom) {
        GradientDrawable shape = new GradientDrawable();
        float t = dp(top), b = dp(bottom);
        shape.setCornerRadii(new float[]{t, t, t, t, b, b, b, b});
        shape.setColor(color);
        return shape;
    }

    private static MaterialButton button(Context context, int background, int foreground) {
        MaterialButton button = new MaterialButton(context);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setInsetLeft(0);
        button.setInsetRight(0);
        button.setCornerRadius(dp(28));
        button.setBackgroundTintList(ColorStateList.valueOf(background));
        button.setTextColor(foreground);
        button.setRippleColor(ColorStateList.valueOf(ColorUtils.setAlphaComponent(foreground, 0x24)));
        button.setIconTint(ColorStateList.valueOf(foreground));
        button.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
        button.setIconSize(dp(19));
        button.setIconPadding(dp(7));
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setMinHeight(dp(54));
        button.setMinimumHeight(dp(54));
        button.setPaddingRelative(dp(12), dp(10), dp(12), dp(10));
        return button;
    }

    private static final class CookieShape extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final PlayerColors colors;

        CookieShape(Context context, PlayerColors colors) {
            super(context);
            this.colors = colors;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            Path source = Shapes_androidKt.toPath(MaterialShapes.COOKIE_9);
            RectF bounds = new RectF();
            source.computeBounds(bounds, true);
            Matrix fit = new Matrix();
            float inset = dp(3);
            fit.setRectToRect(bounds, new RectF(inset, inset, w - inset, h - inset), Matrix.ScaleToFit.CENTER);
            source.transform(fit, path);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            paint.setColor(colors.primaryContainer);
            canvas.drawPath(path, paint);
            paint.setColor(colors.primary);
            float x = getWidth() - dp(6);
            canvas.drawCircle(x, dp(8), dp(3), paint);
        }
    }

    private final class VersionComparison extends LinearLayout {
        private final LinearLayout installed;
        private final LinearLayout target;
        private final ImageView arrow;
        private final TextView targetVersion;
        private final TextView targetBuild;
        private boolean stacked;

        VersionComparison(Context context) {
            super(context);
            setBaselineAligned(false);
            installed = versionCard(context, R.string.OEUpdateCurrentVersion, colors.surfaceHigh, colors.onSurfaceVariant);
            TextView currentVersion = versionName(context, colors.onSurface);
            TextView currentBuild = text(context, 12, colors.onSurfaceVariant, false);
            String version = BuildConfig.VERSION_NAME;
            long build = BuildConfig.VERSION_CODE;
            try {
                PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                if (!TextUtils.isEmpty(info.versionName)) {
                    version = info.versionName;
                }
                build = PackageInfoCompat.getLongVersionCode(info);
            } catch (PackageManager.NameNotFoundException ignored) {
                // Keep the compiled version for this package if Android cannot read its manifest.
            }
            currentVersion.setText(version);
            currentBuild.setText(formatString(R.string.OEUpdateBuildLabel, build));
            installed.addView(currentVersion);
            installed.addView(currentBuild);
            addView(installed);

            arrow = new ImageView(context);
            arrow.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            arrow.setColorFilter(colors.primary);
            arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(arrow);

            target = versionCard(context, R.string.OEUpdateTargetVersion, colors.primaryContainer, colors.onPrimaryContainer);
            targetVersion = versionName(context, colors.onPrimaryContainer);
            target.addView(targetVersion);
            targetBuild = text(context, 12, colors.onPrimaryContainer, false);
            target.addView(targetBuild);
            addView(target);
            setTarget(null);
            arrange(false);
        }

        void setTarget(GithubRelease release) {
            int visibility = release == null ? View.GONE : View.VISIBLE;
            arrow.setVisibility(visibility);
            target.setVisibility(visibility);
            if (release != null) {
                targetVersion.setText(release.version);
                targetBuild.setText(formatString(R.string.OEUpdateBuildLabel, release.versionCode));
            }
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            boolean small = MeasureSpec.getSize(widthSpec) < dp(286) || getResources().getConfiguration().fontScale > 1.35f;
            if (stacked != small) {
                arrange(small);
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        private void arrange(boolean vertical) {
            stacked = vertical;
            setOrientation(vertical ? VERTICAL : HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            // In the horizontal row, MATCH_PARENT heights would make the arrow set the row height.
            installed.setLayoutParams(vertical ? LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT) : LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
            target.setLayoutParams(vertical ? LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT) : LayoutHelper.createLinear(0, WRAP_CONTENT, 1f));
            arrow.setImageResource(vertical ? R.drawable.baseline_arrow_downward_24 : R.drawable.baseline_arrow_forward_24);
            arrow.setRotation(!vertical && LocaleController.isRTL ? 180 : 0);
            arrow.setLayoutParams(vertical ? LayoutHelper.createLinear(MATCH_PARENT, 30) : LayoutHelper.createLinear(32, 24));
        }

        private LinearLayout versionCard(Context context, int label, int background, int labelColor) {
            LinearLayout card = column(context);
            card.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            card.setPadding(dp(13), dp(12), dp(13), dp(12));
            card.setBackground(rounded(background, 22, 22));
            ViewCompat.setScreenReaderFocusable(card, true);
            TextView caption = text(context, 12, labelColor, true);
            caption.setText(getString(label));
            card.addView(caption);
            return card;
        }

        private TextView versionName(Context context, int color) {
            TextView name = text(context, 23, color, true);
            name.setPadding(0, dp(3), 0, dp(3));
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTextDirection(View.TEXT_DIRECTION_LTR);
            name.setFontFeatureSettings("tnum");
            return name;
        }
    }
}
