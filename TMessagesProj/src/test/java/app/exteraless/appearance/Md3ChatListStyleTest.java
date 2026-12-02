package app.exteraless.appearance;

import app.exteraless.appearance.Md3ChatListStyle.Group;
import app.exteraless.appearance.Md3ChatListStyle.Shape;

import org.junit.Test;

import static app.exteraless.appearance.Md3ChatListStyle.Group.*;
import static app.exteraless.appearance.Md3ChatListStyle.Shape.FIRST;
import static app.exteraless.appearance.Md3ChatListStyle.Shape.LAST;
import static app.exteraless.appearance.Md3ChatListStyle.Shape.MIDDLE;
import static app.exteraless.appearance.Md3ChatListStyle.Shape.SINGLE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class Md3ChatListStyleTest {
    private static Shape[] shapes(Group... rows) {
        Shape[] shapes = new Shape[rows.length];
        for (int i = 0; i < rows.length; i++) {
            shapes[i] = Md3ChatListStyle.shape(i == 0 ? NONE : rows[i - 1], rows[i],
                    i + 1 == rows.length ? NONE : rows[i + 1]);
        }
        return shapes;
    }

    @Test public void pinningAndFilteringCloseRunsOnBothSides() {
        // Archive, one pin, three conversations, then a section header and one more conversation.
        assertArrayEquals(new Shape[]{SINGLE, SINGLE, FIRST, MIDDLE, LAST, Shape.NONE, SINGLE},
                shapes(ARCHIVE, PINNED, CHATS, CHATS, CHATS, NONE, CHATS));
        assertArrayEquals(new Shape[]{SINGLE, FIRST, LAST, FIRST, LAST, Shape.NONE, SINGLE},
                shapes(ARCHIVE, PINNED, PINNED, CHATS, CHATS, NONE, CHATS));
        // A folder can have different pins and omit the archive and service rows.
        assertArrayEquals(new Shape[]{SINGLE, SINGLE}, shapes(PINNED, CHATS));
        assertArrayEquals(new Shape[]{SINGLE}, shapes(CHATS));
    }

    @Test public void selectionRespectsBothSurfaceAndAccentOpacity() {
        int accent = 0xff378ade;
        int normal = Md3ChatListStyle.stateLayer(-1, accent, CHATS, 0) >>> 24;
        int pinned = Md3ChatListStyle.stateLayer(-1, accent, PINNED, 0) >>> 24;
        assertTrue(normal > 0 && pinned > normal);
        for (Group group : new Group[]{CHATS, PINNED, ARCHIVE}) {
            int previous = 0;
            for (float selected : new float[]{0, .25f, .5f, .75f, 1f}) {
                int full = Md3ChatListStyle.stateLayer(-1, accent, group, selected);
                assertEquals(accent & 0xffffff, full & 0xffffff);
                assertTrue((full >>> 24) > previous);
                previous = full >>> 24;
                for (int alpha = 0; alpha <= 255; alpha++) {
                    int surface = Md3ChatListStyle.stateLayer(alpha << 24, accent, group, selected);
                    int translucentAccent = Md3ChatListStyle.stateLayer(-1, (alpha << 24) | (accent & 0xffffff), group, selected);
                    assertEquals(surface >>> 24, translucentAccent >>> 24);
                    assertEquals(alpha * previous / 255f, surface >>> 24, 1f);
                    if (alpha == 0) assertEquals(0, surface >>> 24);
                }
            }
        }
        assertEquals(0, Md3ChatListStyle.stateLayer(-1, accent, NONE, 1f));
    }
}
