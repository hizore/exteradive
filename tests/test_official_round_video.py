"""Run preferences migration and the official recorder's settings on the JVM."""
from pathlib import Path
from test_round_video_recording import compile_java, run

JAVA = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"


def test_camera_upgrade_preserves_alternatives_and_effects_and_fps_settings(tmp_path):
    compile_java(tmp_path, [JAVA / "org/telegram/ui/Components/RoundVideoSettings.java"], {
        "androidx/annotation/NonNull.java": "package androidx.annotation; public @interface NonNull {}",
        "android/content/SharedPreferences.java": """package android.content;
        public interface SharedPreferences {
            boolean getBoolean(String k,boolean d); int getInt(String k,int d);
            String getString(String k,String d); boolean contains(String k); Editor edit();
            interface Editor { Editor putBoolean(String k,boolean v); Editor putInt(String k,int v);
                Editor putString(String k,String v); Editor remove(String k); void apply(); }
        }""",
        "org/telegram/messenger/MessagesController.java": """package org.telegram.messenger;
        import android.content.SharedPreferences;
        public class MessagesController {
            public static SharedPreferences prefs;
            public static SharedPreferences getGlobalMainSettings() { return prefs; }
        }""",
        "app/exteraless/chats/ChatsConfig.java": """package app.exteraless.chats;
        public class ChatsConfig {
            public static final int CAMERA_TYPE_SYSTEM=0, CAMERA_TYPE_TELEGRAM=3;
            public static int loads;
            public static class Config {
                boolean value; public boolean Bool() { return value; }
                public void setConfigBool(boolean v) { value=v; }
            }
            public static Config extendedFramesPerSecond=new Config();
            public static void ensureLoaded() { loads++; }
        }""",
        "org/telegram/utils/recorder/round/RoundVideoSession.java": """package org.telegram.utils.recorder.round;
        public class RoundVideoSession {
            public enum OutputResolution { P480, P360 }
            public enum CameraResolution { HIGH, MEDIUM, LOW }
            public enum FrameRate { FPS_30, FPS_60 }
            public enum CameraFacing { FRONT, BACK }
        }""",
        "RoundSettingsCases.java": r"""
import java.util.*;
import android.content.SharedPreferences;
import org.telegram.ui.Components.RoundVideoSettings;
import org.telegram.messenger.MessagesController;
import org.telegram.utils.recorder.round.RoundVideoSession.*;
import app.exteraless.chats.ChatsConfig;
public class RoundSettingsCases {
    static class Prefs implements SharedPreferences, SharedPreferences.Editor {
        Map<String,Object> values=new HashMap<>();
        public boolean getBoolean(String k,boolean d) { return (Boolean)values.getOrDefault(k,d); }
        public int getInt(String k,int d) { return (Integer)values.getOrDefault(k,d); }
        public String getString(String k,String d) { return (String)values.getOrDefault(k,d); }
        public boolean contains(String k) { return values.containsKey(k); }
        public SharedPreferences.Editor edit() { return this; }
        public SharedPreferences.Editor putBoolean(String k,boolean v) { values.put(k,v); return this; }
        public SharedPreferences.Editor putInt(String k,int v) { values.put(k,v); return this; }
        public SharedPreferences.Editor putString(String k,String v) { values.put(k,v); return this; }
        public SharedPreferences.Editor remove(String k) { values.remove(k); return this; }
        public void apply() {}
    }
    static void check(boolean b) { if(!b) throw new AssertionError(); }
    public static void main(String[] args) {
        for(int type:new int[]{-1,0,1,2,3,4}) {
            Prefs prefs=new Prefs();
            int expected=type==1||type==2?type:3;
            check(RoundVideoSettings.migrateCameraType(prefs,type)==expected);
            check(prefs.getInt("OEChatsCameraType",-100)==expected);
            check(prefs.getInt("OEChatsCameraTypeBeforeTelegram135",-100)==type);
            // Returning to any legacy option after the upgrade is a persistent user choice.
            for(int selected=0;selected<=3;selected++) {
                prefs.putInt("OEChatsCameraType",selected);
                check(RoundVideoSettings.migrateCameraType(prefs,selected)==selected);
                check(prefs.getInt("OEChatsCameraType",-100)==selected);
            }
        }
        Prefs prefs=new Prefs(); MessagesController.prefs=prefs;
        check(RoundVideoSettings.areEffectsEnabled());
        RoundVideoSettings.setEffectsEnabled(false); check(!RoundVideoSettings.areEffectsEnabled());
        RoundVideoSettings.setEffectsEnabled(true); check(RoundVideoSettings.areEffectsEnabled());
        check(RoundVideoSettings.getFrameRate()==FrameRate.FPS_30);
        RoundVideoSettings.setFrameRate(FrameRate.FPS_60);
        check(RoundVideoSettings.getFrameRate()==FrameRate.FPS_60);
        check(ChatsConfig.extendedFramesPerSecond.Bool());
        RoundVideoSettings.setFrameRate(FrameRate.FPS_30);
        check(!ChatsConfig.extendedFramesPerSecond.Bool());
        check(ChatsConfig.loads>0);
    }
}
""",
    })
    run("java", "-cp", tmp_path, "RoundSettingsCases")
