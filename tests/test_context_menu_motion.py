"""Run the actual spring math on the JVM, without initializing Android animations."""
from test_chat_profile_transition_frames import run_java, spring_source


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
