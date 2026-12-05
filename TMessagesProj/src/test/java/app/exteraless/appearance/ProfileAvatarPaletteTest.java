package app.exteraless.appearance;

import com.google.android.material.color.utilities.ColorUtils;
import com.google.android.material.color.utilities.Contrast;
import org.junit.Test;
import static org.junit.Assert.*;

public class ProfileAvatarPaletteTest {
    private static final int UPPER = 0xffc35b36, LOWER = 0xff284eae;

    @Test public void usesBothPhotoColorsAndMirrorsTheGradientInRtl() {
        for (boolean rtl : new boolean[] {false, true}) {
            GradientStops stops = ProfileAvatarPalette.sample(24, 24, (x, y) -> y < 12 ? UPPER : LOWER, rtl);
            assertEquals(2, stops.size());
            assertEquals(new GradientStops.Point(UPPER, rtl ? 1000 : 0, 0), stops.get(0));
            assertEquals(new GradientStops.Point(LOWER, rtl ? 0 : 1000, 1000), stops.get(1));
        }
    }

    @Test public void ignoresTheCroppedEdgesAndTransparentPixels() {
        GradientStops stops = ProfileAvatarPalette.sample(48, 24, (x, y) -> {
            if (x < 12 || x >= 36) return 0xff00ff00;
            return y < 12 ? UPPER : 0x00ff0000;
        }, false);
        assertEquals(1, stops.size());
        assertEquals(UPPER, stops.seed());
        assertSame(GradientStops.AUTO, ProfileAvatarPalette.sample(24, 24, (x, y) -> 0x00ff0000, false));
    }

    @Test public void aUniformAvatarUsesOneSeedForATonalGradient() {
        GradientStops stops = ProfileAvatarPalette.sample(1, 1, (x, y) -> LOWER, false);
        assertEquals(GradientStops.legacy(LOWER), stops);
        int[] tones = BackdropTint.tones(stops.seed(), 0xffeeeeee, 0xff111111);
        assertNotEquals(tones[0], tones[3]);
    }

    @Test public void avatarColorsKeepTextReadableInLightAndDarkThemes() {
        GradientStops stops = ProfileAvatarPalette.sample(24, 24, (x, y) -> y < 12 ? UPPER : LOWER, false);
        for (int[] theme : new int[][] {{0xffffffff, 0xff222222}, {0xff111111, 0xffeeeeee}}) {
            GradientField field = new GradientField(stops, theme[0], theme[1]);
            double ink = ColorUtils.lstarFromArgb(theme[1]);
            assertNotEquals(field.colors[0], field.colors[1]);
            for (int i = 0; i <= 10; i++) {
                assertTrue(Contrast.ratioOfTones(ink, ColorUtils.lstarFromArgb(field.sample(i / 10f, i / 10f))) >= 4.5);
            }
        }
    }
}
