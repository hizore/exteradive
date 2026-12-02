"""Run the actual spring math on the JVM, without initializing Android animations."""
import re
import subprocess
from pathlib import Path


def test_menu_springs_settle_without_an_endpoint_jump(tmp_path):
    root = Path(__file__).resolve().parents[1]
    source = (root / "TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ContextMenuMotion.java").read_text(encoding="utf-8")
    curves = source[source.index("    static float spring("):source.index("    @FunctionalInterface")]
    opening = re.search(r"OPEN = t -> spring\(t, ([^)]+)\)", source)[1]
    closing = re.search(r"CLOSE = t -> spring\(t, ([^)]+)\)", source)[1]
    java = """
class MenuSpringTest {
    CURVES
    static float opening(float t) { return spring(t, OPEN_ARGS); }
    static float closing(float t) { return spring(t, CLOSE_ARGS); }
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
""".replace("CURVES", curves).replace("OPEN_ARGS", opening).replace("CLOSE_ARGS", closing)
    path = tmp_path / "MenuSpringTest.java"
    path.write_text(java, encoding="utf-8")
    subprocess.run(["javac", str(path)], check=True, capture_output=True, text=True)
    subprocess.run(["java", "-cp", str(tmp_path), "MenuSpringTest"], check=True, capture_output=True, text=True)
