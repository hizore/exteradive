package app.exteraless.appearance;

import com.google.android.material.color.utilities.ColorUtils;

/** Two points define a directed linear gradient. Three or four define a smooth color field. */
final class GradientField {
    private static final int[] SRGB = new int[4097];
    static {
        for (int i = 0; i < SRGB.length; i++) SRGB[i] = ColorUtils.delinearized(i * 100.0 / (SRGB.length - 1));
    }
    private final int count;
    final int[] colors;
    private final float[] x, y, r, g, b;
    private final float axisX, axisY;

    GradientField(GradientStops points, int base, int foreground) {
        this(points, base, foreground, false);
    }

    GradientField(GradientStops points, int base, int foreground, boolean exact) {
        count = points.size();
        colors = new int[count];
        x = new float[count]; y = new float[count]; r = new float[count]; g = new float[count]; b = new float[count];
        BackdropTint.Range range = exact ? null : BackdropTint.range(base, foreground);
        for (int i = 0; i < count; i++) {
            GradientStops.Point p = points.get(i);
            int c = colors[i] = exact ? p.color() : range.readable(p.color());
            x[i] = p.x() / (float) GradientStops.SCALE; y[i] = p.y() / (float) GradientStops.SCALE;
            r[i] = linear(c >>> 16); g[i] = linear(c >>> 8); b[i] = linear(c);
        }
        float dx = x[1] - x[0], dy = y[1] - y[0], length2 = dx * dx + dy * dy;
        axisX = dx / length2; axisY = dy / length2;
    }

    private static float linear(int channel) { return (float) (ColorUtils.linearized(channel & 255) * (SRGB.length - 1) / 100); }
    private static int rgb(float r, float g, float b) {
        return 0xff000000 | SRGB[Math.round(r)] << 16 | SRGB[Math.round(g)] << 8 | SRGB[Math.round(b)];
    }

    int sample(float u, float v) {
        // Linear-light mixing keeps luminance between that of the contrast-corrected control colors.
        if (count == 2) {
            float t = (u - x[0]) * axisX + (v - y[0]) * axisY;
            if (t <= 0) return colors[0];
            if (t >= 1) return colors[1];
            return rgb(r[0] + (r[1] - r[0]) * t, g[0] + (g[1] - g[0]) * t, b[0] + (b[1] - b[0]) * t);
        }
        float sum = 0, red = 0, green = 0, blue = 0;
        for (int i = 0; i < count; i++) {
            float dx = u - x[i], dy = v - y[i], distance2 = dx * dx + dy * dy;
            if (distance2 < 1e-10f) return colors[i];
            float weight = 1f / distance2;
            sum += weight; red += weight * r[i]; green += weight * g[i]; blue += weight * b[i];
        }
        return rgb(red / sum, green / sum, blue / sum);
    }
}
