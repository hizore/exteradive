"""Exercise viewport work with changing row geometry, without an Android device."""
from test_chat_profile_transition_frames import UI, run_java


def test_visible_text_range_and_work_across_quote_frames(tmp_path):
    cell = (UI / "Cells/ChatMessageCell.java").read_text(encoding="utf-8")
    obj = (UI.parent / "messenger/MessageObject.java").read_text(encoding="utf-8")
    visible = cell[cell.index("            int p = position - textY;", cell.index("    public void setVisiblePart(")):]
    visible = visible[:visible.index("            if (lastVisibleBlockNum != newLast")]
    intersect = cell[cell.index("    private boolean intersect("):cell.index("    public static StaticLayout generateStaticLayout(")]
    padded = obj[obj.index("        public int paddedHeight("):obj.index("        public float collapsed(")]
    run_java(tmp_path, "VisibleBlocksTest", """
import java.util.*;
class VisibleBlocksTest {
    static class ChatMessageTransitionParams { float progress; }
    static class MessageObject {
        final ArrayList<TextLayoutBlock> textLayoutBlocks = new ArrayList<>();
        static class TextLayoutBlock {
            int padTop, padBottom, expanded, collapsed;
            int height(ChatMessageTransitionParams tp) { reads++; return Math.round(collapsed + tp.progress * (expanded - collapsed)); }
            PADDED
        }
    }
    final MessageObject currentMessageObject = new MessageObject();
    final ChatMessageTransitionParams transitionParams = new ChatMessageTransitionParams();
    static int reads;
    int textY = 11;
    INTERSECT
    int[] visible(int position, int height) {
        VISIBLE
        return new int[]{newFirst, newLast, newCount};
    }
    void checkViewports() {
        int n = currentMessageObject.textLayoutBlocks.size();
        int[] edges = new int[n + 1];
        for (int i = 0; i < n; i++) {
            var b = currentMessageObject.textLayoutBlocks.get(i);
            edges[i + 1] = edges[i] + b.padTop + b.height(transitionParams) + b.padBottom;
        }
        for (int edge : edges) for (int delta : new int[]{-1, 0, 1}) for (int h : new int[]{0, 1, 17, 2000}) {
            int top = edge + delta, first = -1, last = -1;
            for (int i = 0; i < n && edges[i] <= top + h; i++) {
                // A cut on a shared edge belongs to the last block starting there.
                if (edges[i + 1] > top || (i + 1 == n && edges[n] == top)) {
                    if (first < 0) first = i;
                    last = i;
                }
            }
            reads = 0;
            int[] got = visible(top + textY, h);
            if (!Arrays.equals(got, new int[]{first, last, first < 0 ? 0 : last - first + 1}) || reads > n)
                throw new AssertionError("top=" + top + " height=" + h + " range=" + Arrays.toString(got) + " reads=" + reads);
        }
    }
    public static void main(String[] args) {
        var test = new VisibleBlocksTest();
        test.checkViewports();
        for (int i = 0; i < 64; i++) {
            var b = new MessageObject.TextLayoutBlock();
            if (i % 5 < 3) { b.padTop = i % 3; b.padBottom = 2; b.expanded = 17 + i; b.collapsed = 7; }
            test.currentMessageObject.textLayoutBlocks.add(b);
        }
        for (float t : new float[]{0, .25f, .75f, 1, .5f, 0}) {
            test.transitionParams.progress = t;
            test.checkViewports();
        }
    }
}
""".replace("PADDED", padded).replace("INTERSECT", intersect).replace("VISIBLE", visible))


def test_first_attached_dialog_in_stable_and_transient_layouts(tmp_path):
    dialogs = (UI / "DialogsActivity.java").read_text(encoding="utf-8")
    first = dialogs[dialogs.index("    private static int firstAttachedDialogPosition("):dialogs.index("    private void checkListLoad(")]
    run_java(tmp_path, "DialogViewportTest", """
class DialogViewportTest {
    static class RecyclerView { static final int NO_POSITION = -1; }
    static class DialogsRecyclerView extends RecyclerView {
        int[] positions; int reads; boolean moving, pending, fast;
        int getChildCount() { return positions.length; }
        int getChildAt(int i) { return i; }
        int getChildAdapterPosition(int child) { reads++; return positions[child]; }
        boolean hasPendingAdapterUpdates() { return pending; }
        boolean isAnimating() { return moving; }
        boolean isFastScrollAnimationRunning() { return fast; }
    }
    static class Layout { int count; int getChildCount() { return count; } }
    static class ViewPage { final DialogsRecyclerView listView = new DialogsRecyclerView(); final Layout layoutManager = new Layout(); }
    FIRST
    static void check(int[] rows, int hidden, boolean moving, boolean pending, boolean fast, int expected) {
        ViewPage page = new ViewPage();
        var list = page.listView;
        list.positions = rows; list.moving = moving; list.pending = pending; list.fast = fast;
        page.layoutManager.count = rows.length - hidden;
        if (firstAttachedDialogPosition(page) != expected) throw new AssertionError("wrong first attached row");
        if (rows.length > 0 && rows[0] >= 0 && !moving && !pending && !fast && hidden == 0 && list.reads != 1)
            throw new AssertionError("walked a settled list");
    }
    public static void main(String[] args) {
        check(new int[]{}, 0, false, false, false, -1);
        check(new int[]{24,25,26,27,28}, 0, false, false, false, 24);
        check(new int[]{-1,-1}, 0, false, false, false, -1);
        check(new int[]{-1,2,0,4}, 0, false, false, false, 0);
        int[] reordered = {9,-1,6,3,9};
        check(reordered, 1, false, false, false, 3);
        check(reordered, 0, true, false, false, 3);
        check(reordered, 0, false, true, false, 3);
        check(reordered, 0, false, false, true, 3);
    }
}
""".replace("FIRST", first))
