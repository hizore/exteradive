"""Exercise the production search-field width budget with measured pills, without Android."""

from pathlib import Path
import subprocess


MAIN = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"
SEARCH_FIELD = MAIN / "org/telegram/ui/Components/FragmentSearchField.java"


def _method(source, signature):
    start = source.index(f"\n    {signature}") + 1
    return source[start:source.index("\n    }", start) + len("\n    }")]


def test_search_hint_gets_its_width_before_packing_pills(tmp_path):
    source = SEARCH_FIELD.read_text(encoding="utf-8")
    production = [next(line for line in source.splitlines() if "int PILL_STACK_GAP_DP" in line)]
    production += [_method(source, signature) for signature in (
        "protected void onMeasure(", "private PillStackView getVisiblePillStack(",
        "private int getEditTextStartPadding(", "private boolean checkUi_editTextPaddings(",
    )]
    runner = tmp_path / "SearchHintLayoutTest.java"
    runner.write_text('''
package app.exteraless.pillstack;

class SearchFieldStub {
    static final int VISIBLE = 0;
    static int dp(int d) { return 3 * d; }
    static class LocaleController { static boolean isRTL; }
    static class MeasureSpec {
        static final int EXACTLY = 1;
        static int makeMeasureSpec(int size, int mode) { return size; }
    }
    static class LayoutParams { int leftMargin, rightMargin; }
    static class Layout {
        static float getDesiredWidth(CharSequence hint, float paintWidth) { return paintWidth; }
    }
    static class Rect {
        int left, right;
        void set(int l, int t, int r, int b) { left = l; right = r; }
    }
    static class AndroidUtilities { static final Rect rectTmp2 = new Rect(); }
    static class WidthView {
        int width;
        int getMeasuredWidth() { return width; }
    }
    static class EditText extends WidthView {
        int height, left, right, clipLeft, clipRight, textWidth;
        float hintWidth;
        CharSequence getHint() { return "Поиск чатов"; }
        float getPaint() { return hintWidth; }
        int getMeasuredHeight() { return height; }
        int getPaddingLeft() { return left; }
        int getPaddingRight() { return right; }
        void setPadding(int l, int t, int r, int b) { left = l; right = r; }
        void setClipBounds(Rect rect) { clipLeft = rect.left; clipRight = rect.right; }
        void measure(int w, int h) { width = w; height = h; textWidth = w - left - right; }
    }
    static class PillStackView extends WidthView {
        final LayoutParams lp = new LayoutParams();
        PillStackPages pages;
        boolean visible = true;
        int getVisibility() { return visible ? VISIBLE : 8; }
        LayoutParams getLayoutParams() { return lp; }
    }
    final EditText editText = new EditText();
    final WidthView additionalIconsLayout = new WidthView();
    final PillStackView stack = new PillStackView();
    class Controller { PillStackView getStackView() { return stack; } }
    class Animator { float getFactor() { return 0; } }
    final Controller pillStackController = new Controller();
    final Animator animatorSearchFiltersWidth = new Animator();
    int width, height;
    int getMeasuredWidth() { return width; }
    int getMeasuredHeight() { return height; }
    protected void onMeasure(int w, int h) {
        width = w;
        height = h;
        editText.measure(w - dp(8), h);
    }
    void measureChildWithMargins(PillStackView child, int w, int usedW, int h, int usedH) {
        int available = Math.max(0, w - dp(8) - child.lp.leftMargin - child.lp.rightMargin);
        child.pages = new PillStackPages(new int[]{dp(122), dp(100), dp(66)}, available, dp(4), true);
        child.width = child.pages.widest;
    }
}

public class SearchHintLayoutTest extends SearchFieldStub {
    PRODUCTION

    static void check(boolean ok, String reason) { if (!ok) throw new AssertionError(reason); }

    void verify(int width, int icons, float hintWidth, int firstPageSize, int pageCount) {
        additionalIconsLayout.width = icons;
        editText.hintWidth = hintWidth;
        onMeasure(width, dp(48));
        boolean rtl = LocaleController.isRTL;
        int edge = rtl ? stack.lp.leftMargin : stack.lp.rightMargin;
        int startPadding = rtl ? editText.right : editText.left;
        int endPadding = rtl ? editText.left : editText.right;
        check(stack.pages.end(0) == firstPageSize && stack.pages.count == pageCount, "wrong pill pages");
        check(stack.pages.end(pageCount - 1) == 3, "overflow pills were lost");
        check(startPadding == dp(48), "text covers the search icon");
        check(edge == dp(6) + (icons == 0 ? 0 : dp(32) + icons), "stack covers a trailing button");
        check(endPadding == edge + stack.width + dp(6), "text overlaps the stack or has a stale inset");
        check(editText.clipLeft == editText.left && editText.clipRight == editText.width - editText.right,
                "clip does not mirror the content in RTL");
        check(editText.textWidth >= Math.ceil(hintWidth), "hint would wrap or be cut off");
    }

    public static void main(String[] args) {
        for (boolean rtl : new boolean[]{false, true}) {
            LocaleController.isRTL = rtl;
            SearchHintLayoutTest field = new SearchHintLayoutTest();
            field.verify(1136, 0, 253.5f, 2, 2); // Exact fit for the first two pills and rounded hint.
            field.verify(1135, 0, 253.5f, 1, 2);
            field.verify(dp(400), dp(24), 253.5f, 1, 2);
            field.verify(dp(400), 0, 435.5f, 1, 2); // Wider rendered hint, e.g. after a font change.
            field.verify(dp(180), 0, 253.5f, 1, 3);
            field.stack.visible = false;
            field.onMeasure(dp(180), dp(48));
            check(field.editText.left == dp(48) && field.editText.right == dp(48),
                    "search retained pill padding after hiding the stack");
        }
    }
}
'''.replace("    PRODUCTION", "\n\n".join(production)), encoding="utf-8")
    pages = MAIN / "app/exteraless/pillstack/PillStackPages.java"
    subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(tmp_path), str(pages), str(runner)], check=True)
    subprocess.run(["java", "-cp", str(tmp_path), "app.exteraless.pillstack.SearchHintLayoutTest"], check=True)


def test_native_hint_ellipsizes_and_refits_pills_when_the_label_changes():
    field = SEARCH_FIELD.read_text(encoding="utf-8")
    assert "editText.setSingleLine(true);" in field
    assert "editText.setEllipsize(TextUtils.TruncateAt.END);" in field

    dialogs = (MAIN / "org/telegram/ui/DialogsActivity.java").read_text(encoding="utf-8")
    update = _method(dialogs, "private void checkUi_searchFieldHint(")
    assert update.index("editText.setHint(hint);") < update.index("fragmentSearchField.requestLayout();")
