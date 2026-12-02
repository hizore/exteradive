"""Run the sending overlay's production draw block without an Android runtime."""
import subprocess
from pathlib import Path


def test_sending_overlay_draws_parent_owned_bubble_before_content(tmp_path):
    source = Path("TMessagesProj/src/main/java/org/telegram/ui/ChatActivity.java").read_text()
    start = source.index("                    cell.setTimeAlpha(data.timeAlpha);")
    end = source.index("                    cell.draw(canvas);", start) + len("                    cell.draw(canvas);")
    block = source[start:end]
    java = """
class BubbleOverlayTest {
    static class Canvas {
        void save() {}
        void translate(int x, int y) {}
        void restore() {}
    }
    static class Data { float timeAlpha = 1f; }
    static class Cell {
        boolean gradient;
        float alpha;
        int backgrounds, contents;
        float getAlpha() { return alpha; }
        void setAlpha(float value) { alpha = value; }
        boolean drawBackgroundInParent() { return gradient; }
        int getPaddingTop() { return 3; }
        void setTimeAlpha(float value) {}
        void drawBackgroundInternal(Canvas canvas, boolean parent) {
            if (alpha != 1f) throw new AssertionError("Transparent overlay background");
            backgrounds++;
        }
        void draw(Canvas canvas) {
            if (!gradient) backgrounds++;
            if (backgrounds != 1) throw new AssertionError("Content rendered without its bubble");
            contents++;
        }
    }
    public static void main(String[] args) {
        Canvas canvas = new Canvas();
        Data data = new Data();
        // Regular/silent messages share this renderer; solid/gradient themes differ in ownership.
        for (boolean gradient : new boolean[] {false, true}) {
            // Pending optimistic insertion, partial animation, acknowledgment and later redraw.
            for (float alpha : new float[] {0f, .25f, 1f, 1f}) {
                Cell cell = new Cell();
                cell.gradient = gradient;
                cell.alpha = alpha;
                BLOCK
                if (cell.alpha != alpha || cell.contents != 1 || cell.backgrounds != 1)
                    throw new AssertionError("Overlay altered list state or duplicated its bubble");
            }
        }
    }
}
""".replace("BLOCK", block)
    path = tmp_path / "BubbleOverlayTest.java"
    path.write_text(java)
    subprocess.run(["javac", str(path)], check=True, capture_output=True, text=True)
    subprocess.run(["java", "-cp", str(tmp_path), "BubbleOverlayTest"], check=True, capture_output=True, text=True)


def test_md3_selection_does_not_stack_translucent_bubbles(tmp_path):
    cell = Path("TMessagesProj/src/main/java/org/telegram/ui/Cells/ChatMessageCell.java").read_text(encoding="utf-8")

    def method(signature):
        start = cell.index("    " + signature)
        return cell[start:cell.index("\n    }", start) + len("\n    }")]

    # Record source-over coverage at the centre of the bubble as the cell animates selection.
    source = """
class SelectionOpacityTest {
    static class SharedConfig { static int bubbleOpacity; static boolean bubbleOpacityOut; }
    static class Message {
        boolean outgoing; int media;
        boolean isOutOwner() { return outgoing; }
        boolean isVideo() { return media == 1; }
        boolean isGif() { return media == 2; }
    }
    static class Canvas {
        float coverage, selection;
        void over(float alpha, float state) { coverage += alpha * (1f - coverage); selection = state; }
    }
    final Message currentMessageObject = new Message();
    class Bubble {
        int alpha; boolean selected;
        boolean isMd3Bubble() { return true; }
        void setAlpha(int value) { alpha = value; }
        void drawCached(Canvas canvas, Object cache) { canvas.over(alpha / 255f * oeComputeOpacityFactor(), selected ? 1 : 0); }
        void drawMd3State(Canvas canvas, Object cache, float progress, int tint) { canvas.over(alpha / 255f * oeComputeOpacityFactor(), progress); }
    }
    final Object backgroundCacheParams = new Object();
    final Bubble currentBackgroundDrawable = new Bubble(), currentBackgroundSelectedDrawable = new Bubble();
    OPACITY
    SELECTION
    void run() {
        currentBackgroundSelectedDrawable.selected = true;
        for (boolean out : new boolean[]{false, true}) for (boolean applyOut : new boolean[]{false, true})
        for (int opacity : new int[]{0, 37, 100}) for (int media = 0; media < 3; media++) {
            currentMessageObject.outgoing = out; currentMessageObject.media = media;
            SharedConfig.bubbleOpacity = opacity; SharedConfig.bubbleOpacityOut = applyOut;
            float factor = media != 0 || (out && !applyOut) ? 1f : opacity / 100f;
            for (float alpha : new float[]{.55f, 1f}) for (float progress : new float[]{0, .2f, .75f, 1}) {
                Canvas canvas = new Canvas();
                drawBubbleSelection(canvas, alpha, progress);
                float expected = (int)(255 * alpha) / 255f * factor;
                if (Math.abs(canvas.coverage - expected) > .0001f || canvas.selection != progress)
                    throw new AssertionError("coverage=" + canvas.coverage + " expected=" + expected + " selection=" + progress);
            }
        }
    }
    public static void main(String[] args) { new SelectionOpacityTest().run(); }
}
""".replace("OPACITY", method("public float oeComputeOpacityFactor()")) \
        .replace("SELECTION", method("private void drawBubbleSelection("))
    runner = tmp_path / "SelectionOpacityTest.java"
    runner.write_text(source, encoding="utf-8")
    subprocess.run(["java", "-Dfile.encoding=UTF-8", str(runner)], check=True)
