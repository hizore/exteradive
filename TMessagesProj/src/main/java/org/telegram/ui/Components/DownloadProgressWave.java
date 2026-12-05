package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** Draws a growing slice of a ring with a fixed wavelength. */
final class DownloadProgressWave {
    private static final int SAMPLES_PER_WAVE = 12;
    private static final double TAU = 2 * Math.PI;

    private DownloadProgressWave() {}

    static float smoothStep(float value) {
        final float t = Math.max(0f, Math.min(1f, value));
        return t * t * (3f - 2f * t);
    }

    static void draw(Canvas canvas, Path path, RectF oval, float startAngle, float sweepAngle,
                     Paint paint, float phase, int wavesPerCircle, float amplitudeInStrokeWidths, float radiusLimit) {
        final float sweep = Math.max(-360f, Math.min(360f, sweepAngle));
        final float stroke = paint.getStrokeWidth();
        final float radius = (Math.min(oval.width(), oval.height()) - stroke) * .5f;
        final float maxAmplitude = Math.min(stroke * amplitudeInStrokeWidths, radius * radiusLimit);
        if (maxAmplitude <= .05f || Math.abs(sweep) <= .1f) {
            canvas.drawArc(oval, startAngle, sweep, false, paint);
            return;
        }

        // Density is measured around the full circle, not squeezed into the visible arc.
        final float cycles = Math.abs(sweep) * wavesPerCircle / 360f;
        // On the first short arc the wave should grow in gently, not look like a spike.
        final float amplitude = maxAmplitude * smoothStep(cycles);
        final int steps = Math.max(2, (int) Math.ceil(Math.max(cycles * SAMPLES_PER_WAVE, Math.abs(sweep) / 6f)));
        final float cx = oval.centerX(), cy = oval.centerY();
        path.rewind();
        for (int i = 0; i <= steps; i++) {
            final float t = i / (float) steps;
            final double angle = Math.toRadians(startAngle + sweep * t);
            final float r = radius + amplitude * (float) Math.sin(TAU * (phase + cycles * t));
            final float x = cx + (float) (r * Math.cos(angle));
            final float y = cy + (float) (r * Math.sin(angle));
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        canvas.drawPath(path, paint);
    }
}
