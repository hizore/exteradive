package app.exteraless.appearance;

import com.google.android.material.color.utilities.ColorUtils;
import com.google.android.material.color.utilities.Contrast;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class BackdropTintTest {
    @Test public void everyStopIsReadableIncludingBlackWhiteAndSaturatedSeeds() {
        int[][] themes = {{0xfffafafa, 0xff222222}, {0xff171717, 0xffeeeeee}, {0xff777777, 0xff757575}};
        for (int[] theme : themes) {
            for (int seed : new int[]{0xff000000, 0xffffffff, 0xffffed00, 0xffef0080, 0xff1400ff, 0xff62cabe}) {
                for (int stop : BackdropTint.tones(seed, theme[0], theme[1])) {
                    assertEquals(255, stop >>> 24);
                    assertTrue(Contrast.ratioOfTones(ColorUtils.lstarFromArgb(theme[1]), ColorUtils.lstarFromArgb(stop)) >= 4.5);
                }
            }
        }
    }

    @Test public void keepsExactReadableSeedAndDoesNotFlattenNeutralChoices() {
        for (int[] c : new int[][]{{0xffffffff, 0xff000000, 0xff85e8dc}, {0xff000000, 0xffffffff, 0xff381045},
                {0xffffffff, 0xff000000, 0xffffffff}, {0xff000000, 0xffffffff, 0xff000000}}) {
            int[] stops = BackdropTint.tones(c[2], c[0], c[1]);
            assertEquals(c[2], stops[0]);
            assertNotEquals(stops[0], stops[2]);
        }
    }
}
