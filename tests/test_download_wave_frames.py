"""Exercise the actual download drawable with a recording canvas (no Android device)."""
import re
import subprocess
from pathlib import Path

import pytest


COMPONENTS = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram/ui/Components"


@pytest.fixture(scope="module")
def wave_test_classes(tmp_path_factory):
    root = tmp_path_factory.mktemp("download-wave")
    for name in ("DownloadProgressWave.java", "MediaActionDrawable.java"):
        source = (COMPONENTS / name).read_text(encoding="utf-8")
        (root / name).write_text(re.sub(r"^(?:package|import) .+;\n", "", source, flags=re.M), encoding="utf-8")
    harness = root / "DownloadWaveFrames.java"
    harness.write_text(JAVA_HARNESS, encoding="utf-8")
    run_java(["javac", "DownloadWaveFrames.java", "DownloadProgressWave.java", "MediaActionDrawable.java"], root)
    return root


def run_java(command, root):
    result = subprocess.run(command, cwd=root, text=True, capture_output=True)
    assert result.returncode == 0, result.stdout + result.stderr


@pytest.mark.parametrize("case", ["geometry", "transition", "retry"])
def test_download_wave_frames(case, wave_test_classes):
    run_java(["java", "-cp", str(wave_test_classes), "DownloadWaveFrames", case], wave_test_classes)


JAVA_HARNESS = """
import java.util.ArrayList;
import java.util.List;

class DownloadWaveFrames {
    static final int THEMED = 0xff446699, ACCENT = 0xff3a94ff;

    public static void main(String[] args) {
        switch (args[0]) {
            case "geometry" -> geometry();
            case "transition" -> {
                transition(MediaActionDrawable.ICON_CANCEL, 44, false, false, false);
                transition(MediaActionDrawable.ICON_CANCEL, 44, false, false, true);
                transition(MediaActionDrawable.ICON_CANCEL_FILL, 30, false, true, true);
                transition(MediaActionDrawable.ICON_CANCEL, 20, true, true, true);
            }
            case "retry" -> retry();
            default -> throw new AssertionError(args[0]);
        }
    }

    static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    static Canvas wave(float sweep, float phase, int density, float amplitude) {
        Canvas canvas = new Canvas();
        Paint paint = new Paint(1);
        paint.setStrokeWidth(3);
        DownloadProgressWave.draw(canvas, new Path(), new RectF(-20, -20, 20, 20), 0, sweep, paint,
                phase, density, amplitude, .35f);
        return canvas;
    }

    static void geometry() {
        for (float phase : new float[] {0, .25f, .5f, .75f}) {
            Canvas first = wave(4, phase, 10, 1.7f);
            check(Math.abs(span(first, 0) - 4) < .01, "starts with a short, centered arc");
            for (Point p : first.points) {
                check(Math.abs(Math.hypot(p.x(), p.y()) - 18.5) < .18, "no tall crests at 0% progress");
            }
        }
        List<Point> quarter = wave(90, .25f, 6, 1.7f).points;
        List<Point> half = wave(180, .25f, 6, 1.7f).points;
        check(quarter.size() < half.size(), "sample count follows arc length");
        for (int i = 0; i < quarter.size(); i++) {
            check(distance(quarter.get(i), half.get(i)) < .01, "crest positions stay put as the arc grows");
        }
        Canvas flat = wave(25, .25f, 10, 0);
        check(flat.arcs == 1 && flat.paths == 0 && flat.sweep == 25, "zero amplitude uses a plain arc");
    }

    static MediaActionDrawable button(int size, boolean mini, boolean accent) {
        MediaActionDrawable result = new MediaActionDrawable();
        result.setMini(mini);
        result.setBounds(0, 0, size, size);
        result.setColor(THEMED);
        result.setOverrideAlpha(.6f);
        result.oeOverrideLoadingColor = accent;
        SharedConfig.loaderWaveAccent = accent;
        result.setIcon(MediaActionDrawable.ICON_DOWNLOAD, false);
        frame(result);
        return result;
    }

    static void transition(int cancel, int size, boolean mini, boolean accent, boolean earlyProgress) {
        MediaActionDrawable button = button(size, mini, accent);
        button.setIcon(cancel, true);
        Point previous = null;
        int alpha = 0, visibleDuringMorph = 0;
        double lastSweep = 0;
        for (int i = 0; i < 28; i++) {
            if (i == 9 && earlyProgress) button.setProgress(.35f, true);
            boolean morph = button.getPreviousIcon() == MediaActionDrawable.ICON_DOWNLOAD;
            Canvas frame = frame(button);
            if (frame.arcs + frame.paths == 0) continue;
            check(frame.arcs == (mini ? 1 : 0) && frame.paths == (mini ? 0 : 1), "no temporary arc or track");
            if (mini) check(frame.arcWidth == size - 4f, "same radius for the mini arc");
            check(frame.rgb == ((accent ? ACCENT : THEMED) & 0xffffff), "loading color does not change at handoff");
            check(frame.alpha >= alpha && frame.alpha <= 153, "opacity grows smoothly");
            Point start = mini ? point(size / 2f, frame.start, frame.arcWidth / 2f) : frame.points.get(0);
            if (previous != null) check(distance(start, previous) < 2, "arc start must not jump between frames");
            previous = start;
            alpha = frame.alpha;
            double sweep = span(frame, size / 2f);
            check(sweep >= lastSweep - .01, "progress does not restart at the handoff");
            lastSweep = sweep;
            if (morph) visibleDuringMorph++;
        }
        check(visibleDuringMorph >= 5 && alpha == 153, "real arc fades in before the morph finishes");
        check(Math.abs(lastSweep - (earlyProgress ? 126 : 4)) < .02, "shown arc length follows download progress");
    }

    static void retry() {
        MediaActionDrawable button = button(44, false, false);
        button.setIcon(MediaActionDrawable.ICON_CANCEL, false);
        button.setProgress(.5f, false);
        check(Math.abs(span(frame(button), 22) - 180) < .01, "shows existing progress");
        button.setIcon(MediaActionDrawable.ICON_DOWNLOAD, true);
        for (int i = 0; i < 18; i++) frame(button);
        check(frame(button).paths == 0, "cancel returns to the download icon");
        button.setProgress(0, false);
        button.setIcon(MediaActionDrawable.ICON_CANCEL, true);
        for (int i = 0; i < 27; i++) frame(button);
        check(Math.abs(span(frame(button), 22) - 4) < .01, "retry starts with the short arc");
        button.setProgress(1, true);
        button.setIcon(MediaActionDrawable.ICON_FILE, true);
        for (int i = 0; i < 18; i++) frame(button);
        check(frame(button).paths == 0, "opening a downloaded file no longer draws the progress arc");
    }

    static Canvas frame(MediaActionDrawable button) {
        SystemClock.now += 16;
        Canvas canvas = new Canvas();
        button.draw(canvas);
        return canvas;
    }

    static float distance(Point a, Point b) { return (float) Math.hypot(a.x() - b.x(), a.y() - b.y()); }
    static Point point(float center, float angle, float radius) {
        return new Point(center + radius * (float) Math.cos(Math.toRadians(angle)),
                center + radius * (float) Math.sin(Math.toRadians(angle)));
    }
    static double span(Canvas frame, float center) {
        if (frame.arcs > 0) return frame.sweep;
        Point first = frame.points.get(0), last = frame.points.get(frame.points.size() - 1);
        double angle = Math.atan2(last.y() - center, last.x() - center) - Math.atan2(first.y() - center, first.x() - center);
        return (Math.toDegrees(angle) + 360) % 360;
    }
}

record Point(float x, float y) {}
class Path {
    final List<Point> points = new ArrayList<>();
    void rewind() { points.clear(); }
    void moveTo(float x, float y) { points.add(new Point(x, y)); }
    void lineTo(float x, float y) { points.add(new Point(x, y)); }
}
class Canvas {
    List<Point> points;
    int arcs, paths, rgb, alpha;
    float start, sweep, arcWidth;
    void drawArc(RectF rect, float start, float sweep, boolean center, Paint paint) {
        arcs++; this.start = start; this.sweep = sweep; arcWidth = rect.width(); capture(paint);
    }
    void drawPath(Path path, Paint paint) { paths++; points = List.copyOf(path.points); capture(paint); }
    void capture(Paint paint) { rgb = paint.getColor() & 0xffffff; alpha = paint.getAlpha(); }
    void drawLine(float x, float y, float endX, float endY, Paint paint) {}
    void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {}
    void drawText(String text, float x, float y, Paint paint) {}
    int save() { return 1; }
    void restore() {}
    void restoreToCount(int count) {}
    void translate(float x, float y) {}
    void rotate(float degrees, float... pivot) {}
    void scale(float x, float y, float... pivot) {}
}
class Rect {
    int left, top, right, bottom;
    int centerX() { return (left + right) / 2; }
    int centerY() { return (top + bottom) / 2; }
}
class RectF {
    float left, top, right, bottom;
    RectF() {}
    RectF(float l, float t, float r, float b) { set(l, t, r, b); }
    void set(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }
    float width() { return right - left; }
    float height() { return bottom - top; }
    float centerX() { return (left + right) / 2; }
    float centerY() { return (top + bottom) / 2; }
}
class Paint {
    static final int ANTI_ALIAS_FLAG = 1;
    enum Cap { ROUND }
    enum Style { STROKE, FILL_AND_STROKE }
    private int color;
    private float stroke;
    Paint(int flags) {}
    int getColor() { return color; }
    int getAlpha() { return color >>> 24; }
    float getStrokeWidth() { return stroke; }
    void setColor(int color) { this.color = color; }
    void setAlpha(int alpha) { color = (alpha << 24) | (color & 0xffffff); }
    void setStrokeWidth(float width) { stroke = width; }
    void setStrokeCap(Cap cap) {}
    void setStyle(Style style) {}
    void setColorFilter(ColorFilter filter) {}
    void setShader(Shader shader) {}
}
class TextPaint extends Paint {
    TextPaint(int flags) { super(flags); }
    void setTypeface(Object typeface) {}
    void setTextSize(float size) {}
    float measureText(String s) { return s.length(); }
}
class Drawable {
    private final Rect bounds = new Rect();
    Rect getBounds() { return bounds; }
    public void setBounds(int l, int t, int r, int b) { bounds.left = l; bounds.top = t; bounds.right = r; bounds.bottom = b; }
    public void setAlpha(int alpha) {}
    public void setColorFilter(ColorFilter filter) {}
    public int getOpacity() { return 0; }
    public int getIntrinsicWidth() { return 0; }
    public int getIntrinsicHeight() { return 0; }
    public int getMinimumWidth() { return 0; }
    public int getMinimumHeight() { return 0; }
    public void invalidateSelf() {}
    public void draw(Canvas canvas) {}
}
class Matrix {
    void reset() {}
    void setTranslate(float x, float y) {}
    void postTranslate(float x, float y) {}
}
class Shader { void setLocalMatrix(Matrix matrix) {} }
class LinearGradient extends Shader {}
class ColorFilter {}
class PorterDuff { enum Mode { MULTIPLY } }
class PorterDuffColorFilter extends ColorFilter { PorterDuffColorFilter(int color, PorterDuff.Mode mode) {} }
class PixelFormat { static final int TRANSPARENT = 0; }
class SystemClock {
    static long now;
    static long uptimeMillis() { return now; }
}
class DecelerateInterpolator { float getInterpolation(float t) { return 1 - (1 - t) * (1 - t); } }
class CubicBezierInterpolator {
    static final DecelerateInterpolator EASE_BOTH = new DecelerateInterpolator();
}
class AndroidUtilities {
    static int dp(float value) { return (int) Math.ceil(value); }
    static Object bold() { return null; }
    static int getColorDistance(int a, int b) { return 50000; }
    static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
class SharedConfig {
    static boolean loaderWaveAccent;
    static int loaderWaveDensity = 6, loaderWaveAmplitude = 70, loaderWaveSpeed = 50;
}
class MessageDrawable {
    boolean hasGradient() { return false; }
    Shader getGradientShader() { return null; }
    Matrix getMatrix() { return null; }
    void applyMatrixScale() {}
    int getTopY() { return 0; }
}
class Theme {
    static Path[] chat_updatePath, chat_filePath;
    static Drawable chat_flameIcon, chat_gifIcon;
    static final int key_windowBackgroundWhiteBlueText = 0;
    static int getColor(int key) { return 0xff3a94ff; }
    static Theme getCurrentTheme() { return new Theme(); }
    ThemeAccent getAccent(boolean value) { return null; }
    static class ThemeAccent { int accentColor; }
    static class PlayPauseAnimator { void draw(Canvas canvas, Paint paint, float ms) {} }
    static final PlayPauseAnimator playPauseAnimator = new PlayPauseAnimator();
}
"""
