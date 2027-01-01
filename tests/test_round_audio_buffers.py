"""The recorders' audio buffers are bounded and their codecs released: the real code runs against fake devices."""
import re

import pytest

from test_chat_profile_transition_frames import UI, run_java

ROUND = UI / "Components/InstantCameraView.java"
STORY = UI.parent / "messenger/camera/CameraView.java"

HARNESS = r"""
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;

class RoundAudioTest {
    static final int audioSampleRate = 48000, MSG_AUDIOFRAME_AVAILABLE = 3, MSG_STOP_RECORDING = 1, ENCODER_SEND_CANCEL = 0;
    static final Object recordingGuid = null, currentAccount = null;
    static String mode;
    static int created;

    static class BuildVars { static final boolean LOGS_ENABLED = true; }
    static class FileLog { static void d(String s) {} static void e(Object o) { if (o instanceof Throwable) ((Throwable) o).printStackTrace(); } }
    static class AndroidUtilities { static void runOnUIThread(Runnable r) {} }
    static class NotificationCenter { static final int recordProgressChanged = 0; static NotificationCenter getInstance(Object a) { return null; } void postNotificationName(Object... a) {} }
    static class SystemClock { static long elapsedRealtime() { return System.nanoTime() / 1000000; } }
    static class AudioTimestamp { static final int TIMEBASE_MONOTONIC = 0; long nanoTime, framePosition; }

    static class AudioRecord {
        static final int RECORDSTATE_STOPPED = 1;
        int state = 3, stopReads; long frames;
        int getChannelCount() { return 1; }
        int getRecordingState() { return state; }
        void stop() { state = 1; }
        void release() {}
        void getTimestamp(AudioTimestamp t, int base) { t.framePosition = frames; t.nanoTime = 1_000_000_000L + frames * 1_000_000_000L / 48000; }
        int read(ByteBuffer b, int size) {
            if (state == 1) return 0;
            if (mode.equals("read-error")) return -3;
            // 40 times faster than real time
            try { Thread.sleep(0, 500_000); } catch (InterruptedException e) {}
            frames += size / 2;
            return size;
        }
    }

    static class MediaCodec {
        static final int BUFFER_FLAG_END_OF_STREAM = 4;
        int queued, waiting; boolean eos; long bytes;
        ByteBuffer in = ByteBuffer.allocate(20480);
        int dequeueInputBuffer(long us) throws Exception {
            if (mode.equals("encoder-stuck")) { Thread.sleep(0, 200_000); return -1; }
            if (waiting >= 4) { Thread.sleep(us / 1000); return -1; } // needs its output drained
            in.clear();
            return 0;
        }
        ByteBuffer getInputBuffer(int i) { return in; }
        void queueInputBuffer(int i, int o, int size, long time, int flags) {
            if (eos) throw new IllegalStateException("input after the end of the stream");
            queued++; waiting++; bytes += size; eos = (flags & 4) != 0;
        }
    }

    static class Message { int what; Object obj; }
    class Handler {
        final LinkedBlockingQueue<Message> queue = new LinkedBlockingQueue<>();
        Message obtainMessage(int what, Object obj) { Message m = new Message(); m.what = what; m.obj = obj; return m; }
        Message obtainMessage(int what, int a, int b) { return obtainMessage(what, (Object) null); }
        Message obtainMessage(int what, int a, int b, Object obj) { return obtainMessage(what, obj); }
        void sendMessage(Message m) { queue.add(m); }
    }
    static class SendOptions {}
    void receivedAmplitude(double a) {}

    INFO

    Handler handler = new Handler();
    ArrayList<AudioBufferInfo> buffersToWrite = new ArrayList<>();
    long audioStartTime = -1, desyncTime, videoFirst = -1, videoLast, audioFirst = -1, audioLast = -1, audioLastDt, prevAudioLast = -1;
    boolean audioStopedByTime;
    volatile boolean running = true, pauseRecorder;
    volatile int sendWhenDone;
    volatile SendOptions sendWhenDoneOptions;
    AudioRecord audioRecorder = new AudioRecord();
    MediaCodec audioEncoder = new MediaCodec();
    void drainEncoder(boolean end) { audioEncoder.waiting = 0; }

    FIELDS
    Runnable recorderRunnable = RUNNABLE
    HANDLE

    public static void main(String[] args) throws Exception {
        mode = args[0];
        RoundAudioTest t = new RoundAudioTest();
        for (int a = 0; a < 3; a++) t.buffers.add(t.new AudioBufferInfo());
        if (!mode.equals("no-video")) t.videoFirst = 1_300_000L; // the first frame comes 0.3 s after the sound
        Thread recorder = new Thread(t.recorderRunnable);
        recorder.setDaemon(true);
        final boolean[] stopped = {false};
        Thread encoder = new Thread(() -> {
            try {
                while (true) {
                    Message m = t.handler.queue.take();
                    if (m.what == MSG_STOP_RECORDING) { FINISH stopped[0] = true; return; }
                    t.handleAudioFrameAvailable((AudioBufferInfo) m.obj);
                }
            } catch (Throwable e) { e.printStackTrace(); }
        });
        encoder.setDaemon(true);
        recorder.start();
        encoder.start();
        Thread.sleep(1500);
        t.videoLast = Long.MAX_VALUE / 2;
        t.sendWhenDone = args.length > 1 ? 0 : 1;
        t.running = false;
        recorder.join(5000);
        encoder.join(6000);
        System.out.println("created=" + created + " stopped=" + stopped[0] + " eos=" + t.audioEncoder.eos
            + " bytes=" + t.audioEncoder.bytes + " captured=" + t.audioRecorder.frames * 2);
        System.exit(0);
    }
}
"""


def between(source, start, end):
    begin = source.index(start)
    return source[begin:source.index(end, begin)]


def harness(source):
    info = between(source, "static class AudioBufferInfo {", "    private class VideoRecorder").replace("static class", "class", 1)
    info = info.replace("AudioBufferInfo() {", "AudioBufferInfo() {\n synchronized (RoundAudioTest.class) { created++; }")
    recorder = source[source.index("private class VideoRecorder"):]
    fixed = "MAX_AUDIO_BUFFERS" in recorder
    pool = "private ArrayBlockingQueue<AudioBufferInfo> buffers = "
    if fixed:
        fields = between(recorder, "private static final int INITIAL_AUDIO_BUFFERS", "        private ArrayList<Bitmap> keyframeThumbs")
    else:
        fields = pool + "new ArrayBlockingQueue<>(10);"
    runnable = between(recorder, "private Runnable recorderRunnable = ", "        private String outputMimeType;" if "private String outputMimeType;" in recorder else "        private boolean started;").split("= ", 1)[1]
    runnable = re.sub(r"@RequiresApi\(.*\)", "", runnable)
    handle = between(recorder, "private boolean isAudioStopTimedOut()" if fixed else "private void handleAudioFrameAvailable(", "        private void handleVideoFrameAvailable(")
    text = HARNESS
    for name, value in {"INFO": info, "FIELDS": fields, "RUNNABLE": runnable, "HANDLE": handle, "FINISH": "t.finishAudioInput();" if fixed else ""}.items():
        text = re.sub(rf"\b{name}\b", lambda _: value, text, count=1)
    return text


def run(tmp_path, mode, source, *args):
    import subprocess
    (tmp_path / "RoundAudioTest.java").write_text(harness(source), encoding="utf-8")
    subprocess.run(["javac", "-nowarn", "-encoding", "UTF-8", "RoundAudioTest.java"], cwd=tmp_path, check=True, capture_output=True, text=True)
    out = subprocess.run(["java", "-cp", str(tmp_path), "RoundAudioTest", mode, *args], check=True, capture_output=True, text=True, timeout=60)
    line = next(line for line in out.stdout.splitlines() if line.startswith("created="))
    return dict(item.split("=") for item in line.split()), out.stderr


recorders = pytest.mark.parametrize("path", [ROUND, STORY], ids=["round", "story"])


@recorders
@pytest.mark.parametrize("mode", ["encoder-stuck", "read-error", "no-video"])
def test_buffers_stay_bounded_and_the_recording_still_ends(tmp_path, path, mode):
    result, _ = run(tmp_path, mode, path.read_text(encoding="utf-8"))
    # 30 in circulation, the spare one, and a few for the sound left after the stop
    assert int(result["created"]) <= 36
    assert result["stopped"] == "true"


@recorders
def test_a_normal_recording_reuses_its_buffers_and_reaches_the_end_of_the_stream(tmp_path, path):
    result, errors = run(tmp_path, "normal", path.read_text(encoding="utf-8"))
    assert int(result["created"]) <= 12
    assert result["stopped"] == "true" and result["eos"] == "true"
    assert int(result["bytes"]) > 0.8 * int(result["captured"])
    assert "Exception" not in errors


@recorders
def test_codecs_are_released_even_when_stop_throws(tmp_path, path):
    source = path.read_text(encoding="utf-8")
    release = between(source, "        private void releaseEncoder(MediaCodec codec) {", "        private void handleStopRecording(")
    run_java(tmp_path, "CodecReleaseTest", """
class CodecReleaseTest {
    static class FileLog { static void e(Object o) {} }
    static class Surface { boolean released; void release() { released = true; } }
    static class MediaCodec {
        boolean broken, released;
        void stop() { if (broken) throw new IllegalStateException(); }
        void release() { released = true; }
    }
    MediaCodec videoEncoder = new MediaCodec(), audioEncoder = new MediaCodec();
    Surface surface = new Surface();
""" + release + """
    static void require(boolean result) { if (!result) throw new AssertionError(); }
    public static void main(String[] args) {
        CodecReleaseTest t = new CodecReleaseTest();
        MediaCodec video = t.videoEncoder, audio = t.audioEncoder;
        Surface surface = t.surface;
        video.broken = true;
        t.releaseFailedStart();
        require(video.released && audio.released && surface.released);
        require(t.videoEncoder == null && t.audioEncoder == null && t.surface == null);
        t.releaseFailedStart(); // the usual stop may have released them already
    }
}
""")
    start = between(source, "case MSG_START_RECORDING: {", "case MSG_STOP_RECORDING: {")
    assert start.index("encoder.handleStopRecording(0") < start.index("encoder.releaseFailedStart();") < start.index("Looper.myLooper().quit();")
    stop = source[source.index("        private void handleStopRecording("):]
    assert stop.index("drainEncoder(true);") < stop.index("releaseEncoders();") < stop.index("mediaMuxer.finishMovie();")


def test_going_on_after_a_pause_releases_the_previous_codecs_first():
    source = ROUND.read_text(encoding="utf-8")
    prepare = source[source.index("        private void prepareEncoder(boolean fromPause) {"):]
    assert prepare.index("releaseEncoders();") < prepare.index("audioEncoder = MediaCodec.createEncoderByType(")


def test_the_story_camera_stops_without_waiting_for_the_end_of_the_sound(tmp_path):
    # its stop always sends 0: the recorder leaves at once and the drain takes what is ready
    result, errors = run(tmp_path, "normal", STORY.read_text(encoding="utf-8"), "send-0")
    assert result["stopped"] == "true" and result["eos"] == "false"
    assert int(result["bytes"]) > 0.8 * int(result["captured"])
    assert "Exception" not in errors
