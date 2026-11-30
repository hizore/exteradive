package app.exteraless.appearance;

import com.google.android.material.color.utilities.ColorUtils;
import com.google.android.material.color.utilities.Contrast;
import com.google.android.material.color.utilities.Hct;

/** Keep the chosen hue and as much of its tone as the foreground contrast allows. */
final class BackdropTint {
    private BackdropTint() {}

    record Range(double low, double high) {
        double clamp(double tone) { return Math.max(low, Math.min(high, tone)); }

        int readable(int argb) {
            Hct color = Hct.fromInt(argb);
            double tone = clamp(color.getTone());
            return tone == color.getTone() ? argb : at(color, tone, 1);
        }
    }

    static Range range(int base, int foreground) {
        double ink = ColorUtils.lstarFromArgb(foreground);
        double paper = ColorUtils.lstarFromArgb(base);
        // Leave a little headroom for conversion back to 8-bit sRGB.
        double light = Contrast.lighter(ink, 4.6), dark = Contrast.darker(ink, 4.6);
        boolean useLight = light >= 0 && (dark < 0 || paper >= ink);
        if (light < 0 && dark < 0) {
            useLight = Contrast.ratioOfTones(ink, 100) > Contrast.ratioOfTones(ink, 0);
        }
        double low = useLight ? (light < 0 ? 100 : light) : 0;
        double high = useLight ? 100 : Math.max(0, dark);
        return new Range(low, high);
    }

    // A saved single-color choice from an older build keeps its original wash.
    static int[] tones(int seed, int base, int foreground) {
        Hct color = Hct.fromInt(seed);
        Range range = range(base, foreground);
        double start = range.clamp(color.getTone());
        double end = range.clamp(ColorUtils.lstarFromArgb(base));
        // White-on-white and black-on-black seeds still need a visible gradient.
        if (Math.abs(start - end) < 16) {
            end = range.clamp(start + (range.high - start > start - range.low ? 20 : -20));
        }
        return new int[] {
                start == color.getTone() ? seed : at(color, start, 1),
                at(color, start + (end - start) * .4, .85),
                at(color, end, .40),
                at(color, start + (end - start) * .65, .72)
        };
    }

    private static int at(Hct seed, double tone, double chromaScale) {
        return Hct.from(seed.getHue(), seed.getChroma() * chromaScale, tone).toInt();
    }
}
