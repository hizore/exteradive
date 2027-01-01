"""Regression checks for collapsible settings rows without an Android runtime."""
from test_chat_profile_transition_frames import UI, run_java


def test_badge_and_title_use_disjoint_space_on_narrow_rows_in_both_directions(tmp_path):
    source = (UI / "Cells/TextCheckCell2.java").read_text(encoding="utf-8")
    dimensions = source[source.index("    private static final int SWITCH_AREA_WIDTH") : source.index("    public int id;")]
    measure = source[source.index("    private static int getCollapseBadgeWidthLimit(") : source.index("    public void setTextAndCheck(")]
    assert "end | Gravity.CENTER_VERTICAL, rtl ? SWITCH_AREA_WIDTH + COLLAPSE_GAP" in source
    assert "rtl ? COLLAPSE_ARROW_SIZE : 0, 0, rtl ? 0 : COLLAPSE_ARROW_SIZE" in source
    assert "checkBoxClickArea.setOnClickListener(v -> onCheckClick.run())" in source
    run_java(tmp_path, "CollapseRowTest", """
class View {
    static final int VISIBLE = 0, GONE = 8;
    static class MeasureSpec {
        static final int EXACTLY = 0, UNSPECIFIED = 1;
        static int makeMeasureSpec(int size, int mode) { return size; }
        static int getSize(int spec) { return spec; }
    }
    static class LayoutParams { int leftMargin, rightMargin; }
    final LayoutParams params = new LayoutParams();
    int width, height, visibility;
    int getVisibility() { return visibility; }
    int getMeasuredWidth() { return width; }
    int getMeasuredHeight() { return height; }
    int getWidth() { return width; }
    LayoutParams getLayoutParams() { return params; }
    void setMeasuredDimension(int w, int h) { width = w; height = h; }
    void onMeasure(int width, int height) { setMeasuredDimension(width, height); }
}
class Context {}
class Canvas {}
class AnimatedTextView extends View {
    int draws;
    AnimatedTextView(Context context, boolean splitByWords, boolean preserveIndex, boolean startFromEnd) {}
    @Override protected void onMeasure(int width, int height) { setMeasuredDimension(160, height); }
    protected void onDraw(Canvas canvas) { draws++; }
}
class TextView extends View {}
class FrameLayout extends View {
    void measureChildWithMargins(View child, int width, int usedWidth, int height, int usedHeight) {
        child.onMeasure(Math.max(0, width - child.params.leftMargin - child.params.rightMargin), height);
    }
}
class CollapseRowTest extends FrameLayout {
    static class LocaleController { static boolean isRTL; }
    DIMENSIONS
    final TextView textView = new TextView(), valueTextView = new TextView();
    int counterWidth;
    final FrameLayout collapseViewContainer = new FrameLayout() {
        @Override protected void onMeasure(int available, int height) {
            width = Math.min(getCollapseBadgeWidthLimit(available), dp(COLLAPSE_ARROW_SIZE) + counterWidth);
        }
    };
    boolean isMultiline, needDivider;
    static float density = 1;
    static int dp(int d) { return (int) Math.ceil(density * d); }
    MEASURE
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    void checkRow(int rowDp, int counterDp, boolean rtl) {
        int rowWidth = dp(rowDp);
        int start = dp(TEXT_START_MARGIN), trailing = dp(SWITCH_AREA_WIDTH + COLLAPSE_GAP);
        int gap = dp(COLLAPSE_GAP), arrow = dp(COLLAPSE_ARROW_SIZE);
        LocaleController.isRTL = rtl;
        textView.params.leftMargin = valueTextView.params.leftMargin = rtl ? 0 : start;
        textView.params.rightMargin = valueTextView.params.rightMargin = rtl ? start : 0;
        collapseViewContainer.params.leftMargin = rtl ? trailing : start;
        collapseViewContainer.params.rightMargin = rtl ? start : trailing;
        collapseViewContainer.visibility = VISIBLE;
        counterWidth = dp(counterDp);
        onMeasure(rowWidth, 0);
        int badge = collapseViewContainer.width;
        int textEnd = rtl ? textView.params.leftMargin : textView.params.rightMargin;
        int subtitleEnd = rtl ? valueTextView.params.leftMargin : valueTextView.params.rightMargin;
        check(badge >= arrow && badge <= rowWidth - trailing - start);
        check(textEnd == subtitleEnd && textEnd == trailing + badge + gap);
        check((rtl ? textView.params.rightMargin : textView.params.leftMargin) == start);
        if (rowWidth >= trailing + start + arrow + gap + dp(COLLAPSE_TITLE_MIN_WIDTH)) {
            check(rowWidth - start - textEnd >= dp(COLLAPSE_TITLE_MIN_WIDTH));
        }
        if (rowWidth >= trailing + start + arrow + counterWidth + gap + dp(COLLAPSE_TITLE_MIN_WIDTH)) {
            check(badge == arrow + counterWidth);
        }
        collapseViewContainer.visibility = GONE;
        onMeasure(rowWidth, 0);
        check((rtl ? textView.params.leftMargin : textView.params.rightMargin) == dp(TEXT_END_MARGIN));
    }
    public static void main(String[] args) {
        CollapseRowTest test = new CollapseRowTest();
        for (float d : new float[]{1, 2.625f, 4}) {
            density = d;
            for (int width : new int[]{128, 144, 192, 264, 320, 600}) {
                for (int count : new int[]{0, 26, 42, 120}) {
                    test.checkRow(width, count, false);
                    test.checkRow(width, count, true);
                }
            }
        }
        check(getCollapseBadgeWidthLimit(0) == 0);
        check(getCollapseBadgeWidthLimit(3) == 3);
        CollapseCounterView counter = new CollapseCounterView(new Context());
        counter.onMeasure(0, 20);
        counter.onDraw(new Canvas());
        check(counter.getMeasuredWidth() == 0 && counter.draws == 0);
        counter.onMeasure(10, 20);
        counter.onDraw(new Canvas());
        check(counter.getMeasuredWidth() == 10 && counter.getMeasuredHeight() == 20 && counter.draws == 1);
    }
}
""".replace("DIMENSIONS", dimensions).replace("MEASURE", measure))


def test_arrow_motion_is_reset_on_detach_rebind_and_reduced_motion(tmp_path):
    source = (UI / "Cells/TextCheckCell2.java").read_text(encoding="utf-8")
    motion = source[source.index("    public void setCollapsed(") : source.index("    public TextCheckCell2(")]
    assert source.count("if (!TextUtils.equals(textView.getText(), text)) {\n            resetCollapseAnimations();") == 2
    run_java(tmp_path, "CollapseStateTest", """
class View {
    static final int VISIBLE = 0, GONE = 8;
    int visibility, starts, cancels;
    boolean clickable = true;
    float rotation, target;
    int getVisibility() { return visibility; }
    void setVisibility(int value) { visibility = value; }
    View animate() { return this; }
    void cancel() { cancels++; }
    View rotation(float value) { target = value; return this; }
    void setRotation(float value) { rotation = value; }
    View setDuration(int duration) { return this; }
    View setInterpolator(Object curve) { return this; }
    void start() { starts++; }
    void setOnClickListener(Object listener) {}
    void setClickable(boolean value) { clickable = value; }
}
class FrameLayout extends View {
    protected void onDetachedFromWindow() {}
    boolean isAttachedToWindow() { return true; }
    boolean isLaidOut() { return true; }
}
class CollapseStateTest extends FrameLayout {
    static class ContextMenuMotion {
        static final Object OPEN = new Object();
        static boolean enabled = true;
        static boolean enabled() { return enabled; }
    }
    static class AnimatedTextView extends View {
        void cancelAnimation() { cancel(); }
    }
    final FrameLayout collapseViewContainer = new FrameLayout();
    final View collapsedArrow = new View(), checkBoxClickArea = new View();
    final AnimatedTextView animatedTextView = new AnimatedTextView();
    boolean collapseArrowInitialized, collapseArrowTarget;
    MOTION
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) {
        CollapseStateTest test = new CollapseStateTest();
        View arrow = test.collapsedArrow;
        test.setCollapsed(true);
        check(arrow.rotation == 0 && arrow.starts == 0);
        test.setCollapsed(false);
        check(arrow.target == 180 && arrow.starts == 1);
        test.setCollapsed(true);
        check(arrow.target == 0 && arrow.starts == 2);
        test.setCollapsed(false);
        test.onDetachedFromWindow();
        check(!test.collapseArrowInitialized && arrow.rotation == 180 && test.animatedTextView.cancels == 1);
        test.setCollapsed(true);
        check(arrow.rotation == 0 && arrow.starts == 3);
        ContextMenuMotion.enabled = false;
        test.setCollapsed(false);
        check(arrow.rotation == 180 && arrow.starts == 3);
        test.hideCollapseArrow();
        check(test.collapseViewContainer.visibility == GONE && test.checkBoxClickArea.visibility == GONE && !test.checkBoxClickArea.clickable);
    }
}
""".replace("MOTION", motion))


def test_only_the_expanded_group_notifies_a_contiguous_range(tmp_path):
    source = (UI.parents[2] / "tw/nekomimi/nekogram/settings/BaseNekoSettingsActivity.java").read_text(encoding="utf-8")
    update = source[source.index("    protected final void updateCollapsibleGroup(") : source.index("    protected static final class CollapsibleGroup")]
    run_java(tmp_path, "SettingsGroupUpdateTest", """
import java.util.*;

class SettingsGroupUpdateTest {
    static class ContextMenuMotion {
        static boolean enabled = true;
        static boolean enabled() { return enabled; }
    }
    static class Adapter {
        final List<String> events = new ArrayList<>();
        void notifyDataSetChanged() { events.add("all"); }
        void notifyItemRangeInserted(int start, int count) { events.add("add:" + start + ":" + count); }
        void notifyItemRangeRemoved(int start, int count) { events.add("remove:" + start + ":" + count); }
        void notifyItemChanged(int position) { events.add("change:" + position); }
        void expect(String... wanted) {
            if (!events.equals(Arrays.asList(wanted))) throw new AssertionError(events.toString());
            events.clear();
        }
    }
    int rowCount;
    final HashMap<Integer, String> rowMapReverse = new HashMap<>();
    Adapter listAdapter = new Adapter();
    boolean expanded, extraTrailingRow, trailingBeforeGroup;
    void add(String key) { if (key != null) rowMapReverse.put(rowCount, key); rowCount++; }
    void updateRows() {
        rowCount = 0;
        rowMapReverse.clear();
        add("first");
        if (trailingBeforeGroup) add("conditional");
        add("group");
        if (expanded) { add("knownChild"); add(null); }
        add(null);
        add("next");
        if (extraTrailingRow) add("extra");
    }
    UPDATE
    public static void main(String[] args) {
        SettingsGroupUpdateTest test = new SettingsGroupUpdateTest();
        test.updateRows();
        test.expanded = true;
        test.updateCollapsibleGroup(1, true);
        test.listAdapter.expect("add:2:2", "change:1");
        test.expanded = false;
        test.updateCollapsibleGroup(1, false);
        test.listAdapter.expect("remove:2:2", "change:1");

        test.expanded = true;
        test.extraTrailingRow = true;
        test.updateCollapsibleGroup(1, true);
        test.listAdapter.expect("all");
        test.expanded = false;
        test.trailingBeforeGroup = true;
        test.updateCollapsibleGroup(1, false);
        test.listAdapter.expect("all");

        ContextMenuMotion.enabled = false;
        test.expanded = true;
        test.updateCollapsibleGroup(2, true);
        test.listAdapter.expect("all");
        if (!"knownChild".equals(test.rowMapReverse.get(3))) throw new AssertionError();
    }
}
""".replace("UPDATE", update))


def test_row_updates_share_a_blur_request_until_draw_or_bitmap_capture(tmp_path):
    source = (UI.parents[2] / "tw/nekomimi/nekogram/settings/BaseNekoSettingsActivity.java").read_text(encoding="utf-8")
    content = source[source.index("    private class BlurContentView"):source.index("    protected abstract class BaseListAdapter")]
    run_java(tmp_path, "SettingsBlurTest", """
import java.util.*;
class SettingsBlurTest {
    static class Context {}
    static class IViewWithInvalidateCallback {}
    static class Rect { void set(int a, int b, int c, int d) {} }
    static class Paint { void setColor(int c) {} }
    static class Canvas {
        int save() { return 1; } void translate(float x, float y) {} void restoreToCount(int count) {}
        void drawRect(Rect rect, Paint paint) {}
        void saveLayerAlpha(int x, int y, int w, int h, int alpha) {}
    }
    static class View {
        static final int VISIBLE = 0; int getVisibility() { return VISIBLE; } float getAlpha() { return 1; }
        int getX() { return 0; } int getY() { return 0; } int getWidth() { return 1; } int getHeight() { return 1; }
        void draw(Canvas c) {}
    }
    static class ListView extends View {
        int blurTopPadding; int getChildCount() { return 0; } View getChildAt(int i) { throw new AssertionError(); }
        boolean canScrollVertically(int dir) { return false; }
    }
    static class SharedConfig { static boolean enabled = true; static boolean chatBlurEnabled() { return enabled; } }
    static class SizeNotifierFrameLayout extends View {
        int requests; boolean needBlur, blurIsRunning = true; ArrayList<View> blurBehindViews = new ArrayList<>();
        SizeNotifierFrameLayout(Context c) {} public void invalidateBlur() { if (SharedConfig.enabled) requests++; }
        int getMeasuredWidth() { return 100; } void drawBlurRect(Canvas c, float y, Rect r, Paint p, boolean top) {}
        protected void drawList(Canvas c, boolean top, ArrayList<IViewWithInvalidateCallback> views) {}
        protected void dispatchDraw(Canvas c) {}
    }
    static class Theme { static int key_divider; }
    boolean hasWhiteActionBar() { return true; } int dp(int x) { return x; } int getThemedColor(int key) { return 0; }
    final ListView listView = new ListView();
    CONTENT
    public static void main(String[] args) {
        var view = new SettingsBlurTest().new BlurContentView(new Context());
        Canvas canvas = new Canvas();
        for (int i = 0; i < 12; i++) view.invalidateBlur();
        if (view.requests != 1) throw new AssertionError("duplicate row requests");
        view.drawList(canvas, true, null); // A bitmap capture can consume a request before the next traversal.
        view.invalidateBlur();
        if (view.requests != 2) throw new AssertionError("lost change after bitmap capture");
        view.dispatchDraw(canvas);
        SharedConfig.enabled = false;
        view.invalidateBlur();
        SharedConfig.enabled = true;
        view.invalidateBlur();
        if (view.requests != 3) throw new AssertionError("lost final frame after re-enabling blur");
    }
}
""".replace("CONTENT", content))
