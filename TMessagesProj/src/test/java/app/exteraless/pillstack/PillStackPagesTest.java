package app.exteraless.pillstack;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.exteraless.pillstack.PillStackPages.Axis;

public class PillStackPagesTest {
    @Test
    public void horizontalAndRowOptionsAreIndependent() {
        for (boolean horizontal : new boolean[]{false, true}) {
            for (boolean row : new boolean[]{false, true}) {
                PillStackPages pages = new PillStackPages(new int[]{48, 48, 48, 48}, 100, 4, row);
                assertEquals(row ? 2 : 4, pages.count);
                assertEquals(row ? 2 : 1, pages.start(pages.adjacent(0, true, false)));
                assertEquals(Axis.VERTICAL, PillStackPages.dragAxis(6, -40, 8, horizontal));
                assertEquals(horizontal ? Axis.HORIZONTAL : Axis.NONE, PillStackPages.dragAxis(-40, 6, 8, horizontal));
                assertEquals(Axis.NONE, PillStackPages.dragAxis(-6, 7, 8, horizontal));
            }
        }
    }

    @Test
    public void packsByMeasuredWidthIncludingTheGapsWithoutReordering() {
        PillStackPages pages = new PillStackPages(new int[]{50, 58, 78, 84, 30}, 160, 4, true);
        assertEquals(3, pages.count);
        assertPage(pages, 0, 0, 2, 112);
        assertPage(pages, 1, 2, 3, 78);
        assertPage(pages, 2, 3, 5, 118);
        assertEquals(118, pages.widest);
    }

    @Test
    public void exactFitFitsAndCannotWrapOntoItself() {
        PillStackPages pages = new PillStackPages(new int[]{50, 58, 78}, 194, 4, true);
        assertEquals(1, pages.count);
        assertPage(pages, 0, 0, 3, 194);
        assertEquals(-1, pages.adjacent(0, true, true));
        assertEquals(-1, pages.adjacent(0, false, true));
    }

    @Test
    public void narrowSpaceKeepsOversizedPillsOnSeparatePages() {
        PillStackPages pages = new PillStackPages(new int[]{90, 50, 40}, 52, 4, true);
        assertEquals(3, pages.count);
        assertPage(pages, 0, 0, 1, 52);
        assertPage(pages, 1, 1, 2, 50);
        assertPage(pages, 2, 2, 3, 40);
        assertEquals(0, new PillStackPages(new int[]{0, 0}, 0, 4, true).widest);
        assertEquals(0, new PillStackPages(new int[0], 0, 4, true).count);
    }

    @Test
    public void unboundedScrollingWrapsWholePagesInEitherDirection() {
        PillStackPages pages = new PillStackPages(new int[]{48, 48, 48, 48, 48}, 100, 4, true);
        assertEquals(1, pages.adjacent(0, true, false));
        assertEquals(0, pages.adjacent(1, false, false));
        assertEquals(-1, pages.adjacent(0, false, false));
        assertEquals(-1, pages.adjacent(2, true, false));
        assertEquals(2, pages.adjacent(0, false, true));
        assertEquals(0, pages.adjacent(2, true, true));
    }

    @Test
    public void reflowKeepsTheAnchorPillAndDetectsWhenGroupsChange() {
        int[] widths = {48, 48, 48, 48};
        PillStackPages original = new PillStackPages(widths, 100, 4, true);
        PillStackPages wider = new PillStackPages(widths, 152, 4, true);
        assertEquals(1, original.pageOf(2));
        assertEquals(0, wider.pageOf(2));
        assertFalse(original.hasSameGroups(wider));
        assertTrue(original.hasSameGroups(new PillStackPages(new int[]{46, 48, 44, 48}, 100, 4, true)));
    }

    @Test
    public void rtlMirrorsTheReadingOrderAndOnlyTheHorizontalSwipeDirection() {
        assertEquals(38, PillStackPages.childLeft(150, 112, 0, 50, false));
        assertEquals(92, PillStackPages.childLeft(150, 112, 54, 58, false));
        assertEquals(62, PillStackPages.childLeft(150, 112, 0, 50, true));
        assertEquals(0, PillStackPages.childLeft(150, 112, 54, 58, true));
        assertEquals(-1, PillStackPages.forwardSign(Axis.HORIZONTAL, false));
        assertEquals(1, PillStackPages.forwardSign(Axis.HORIZONTAL, true));
        assertEquals(-1, PillStackPages.forwardSign(Axis.VERTICAL, false));
        assertEquals(-1, PillStackPages.forwardSign(Axis.VERTICAL, true));
    }

    private static void assertPage(PillStackPages pages, int page, int start, int end, int width) {
        assertEquals(start, pages.start(page));
        assertEquals(end, pages.end(page));
        assertEquals(width, pages.width(page));
        for (int i = start; i < end; i++) {
            assertEquals(page, pages.pageOf(i));
        }
    }
}
