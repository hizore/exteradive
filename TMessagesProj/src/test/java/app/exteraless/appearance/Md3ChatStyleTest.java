package app.exteraless.appearance;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class Md3ChatStyleTest {
    @Test public void tonalRolesRetainTheSurfaceAlphaAtEveryOpacity() {
        for (int alpha = 0; alpha <= 255; alpha++) {
            int surface = alpha << 24 | 0x101010;
            int incoming = Md3ChatStyle.bubbleSurface(surface, 0xff1010ff, false);
            int outgoing = Md3ChatStyle.bubbleSurface(surface, 0x001010ff, true);
            assertEquals(alpha, incoming >>> 24);
            assertEquals(alpha, outgoing >>> 24);
            assertEquals(surface & 0xffffff00, outgoing & 0xffffff00);
            assertTrue((incoming & 255) > (surface & 255));
            assertTrue((outgoing & 255) > (incoming & 255));
        }
    }

    @Test public void toningAnOutgoingGradientRetainsItsStopsAndTheirOpacity() {
        int accent = 0xff4080ff;
        int from = Md3ChatStyle.outgoingGradientStop(0x70ff0000, accent);
        int to = Md3ChatStyle.outgoingGradientStop(0xc000ff00, accent);
        assertEquals(0, Md3ChatStyle.outgoingGradientStop(0, accent));
        assertEquals(0x70, from >>> 24);
        assertEquals(0xc0, to >>> 24);
        assertTrue((from & 0xff) > 0 && (to & 0xff) > 0);
        assertTrue((from & 0xff0000) > (to & 0xff0000));
        assertTrue((from & 0xff00) < (to & 0xff00));
    }

    @Test public void joinsFollowSenderAndInlineKeyboardAcrossRebinds() {
        float[] r = new float[8];
        Md3ChatStyle.bubbleCorners(r, true, true, true, false, 22, 4, 10);
        assertArrayEquals(new float[]{22,22, 4,4, 4,4, 22,22}, r, 0);
        Md3ChatStyle.bubbleCorners(r, false, true, false, false, 22, 4, 10);
        assertArrayEquals(new float[]{4,4, 22,22, 22,22, 10,10}, r, 0);
        Md3ChatStyle.bubbleCorners(r, true, false, false, true, 22, 4, 10);
        assertArrayEquals(new float[]{22,22, 22,22, 4,4, 4,4}, r, 0);
    }
}
