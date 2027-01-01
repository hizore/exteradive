"""Run the actual spring math on the JVM, without initializing Android animations."""
from test_chat_profile_transition_frames import UI, run_java, spring_source


def test_menu_springs_settle_without_an_endpoint_jump(tmp_path):
    run_java(tmp_path, "MenuSpringTest", """
class MenuSpringTest {
    CURVES
    static float opening(float t) { return OPEN.getInterpolation(t); }
    static float closing(float t) { return CLOSE.getInterpolation(t); }
    public static void main(String[] args) {
        if (opening(-.01f) != 0 || opening(1.01f) != 1 || closing(0) != 0 || closing(1) != 1) {
            throw new AssertionError("wrong endpoint");
        }
        float peak = 0, last = 0;
        for (int i = 1; i <= 1000; i++) {
            float t = i / 1000f;
            peak = Math.max(peak, opening(t));
            float close = closing(t);
            if (close < last || close > 1f) throw new AssertionError("closing must not overshoot");
            last = close;
        }
        if (peak <= 1.01f || peak > 1.12f) throw new AssertionError("opening spring lacks a gentle bounce");
        if (Math.abs(opening(.999f) - 1f) > .001f || Math.abs(closing(.999f) - 1f) > .001f) {
            throw new AssertionError("visible snap at rest");
        }
    }
}
""".replace("CURVES", spring_source()))


def test_profile_overflow_keeps_both_header_buttons_on_the_bar(tmp_path):
    bar = (UI / "ActionBar/SimpleActionBar.java").read_text(encoding="utf-8")
    overlay = (UI / "ActionBar/SimpleActionBarMenuOverlay.java").read_text(encoding="utf-8")
    profile = (UI / "ProfileActivity.java").read_text(encoding="utf-8")
    pinned = profile[profile.index("public boolean keepsMenuAnchorVisible("):]
    assert "return item != null && item == otherItem;" in pinned.split("}", 1)[0]
    assert "glassMenu.setAlpha(getGlassAlphaUnderMenu(pillInOverlay," in bar
    assert "child == menu && isMenuPillInOverlay()" in bar
    assert "if (!keepAnchor && !startFromPill && item != null)" in overlay
    assert "canvas.clipRect(0, startRect.bottom, getWidth(), getHeight());" in overlay
    pill = bar[bar.index("    private boolean isMenuPillInOverlay("):bar.index("    /** The menu of the title")]
    alpha = bar[bar.index("    private int getGlassAlphaUnderMenu("):bar.index("    private final RectF menuPillRect")]
    run_java(tmp_path, "ProfileMenuGlassTest", """
class ProfileMenuGlassTest {
    final Object menu = new Object();
    final Item profileOverflow = new Item();
    class Item { Object getParent() { return menu; } }
    Item openMenuItem;
    boolean keepsMenuAnchorVisible(Item item) { return item == profileOverflow; }
    static class Overlay {
        float alpha;
        float getGlassAlpha() { return alpha; }
    }
    Overlay openMenuOverlay = new Overlay();
    PILL
    ALPHA_METHOD
    static void require(boolean yes) { if (!yes) throw new AssertionError(); }
    public static void main(String[] args) {
        var bar = new ProfileMenuGlassTest();
        for (float alpha : new float[]{0f, .3f, 1f, 1f, .3f, 0f}) {
            bar.openMenuOverlay.alpha = alpha;
            bar.openMenuItem = bar.profileOverflow;
            require(!bar.isMenuPillInOverlay());
            require(bar.getGlassAlphaUnderMenu(bar.isMenuPillInOverlay(), 196) == 196);
            bar.openMenuItem = bar.new Item();
            require(bar.isMenuPillInOverlay());
            require(bar.getGlassAlphaUnderMenu(bar.isMenuPillInOverlay(), 196) == (alpha == 1f ? 1 : 196));
        }
    }
}
""".replace("PILL", pill).replace("ALPHA_METHOD", alpha))
