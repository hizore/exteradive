"""Exercise the share handoff without a device or a real photo provider."""
from test_chat_profile_transition_frames import UI, run_java


def section(source, start, end):
    return source[source.index(start):source.index(end, source.index(start))]


def test_system_share_prefers_streams_and_accepts_clip_data(tmp_path):
    launch = (UI / "LaunchActivity.java").read_text(encoding="utf-8")
    parser = section(launch, "    private static ArrayList<Uri> getSharedStreams(", "    private void showShareError(")
    single = section(launch, "                    dialogId = shareTarget != null", '                } else if ("org.telegram.messenger.CREATE_STICKER_PACK"')
    assert "getSharedStreams(intent, false)" in single
    assert "getSharedStreams(intent, true)" in launch
    missing = section(single, "} else if (image || video || intent.hasExtra(Intent.EXTRA_STREAM)", "} else if (sendingText == null")
    assert "sendingText = null;" in missing and "R.string.OEShareMediaUnreadable" in missing
    run_java(tmp_path, "ShareStreamTest", """
import java.util.*;
class ShareStreamTest {
    record Uri(String scheme, String name) {
        String getScheme() { return scheme; }
        String getLastPathSegment() { return name; }
    }
    record Item(Uri uri) { Uri getUri() { return uri; } }
    record ClipData(List<Item> items) {
        int getItemCount() { return items.size(); }
        Item getItemAt(int i) { return items.get(i); }
    }
    record Intent(Object stream, ClipData clip) {
        static final String EXTRA_STREAM = "stream";
        Object getParcelableExtra(String key) { return stream; }
        ArrayList<?> getParcelableArrayListExtra(String key) { return (ArrayList<?>) stream; }
        ClipData getClipData() { return clip; }
    }
    static class FileLog { static void e(Exception e) {} }
    static class AndroidUtilities { static boolean isInternalUri(Uri u) { return u.name.equals("private"); } }
    static class SendMessagesHelper { static class SendingMediaInfo { Uri uri; boolean isVideo; } }
    static class MimeTypeMap {
        static MimeTypeMap getSingleton() { return new MimeTypeMap(); }
        String getMimeTypeFromExtension(String extension) {
            return "jpg".equals(extension) ? "image/jpeg" : null;
        }
    }
    static class Resolver {
        String getType(Uri uri) {
            return switch (uri.name) {
                case "movie" -> "video/mp4";
                case "document" -> "application/pdf";
                case "picture.JPG" -> throw new SecurityException();
                default -> null;
            };
        }
    }
    Resolver getContentResolver() { return new Resolver(); }
    PARSER
    static void expect(List<Uri> got, Uri... expected) {
        if (!got.equals(List.of(expected))) throw new AssertionError(got);
    }
    public static void main(String[] args) {
        Uri photo = new Uri("content", "photo"), second = new Uri("file", "second");
        var clip = new ClipData(List.of(new Item(null), new Item(new Uri("content", "private")),
                new Item(new Uri("https", "remote")), new Item(photo), new Item(second)));
        expect(getSharedStreams(new Intent(null, clip), false), photo);
        expect(getSharedStreams(new Intent(null, clip), true), photo, second);
        expect(getSharedStreams(new Intent(second, clip), false), second);
        expect(getSharedStreams(new Intent(new ArrayList<>(List.of(photo)), clip), true), photo);
        expect(getSharedStreams(new Intent("malformed list", clip), true), photo, second);
        expect(getSharedStreams(new Intent(new Uri("content", "private"), null), false));
        if (!hasClipAttachment(clip) || hasClipAttachment(new ClipData(List.of(new Item(null), new Item(new Uri("https", "link")))))) {
            throw new AssertionError("A link is share text, not a missing media attachment");
        }
        var test = new ShareStreamTest();
        var picture = new Uri("file", "picture.JPG");
        var movie = new Uri("content", "movie");
        var document = new Uri("content", "document");
        if (!"image/jpeg".equals(test.getSharedContentType(picture, "*/*"))) throw new AssertionError();
        var mixed = test.getSharedMediaBatch(new ArrayList<>(List.of(picture, movie, photo)), "image/jpeg");
        if (mixed.size() != 3 || mixed.get(0).isVideo || !mixed.get(1).isVideo || mixed.get(2).isVideo) {
            throw new AssertionError("Use each URI's MIME with a declared-type fallback");
        }
        if (test.getSharedMediaBatch(new ArrayList<>(List.of(picture, document)), "image/*") != null) {
            throw new AssertionError("A mixed document batch must not lose its non-media items");
        }
    }
}
""".replace("PARSER", parser))


def test_direct_share_waits_and_keeps_the_same_copy_on_editor_failure(tmp_path):
    launch = (UI / "LaunchActivity.java").read_text(encoding="utf-8")
    chat = (UI / "ChatActivity.java").read_text(encoding="utf-8")
    photo = (UI / "PhotoViewer.java").read_text(encoding="utf-8")
    target = section(launch, "    private static final class DirectShareTarget", "    private DirectShareTarget resolveDirectShareTarget(")
    lookup = section(launch, "    private DirectShareTarget resolveDirectShareTarget(", "    private static ArrayList<Uri> getSharedStreams(")
    assert 'id.equals(shortcut.getId())' in lookup and 'target.getIntExtra("currentAccount", -1)' in lookup
    assert 'SharedConfig.directShareHash.equals(target.getStringExtra("hash"))' in lookup
    assert 'UserConfig.isValidAccount(account) && !PasscodeHelper.isAccountHidden(account)' in lookup
    routing = section(launch, "    private void openSharedPhotos(", "    private boolean openDirectSharePhotoEditor(")
    picker = section(launch, "    private void openSharedPhotoPicker(", "    private static boolean isShareFragmentPresented(")
    presentation = section(launch, "    private boolean openDirectSharePhotoEditor(", "    private void openSharedPhotoPicker(")
    editor_call = presentation.index("chat.openPhotoEntriesEditor(entries)")
    assert presentation.index("layout.presentFragment(") < presentation.index("!isShareFragmentPresented(chat)") < editor_call
    assert presentation.index("chat.getCurrentAccount() != target.account || chat.getDialogId() != target.dialogId") < editor_call
    assert presentation.index("getSharedMediaRestriction(chat.getCurrentChat(), entries, false)") < editor_call
    editor = section(chat, "    boolean openPhotoEntriesEditor(", "    private void sendPhotosGroup(")
    assert editor.index("getParentActivity() == null") < editor.index("viewer.openPhotoForSelect(")
    assert editor.index("void sendButtonPressed(") < editor.index("sendPhotosGroup(entries") < editor.index("void willHidePhotoViewer(")
    viewer = section(photo, "    static boolean prepareForSharedMediaEditor(", "    private int getVideoFitHeight(")
    run_java(tmp_path, "ShareHandoffTest", """
import java.util.*;
class ShareHandoffTest {
    static final class R { static final class string {
        static final int OEShareMediaUnreadable = 1, OESharePickerUnavailable = 2;
    }}
    static class UserConfig {
        static long targetIdentity = 12;
        static boolean isValidAccount(int account) { return account == 0 || account == 2; }
        final int account;
        UserConfig(int account) { this.account = account; }
        static UserConfig getInstance(int account) { return new UserConfig(account); }
        long getClientUserId() { return account == 2 ? targetIdentity : 10; }
    }
    static class PasscodeHelper { static boolean isAccountHidden(int account) { return false; } }
    static class SharedConfig { static boolean appLocked, isWaitingForPasscodeEnter; }
    static class ApplicationLoader { static boolean mainInterfacePaused; }
    static class SystemClock {
        static long now;
        static long uptimeMillis() { return now; }
    }
    static class Utilities {
        static Utilities globalQueue = new Utilities();
        final ArrayDeque<Runnable> work = new ArrayDeque<>();
        void postRunnable(Runnable r) { work.add(r); }
        void step() { work.remove().run(); }
    }
    static class AndroidUtilities {
        static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
        static void runOnUIThread(Runnable r) { queue.add(r); }
        static void runOnUIThread(Runnable r, int delay) { queue.add(() -> { SystemClock.now += delay; r.run(); }); }
        static void step() { queue.remove().run(); }
    }
    static class Window {
        Window getDecorView() { return this; }
        boolean isAttachedToWindow() { return true; }
        Object getParent() { return this; }
    }
    static class PhotoViewer {
        static PhotoViewer Instance;
        boolean isVisible;
        Window windowView = new Window();
        boolean checkAnimation() { return false; }
        void closePhoto(boolean animated, boolean fromEditMode) { isVisible = false; }
        VIEWER
    }
    static class BaseFragment {}
    static class INavigationLayout {
        BaseFragment anchor = new BaseFragment();
        BaseFragment getLastFragment() { return anchor; }
        boolean checkTransitionAnimation() { return false; }
        boolean isSwipeInProgress() { return false; }
        boolean isTransitionAnimationInProgress() { return false; }
    }
    static class SendMessagesHelper { static class SendingMediaInfo {} }
    static class MediaController { static class PhotoEntry { boolean canDeleteAfter = true; }}
    static class ChatActivity {
        static boolean canCopy;
        static ArrayList<MediaController.PhotoEntry> staged;
        static int discarded;
        static ArrayList<MediaController.PhotoEntry> createEntriesFromMedia(List<?> payload, boolean owned, Object caption) {
            require(owned);
            staged = new ArrayList<>();
            if (canCopy) staged.add(new MediaController.PhotoEntry());
            return staged;
        }
        static void deleteMediaEditorCopies(ArrayList<MediaController.PhotoEntry> entries) { discarded += entries.size(); }
    }
    TARGET
    ArrayList<SendMessagesHelper.SendingMediaInfo> photoPathsArray = new ArrayList<>(List.of(new SendMessagesHelper.SendingMediaInfo()));
    CharSequence sendingText = "caption";
    Object sendingLocation;
    int currentAccount, pickerOpened, editorAttempted, error;
    boolean finished, editorSucceeds, pickerSucceeds = true;
    boolean isFinishing() { return false; }
    boolean isDestroyed() { return false; }
    Window getWindow() { return new Window(); }
    INavigationLayout layout = new INavigationLayout();
    INavigationLayout getActionBarLayout() { return layout; }
    void switchToAccount(int account, boolean removeAll) { currentAccount = account; }
    void showShareError(int code) { error = code; }
    boolean openDirectSharePhotoEditor(DirectShareTarget target, INavigationLayout layout, ArrayList<MediaController.PhotoEntry> entries) {
        editorAttempted++;
        require(target.account == currentAccount && entries == ChatActivity.staged && "caption".contentEquals(sendingText));
        return editorSucceeds;
    }
    boolean openDialogsToSend(boolean animated, ArrayList<MediaController.PhotoEntry> entries) {
        pickerOpened++;
        require(entries == ChatActivity.staged && "caption".contentEquals(sendingText));
        return pickerSucceeds;
    }
    ArrayList<SendMessagesHelper.SendingMediaInfo> buildSendingInfosFromEntries(ArrayList<MediaController.PhotoEntry> entries) {
        require(!entries.get(0).canDeleteAfter);
        return new ArrayList<>(List.of(new SendMessagesHelper.SendingMediaInfo()));
    }
    ROUTING
    PICKER
    static void require(boolean result) { if (!result) throw new AssertionError(); }
    public static void main(String[] args) {
        DirectShareTarget target = new DirectShareTarget(42, 2);
        var unreadable = new ShareHandoffTest();
        unreadable.openSharedPhotos(target);
        require(ChatActivity.staged == null && unreadable.currentAccount == 0);
        Utilities.globalQueue.step();
        AndroidUtilities.step();
        require(unreadable.error == 1 && unreadable.photoPathsArray == null && unreadable.sendingText == null);
        require(AndroidUtilities.queue.isEmpty());

        ChatActivity.canCopy = true;
        PhotoViewer.Instance = new PhotoViewer();
        PhotoViewer.Instance.isVisible = true;
        var fallback = new ShareHandoffTest();
        fallback.openSharedPhotos(target);
        Utilities.globalQueue.step();
        AndroidUtilities.step();
        require(!PhotoViewer.Instance.isVisible && fallback.editorAttempted == 0 && fallback.pickerOpened == 0 && fallback.currentAccount == 0);
        PhotoViewer.Instance.windowView = null;
        AndroidUtilities.step();
        require(fallback.editorAttempted == 1 && fallback.pickerOpened == 1 && fallback.photoPathsArray.size() == 1);
        require(fallback.error == 0 && ChatActivity.discarded == 0);

        var success = new ShareHandoffTest();
        success.editorSucceeds = true;
        success.openSharedPhotos(target);
        Utilities.globalQueue.step();
        AndroidUtilities.step();
        require(success.editorAttempted == 1 && success.pickerOpened == 0 && success.photoPathsArray == null);
        require(ChatActivity.discarded == 0 && ChatActivity.staged.get(0).canDeleteAfter);

        var cancelled = new ShareHandoffTest();
        cancelled.openSharedPhotos(target);
        Utilities.globalQueue.step();
        cancelled.layout.anchor = new BaseFragment();
        AndroidUtilities.step();
        require(cancelled.editorAttempted == 0 && cancelled.pickerOpened == 0 && ChatActivity.discarded == 1);

        var changedAccount = new ShareHandoffTest();
        changedAccount.openSharedPhotos(target);
        Utilities.globalQueue.step();
        UserConfig.targetIdentity++;
        AndroidUtilities.step();
        require(changedAccount.currentAccount == 0 && changedAccount.editorAttempted == 0 && changedAccount.pickerOpened == 1);

        PhotoViewer.Instance.windowView = new Window();
        var timedOut = new ShareHandoffTest();
        timedOut.openSharedPhotos(target);
        Utilities.globalQueue.step();
        for (int i = 0; i < 40 && !AndroidUtilities.queue.isEmpty(); i++) AndroidUtilities.step();
        require(AndroidUtilities.queue.isEmpty() && timedOut.editorAttempted == 0 && timedOut.pickerOpened == 1);
    }
}
""".replace("TARGET", target).replace("ROUTING", routing).replace("PICKER", picker).replace("VIEWER", viewer))


def test_direct_share_validates_the_open_chat_and_album_permissions(tmp_path):
    launch = (UI / "LaunchActivity.java").read_text(encoding="utf-8")
    router = (UI.parents[2] / "app/exteraless/privacy/BotAccountRouter.java").read_text(encoding="utf-8")
    intercept = section(router, "    public static boolean interceptChat(", "    public static boolean guardComposer(")
    assert intercept.index("if (!params.allowDeferredBotRouting) return true;") < intercept.index("postRunnable(")
    delegate = section(launch, "    public boolean needPresentFragment(", "    public boolean needAddFragmentToStack(")
    assert "BotAccountRouter.interceptChat(this, layout, params)" in delegate
    selection = section(launch, "    public boolean didSelectDialogs(", "    private static void sendShareText(")
    assert selection.index("getSharedMediaRestriction(group, sharedEntries, forceDocument)") < selection.index("prepareSendingMedia(")
    rejected = section(selection, "if (!photosEditorOpened) {", "sendingText = null;")
    assert "clearSharedPhotos();" in rejected and "return false;" in rejected
    target = section(launch, "    private static final class DirectShareTarget", "    private DirectShareTarget resolveDirectShareTarget(")
    presentation = section(launch, "    private boolean openDirectSharePhotoEditor(", "    private void openSharedPhotoPicker(")
    checks = section(launch, "    private static boolean isShareFragmentPresented(", "    private boolean openDialogsToSend(")
    run_java(tmp_path, "ShareTargetTest", """
import java.util.*;
class ShareTargetTest {
    static class R { static class string {
        static final int ChannelCantSendMessage = 1, GlobalAttachDocumentsRestricted = 2,
            GlobalAttachVideoRestricted = 3, GlobalAttachPhotoRestricted = 4;
    }}
    static class TLGen_Chat { boolean writable = true, video = true, photo = true, docs = true; }
    static class ChatObject {
        static boolean canWriteToChat(TLGen_Chat chat) { return chat.writable; }
        static boolean canSendPhoto(TLGen_Chat chat) { return chat.photo; }
        static boolean canSendVideo(TLGen_Chat chat) { return chat.video; }
        static boolean canSendDocument(TLGen_Chat chat) { return chat.docs; }
    }
    static class MediaController {
        static class PhotoEntry {
            final boolean isVideo;
            CharSequence caption;
            PhotoEntry(boolean video) { isVideo = video; }
        }
    }
    static class Bundle extends HashMap<String, Long> {
        void putBoolean(String key, boolean value) {}
        void putLong(String key, long value) { put(key, value); }
        void putInt(String key, int value) { putLong(key, value); }
    }
    static class DialogObject {
        static boolean isEncryptedDialog(long did) { return did >= 1L << 32; }
        static boolean isUserDialog(long did) { return did > 0; }
        static int getEncryptedChatId(long did) { return (int) did; }
    }
    static class AlertsCreator { static boolean checkSlowMode(Object activity, int account, long did, boolean multiple) { return false; } }
    static class MessagesController {
        static MessagesController getInstance(int account) { return new MessagesController(); }
        boolean checkCanOpenChat(Bundle args, BaseFragment previous) { return true; }
    }
    static class View { Object getParent() { return this; } }
    static class BaseFragment {
        INavigationLayout parent;
        INavigationLayout getParentLayout() { return parent; }
        View getFragmentView() { return new View(); }
    }
    static class ChatActivity extends BaseFragment {
        int account;
        final long dialog;
        long offset;
        TLGen_Chat group;
        boolean editorSucceeds;
        int openCount;
        ChatActivity(Bundle args) {
            dialog = args.containsKey("enc_id") ? (1L << 32) | args.get("enc_id")
                : args.getOrDefault("user_id", -args.getOrDefault("chat_id", 0L));
        }
        void setCurrentAccount(int value) { account = value; }
        int getCurrentAccount() { return account; }
        long getDialogId() { return dialog + offset; }
        TLGen_Chat getCurrentChat() { return group; }
        boolean openPhotoEntriesEditor(List<MediaController.PhotoEntry> entries) {
            openCount++;
            require("caption".contentEquals(entries.get(entries.size() - 1).caption));
            return editorSucceeds;
        }
    }
    static class INavigationLayout {
        static class NavigationParams {
            final ChatActivity fragment;
            boolean allowDeferredBotRouting = true;
            boolean noAnimation;
            NavigationParams(ChatActivity chat) { fragment = chat; }
            NavigationParams setRemoveLast(boolean value) { return this; }
            NavigationParams setNoAnimation(boolean value) { noAnimation = value; return this; }
        }
        BaseFragment last;
        BaseFragment getLastFragment() { return last; }
        ChatActivity candidate;
        TLGen_Chat group;
        boolean intercept, wrongAccount, wrongDialog, editorSucceeds = true;
        boolean presentFragment(NavigationParams params) {
            require(!params.allowDeferredBotRouting && params.noAnimation);
            candidate = params.fragment;
            candidate.group = group;
            candidate.editorSucceeds = editorSucceeds;
            if (wrongAccount) candidate.account++;
            if (wrongDialog) candidate.offset++;
            if (!intercept) {
                // The tablet delegate returns false even after attaching the chat to another pane.
                candidate.parent = new INavigationLayout();
                candidate.parent.last = candidate;
            }
            return false;
        }
    }
    CharSequence sendingText = "caption";
    TARGET
    PRESENTATION
    CHECKS
    static void require(boolean result) { if (!result) throw new AssertionError(); }
    public static void main(String[] args) {
        var test = new ShareTargetTest();
        var photo = new MediaController.PhotoEntry(false);
        var video = new MediaController.PhotoEntry(true);
        var album = new ArrayList<>(List.of(video, photo));
        var target = new DirectShareTarget(-42, 2);
        var layout = new INavigationLayout();
        var group = layout.group = new TLGen_Chat();
        group.video = false;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 0);
        require(getSharedMediaRestriction(group, album, true) == 0);
        group.docs = false;
        require(getSharedMediaRestriction(group, album, true) == R.string.GlobalAttachDocumentsRestricted);
        group.video = true;
        group.photo = false;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 0);
        group.photo = true;
        group.writable = false;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 0);
        group.writable = true;
        layout.wrongDialog = true;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 0);
        layout.wrongDialog = false;
        layout.wrongAccount = true;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 0);
        layout.wrongAccount = false;
        layout.intercept = true;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 0);
        layout.intercept = false;
        layout.editorSucceeds = false;
        require(!test.openDirectSharePhotoEditor(target, layout, album) && photo.caption == null);
        layout.editorSucceeds = true;
        require(test.openDirectSharePhotoEditor(target, layout, album) && layout.candidate.openCount == 1);
        layout.group = null;
        require(test.openDirectSharePhotoEditor(new DirectShareTarget((1L << 32) | 7, 2), layout, album));
    }
}
""".replace("TARGET", target).replace("PRESENTATION", presentation).replace("CHECKS", checks))
