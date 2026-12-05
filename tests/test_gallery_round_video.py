"""Gallery circles rotate and center-crop the encoded pixels, not the decoder's already rotated view."""
import re
import shutil
import subprocess
from pathlib import Path

import pytest


TELEGRAM = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram"


def test_only_gallery_round_matrix_owns_decoder_rotation():
    converter = (TELEGRAM / "messenger/video/MediaCodecVideoConvertor.java").read_text(encoding="utf-8")
    decoder_input = converter.split("MediaFormat videoFormat = extractor.getTrackFormat(videoIndex);")[1].split(
        "decoder.configure(videoFormat, outputSurface.getSurface(), null, 0);"
    )[0]
    decoder_input = re.sub(r"//[^\n]*", "", decoder_input)
    assert re.search(
        r"if \(isRound && cropState != null && cropState\.useMatrix != null\)\s*\{\s*"
        r"videoFormat\.setInteger\(MediaFormat\.KEY_ROTATION, 0\);\s*\}", decoder_input
    )
    assert decoder_input.count("MediaFormat.KEY_ROTATION") == 1


def test_gallery_round_crop_keeps_orientation_and_pixel_proportions(tmp_path):
    if not shutil.which("java"):
        pytest.skip("JDK needed to exercise the Java crop")
    viewer = (TELEGRAM / "ui/PhotoViewer.java").read_text(encoding="utf-8")
    start = viewer.index("private void oeApplyRoundVideoInfo(")
    apply_crop = viewer[start:viewer.index("\n    }", start) + len("\n    }")]
    source = tmp_path / "GalleryRoundCropCases.java"
    source.write_text("""
import java.awt.geom.AffineTransform;

class GalleryRoundCropCases {
    // Android Matrix post* operations left-multiply the accumulated transform.
    static class Matrix extends AffineTransform {
        void postTranslate(float x, float y) { preConcatenate(getTranslateInstance(x, y)); }
        void postScale(float x, float y) { preConcatenate(getScaleInstance(x, y)); }
        void postRotate(int angle) { preConcatenate(getQuadrantRotateInstance(angle / 90)); }
        void postRotate(int angle, float x, float y) {
            preConcatenate(getQuadrantRotateInstance(angle / 90, x, y));
        }
    }
    static class MediaController {
        static class CropState {
            Matrix useMatrix;
            int transformWidth, transformHeight;
        }
    }
    static class VideoEditedInfo {
        int rotationValue, originalWidth, originalHeight, resultWidth, resultHeight, bitrate;
        long estimatedSize, estimatedDuration;
        boolean roundVideo;
        MediaController.CropState cropState;
    }
    static class SystemUtils {
        static int getRoundVideoResolution() { return 384; }
        static int getRoundVideoBitrate() { return 1000; }
    }
""" + apply_crop + """

    static void closeTo(double actual, double expected) {
        if (Math.abs(actual - expected) > 0.001) {
            throw new AssertionError("expected=" + expected + ", actual=" + actual);
        }
    }

    public static void main(String[] args) {
        int[][] axes = {{1, 0, 0, 1}, {0, 1, -1, 0}, {-1, 0, 0, -1}, {0, -1, 1, 0}};
        for (int[] image : new int[][] {{1920, 1080}, {1080, 1920}, {512, 512}}) {
            for (int n = 0; n < 4; n++) {
                var info = new VideoEditedInfo();
                int w = info.originalWidth = image[0], h = info.originalHeight = image[1];
                info.rotationValue = n * 90;
                new GalleryRoundCropCases().oeApplyRoundVideoInfo(info);
                if (!info.roundVideo || info.resultWidth != 384 || info.resultHeight != 384
                        || info.cropState.transformWidth != 384 || info.cropState.transformHeight != 384) {
                    throw new AssertionError("not a square round video");
                }
                double x = w / 2.0, y = h / 2.0;
                double[] points = {x, y, x + 100, y, x, y + 100};
                info.cropState.useMatrix.transform(points, 0, points, 0, 3);
                closeTo(points[0], 192);
                closeTo(points[1], 192);
                // Equal source-pixel spans stay equal and turn clockwise exactly once.
                double span = 100.0 * 384 / Math.min(w, h);
                for (int i = 0; i < 4; i++) {
                    closeTo(points[i + 2] - 192, span * axes[n][i]);
                }
            }
        }
    }
}
""", encoding="utf-8")
    result = subprocess.run(["java", "-Xmx128m", "-XX:+UseSerialGC", str(source)],
                            capture_output=True, text=True, timeout=30)
    assert result.returncode == 0, result.stdout + result.stderr
