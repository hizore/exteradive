"""Execute the actual legacy voice start/read/encode code with Android and JNI stubs."""
from pathlib import Path
import re
import shutil
import subprocess

import pytest

SOURCE = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram/messenger/MediaController.java"


def block(text, marker):
    start = text.index(marker)
    opening = text.index("{", start)
    depth = 1
    end = opening + 1
    while depth:
        depth += (text[end] == "{") - (text[end] == "}")
        end += 1
    return text[start:end]


@pytest.mark.parametrize("broken", [True, False], ids=["reproduce-missing-buffer", "initialized-buffer"])
def test_legacy_voice_start_and_pcm_frames(tmp_path, broken):
    if not shutil.which("javac") or not shutil.which("java"):
        pytest.skip("JDK required for the actual recorder methods")
    source = SOURCE.read_text(encoding="utf-8")
    field = re.search(r"private (?:final )?ByteBuffer fileBuffer[^;]*;", source).group()
    if broken:
        field = "private ByteBuffer fileBuffer;"
    methods = block(source, "public void startRecording(int currentAccount")
    reader = block(source, "private Runnable recordRunnable = new Runnable()") + ";"
    policy = block(source, "public static boolean shouldUseAudioRecorderV2(int account)")
    java = HARNESS.replace("BUFFER_FIELD", field).replace("READER", reader).replace("START_METHOD", methods).replace("V2_POLICY", policy)
    (tmp_path / "VoiceRecorderCheck.java").write_text(java, encoding="utf-8")
    glyph = tmp_path / "app/exteraless/glyph/GlyphController.java"
    glyph.parent.mkdir(parents=True)
    glyph.write_text("package app.exteraless.glyph; public class GlyphController { public static GlyphController getInstance(){return new GlyphController();} public void onRecordingStarted(){} }", encoding="utf-8")
    for args in [
        ["javac", "-encoding", "UTF-8", "-d", str(tmp_path), str(tmp_path / "VoiceRecorderCheck.java"), str(glyph)],
        ["java", "-ea", "-cp", str(tmp_path), "VoiceRecorderCheck", str(broken).lower(), str(tmp_path)],
    ]:
        result = subprocess.run(args, capture_output=True, text=True, timeout=45)
        assert result.returncode == 0, result.stdout + result.stderr
        if result.stdout:
            print(result.stdout.strip())


HARNESS = r'''
import java.io.*;
import java.nio.*;
import java.util.*;
public class VoiceRecorderCheck {
    BUFFER_FIELD
    READER
    START_METHOD
    V2_POLICY
    static final class Queue {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        void postRunnable(Runnable r) { tasks.add(r); }
        void postRunnable(Runnable r, long delay) { tasks.add(r); }
        void runNext() { tasks.remove().run(); }
    }
    static class AndroidUtilities { static void runOnUIThread(Runnable r) { r.run(); } }
    static class NotificationCenter {
        static final int recordStartError=1, recordStarted=2, recordProgressChanged=3;
        static final ArrayList<Integer> events=new ArrayList<>();
        static NotificationCenter getInstance(int account) { return new NotificationCenter(); }
        void postNotificationName(int event,Object... args) { events.add(event); }
    }
    static class BuildVars { static final boolean LOGS_ENABLED=true; }
    static class FileLog {
        static final ArrayList<Exception> errors=new ArrayList<>();
        static void d(String s) {}
        static void e(String s) { if (s.equals("writing frame failed")) throw new AssertionError(s); }
        static void e(Exception e) { errors.add(e); }
    }
    static class Bool { boolean Bool() { return true; } }
    static class NekoConfig { static final Bool disableVibration=new Bool(); }
    static class HapticFeedbackConstants { static final int KEYBOARD_TAP=1, FLAG_IGNORE_GLOBAL_SETTING=2; }
    static class Feedback { void performHapticFeedback(int a,int b) {} }
    static class SharedConfig { static int getLastLocalId(){return 1;} static void saveConfig() {} }
    static class UserConfig {
        static UserConfig getInstance(int a){return new UserConfig();}
        long getClientUserId(){return 123;}
    }
    static class FileLoader {
        static final int MEDIA_DIR_AUDIO=1, MEDIA_DIR_CACHE=2;
        static File dir;
        static File getDirectory(int type){return dir;}
        static String getAttachFileName(TLRPC.TL_document d){return "voice.ogg";}
    }
    static class AutoDeleteMediaTask { static void lockFile(File f){} static void unlockFile(File f){} }
    static class AudioCodecs { static int bitrate=32000; static int getVoiceRecordBitrate(){return bitrate;} }
    static class AudioEnhance {
        static final AudioEnhance INSTANCE=new AudioEnhance();
        void initVoiceEnhance(AudioRecord r){} void releaseVoiceEnhance(){}
    }
    static class AudioRecord {
        boolean started,released;
        int reads;
        static boolean failStart;
        AudioRecord(int source,int rate,int channels,int encoding,int size) {
            check(rate==48000 && size>0,"audio configuration");
        }
        void startRecording(){ if(failStart)throw new IllegalStateException("microphone unavailable"); started=true; }
        void release(){released=true;}
        int read(ByteBuffer b,int capacity) {
            check(started && !released,"microphone should be active");
            int bytes=reads++==0?capacity:640;
            // AudioRecord.read(ByteBuffer, ...) does not advance the buffer position.
            for(int i=0;i<bytes;i++) b.put(i,(byte)(i%97));
            return bytes;
        }
    }
    static class MediaRecorder { static class AudioSource { static final int DEFAULT=0; } }
    static class AudioFormat { static final int CHANNEL_IN_MONO=1, ENCODING_PCM_16BIT=2; }
    static class Build { static class VERSION { static int SDK_INT=37; } }
    static class VoiceLiveTap {
        static final int SOURCE_LEGACY=1;
        static int bytes;
        static void feed(ByteBuffer b,int n,int rate,int source) { check(rate==48000,"tap sample rate"); bytes+=n; }
    }
    static class MessageObject { Object messageOwner; static long getTopicId(int a,Object o,boolean b){return 7;} }
    static class TLRPC { static class TL_document {
        byte[] file_reference;
        int dc_id;
        long id,user_id;
        String mime_type;
    } }
    static class TL_stories { static class StoryItem {} }
    static class SendMessageChatArguments {}
    static class MessageSuggestionParams {}
    final Queue recordQueue=new Queue(),fileEncodingQueue=new Queue();
    final Feedback feedbackView=new Feedback();
    final ArrayList<ByteBuffer> recordBuffers=new ArrayList<>();
    final short[] recordSamples=new short[1024];
    AudioRecord audioRecorder;
    File recordingAudioFile,recordingPrevAudioFile;
    MessageObject playingMessageObject,recordReplyingMsg,recordReplyingTopMsg;
    TL_stories.StoryItem recordReplyingStory;
    SendMessageChatArguments recordSendMessageChatArguments;
    MessageSuggestionParams recordMonoForumSuggestionParams;
    TLRPC.TL_document recordingAudio;
    Runnable recordStartRunnable;
    boolean manualRecording,audioRecorderV2Active,audioRecorderPaused;
    int recordingCurrentAccount,recordingGuid,sendAfterDone,writtenFrame;
    int recordBufferSize=3840,sampleRate=48000,sendAfterDoneScheduleDate;
    long recordStartTime,recordTimeCount,samplesCount,recordDialogId,recordMonoForumPeerId,recordTopicId,sendAfterDonePayStars;
    boolean sendAfterDoneNotify,sendAfterDoneOnce;
    int encodedFrames,encodedBytes,stopped;
    boolean isPlayingMessage(MessageObject m){return false;}
    boolean isMessagePaused(){return false;}
    void requestRecordAudioFocus(boolean b){}
    boolean releaseAudioRecorderV2ForNewRecording(){return true;}
    void startRecordingV2(int a,long b,MessageObject c,MessageObject d,TL_stories.StoryItem e,int f,boolean g,SendMessageChatArguments h,long i,MessageSuggestionParams j){throw new AssertionError("Unexpected V2 path");}
    void setBluetoothScoOn(boolean b){}
    int startRecord(String path,int rate,int bitrate) {
        check(rate==48000 && bitrate==AudioCodecs.bitrate,"native encoder settings");
        return 1;
    }
    void stopRecord(){stopped++;}
    void stopRecordingInternal(int a,boolean b,int c,boolean d,long e){stopped++;}
    int writeFrame(ByteBuffer b,int n) {
        check(b.isDirect() && n>0 && n<=1920 && n%2==0,"native PCM frame");
        encodedFrames++; encodedBytes+=n; return 1;
    }
    static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    void start() {
        NotificationCenter.events.clear(); FileLog.errors.clear();
        startRecording(0,123,null,null,null,99,true,null,0,null);
        check(recordStartRunnable!=null,"start should be queued");
        recordQueue.runNext();
        check(recordStartRunnable==null,"start should complete");
    }
    public static void main(String[] args) {
        FileLoader.dir=new File(args[1]);
        boolean broken=Boolean.parseBoolean(args[0]);
        VoiceRecorderCheck c=new VoiceRecorderCheck();
        c.start();
        if(broken) {
            check(NotificationCenter.events.equals(List.of(NotificationCenter.recordStartError)),"old code should reset recording");
            check(FileLog.errors.size()==1 && FileLog.errors.get(0) instanceof NullPointerException,"same null buffer exception");
            check(c.audioRecorder==null && c.recordingAudioFile==null && c.stopped==1,"failed start cleanup");
            System.out.println("PASS reproduced immediate voice reset from uninitialized fileBuffer");
            return;
        }
        check(FileLog.errors.isEmpty(),"start failed "+FileLog.errors);
        check(NotificationCenter.events.equals(List.of(NotificationCenter.recordStarted)),"voice must start");
        check(c.audioRecorder.started && c.recordingAudio!=null,"active recorder");
        check(c.fileBuffer.isDirect() && c.fileBuffer.capacity()==1920 && c.fileBuffer.order()==ByteOrder.nativeOrder(),"PCM16 buffer format");
        c.recordQueue.runNext(); c.fileEncodingQueue.runNext();
        check(c.encodedFrames==2 && c.encodedBytes==3840 && c.recordTimeCount==40,"two complete 20 ms frames");
        c.recordQueue.runNext(); c.recordQueue.runNext(); c.fileEncodingQueue.runNext();
        check(c.encodedFrames==3 && c.encodedBytes==4480,"partial final frame");
        check(VoiceLiveTap.bytes==4480,"live transcript should receive PCM");
        // The next recording reuses the buffer, resetting position after a partial frame.
        c.recordQueue.tasks.clear(); c.audioRecorder.release(); c.audioRecorder=null;
        c.fileBuffer.position(100);
        AudioCodecs.bitrate=64000;
        c.start();
        check(c.fileBuffer.position()==0 && c.audioRecorder.started,"restart must rewind the buffer");
        check(c.recordTimeCount==0 && c.writtenFrame==0 && c.samplesCount==0,"restart counters");
        c.recordQueue.runNext(); c.fileEncodingQueue.runNext();
        check(c.writtenFrame==2 && c.recordTimeCount==40,"restart encoding");
        VoiceRecorderCheck unavailable=new VoiceRecorderCheck();
        AudioRecord.failStart=true; unavailable.start();
        check(NotificationCenter.events.equals(List.of(NotificationCenter.recordStartError)),"microphone failure must still be reported");
        check(unavailable.audioRecorder==null && unavailable.stopped==1,"microphone failure cleanup");
        check(FileLog.errors.size()==1 && FileLog.errors.get(0) instanceof IllegalStateException,"microphone failure retained");
        System.out.println("PASS voice start, PCM frames, partial frame, live tap, restart and microphone failure");
    }
}
'''
