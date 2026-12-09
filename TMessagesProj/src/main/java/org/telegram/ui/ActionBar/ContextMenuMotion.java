package org.telegram.ui.ActionBar;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.os.Build;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

import org.telegram.messenger.SharedConfig;

/** Separate spatial and opacity curves: only the geometry is allowed to overshoot. */
public final class ContextMenuMotion {
    public static final int OPEN_DURATION = 320;
    public static final int CLOSE_DURATION = 180;
    public static final float OPEN_SCALE = .86f;
    public static final TimeInterpolator OPEN = spring(.65, 12);
    public static final TimeInterpolator CLOSE = spring(1, 7);
    static final TimeInterpolator CHAT = spring(.86, 8);
    public static final TimeInterpolator OPACITY_IN = new DecelerateInterpolator(1.5f);

    private ContextMenuMotion() {}

    public static boolean enabled() {
        return SharedConfig.animationsEnabled() && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
    }

    private static TimeInterpolator spring(double damping, double speed) {
        final double damped = Math.sqrt(1 - damping * damping);
        final double end = step(speed, damping, damped);
        return t -> {
            if (t <= 0f) return 0f;
            if (t >= 1f) return 1f;
            return (float) (step(t * speed, damping, damped) / end);
        };
    }

    private static double step(double t, double damping, double damped) {
        if (damping == 1) return 1 - (1 + t) * Math.exp(-t);
        return 1 - Math.exp(-damping * t) * (Math.cos(damped * t) + damping / damped * Math.sin(damped * t));
    }

    @FunctionalInterface
    public interface ProgressUpdate {
        void update(float opacity, float geometry);
    }

    /** For custom menus that draw their own scrim and transforms instead of animating a single view. */
    public static ValueAnimator createProgress(boolean open, float opacity, float geometry, ProgressUpdate update) {
        float target = open ? 1f : 0f;
        TimeInterpolator spatialCurve = open ? OPEN : CLOSE;
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setInterpolator(new LinearInterpolator());
        animator.setDuration(enabled() ? (open ? OPEN_DURATION : CLOSE_DURATION) : 0);
        animator.addUpdateListener(a -> {
            float t = a.getAnimatedFraction();
            float spatial = spatialCurve.getInterpolation(t);
            update.update(opacity + (target - opacity) * (open ? OPACITY_IN.getInterpolation(t) : spatial),
                    geometry + (target - geometry) * spatial);
        });
        return animator;
    }

    public static AnimatorSet create(View view, boolean open, long duration, float scaleX, float scaleY, float alpha) {
        ObjectAnimator x = ObjectAnimator.ofFloat(view, View.SCALE_X, scaleX);
        ObjectAnimator y = ObjectAnimator.ofFloat(view, View.SCALE_Y, scaleY);
        ObjectAnimator opacity = ObjectAnimator.ofFloat(view, View.ALPHA, alpha);
        x.setInterpolator(open ? OPEN : CLOSE);
        y.setInterpolator(open ? OPEN : CLOSE);
        opacity.setInterpolator(open ? OPACITY_IN : CLOSE);
        AnimatorSet set = new AnimatorSet();
        set.playTogether(x, y, opacity);
        set.setDuration(enabled() ? duration : 0);
        return set;
    }
}
