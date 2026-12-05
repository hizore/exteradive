package app.exteraless.appearance;

import java.util.function.IntBinaryOperator;

/** Samples the visible area of an avatar once when its still image is loaded. */
public final class ProfileAvatarPalette {
    private static final int GRID = 8;

    private ProfileAvatarPalette() {}

    public static GradientStops sample(int width, int height, IntBinaryOperator pixelAt, boolean rtl) {
        final int side = Math.min(width, height);
        if (side <= 0) return GradientStops.AUTO;
        final int left = (width - side) / 2, top = (height - side) / 2;
        final int[] upper = new int[4], lower = new int[4];
        for (int y = 0; y < GRID; y++) {
            final int dy = 2 * y + 1 - GRID;
            final int[] band = y < GRID / 2 ? upper : lower;
            for (int x = 0; x < GRID; x++) {
                final int dx = 2 * x + 1 - GRID;
                if (dx * dx + dy * dy > GRID * GRID) continue;
                final int pixel = pixelAt.applyAsInt(left + (2 * x + 1) * side / (2 * GRID), top + (2 * y + 1) * side / (2 * GRID));
                if ((pixel >>> 24) < 128) continue;
                band[0] += (pixel >>> 16) & 255;
                band[1] += (pixel >>> 8) & 255;
                band[2] += pixel & 255;
                band[3]++;
            }
        }
        return GradientStops.fromAvatarColors(average(upper), average(lower), rtl);
    }

    private static int average(int[] band) {
        final int count = band[3];
        return count == 0 ? 0 : 0xff000000 | (band[0] / count) << 16 | (band[1] / count) << 8 | band[2] / count;
    }
}
