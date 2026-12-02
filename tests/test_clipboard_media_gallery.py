"""Sending a pasted photo can reload it through a sent-file reference, without a MessageObject."""
import subprocess
from pathlib import Path

MESSENGER = Path("TMessagesProj/src/main/java/org/telegram/messenger")


def test_gallery_skips_sent_file_references(tmp_path):
    loader = (MESSENGER / "FileLoader.java").read_text(encoding="utf-8")
    metadata = loader[loader.index("public static FilePathDatabase.FileMeta getFileMetadataFromParent("):
                      loader.index("public static TLRPC.VideoSize getVectorMarkupVideoSize(")]
    gallery = (MESSENGER / "SaveToGallerySettingsHelper.java").read_text(encoding="utf-8")
    need_save = gallery[gallery.index("public static boolean needSave("):
                        gallery.index("public static LongSparseArray<DialogException> loadExceptions(")]
    meta = (MESSENGER / "FilePathDatabase.java").read_text(encoding="utf-8").split("    public static class FileMeta {", 1)[1]
    java = """
import java.util.regex.*;
class GalleryTest {
    static Pattern sentPattern;
    static class FilePathDatabase { public static class FileMeta { META
    static class FileLog { static void e(Exception e) { throw new AssertionError(e); } }
    static class TL_stories { static class StoryItem { long dialogId; } }
    static class MessageObject {
        static final int TYPE_STORY = 23;
        int type = 1;
        boolean out, owner, secret;
        boolean isOut() { return out; }
        boolean isOutOwner() { return owner; }
        boolean isSecretMedia() { return secret; }
        int getId() { return 42; }
        long getDialogId() { return 123; }
        long getSize() { return 1024; }
    }
    static class SharedConfig {
        static final int SAVE_TO_GALLERY_FLAG_PEER = 1, SAVE_TO_GALLERY_FLAG_GROUP = 2, SAVE_TO_GALLERY_FLAG_CHANNELS = 4;
    }
    static class SharedSettings {
        boolean needSave(FilePathDatabase.FileMeta meta, MessageObject message, int account) { return true; }
    }
    static SharedSettings user = new SharedSettings(), groups = user, channels = user;
    METADATA
    NEED_SAVE
    static void expect(boolean save, Object parent, int flag) {
        FilePathDatabase.FileMeta meta = getFileMetadataFromParent(0, parent);
        if (meta == null || needSave(flag, meta, parent instanceof MessageObject ? (MessageObject) parent : null, 0) != save) {
            throw new AssertionError("Unexpected auto-save result for " + parent);
        }
    }
    public static void main(String[] args) {
        expect(false, "sent_0_42_123_1_1024", 1);  // reused paste in a private chat
        expect(false, "sent_123_42_-123_3_1024", 4);  // signed dialog id, video in a channel
        expect(true, "sent_0_42_123_1_1024_incoming", 1);  // incoming auto-download still uses the setting
        expect(true, "sent_123_42_-123_3_1024_incoming", 4);
        MessageObject message = new MessageObject();
        expect(true, message, 1); // normal incoming photo still uses the user's setting
        message.out = true;
        expect(false, message, 1);
        message.out = false;
        message.owner = true;
        expect(false, message, 1);
        message.owner = false;
        message.secret = true;
        expect(false, message, 1);
    }
}
""".replace("META\n", meta).replace("METADATA", metadata).replace("NEED_SAVE", need_save)
    path = tmp_path / "GalleryTest.java"
    path.write_text(java, encoding="utf-8")
    subprocess.run(["javac", str(path)], check=True, capture_output=True, text=True)
    subprocess.run(["java", "-cp", str(tmp_path), "GalleryTest"], check=True, capture_output=True, text=True)
