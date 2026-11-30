package app.exteraless.appearance;

import com.google.android.material.color.utilities.ColorUtils;
import com.google.android.material.color.utilities.Contrast;
import org.junit.Test;
import static org.junit.Assert.*;

public class GradientFieldTest {
    private static final int DARK = 0xff000000, LIGHT = 0xffffffff;

    @Test public void restoredFourPointsKeepTheirOwnColorAndPosition() {
        GradientStops old = GradientStops.decode(null, 0xff9068db);
        GradientStops pair = old.editable(0, DARK, LIGHT, false);
        GradientStops four = pair.color(1, 0xff125655).move(0, 750, 200).move(1, 120, 580)
                .add(0xff112233).add(0xffcab87f).move(2, 300, 900).move(3, 600, 400);
        assertEquals(1, old.size());
        assertEquals(new GradientStops.Point(0xff9068db, 750, 200), four.get(0));
        assertEquals(new GradientStops.Point(0xff125655, 120, 580), four.get(1));
        assertEquals(four, GradientStops.decode(four.encode(), 0));
        assertSame(four, four.add(LIGHT));
        assertSame(pair, pair.remove(0));
        assertEquals(four.get(3), four.remove(2).get(2));
        assertSame(four, four.move(0, 120, 580));
        assertEquals(new GradientStops.Point(four.seed(), 1000, 0), four.move(0, 1234, -100).get(0));
        assertEquals(old, GradientStops.decode("ffffff:20:30;bad:30:40", old.seed()));
        assertSame(GradientStops.AUTO, GradientStops.decode("ff0000:1:2;ffffff:1:2", 0));
    }

    @Test public void movingEitherEndpointChangesTheDirectionAndClampsBeyondBothEnds() {
        GradientStops horizontal = GradientStops.decode("153441:150:500;5e1538:850:500", 0);
        GradientField a = new GradientField(horizontal, DARK, LIGHT);
        assertEquals(horizontal.seed(), a.sample(0, .2f));
        assertEquals(horizontal.get(1).color(), a.sample(1, .8f));
        assertEquals(a.sample(.5f, 0), a.sample(.5f, 1));
        GradientField b = new GradientField(horizontal.move(0, 500, 850).move(1, 500, 150), DARK, LIGHT);
        assertEquals(horizontal.seed(), b.sample(.9f, 1));
        assertEquals(horizontal.get(1).color(), b.sample(.1f, 0));
    }

    @Test public void threeAndFourPointFieldsPassThroughEveryPointAndKeepContrastBetweenThem() {
        GradientStops four = GradientStops.decode("ec0340:100:100;04f145:950:200;0314fe:950:950;ffffff:50:850", 0);
        for (GradientStops points : new GradientStops[]{four.remove(3), four}) {
            for (int[] theme : new int[][]{{LIGHT, 0xff222222}, {DARK, 0xffeeeeee}, {0xff777777, 0xff757575}}) {
                GradientField rendered = new GradientField(points, theme[0], theme[1]);
                for (int i = 0; i < points.size(); i++) {
                    GradientStops.Point p = points.get(i);
                    assertEquals(rendered.colors[i], rendered.sample(p.x() / 1000f, p.y() / 1000f));
                }
                for (int y = 0; y <= 20; y++) for (int x = 0; x <= 20; x++) {
                    int c = rendered.sample(x / 20f, y / 20f);
                    assertTrue(Contrast.ratioOfTones(ColorUtils.lstarFromArgb(theme[1]), ColorUtils.lstarFromArgb(c)) >= 4.5);
                }
            }
        }
    }
}
