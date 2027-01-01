package app.exteraless.security;

import android.app.Activity;
import android.app.Application;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RadialProgressView;

import java.util.Locale;

/** Панель принадлежит окну Activity. Касания снаружи проходят обычным экранам клиента. */
final class VirusTotalFloatingPanel implements Application.ActivityLifecycleCallbacks {
    private final Activity activity;
    private final Runnable onClose;
    private final FrameLayout host;
    private final LinearLayout panel;
    private final TextView handle;
    private final LinearLayout body;
    private final TextView status;
    private final TextView name;
    private final TextView grip;
    private final LinearLayout timing;
    private final TextView elapsed;
    private final TextView action;
    private final TextView collapse;
    private final TextView cancel;
    private final RadialProgressView spinner;
    private final ViewTreeObserver.OnGlobalLayoutListener layoutListener = this::place;
    private boolean closed, collapsed, busy, positioned, dragging;
    private String stage;
    private long startedAt;
    private Runnable actionCallback;
    private AlertDialog details;
    private float downX, downY, startX, startY;
    private int lastPalette;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (closed || !busy) return;
            updateElapsed();
            applyColors();
            AndroidUtilities.runOnUIThread(this, 1000);
        }
    };

    VirusTotalFloatingPanel(Activity activity, String filename, Runnable onClose) {
        this.activity = activity;
        this.onClose = onClose;
        View content = activity.findViewById(android.R.id.content);
        host = content instanceof FrameLayout ? (FrameLayout) content
                : (FrameLayout) activity.getWindow().getDecorView();
        panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8), AndroidUtilities.dp(16), AndroidUtilities.dp(16));
        panel.setElevation(AndroidUtilities.dp(6));
        panel.setClickable(true);
        // В иерархию добавляется только карточка. Полноэкранного перехватывающего слоя нет.
        host.addView(panel, new FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));
        panel.setVisibility(View.INVISIBLE);

        grip = label(16, true);
        grip.setText("━");
        grip.setGravity(Gravity.CENTER);
        grip.setContentDescription(LocaleController.getString(R.string.DiveVirusTotalMove));
        grip.setOnTouchListener(this::drag);
        panel.addView(grip, LayoutHelper.createLinear(-1, 16));
        handle = label(20, true);
        handle.setGravity(Gravity.CENTER);
        handle.setContentDescription(LocaleController.getString(R.string.DiveVirusTotalMove));
        panel.addView(handle, LayoutHelper.createLinear(-1, 48));
        handle.setOnClickListener(v -> { if (collapsed) setCollapsed(false); });
        handle.setOnTouchListener(this::drag);

        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        panel.addView(body, LayoutHelper.createLinear(-1, -2));
        name = label(13, false);
        name.setGravity(Gravity.CENTER);
        name.setText(filename);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        body.addView(name, LayoutHelper.createLinear(-1, -2, 8, 4, 8, 12));
        status = label(15, false);
        status.setMaxLines(8);
        status.setGravity(Gravity.CENTER);
        body.addView(status, LayoutHelper.createLinear(-1, -2, 8, 0, 8, 0));
        timing = new LinearLayout(activity);
        timing.setGravity(Gravity.CENTER);
        timing.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12), 0);
        spinner = new RadialProgressView(activity);
        spinner.setSize(AndroidUtilities.dp(18));
        timing.addView(spinner, LayoutHelper.createLinear(28, 28));
        elapsed = label(12, false);
        timing.addView(elapsed, LayoutHelper.createLinear(-2, -2, 8, 0, 0, 0));
        body.addView(timing, LayoutHelper.createLinear(-1, 40, 0, 16, 0, 0));
        action = label(14, true);
        action.setGravity(Gravity.CENTER);
        action.setMinHeight(AndroidUtilities.dp(48));
        action.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(8), AndroidUtilities.dp(16), AndroidUtilities.dp(8));
        action.setVisibility(View.GONE);
        action.setOnClickListener(v -> { if (actionCallback != null) actionCallback.run(); });
        body.addView(action, LayoutHelper.createLinear(-1, -2, 0, 12, 0, 0));
        LinearLayout controls = new LinearLayout(activity);
        collapse = label(13, true);
        collapse.setGravity(Gravity.CENTER);
        collapse.setText(LocaleController.getString(R.string.DiveVirusTotalMinimize));
        collapse.setOnClickListener(v -> setCollapsed(true));
        controls.addView(collapse, LayoutHelper.createLinear(0, 48, 1f, 0, 0, 4, 0));
        cancel = label(13, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setText(LocaleController.getString(R.string.Cancel));
        cancel.setOnClickListener(v -> close());
        controls.addView(cancel, LayoutHelper.createLinear(0, 48, 1f, 4, 0, 0, 0));
        body.addView(controls, LayoutHelper.createLinear(-1, 48, 0, 12, 0, 0));
        applyColors();
        host.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);
        activity.getApplication().registerActivityLifecycleCallbacks(this);
        host.post(this::place);
    }

    private TextView label(int size, boolean bold) {
        TextView view = new TextView(activity);
        view.setTextSize(size);
        if (bold) view.setTypeface(AndroidUtilities.bold());
        view.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        return view;
    }

    void setStatus(String message, boolean running) {
        if (closed) return;
        stage = message;
        status.setText(message);
        handle.setText(collapsed ? "VT · " + message : "VirusTotal");
        handle.setSingleLine(true);
        handle.setEllipsize(TextUtils.TruncateAt.END);
        if (running && !busy) startedAt = SystemClock.elapsedRealtime();
        busy = running;
        spinner.setVisibility(busy ? View.VISIBLE : View.GONE);
        action.setVisibility(View.GONE);
        actionCallback = null;
        cancel.setText(LocaleController.getString(busy ? R.string.Cancel : R.string.Close));
        AndroidUtilities.cancelRunOnUIThread(ticker);
        updateElapsed();
        if (busy) ticker.run();
    }

    void stopProgress() {
        busy = false;
        spinner.setVisibility(View.GONE);
        AndroidUtilities.cancelRunOnUIThread(ticker);
        updateElapsed();
    }

    void offer(String message, String button, Runnable callback) {
        setStatus(message, false);
        actionCallback = callback;
        action.setText(button);
        action.setVisibility(View.VISIBLE);
    }

    void complete(String result) {
        offer(LocaleController.getString(R.string.DiveVirusTotalReady),
                LocaleController.getString(R.string.DiveVirusTotalShowResult), () -> showDetails(result));
    }

    void showDialog(AlertDialog dialog) {
        if (closed || activity.isFinishing() || activity.isDestroyed()) return;
        if (details != null) details.dismiss();
        details = dialog;
        dialog.show();
    }

    private void showDetails(String result) {
        TextView view = label(14, false);
        view.setText(result);
        view.setTextIsSelectable(true);
        view.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        view.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(8), AndroidUtilities.dp(24), AndroidUtilities.dp(16));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(view);
        showDialog(new AlertDialog.Builder(activity).setTitle("VirusTotal").setView(scroll)
                .setPositiveButton(LocaleController.getString(R.string.OK), null).create());
    }

    private void updateElapsed() {
        long seconds = Math.max(0, SystemClock.elapsedRealtime() - startedAt) / 1000;
        elapsed.setText(LocaleController.formatString(R.string.DiveVirusTotalElapsed,
                String.format(Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)));
    }

    private void applyColors() {
        int background = Theme.getColor(Theme.key_dialogBackground);
        int foreground = Theme.getColor(Theme.key_dialogTextBlack);
        int primary = Theme.getColor(Theme.key_dialogButton);
        int secondary = Theme.getColor(Theme.key_dialogTextGray);
        int palette = java.util.Arrays.hashCode(new int[]{background, foreground, primary, secondary});
        if (palette == lastPalette) return;
        lastPalette = palette;
        int surface = blend(background, primary, 0.05f);
        int container = blend(surface, primary, 0.12f);
        int pressed = blend(surface, primary, 0.22f);
        panel.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(28), surface));
        handle.setTextColor(foreground);
        name.setTextColor(secondary);
        status.setTextColor(foreground);
        elapsed.setTextColor(primary);
        grip.setTextColor(blend(surface, foreground, 0.38f));
        timing.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(20), container));
        action.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(24), primary,
                blend(primary, foreground, 0.16f)));
        action.setTextColor(onPrimary(primary));
        for (TextView button : new TextView[]{collapse, cancel}) {
            button.setTextColor(foreground);
            button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(AndroidUtilities.dp(24), container, pressed));
            centerControl(button);
        }
        spinner.setProgressColor(primary);
    }

    private void centerControl(TextView button) {
        button.setGravity(Gravity.CENTER);
        button.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        button.setIncludeFontPadding(false);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        // Фон может сбросить padding, поэтому задаём его после setBackground.
        button.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12), 0);
    }

    static int blend(int from, int to, float amount) {
        int r = Math.round(((from >> 16) & 255) * (1 - amount) + ((to >> 16) & 255) * amount);
        int g = Math.round(((from >> 8) & 255) * (1 - amount) + ((to >> 8) & 255) * amount);
        int b = Math.round((from & 255) * (1 - amount) + (to & 255) * amount);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    static int onPrimary(int color) {
        double luminance = 0;
        double[] weights = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double channel = ((color >> (16 - i * 8)) & 255) / 255.0;
            luminance += weights[i] * (channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4));
        }
        return luminance > 0.179 ? 0xff000000 : 0xffffffff;
    }

    private void setCollapsed(boolean value) {
        collapsed = value;
        body.setVisibility(value ? View.GONE : View.VISIBLE);
        handle.setText(value ? "VT · " + stage : "VirusTotal");
        place();
    }

    // Размеры и координаты ограничены видимой областью, включая открытую клавиатуру.
    static float clamp(float value, int available, int size, int inset) {
        float min = Math.min(inset, Math.max(0, available - size));
        return Math.max(min, Math.min(value, Math.max(min, available - size - inset)));
    }

    private void place() {
        if (closed || host.getWidth() <= 0 || host.getHeight() <= 0) return;
        Rect visible = new Rect();
        host.getWindowVisibleDisplayFrame(visible);
        int[] origin = new int[2];
        host.getLocationOnScreen(origin);
        int height = Math.max(0, Math.min(host.getHeight(), visible.bottom - origin[1]));
        int top = Math.max(AndroidUtilities.dp(8), visible.top - origin[1] + AndroidUtilities.dp(8));
        int width = Math.max(1, Math.min(AndroidUtilities.dp(collapsed ? 200 : 336), host.getWidth() - AndroidUtilities.dp(16)));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) panel.getLayoutParams();
        if (params.width != width) { params.width = width; panel.setLayoutParams(params); }
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.max(0, height - top - AndroidUtilities.dp(8)), View.MeasureSpec.AT_MOST));
        if (!positioned) {
            panel.setX(host.getWidth() - width - AndroidUtilities.dp(8));
            panel.setY(Math.max(top, AndroidUtilities.dp(96)));
            positioned = true;
        }
        panel.setX(clamp(panel.getX(), host.getWidth(), width, AndroidUtilities.dp(8)));
        panel.setY(top + clamp(panel.getY() - top, Math.max(0, height - top), panel.getMeasuredHeight(), 0));
        panel.setVisibility(View.VISIBLE);
    }

    private boolean drag(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX(); downY = event.getRawY();
                startX = panel.getX(); startY = panel.getY(); dragging = false;
                panel.bringToFront();
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
                if (Math.abs(dx) + Math.abs(dy) > ViewConfiguration.get(activity).getScaledTouchSlop()) dragging = true;
                if (dragging) { panel.setX(startX + dx); panel.setY(startY + dy); place(); }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) view.performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
        }
        return false;
    }

    void close() {
        if (closed) return;
        closed = true;
        AndroidUtilities.cancelRunOnUIThread(ticker);
        host.getViewTreeObserver().removeOnGlobalLayoutListener(layoutListener);
        activity.getApplication().unregisterActivityLifecycleCallbacks(this);
        if (details != null) { details.dismiss(); details = null; }
        host.removeView(panel);
        onClose.run();
    }

    @Override public void onActivityDestroyed(Activity value) { if (value == activity) close(); }
    @Override public void onActivityCreated(Activity value, Bundle state) { }
    @Override public void onActivityStarted(Activity value) { }
    @Override public void onActivityResumed(Activity value) { if (value == activity) applyColors(); }
    @Override public void onActivityPaused(Activity value) { }
    @Override public void onActivityStopped(Activity value) { }
    @Override public void onActivitySaveInstanceState(Activity value, Bundle state) { }
}
