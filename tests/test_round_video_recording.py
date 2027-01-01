"""Run the lens/FPS policies and the real MP4 writer on a JVM, without a camera or emulator."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess

import pytest


JAVA = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"
CAMERA = JAVA / "app/exteraless/camera"
RECORDER = JAVA / "org/telegram/utils/recorder/round"
VIDEO = JAVA / "org/telegram/messenger/video"
COMPONENTS = JAVA / "org/telegram/ui/Components"


def run(*args):
    result = subprocess.run(args, text=True, capture_output=True, timeout=45)
    assert result.returncode == 0, result.stdout + result.stderr
    return result.stdout


def compile_java(root, sources, stubs, classpath=None):
    if not shutil.which("javac") or not shutil.which("java"):
        pytest.skip("JDK needed to exercise the Java recorder")
    for name, contents in stubs.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(contents, encoding="utf-8")
    options = ["-cp", str(classpath)] if classpath else []
    run("javac", "-encoding", "UTF-8", "-d", root, *options, *sources, *root.rglob("*.java"))


RANGE = """package android.util;
public record Range<T>(T lower, T upper) {
    public T getLower() { return lower; }
    public T getUpper() { return upper; }
}"""


@pytest.fixture(scope="module")
def camera_classes(tmp_path_factory):
    root = tmp_path_factory.mktemp("round-video-cameras")
    compile_java(root, [CAMERA / "RoundVideoRearLenses.java", RECORDER / "RoundVideoFps.java"], {
        "android/util/Range.java": RANGE,
        "android/util/Size.java": "package android.util; public record Size(int getWidth, int getHeight) {}",
        "android/util/SizeF.java": "package android.util; public record SizeF(float getWidth, float getHeight) {}",
        "android/graphics/Rect.java": "package android.graphics; public record Rect(int width, int height) {}",
        "android/graphics/SurfaceTexture.java": "package android.graphics; public class SurfaceTexture {}",
        "android/os/Build.java": """package android.os;
            public class Build {
                public static class VERSION { public static int SDK_INT = 36; }
                public static class VERSION_CODES { public static final int P = 28, R = 30; }
            }""",
        "android/hardware/camera2/CameraAccessException.java": """package android.hardware.camera2;
            public class CameraAccessException extends Exception {}""",
        "android/hardware/camera2/CameraManager.java": """package android.hardware.camera2;
            import java.util.*;
            public class CameraManager {
                private final String[] ids;
                private final Map<String, CameraCharacteristics> cameras;
                public CameraManager(String[] ids, Map<String, CameraCharacteristics> cameras) {
                    this.ids = ids; this.cameras = cameras;
                }
                public String[] getCameraIdList() throws CameraAccessException { return ids; }
                public CameraCharacteristics getCameraCharacteristics(String id) throws CameraAccessException {
                    if (!cameras.containsKey(id)) throw new CameraAccessException();
                    return cameras.get(id);
                }
            }""",
        "android/hardware/camera2/params/StreamConfigurationMap.java": """package android.hardware.camera2.params;
            import android.util.Size;
            public class StreamConfigurationMap {
                public Size[] getOutputSizes(Class<?> target) { return new Size[]{new Size(1280, 720)}; }
            }""",
        "android/hardware/camera2/CameraCharacteristics.java": """package android.hardware.camera2;
            import android.graphics.Rect;
            import android.hardware.camera2.params.StreamConfigurationMap;
            import android.util.*;
            import java.util.*;
            public class CameraCharacteristics {
                public static final int LENS_FACING_BACK = 1;
                public static final class Key<T> {}
                public static final Key<Integer> LENS_FACING = new Key<>();
                public static final Key<StreamConfigurationMap> SCALER_STREAM_CONFIGURATION_MAP = new Key<>();
                public static final Key<Range<Float>> CONTROL_ZOOM_RATIO_RANGE = new Key<>();
                public static final Key<float[]> LENS_INFO_AVAILABLE_FOCAL_LENGTHS = new Key<>();
                public static final Key<SizeF> SENSOR_INFO_PHYSICAL_SIZE = new Key<>();
                public static final Key<Size> SENSOR_INFO_PIXEL_ARRAY_SIZE = new Key<>();
                public static final Key<Rect> SENSOR_INFO_ACTIVE_ARRAY_SIZE = new Key<>();
                private final Set<String> physical;
                private final Map<Key<?>, Object> values = new HashMap<>();
                public CameraCharacteristics(String... ids) { physical = Set.of(ids); }
                public <T> void put(Key<T> key, T value) { values.put(key, value); }
                @SuppressWarnings("unchecked") public <T> T get(Key<T> key) { return (T) values.get(key); }
                public Set<String> getPhysicalCameraIds() { return physical; }
            }""",
        "RearLensCases.java": REAR_LENS_CASES,
        "FrameRateCases.java": FRAME_RATE_CASES,
    })
    return root


def test_select_rear_lenses_directly_and_skip_refused_endpoints(camera_classes):
    run("java", "-cp", camera_classes, "app.exteraless.camera.RearLensCases", "physical")


def test_logical_only_camera_does_not_invent_telephoto(camera_classes):
    run("java", "-cp", camera_classes, "app.exteraless.camera.RearLensCases", "logical")


def test_separate_rear_camera_ids_work_without_logical_multicamera(camera_classes):
    run("java", "-cp", camera_classes, "app.exteraless.camera.RearLensCases", "separate")


def test_alternate_logical_group_exposes_its_physical_rear_lenses(camera_classes):
    run("java", "-cp", camera_classes, "app.exteraless.camera.RearLensCases", "groups")


def test_logical_lens_requires_capture_metadata_not_just_accepted_zoom(camera_classes):
    run("java", "-cp", camera_classes, "app.exteraless.camera.RearLensCases", "verify")


def test_fps_and_stream_duration_are_independent_for_each_lens(camera_classes):
    run("java", "-cp", camera_classes, "org.telegram.utils.recorder.round.FrameRateCases")


REAR_LENS_CASES = """package app.exteraless.camera;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.util.*;
import java.util.*;
import static android.hardware.camera2.CameraCharacteristics.*;

public class RearLensCases {
    static CameraCharacteristics cam(float focal, float min, String... physicalIds) {
        var c = new CameraCharacteristics(physicalIds);
        c.put(LENS_FACING, LENS_FACING_BACK);
        c.put(SCALER_STREAM_CONFIGURATION_MAP, new StreamConfigurationMap());
        c.put(LENS_INFO_AVAILABLE_FOCAL_LENGTHS, new float[]{focal});
        c.put(SENSOR_INFO_PHYSICAL_SIZE, new SizeF(8, 6));
        c.put(CONTROL_ZOOM_RATIO_RANGE, new Range<Float>(min, 12f));
        return c;
    }
    static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    public static void main(String[] args) throws Exception {
        var main = cam(4, 1);
        var wide = cam(2.4f, 1);
        var tele = cam(12, 1);
        var rejected = new HashSet<String>();
        if (args[0].equals("logical")) {
            var map = Map.of("0", cam(4, .64f, "inaccessible"));
            var lenses = RoundVideoRearLenses.read(new CameraManager(new String[]{"0"}, map), s -> {});
            check(lenses.availableCount(rejected) == 2, "Zoom-out must work even without physical metadata");
            var endpoint = lenses.atRatio(.64f).endpoints().get(0);
            check(endpoint.zoomRatio == .64f, "Preserve the HAL zoom-out limit");
            check(!endpoint.matchesLogicalResult(null, null, null), "A request alone doesn't demonstrate zoom-out");
            check(!endpoint.matchesLogicalResult(null, null, 1f), "Refuse clamped zoom-out");
            check(endpoint.matchesLogicalResult(null, null, .64f), "Use the reported wider field of view");
            check(lenses.atRatio(2f) == null, "Digital zoom isn't another lens");
            return;
        }
        if (args[0].equals("separate")) {
            Build.VERSION.SDK_INT = 27;
            // Use both focal length AND sensor size. A fixed 0.5x/0.6x won't fit this device.
            wide.put(SENSOR_INFO_PHYSICAL_SIZE, new SizeF(9, 6.9f));
            var map = Map.of("0", main, "2", tele, "3", wide);
            var lenses = RoundVideoRearLenses.read(new CameraManager(new String[]{"0", "2", "3"}, map), s -> {});
            check(lenses.availableCount(rejected) == 3, "Sort separate IDs by optics, not by ID");
            check(lenses.widest().endpoints().get(0).key().equals("3"), "Expected the wider separate camera");
            check(Math.abs(lenses.widest().ratio - 0.521739f) < .001f, "Compute ultrawide from its field of view");
            check(lenses.atRatio(lenses.selectableRatios(rejected)[0]) == lenses.widest(), "Tap computed ultrawide stop");
            check(lenses.atRatio(1f) == lenses.main, "Wide -> main via 1x");
            return;
        }
        if (args[0].equals("groups")) {
            var map = Map.of("0", main, "8", cam(4, 1, "2", "3"), "2", tele, "3", wide);
            var lenses = RoundVideoRearLenses.read(new CameraManager(new String[]{"0", "8"}, map), s -> {});
            check(lenses.availableCount(rejected) == 3, "A separate logical group can also have rear lenses");
            check(lenses.main.endpoints().get(0).key().equals("0"), "Keep the normal camera at 1x");
            check(lenses.widest().endpoints().get(0).key().equals("8/3"), "Pin wide on its own parent");
            check(lenses.atRatio(3f).endpoints().get(0).key().equals("8/2"), "Pin tele on its own parent");
            return;
        }
        if (args[0].equals("verify")) {
            // Android can publish optics for a physical camera without allowing private outputs.
            tele.put(SCALER_STREAM_CONFIGURATION_MAP, null);
            wide.put(SCALER_STREAM_CONFIGURATION_MAP, null);
            var map = Map.of("0", cam(4, .58f, "5", "2", "3"), "5", main, "2", tele, "3", wide);
            var lenses = RoundVideoRearLenses.read(new CameraManager(new String[]{"0"}, map), s -> {});
            var t = lenses.atRatio(3f).endpoints().get(0);
            check(t.usesLogicalZoom() && t.physicalId == null, "No pinned stream without a stream map");
            check(!t.matchesLogicalResult("5", 12f, t.zoomRatio), "Wrong active ID overrides focal length");
            check(!t.matchesLogicalResult(null, 4f, t.zoomRatio), "Don't accept a crop from the main sensor");
            check(!t.matchesLogicalResult(null, null, t.zoomRatio), "A zoom result alone isn't a tele lens");
            check(t.matchesLogicalResult("2", null, t.zoomRatio), "Accept verified tele sensor");
            check(t.matchesLogicalResult(null, 12f, t.zoomRatio), "Accept unique focal length if no ID is published");
            var w = lenses.atRatio(.58f).endpoints().get(0);
            check(!w.matchesLogicalResult("5", 2.4f, .58f), "Reject known wrong ultrawide ID");
            check(!w.matchesLogicalResult("3", 2.4f, 1f), "Reject ignored zoom-out even with the right ID");
            check(w.matchesLogicalResult("3", 2.4f, .58f), "Accept verified ultrawide");
            return;
        }
        // Some logical cameras report the wide sensor's optics, not those at 1x.
        var logical = cam(2.4f, .6f, "5", "2", "3");
        var map = Map.of("0", logical, "5", main, "2", tele, "3", wide);
        var lenses = RoundVideoRearLenses.read(new CameraManager(new String[]{"5", "3", "0"}, map), s -> {});
        var w = lenses.widest();
        check(lenses.availableCount(rejected) == 3, "Deduplicate logical and physical versions of wide");
        check(Math.abs(w.ratio - .6f) < .01f, "Use the normal sensor as the 1x baseline");
        check(lenses.atRatio(1f) == lenses.main, "Wide -> main");
        var t = lenses.atRatio(3f);
        check(Math.abs(t.ratio - 3f) < .01f, "Main -> optical telephoto");
        check(lenses.atRatio(.6f) == w, "Telephoto -> wide");
        check(w.endpoints().get(0).key().equals("3"), "Try a standalone camera before zooming");
        check(w.endpoints().get(1).key().equals("0/3"), "Then try pinned physical output");
        rejected.add("3");
        rejected.add("0/3");
        check(w.isAvailable(rejected), "Try logical zoom if both physical routes fail");
        rejected.add(w.endpoints().get(2).key());
        check(lenses.availableCount(rejected) == 2, "Only remove the rejected lens");
        check(Arrays.equals(lenses.selectableRatios(rejected), new float[]{1f, 3f}), "Keep main and tele buttons");
    }
}"""


FRAME_RATE_CASES = """package org.telegram.utils.recorder.round;
import android.util.Range;

public class FrameRateCases {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    @SafeVarargs static Range<Integer>[] ranges(Range<Integer>... values) { return values; }
    public static void main(String[] args) {
        var fixed60 = new Range<Integer>(60, 60);
        var auto60 = new Range<Integer>(30, 60);
        var standard = new Range<Integer>(15, 30);
        var front = ranges(standard);
        var back = ranges(auto60, fixed60, standard, new Range<Integer>(120, 120));
        check(RoundVideoFps.chooseRange(front, 60, null) == null);
        check(RoundVideoFps.chooseRange(front, 30, null).equals(standard));
        check(RoundVideoFps.chooseRange(back, 60, null).equals(fixed60));
        check(RoundVideoFps.chooseRange(back, 60, ranges(auto60)).equals(auto60));
        check(RoundVideoFps.chooseRange(back, 60, front) == null);
        check(RoundVideoFps.canRunAt60(16_666_667));
        check(RoundVideoFps.canRunAt60(16_683_351));
        check(!RoundVideoFps.canRunAt60(0));
        check(!RoundVideoFps.canRunAt60(20_000_000));
        check(!RoundVideoFps.canRunAt60(33_333_333));
    }
}"""


def java_method(source, signature):
    start = source.index(signature)
    depth = 0
    for i in range(source.index("{", start), len(source)):
        if source[i] == "{":
            depth += 1
        elif source[i] == "}":
            depth -= 1
            if not depth:
                return source[start:i + 1]
    raise AssertionError(signature)


def test_extera_zoom_stops_are_bounded_and_taps_select_the_requested_zoom(tmp_path):
    source = (CAMERA / "CameraZoomSliderView.java").read_text(encoding="utf-8")
    methods = "\n".join(java_method(source, signature) for signature in (
        "private int findToggleSegment(", "private void selectToggle(",
        "private static float[] sanitizeStops(",
    ))
    compile_java(tmp_path, [], {"ZoomTaps.java": """
        import java.util.*;
        class ZoomTaps {
            float[] toggleStops = {.5f, 1f, 3f};
            int selectedToggleIndex = 1;
            boolean selectedShowsStopValue = true;
            final List<Float> taps = new ArrayList<>();
            void animateZoomTo(float zoom, boolean notify, int index) { taps.add(zoom); }
            METHODS
            public static void main(String[] args) {
                var slider = new ZoomTaps();
                slider.selectToggle(-1);
                slider.selectToggle(3);
                slider.selectToggle(1);
                assert slider.taps.isEmpty();
                slider.selectToggle(0);
                slider.selectToggle(2);
                slider.selectedShowsStopValue = false;
                slider.selectToggle(1);
                assert slider.taps.equals(List.of(.5f, 3f, 1f));
                assert slider.findToggleSegment(2.5f) == 1;
                assert Arrays.equals(sanitizeStops(new float[]{3, 1, 1, Float.NaN, -1, .5f, 99}, .5f, 3), new float[]{.5f, 1, 3});
                assert sanitizeStops(null, 1, 3).length == 0;
            }
        }
    """.replace("METHODS", methods)})
    run("java", "-ea", "-cp", tmp_path, "ZoomTaps")


def test_extera_zoom_binds_all_three_camera_backends():
    source = (CAMERA / "CameraZoomSliderView.java").read_text(encoding="utf-8")
    configuration = java_method(source, "public void setZoomConfiguration(")
    assert "Float.isFinite(min)" in configuration and "max <= min" in configuration
    assert "toggleStops = sanitizeStops(toggles, min, max)" in configuration
    slider = (CAMERA / "InstantCameraZoomSlider.java").read_text(encoding="utf-8")
    for session in ("CameraXSession", "Camera2Session", "CameraSession"):
        assert f"public void bindSession({session} session" in slider
    binding = java_method(slider, "private void tryBind(")
    assert all(f"case {backend}:" in binding for backend in ("CAMERA_X", "CAMERA_2", "CAMERA_1"))
    assert "retryBinding()" in binding


@pytest.fixture(scope="module")
def mp4_classes(tmp_path_factory):
    if not shutil.which("ffprobe"):
        pytest.skip("ffprobe needed to measure actual MP4 packet PTS")
    gradle_home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    cache = gradle_home / "caches/modules-2/files-2.1"
    jars = sorted((cache / "com.googlecode.mp4parser/isoparser").glob("*/*/isoparser-*.jar"))
    aspectj = sorted((cache / "org.aspectj/aspectjrt").glob("*/*/aspectjrt-*.jar"))
    if not jars or not aspectj:
        pytest.skip("Build the Android app once to cache its existing isoparser dependency")
    jar = jars[-1]
    codec_constants = sorted(set(re.findall(r"CodecProfileLevel\.(\w+)", (VIDEO / "Track.java").read_text(encoding="utf-8"))))
    root = tmp_path_factory.mktemp("round-video-mp4")
    compile_java(root, [RECORDER / "RoundVideoMp4Writer.java", RECORDER / "RoundVideoFps.java", *(
        VIDEO / (name + ".java") for name in ("MP4Builder", "Mp4Movie", "Track", "Sample")
    )], {
        "android/util/Range.java": RANGE,
        "android/util/Log.java": "package android.util; public class Log {}",
        "androidx/annotation/NonNull.java": "package androidx.annotation; public @interface NonNull {}",
        "androidx/annotation/Nullable.java": "package androidx.annotation; public @interface Nullable {}",
        "android/media/MediaCodec.java": """package android.media;
            public class MediaCodec {
                public static final int BUFFER_FLAG_SYNC_FRAME = 1;
                public static class BufferInfo {
                    public int offset, size, flags;
                    public long presentationTimeUs;
                    public void set(int offset, int size, long pts, int flags) {
                        this.offset = offset; this.size = size; this.presentationTimeUs = pts; this.flags = flags;
                    }
                }
            }""",
        "android/media/MediaCodecInfo.java": "package android.media; public class MediaCodecInfo {"
        "public static class CodecProfileLevel {" + "".join(
            f"public static final int {name} = {i};" for i, name in enumerate(codec_constants, 1)
        ) + "}}",
        "android/media/MediaFormat.java": """package android.media;
            import java.nio.ByteBuffer;
            import java.util.HashMap;
            public class MediaFormat {
                public static final String KEY_WIDTH = "width", KEY_HEIGHT = "height", KEY_MIME = "mime",
                    KEY_SAMPLE_RATE = "sample-rate", KEY_CHANNEL_COUNT = "channel-count";
                private final HashMap<String,Object> map = new HashMap<>();
                public void set(String key, Object value) { map.put(key, value); }
                public boolean containsKey(String key) { return map.containsKey(key); }
                public int getInteger(String key) { return (Integer) map.get(key); }
                public String getString(String key) { return (String) map.get(key); }
                public ByteBuffer getByteBuffer(String key) { return (ByteBuffer) map.get(key); }
            }""",
        "org/telegram/messenger/AndroidUtilities.java": """package org.telegram.messenger;
            import java.io.*;
            import java.nio.file.*;
            public class AndroidUtilities {
                public static void copyFile(File from, File to) throws IOException {
                    Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            }""",
        "org/telegram/messenger/video/HevcDecoderConfigurationRecord.java": """package org.telegram.messenger.video;
            import com.coremedia.iso.boxes.sampleentry.VisualSampleEntry;
            import java.io.IOException;
            import java.nio.ByteBuffer;
            import java.util.List;
            class HevcDecoderConfigurationRecord {
                static VisualSampleEntry parseFromCsd(List<ByteBuffer> csd) throws IOException {
                    throw new AssertionError("Round video must use AVC");
                }
            }""",
        "org/telegram/utils/recorder/round/RoundVideoDisplayLog.java": "package org.telegram.utils.recorder.round; class RoundVideoDisplayLog { void onVideoSample(long sourceUs, long outputUs) {} }",
        "org/telegram/utils/recorder/round/RoundVideoDiagnostics.java": """package org.telegram.utils.recorder.round;
            class RoundVideoDiagnostics {
                void log(String message) {}
                void error(String message, Exception e) { throw new AssertionError(message, e); }
            }""",
        "Mp4Cadence.java": MP4_CADENCE,
    }, jar)
    return os.pathsep.join(map(str, (root, jar, aspectj[-1])))


def packet_pts(path):
    probe = json.loads(run("ffprobe", "-v", "error", "-select_streams", "v", "-show_entries",
                           "stream=codec_name:packet=pts_time", "-of", "json", path))
    assert probe["streams"] == [{"codec_name": "h264"}]
    return [float(packet["pts_time"]) for packet in probe["packets"]]


def check_cadence(pts, rate):
    assert len(pts) > 30
    for a, b in zip(pts, pts[1:]):
        assert b - a == pytest.approx(1 / rate, abs=0.00005)
    assert (len(pts) - 1) / (pts[-1] - pts[0]) == pytest.approx(rate, abs=0.02)


@pytest.mark.parametrize(("first_rate", "next_rate"), [(30, 60), (60, 30), (60, 60)])
def test_mp4_pts_survive_lens_switch_and_pause(mp4_classes, tmp_path, first_rate, next_rate):
    output, preview = tmp_path / "round.mp4", tmp_path / "pause.mp4"
    run("java", "-cp", mp4_classes, "org.telegram.utils.recorder.round.Mp4Cadence",
        output, preview, str(first_rate), str(next_rate))
    pts = packet_pts(output)
    paused_pts = packet_pts(preview)
    first_end = first_rate * 2
    pause = first_end + next_rate * 2
    assert len(pts) == pause + 120
    assert len(paused_pts) == pause
    # A nominal 60 fps codec must not fabricate 60 fps on the slower lens.
    check_cadence(pts[2:first_end], first_rate)
    check_cadence(pts[first_end + 2:pause], next_rate)
    check_cadence(pts[pause + 2:], 60)
    assert 0 < pts[pause] - pts[pause - 1] < 0.035
    assert paused_pts[:-1] == pytest.approx(pts[:pause - 1], abs=0.00005)


MP4_CADENCE = """package org.telegram.utils.recorder.round;
import android.media.MediaCodec;
import android.media.MediaFormat;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.HexFormat;

public class Mp4Cadence {
    // One valid black 32x32 H.264 IDR and its SPS/PPS; we vary timestamps independently.
    static final byte[] IDR = HexFormat.of().parseHex("0000000165888404bffef7addf814dc32b356bb7ddb74fc1");
    static MediaFormat avc() {
        var format = new MediaFormat();
        format.set("width", 32);
        format.set("height", 32);
        format.set("mime", "video/avc");
        format.set("frame-rate", 60);
        format.set("csd-0", ByteBuffer.wrap(HexFormat.of().parseHex("000000016764000aacb212d80880000003008000003c47891324")));
        format.set("csd-1", ByteBuffer.wrap(HexFormat.of().parseHex("0000000168ebc3cb22c0")));
        return format;
    }
    static void frames(RoundVideoMp4Writer writer, int rate, long sourcePts, long timelineOffset) throws Exception {
        for (int i = 0; i < rate * 2; i++) {
            var info = new MediaCodec.BufferInfo();
            info.set(0, IDR.length, sourcePts + Math.round(i * 1_000_000d / rate), MediaCodec.BUFFER_FLAG_SYNC_FRAME);
            writer.writeSample(true, ByteBuffer.wrap(IDR), info, timelineOffset);
        }
    }
    public static void main(String[] args) throws Exception {
        var writer = new RoundVideoMp4Writer(new File(args[0]), 32, false, false, new RoundVideoDiagnostics(), size -> {});
        writer.setEncoderFrameRate(60);
        writer.setTrackFormat(true, avc());
        frames(writer, Integer.parseInt(args[2]), 42_000, 0);
        frames(writer, Integer.parseInt(args[3]), 2_042_000, 0);
        writer.createPreview(new File(args[1]));
        writer.setTrackFormat(true, avc());
        frames(writer, 60, 9_000, writer.getDurationMs() * 1000);
        writer.finish();
    }
}"""

SWITCH_TIMING_STUBS = {
    "android/app/Activity.java": "package android.app;\npublic class Activity { public static final int MODE_PRIVATE = 0; }",
    "android/content/Context.java": "package android.content;\npublic class Context {\n    public SharedPreferences prefs;\n    public SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }\n}",
    "android/content/SharedPreferences.java": """package android.content;
public interface SharedPreferences {
    String getString(String key, String def);
    Editor edit();
    interface Editor {
        Editor putString(String key, String value);
        void apply();
    }
}""",
    "androidx/annotation/NonNull.java": "package androidx.annotation;\npublic @interface NonNull {}",
    "org/telegram/messenger/ApplicationLoader.java": "package org.telegram.messenger;\nimport android.content.Context;\npublic class ApplicationLoader { public static Context applicationContext; }",
    "org/telegram/utils/recorder/round/RoundVideoSession.java": "package org.telegram.utils.recorder.round;\npublic class RoundVideoSession { public enum CameraFacing { FRONT, BACK } }",
    "org/telegram/utils/recorder/round/SwitchTimingSmoke.java": """package org.telegram.utils.recorder.round;

import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.Map;
import org.telegram.messenger.ApplicationLoader;

public class SwitchTimingSmoke {
    static class Prefs implements SharedPreferences {
        final Map<String, String> values = new HashMap<>();
        public String getString(String key, String def) { return values.getOrDefault(key, def); }
        public Editor edit() {
            return new Editor() {
                public Editor putString(String key, String value) { values.put(key, value); return this; }
                public void apply() {}
            };
        }
    }

    public static void main(String[] args) {
        Prefs prefs = new Prefs();
        android.content.Context context = new android.content.Context();
        context.prefs = prefs;
        ApplicationLoader.applicationContext = context;

        RoundVideoSession.CameraFacing front = RoundVideoSession.CameraFacing.FRONT;
        RoundVideoSession.CameraFacing back = RoundVideoSession.CameraFacing.BACK;

        // the Pixel 10 Pro crash: a same-facing switch (rear lens change, reopen after an error)
        // reached the timing store and threw IllegalArgumentException on the GL thread
        if (RoundVideoSwitchTimingStore.getAverageMs(front, front) <= 0) throw new AssertionError("same-facing estimate");
        if (RoundVideoSwitchTimingStore.recordAndGetAverageMs(back, back, 500) <= 0) throw new AssertionError("same-facing estimate");

        // real switches still measure their own directions, and same-facing runs stay out of them
        if (RoundVideoSwitchTimingStore.recordAndGetAverageMs(front, back, 700) != 700) throw new AssertionError("front->back");
        RoundVideoSwitchTimingStore.recordAndGetAverageMs(front, back, 800);
        if (RoundVideoSwitchTimingStore.recordAndGetAverageMs(back, front, 400) != 400) throw new AssertionError("back->front");
    }
}""",
}


def test_switch_timing_survives_same_facing_camera_switch(tmp_path):
    if not shutil.which("javac") or not shutil.which("java"):
        pytest.skip("JDK needed to exercise the Java recorder")
    root = tmp_path / "switch-timing"
    root.mkdir()
    compile_java(root, [RECORDER / "RoundVideoSwitchTimingStore.java"], SWITCH_TIMING_STUBS)
    run("java", "-cp", str(root), "org.telegram.utils.recorder.round.SwitchTimingSmoke")
