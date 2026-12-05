package app.exteraless.pillstack;

/** Packs consecutive measured pills without changing their configured order. */
final class PillStackPages {
    enum Axis { NONE, VERTICAL, HORIZONTAL }

    private final int[] pageByPill;
    private final int[] pageEnds;
    private final int[] pageWidths;
    final int count;
    final int widest;

    PillStackPages(int[] widths, int maxWidth, int gap, boolean multiple) {
        pageByPill = new int[widths.length];
        pageEnds = new int[widths.length];
        pageWidths = new int[widths.length];
        int pageCount = 0;
        int widestPage = 0;
        for (int i = 0; i < widths.length; ) {
            int used = Math.min(widths[i], maxWidth);
            pageByPill[i++] = pageCount;
            while (multiple && maxWidth > 0 && i < widths.length && widths[i] <= maxWidth - used - gap) {
                used += gap + widths[i];
                pageByPill[i++] = pageCount;
            }
            pageWidths[pageCount] = used;
            pageEnds[pageCount++] = i;
            widestPage = Math.max(widestPage, used);
        }
        count = pageCount;
        widest = widestPage;
    }

    int pageOf(int pill) {
        return pill >= 0 && pill < pageByPill.length ? pageByPill[pill] : -1;
    }

    int start(int page) {
        return page == 0 ? 0 : pageEnds[page - 1];
    }

    int end(int page) {
        return pageEnds[page];
    }

    int width(int page) {
        return pageWidths[page];
    }

    boolean hasSameGroups(PillStackPages other) {
        if (count != other.count) return false;
        for (int page = 0; page < count; page++) {
            if (end(page) != other.end(page)) return false;
        }
        return true;
    }

    int adjacent(int page, boolean forward, boolean wrap) {
        if (count <= 1 || page < 0 || page >= count) return -1;
        int next = page + (forward ? 1 : -1);
        if (next >= 0 && next < count) return next;
        return wrap ? (forward ? 0 : count - 1) : -1;
    }

    static Axis dragAxis(float dx, float dy, float slop, boolean horizontalScrolling) {
        if (Math.max(Math.abs(dx), Math.abs(dy)) <= slop) return Axis.NONE;
        if (Math.abs(dx) > Math.abs(dy)) return horizontalScrolling ? Axis.HORIZONTAL : Axis.NONE;
        return Axis.VERTICAL;
    }

    /** A forward swipe moves up, left in LTR, or right in RTL. */
    static int forwardSign(Axis axis, boolean rtl) {
        return axis == Axis.HORIZONTAL && rtl ? 1 : -1;
    }

    static int childLeft(int parentWidth, int pageWidth, int offset, int childWidth, boolean rtl) {
        return rtl ? pageWidth - offset - childWidth : parentWidth - pageWidth + offset;
    }
}
