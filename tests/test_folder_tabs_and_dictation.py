"""Check folder transitions and local speech policy on the JVM, without an Android device."""
import shutil
import subprocess
from pathlib import Path

import pytest


JAVA = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram"


def members(file, *signatures):
    source = (JAVA / file).read_text(encoding="utf-8")
    methods = []
    for signature in signatures:
        start = source.index(signature)
        depth = 1
        for i in range(source.index("{", start) + 1, len(source)):
            depth += (source[i] == "{") - (source[i] == "}")
            if not depth:
                methods.append(source[start:i + 1])
                break
        else:
            raise AssertionError(f"Incomplete method: {signature}")
    return "\n".join(methods)


def run_java(tmp_path, name, source):
    if not shutil.which("javac") or not shutil.which("java"):
        pytest.skip("JDK required")
    path = tmp_path / f"{name}.java"
    path.write_text(source, encoding="utf-8")
    for command in (["javac", "-encoding", "UTF-8", str(path)], ["java", "-ea", "-cp", str(tmp_path), name]):
        result = subprocess.run(command, capture_output=True, text=True)
        assert result.returncode == 0, result.stdout + result.stderr


def test_folder_tap_finishes_once_and_swipe_can_reverse_after_reaching_target(tmp_path):
    methods = members(
        "ui/Components/FilterTabsView.java", "public boolean isAnimatingIndicator(",
        "public void stopAnimatingIndicator(", "public void scrollToTab(",
        "public void setAnimationIdicatorProgress(", "public void selectTabWithId(",
        "public void setSwipeProgress(", "public void rebaseSwipe(", "private void updateSwipeProgress(",
        "private void hideAllChatsTabAfterTransition(",
    )
    run_java(tmp_path, "FolderMotionTest", """
import java.util.*;
import java.util.function.Consumer;

class FolderMotionTest {
    static class Animator {}
    static class AnimatorListenerAdapter { public void onAnimationEnd(Animator a) {} }
    static class ValueAnimator extends Animator {
        float value;
        long duration;
        Consumer<ValueAnimator> update;
        AnimatorListenerAdapter listener;
        static ValueAnimator ofFloat(float start, float end) { return new ValueAnimator(); }
        void setDuration(long duration) { this.duration = duration; }
        void setInterpolator(Object interpolator) {}
        void addUpdateListener(Consumer<ValueAnimator> callback) { update = callback; }
        void addListener(AnimatorListenerAdapter adapter) { listener = adapter; }
        Float getAnimatedValue() { return value; }
        void start() { frame(0); }
        void frame(float v) { value = v; update.accept(this); }
        void end() { frame(1); listener.onAnimationEnd(this); }
    }
    static class Tab {
        final int id;
        boolean isLocked, isDefault;
        Tab(int id) { this.id = id; }
    }
    static class NekoConfig {
        static final NekoConfig hideAllTab = new NekoConfig();
        boolean active;
        boolean Bool() { return active; }
    }
    static class Positions {
        final Map<Integer, Integer> map = Map.of(4, 0, 9, 1, 17, 2);
        int get(int id, int fallback) { return map.getOrDefault(id, fallback); }
    }
    ValueAnimator indicatorAnimator;
    float animatingIndicatorProgress;
    int currentPosition, selectedTabId = 4, previousPosition, previousId;
    int oldAnimatedTab = 0, manualScrollingToPosition = -1, manualScrollingToId = -1;
    int scrollingToChild = -1;
    boolean enabled = true, showAllChatsTab = true;
    final Object interpolator = new Object();
    final List<Tab> tabs = List.of(new Tab(4), new Tab(9), new Tab(17));
    final Positions idToPosition = new Positions();
    boolean hasTab(int id) { return idToPosition.get(id, -1) != -1; }
    Tab getTab(int i) { return i >= 0 && i < tabs.size() ? tabs.get(i) : null; }
    Tab findDefaultTab() { return showAllChatsTab ? tabs.get(0) : null; }
    boolean currentTabIsDefault() { return currentPosition == 0; }
    void toggleAllTabs(boolean show) { showAllChatsTab = show; }
    void setEnabled(boolean value) { enabled = value; }
    void invalidate() {}
    void scrollToChild(int position) { scrollingToChild = position; }
    static class ListView { void invalidateViews() {} }
    final ListView listView = new ListView();
    final Delegate delegate = new Delegate();
    static class Delegate {
        final List<Float> frames = new ArrayList<>();
        final List<String> selected = new ArrayList<>(), highlighted = new ArrayList<>();
        void onPageScrolled(float progress) { frames.add(progress); }
        void onPageSelected(Tab tab, boolean forward) { selected.add(tab.id + ":" + forward); }
        void onTabSelected(Tab tab, boolean forward, boolean animated) { highlighted.add(tab.id + ":" + forward); }
    }
    METHODS
    public static void main(String[] args) {
        FolderMotionTest tap = new FolderMotionTest();
        NekoConfig.hideAllTab.active = true;
        tap.scrollToTab(tap.tabs.get(2), 2);
        ValueAnimator first = tap.indicatorAnimator;
        assert first.duration == 320;
        assert tap.showAllChatsTab && !tap.enabled && tap.isAnimatingIndicator();
        first.frame(.5f);
        first.frame(1f);
        assert tap.delegate.frames.equals(List.of(0f, .5f));
        first.end();
        assert tap.delegate.frames.equals(List.of(0f, .5f, 1f));
        assert !tap.showAllChatsTab && tap.enabled && !tap.isAnimatingIndicator();

        tap.scrollToTab(tap.tabs.get(1), 9); // id is not the visible position
        assert tap.previousPosition == 2 && tap.currentPosition == 1;
        assert tap.delegate.selected.equals(List.of("17:true", "9:false"));
        tap.stopAnimatingIndicator();
        assert Collections.frequency(tap.delegate.frames, 1f) == 2 && tap.enabled;

        FolderMotionTest drag = new FolderMotionTest();
        drag.setSwipeProgress(9, .5f);
        drag.setSwipeProgress(9, .5f);
        drag.setSwipeProgress(9, 1.2f);
        assert drag.selectedTabId == 4 && drag.manualScrollingToId == 9 && drag.animatingIndicatorProgress == 1f;
        drag.setSwipeProgress(9, .4f);
        drag.setSwipeProgress(9, 0);
        assert drag.currentPosition == 0 && drag.manualScrollingToId == -1 && drag.scrollingToChild == 0;
        assert drag.delegate.highlighted.equals(List.of("9:true", "4:false")) && drag.showAllChatsTab;
        drag.setSwipeProgress(9, 1f);
        drag.selectTabWithId(9, 1f);
        assert drag.currentPosition == 1 && drag.selectedTabId == 9 && drag.manualScrollingToId == -1;
        assert Collections.frequency(drag.delegate.highlighted, "9:true") == 2 && !drag.showAllChatsTab;

        FolderMotionTest takeover = new FolderMotionTest();
        takeover.setSwipeProgress(9, .6f);
        takeover.rebaseSwipe(9, 4, .4f);
        assert takeover.currentPosition == 1 && takeover.manualScrollingToId == 4 && takeover.showAllChatsTab;
        assert takeover.delegate.highlighted.equals(List.of("9:true"));
        takeover.selectTabWithId(4, 1f);
        assert takeover.currentPosition == 0 && takeover.showAllChatsTab;
    }
}
""".replace("METHODS", methods))


def test_incoming_folder_starts_on_correct_side_and_pages_slide_together(tmp_path):
    methods = members(
        "ui/DialogsActivity.java", "public void onPageSelected(FilterTabsView.Tab tab, boolean forward)",
        "public void onPageScrolled(float progress)", "private boolean shouldReturnToCurrentFolder(",
    )
    run_java(tmp_path, "FolderPagesTest", """
import java.util.ArrayList;

class FolderPagesTest {
    static class View {
        static final int VISIBLE = 0, GONE = 8;
    }
    static class ViewPage {
        int selectedType, visibility = View.GONE;
        float x;
        boolean isLocked;
        final Adapter dialogsAdapter = new Adapter();
        int getMeasuredWidth() { return 320; }
        float getX() { return x; }
        void setTranslationX(float x) { this.x = x; }
        void setVisibility(int visibility) { this.visibility = visibility; }
        int getVisibility() { return visibility; }
    }
    static class Adapter {
        void resume() {}
        void pause() {}
    }
    static class MotionEvent {
        static final int ACTION_UP = 1, ACTION_CANCEL = 3;
    }
    static class AppUtils {
        static int getSwipeVelocity() { return 1000; }
    }
    static class FilterTabsView {
        static class Tab { int id = 1; boolean isDefault, isLocked; }
        void shakeLock(int id) {}
    }
    static class LimitReachedBottomSheet {
        static final int TYPE_FOLDERS = 1;
        LimitReachedBottomSheet(Object activity, Object context, int type, int account, Object callback) {}
    }
    static class MessagesController {
        static class DialogFilter {}
        ArrayList<DialogFilter> getDialogFilters() { return new ArrayList<>(); }
    }
    final ViewPage[] viewPages = {new ViewPage(), new ViewPage()};
    final FilterTabsView filterTabsView = new FilterTabsView();
    final Object context = null;
    int currentAccount, settles;
    boolean animatingForward;
    float additionalOffset;
    MessagesController getMessagesController() { return new MessagesController(); }
    void showDialog(Object dialog) { throw new AssertionError(); }
    void showScrollbars(boolean show) {}
    void switchToCurrentSelectedMode(boolean animated) {}
    void updateUnreadOnlyBanner(int id, boolean animated) {}
    void updateUnreadOnlyBanner(boolean animated) {}
    void updateCounters(boolean animated) { settles++; }
    void checkListLoad(ViewPage page) {}
    METHODS
    public static void main(String[] args) {
        for (boolean forward : new boolean[] {true, false}) {
            FolderPagesTest t = new FolderPagesTest();
            t.viewPages[0].visibility = View.VISIBLE;
            t.onPageScrolled(.25f); // no destination
            assert t.viewPages[0].x == 0;
            FilterTabsView.Tab tab = new FilterTabsView.Tab();
            tab.isDefault = true;
            t.onPageSelected(tab, forward);
            int direction = forward ? 1 : -1;
            assert t.viewPages[1].x == direction * 320 && t.viewPages[1].visibility == View.VISIBLE;
            t.onPageScrolled(.375f);
            assert t.viewPages[0].x == direction * -120 && t.viewPages[1].x == direction * 200;
            assert !t.shouldReturnToCurrentFolder(MotionEvent.ACTION_UP, 0, 0);
            assert t.shouldReturnToCurrentFolder(MotionEvent.ACTION_CANCEL, 0, 0);
            t.additionalOffset = 1f;
            assert t.shouldReturnToCurrentFolder(MotionEvent.ACTION_UP, direction * 2000, 0);
            assert !t.shouldReturnToCurrentFolder(MotionEvent.ACTION_UP, direction * -2000, 0);
            t.onPageScrolled(1f);
            t.onPageScrolled(1f);
            assert t.viewPages[0].x == 0 && t.viewPages[0].selectedType == tab.id && t.settles == 1;
            assert t.viewPages[1].visibility == View.GONE;
        }
    }
}
""".replace("METHODS", methods.replace("DialogsActivity.this", "this")))


def test_feed_tab_selects_local_or_official_feed(tmp_path):
    create = members("ui/MainTabsActivity.java", "protected BaseFragment createBaseFragmentAt(")
    assert "new FeedActivity(args)" in create and "new NewsActivity()" in create
    assert "new ContactsActivity(args)" in create and "new CallLogActivity(args)" in create
    policy = members("ui/MainTabsActivity.java", "private boolean isOfficialNewsTabEnabled(", "private boolean isLocalFeedTabEnabled(", "private boolean isFeedTabEnabled(")
    run_java(tmp_path, "FeedChoiceTest", """
class FeedChoiceTest {
    static class AppearanceConfig { static boolean shown; static boolean showFeedTab() { return shown; } }
    static class Controller { boolean allowed; boolean newsFeedAllowed() { return allowed; } }
    final Controller controller = new Controller();
    Controller getMessagesController() { return controller; }
    POLICY
    public static void main(String[] args) {
        var test = new FeedChoiceTest();
        for (boolean shown : new boolean[]{false, true}) for (boolean allowed : new boolean[]{false, true}) {
            AppearanceConfig.shown = shown;
            test.controller.allowed = allowed;
            assert test.isFeedTabEnabled() == shown;
            assert test.isOfficialNewsTabEnabled() == (shown && allowed);
            assert test.isLocalFeedTabEnabled() == (shown && !allowed);
            assert !(test.isOfficialNewsTabEnabled() && test.isLocalFeedTabEnabled());
        }
    }
}
""".replace("POLICY", policy))


def test_profile_media_grid_keeps_its_gesture_at_the_edge(tmp_path):
    policy = members("ui/ProfileActivity.java", "static final class MediaGridGesture")
    run_java(tmp_path, "ProfileGridTest", """
class ProfileGridTest {
    POLICY
    public static void main(String[] args) {
        final MediaGridGesture touch = new MediaGridGesture();
        final int slop = 8;

        // A swipe from part way down a grid doesn't become a profile pull at the first row.
        touch.begin(true, true, true);
        touch.move(0, 180, slop);
        assert touch.keepsGrid();
        touch.move(0, -90, slop);
        assert touch.keepsGrid();
        touch.end();
        assert !touch.keepsGrid();
        touch.begin(true, true, false);
        touch.move(0, 300, slop);
        assert touch.keepsGrid();

        // A new downward swipe at the first row can go back to the profile.
        touch.begin(true, false, true);
        touch.move(2, 5, slop);
        assert touch.keepsGrid();
        touch.move(3, 40, slop);
        assert !touch.keepsGrid();

        // Scrolling forward, a horizontal tab swipe, and a pinch never move the header.
        touch.begin(true, false, true);
        touch.move(1, -20, slop);
        touch.move(1, 30, slop);
        assert touch.keepsGrid();
        touch.begin(true, false, true);
        touch.move(28, 11, slop);
        touch.move(20, 40, slop);
        assert touch.keepsGrid();
        touch.begin(true, false, true);
        touch.onAdditionalPointer();
        touch.move(1, 60, slop);
        assert touch.keepsGrid();

        // The normal scroll on the profile and the initial collapse into unpinned media still work.
        touch.begin(false, true, true);
        assert !touch.keepsGrid();
        touch.begin(true, false, false);
        assert !touch.keepsGrid();
    }
}
""".replace("POLICY", policy))


def test_folder_width_does_not_flip_during_height_animation_and_selector_tracks_scroll(tmp_path):
    # There is also a TabView.onMeasure with this signature; take the strip's implementation.
    methods = members(
        "ui/Components/FilterTabsView.java",
        "protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {\n        final int width =",
        "private void measureTabs(", "private void updateTabOffsets(",
        "private void getTabSelectorBounds(", "public void setExtraTabWidth(", "public void requestLayout(",
    )
    run_java(tmp_path, "FolderGeometryTest", """
import java.util.*;

class Frame {
    int layouts;
    void onMeasure(int w, int h) {}
    public void requestLayout() { layouts++; }
}
class FolderGeometryTest extends Frame {
    static class MeasureSpec {
        static final int EXACTLY = 1;
        static int getSize(int width) { return width; }
        static int makeMeasureSpec(int height, int mode) { return height; }
    }
    static class Flags { boolean Bool() { return false; } int Int() { return 0; } }
    static class NekoConfig { static final Flags hideAllTab = new Flags(), tabsTitleType = new Flags(); }
    static class NekoXConfig { static final int TITLE_TYPE_ICON = 1; }
    static class FolderIconHelper { static float getTabPadding() { return 25f; } }
    static class R { static class string { static final int FilterAllChats = 0, FilterAllChatsShort = 1; } }
    static class LocaleController { static String getString(int res) { return res == 0 ? "All Chats" : "All"; } }
    static class HintView2 { static float measureCorrectly(String title, Object paint) { return title.length() * 6f; } }
    static class RecyclerView { static class ItemAnimator {} }
    static class ListView {
        RecyclerView.ItemAnimator getItemAnimator() { return null; }
        void setItemAnimator(RecyclerView.ItemAnimator animator) {}
    }
    class Adapter {
        int reloads;
        void notifyDataSetChanged() { reloads++; FolderGeometryTest.this.requestLayout(); }
        void notifyItemRangeChanged(int start, int end, int payload) { notifyDataSetChanged(); }
    }
    class Tab {
        String title;
        final boolean isDefault;
        int measures;
        Tab(String title, boolean isDefault) { this.title = title; this.isDefault = isDefault; }
        int getWidth(boolean store) { measures++; return widthWithTitle(title.length() * 6); }
        int widthWithTitle(int size) { return Math.max(dp(16), size); }
        boolean setTitle(String newTitle, Object e, boolean noanimate) {
            if (newTitle.equals(title)) return false;
            title = newTitle;
            return true;
        }
    }
    static class TabView {
        Tab currentTab;
        float x;
        int tabWidth, measuredWidth, animateFromTabWidth;
        boolean animateTabWidth;
        float changeProgress;
        float getX() { return x; }
        int getMeasuredWidth() { return measuredWidth; }
    }
    static class RectF {
        float left, right;
        void set(float left, float top, float right, float bottom) { this.left = left; this.right = right; }
    }
    static class Widths extends HashMap<Integer, Integer> {
        int get(int index) { return getOrDefault(index, 0); }
        void put(int index, int value) { super.put(index, value); }
    }
    static class LayoutManager {
        TabView view;
        TabView findViewByPosition(int position) { return position == 1 ? view : null; }
    }
    static final int TABS_HEIGHT_DP = 36;
    final List<Tab> tabs = List.of(new Tab("All Chats", true), new Tab("Work", false));
    final Widths positionToWidth = new Widths(), positionToX = new Widths();
    final Object textPaint = new Object();
    final int listViewPaddingH = 7;
    final ListView listView = new ListView();
    final Adapter adapter = new Adapter();
    final LayoutManager layoutManager = new LayoutManager();
    int measuredTabsWidth = -1, measuredTabPadding = -1, additionalTabWidth, extraTabWidth = -1, bannerHeight;
    boolean tabsWidthsDirty = true, ignoreLayout, localIconWidthsChanged;
    Tab getTab(int i) { return tabs.get(i); }
    static int dp(float n) { return Math.round(n); }
    static float lerp(float a, float b, float f) { return a + (b - a) * f; }
    int getPaddingLeft() { return 0; }
    int getPaddingRight() { return 0; }
    int getPaddingTop() { return 0; }
    int getPaddingBottom() { return 0; }
    float getUnreadOnlyBannerHeight() { return bannerHeight; }
    METHODS
    public static void main(String[] args) {
        FolderGeometryTest test = new FolderGeometryTest();
        test.onMeasure(203, 0);
        assert test.additionalTabWidth == 30 && test.adapter.reloads == 1;
        assert !test.ignoreLayout && test.layouts == 0;
        int measures = test.tabs.get(0).measures + test.tabs.get(1).measures;
        for (int i = 0; i < 48; i++) {
            test.bannerHeight = i;
            test.onMeasure(203, 0);
            assert test.additionalTabWidth == 30;
        }
        assert test.adapter.reloads == 1 && measures == test.tabs.get(0).measures + test.tabs.get(1).measures;
        test.requestLayout();
        assert test.layouts == 1;

        RectF offscreen = new RectF(), attached = new RectF();
        int padding = 25 + test.additionalTabWidth;
        float scroll = -33;
        test.getTabSelectorBounds(1, padding, scroll, offscreen);
        TabView view = test.layoutManager.view = new TabView();
        view.currentTab = test.tabs.get(1);
        view.x = test.positionToX.get(1) + scroll;
        view.tabWidth = test.positionToWidth.get(1);
        view.measuredWidth = view.tabWidth + padding;
        test.getTabSelectorBounds(1, padding, scroll, attached);
        assert attached.left == offscreen.left && attached.right == offscreen.right;
        view.x -= 9;
        test.getTabSelectorBounds(1, padding, scroll, attached);
        assert attached.left == offscreen.left - 9 && attached.right == offscreen.right - 9;

        test.onMeasure(108, 0);
        assert test.tabs.get(0).title.equals("All") && test.additionalTabWidth == 1;
        test.setExtraTabWidth(0);
        test.onMeasure(203, 0);
        assert test.tabs.get(0).title.equals("All Chats") && test.additionalTabWidth == 0;
        test.setExtraTabWidth(12);
        test.onMeasure(203, 0);
        assert test.additionalTabWidth == 12;
    }
}
""".replace("METHODS", methods))


def test_local_dictation_without_premium_keeps_other_speech_checks(tmp_path):
    controls = members("messenger/MessagesController.java", "public boolean speechToTextAllowed(")
    policy = members(
        "ui/Dictation/DictationAsr.java", "public static boolean isDictationSupported(",
        "public static boolean isDictationUsable(", "public static boolean isAllowed(",
        "public static boolean isLocalTranscriptionAvailable(", "public static boolean isLocalTranscription(int account)",
    ).replace("org.telegram.messenger.", "")
    hold = members("ui/Dictation/Dictation.java", "public static boolean canReplaceVoice(Context context, int account)")
    hold = hold.replace("DictationAsr.", "").replace("android.text.", "")
    run_java(tmp_path, "DictationPolicyTest", """
class DictationPolicyTest {
    static class UserConfig {
        static final UserConfig user = new UserConfig();
        boolean premium;
        static boolean isValidAccount(int account) { return account == 0; }
        static UserConfig getInstance(int account) { assert isValidAccount(account); return user; }
        boolean isPremium() { return premium; }
    }
    static class Mode {
        String value;
        String get() { return value; }
    }
    static class Config { final Mode speechToText = new Mode(); }
    static class MessagesController {
        static final MessagesController controller = new MessagesController();
        final Config config = new Config();
        static MessagesController getInstance(int account) { assert UserConfig.isValidAccount(account); return controller; }
        UserConfig getUserConfig() { return UserConfig.user; }
        CONTROLS
    }
    static class DictationModels {
        static boolean catalog, autoDownload;
        static boolean hasModels() { return catalog; }
        static boolean canAutoDownload() { return autoDownload; }
    }
    static class Context {
        final java.util.List<String> languages;
        Context(String... languages) { this.languages = java.util.List.of(languages); }
    }
    static class DictationLanguages {
        static java.util.List<String> keyboard(Context context) { return context.languages; }
    }
    static class TextUtils {
        static boolean isEmpty(String value) { return value == null || value.isEmpty(); }
    }
    static String modelOf(String language) { return language.equals("en") || language.equals("ru") ? language : null; }
    static boolean downloaded;
    static boolean anyDownloaded() { return downloaded; }
    static DictationPolicyTest prefs() { return new DictationPolicyTest(); }
    boolean getBoolean(String key, boolean fallback) { return fallback; }
    POLICY
    HOLD
    public static void main(String[] args) {
        Mode mode = MessagesController.controller.config.speechToText;
        mode.value = "premium";
        assert !isDictationSupported(0) && !isDictationSupported(-1);
        DictationModels.catalog = true;
        assert isDictationSupported(0) && !isDictationUsable(0);
        assert canReplaceVoice(new Context("ru-RU", "en-US"), 0);
        assert canReplaceVoice(new Context("en-US"), 0);
        assert !canReplaceVoice(new Context("en-US", "fr-FR"), 0);
        assert !canReplaceVoice(new Context("ru-RU"), -1) && !canReplaceVoice(null, 0);
        DictationModels.autoDownload = true;
        assert isDictationUsable(0) && !isLocalTranscriptionAvailable(0) && isLocalTranscription(0);
        DictationModels.autoDownload = false;
        downloaded = true;
        assert isDictationUsable(0);
        UserConfig.user.premium = true;
        assert isDictationUsable(0) && isLocalTranscriptionAvailable(0) && !isLocalTranscription(0);
        UserConfig.user.premium = false;
        mode.value = "enabled";
        assert isDictationUsable(0) && isLocalTranscriptionAvailable(0);
        for (String value : new String[]{"disabled", "unknown", null}) {
            mode.value = value;
            assert !isDictationSupported(0) && !isDictationUsable(0) && !isLocalTranscriptionAvailable(0);
            assert !canReplaceVoice(new Context("ru-RU"), 0);
        }
    }
}
""".replace("CONTROLS", controls).replace("POLICY", policy).replace("HOLD", hold))

    composer = (JAVA / "ui/Components/ChatActivityEnterView.java").read_text(encoding="utf-8")
    theme = (JAVA / "ui/ThemeActivity.java").read_text(encoding="utf-8")
    settings = (JAVA / "ui/Dictation/SpeechSettingsActivity.java").read_text(encoding="utf-8")
    assert "Dictation.isEnabled(currentAccount)" in composer
    assert "Dictation.canReplaceVoice(getContext(), currentAccount)" in composer
    assert "DictationAsr.isDictationSupported(currentAccount)" in theme
    assert "if (!local && !UserConfig.getInstance(currentAccount).isPremium())" in settings


def test_record_button_taps_cycle_only_through_available_modes(tmp_path):
    methods = members(
        "ui/Components/ChatActivityEnterView.java", "private enum RecordMode {",
        "private boolean dictHold(", "public boolean isInVideoMode(", "private boolean canSelectRoundVideo(",
        "private boolean canSelectDictation(", "private void switchRecordMode(", "private void refreshRecordMode(",
        "private void cancelPendingRecordStart(", "private boolean finishPendingRecordTap(",
    ).replace("org.telegram.ui.Dictation.", "")
    run_java(tmp_path, "RecordModeCycleTest", """
class RecordModeCycleTest {
    static class Dictation {
        static boolean enabled = true, keyboardModel = true;
        static boolean isEnabled(int account) { assert account == 1; return enabled; }
        static boolean canReplaceVoice(Object context, int account) { assert account == 1; return keyboardModel; }
    }
    static class Toggle {
        boolean value;
        boolean Bool() { return value; }
    }
    static class NekoConfig {
        static final Toggle useChatAttachMediaMenu = new Toggle(), disableVibration = new Toggle();
    }
    class Delegate {
        int switches, banHints;
        void onSwitchRecordMode(boolean video) { assert video == isInVideoMode(); switches++; }
        void needShowMediaBanHint() { banHints++; }
    }
    static class MotionEvent {
        static final int ACTION_UP = 1, ACTION_CANCEL = 3;
        final int action, x;
        MotionEvent(int action, int x) { this.action = action; this.x = x; }
        int getActionMasked() { return action; }
        float getX() { return x; }
        float getY() { return 0; }
    }
    static class ViewConfiguration {
        static ViewConfiguration get(Object context) { return new ViewConfiguration(); }
        int getScaledTouchSlop() { return 8; }
    }
    static class HapticFeedbackConstants { static final int KEYBOARD_TAP = 3; }
    static class AccessibilityEvent { static final int TYPE_VIEW_CLICKED = 1; }
    static class AndroidUtilities {
        static int cancelled;
        static void cancelRunOnUIThread(Runnable callback) { cancelled++; }
    }
    static class Button {
        int haptics, clicks, visibility = 4;
        float alpha = 1;
        boolean locked;
        boolean isSendButtonVisible() { return locked; }
        int getVisibility() { return visibility; }
        void setAlpha(float alpha) { this.alpha = alpha; }
        void invalidate() {}
        void performHapticFeedback(int type) { haptics++; }
        void sendAccessibilityEvent(int type) { clicks++; }
    }
    static class MessagesController {
        static final MessagesController prefs = new MessagesController();
        boolean videoPref;
        static MessagesController getGlobalMainSettings() { return prefs; }
        boolean getBoolean(String key, boolean fallback) { return videoPref; }
    }

    static final int VISIBLE = 0;
    final int currentAccount = 1;
    final Delegate delegate = new Delegate();
    final Button audioVideoButtonContainer = new Button(), audioVideoSendButton = new Button(), recordCircle = new Button();
    Button recordedAudioPanel;
    final Runnable recordAudioVideoRunnable = () -> { throw new AssertionError("Short tap started recording"); };
    Runnable moveToSendStateRunnable;
    float dictDownX, dictDownY;
    Object parentFragment = new Object(), messageEditText = new Object();
    boolean recordingAudioVideo, recordAudioVideoRunnableStarted, destroyed, isLiveComment, isStories, audioVideoButtonContainerForbidden;
    boolean sendVoiceEnabled = true, sendRoundEnabled = true, sendPlainEnabled = true, hasRecordVideo = true;
    RecordMode recordMode = RecordMode.VOICE;
    Object getContext() { return this; }
    String recordVideoModePreferenceKey() { return "currentModeVideo"; }
    void setRecordMode(RecordMode mode, boolean animated) {
        recordMode = mode;
        if (animated) MessagesController.prefs.videoPref = isInVideoMode();
    }
    METHODS

    void tap() {
        finish(MotionEvent.ACTION_UP, 0);
    }
    void finish(int action, int x) {
        final int previous = AndroidUtilities.cancelled;
        recordAudioVideoRunnableStarted = true;
        assert finishPendingRecordTap(new MotionEvent(action, x));
        assert !recordAudioVideoRunnableStarted && AndroidUtilities.cancelled == previous + 1;
        assert !finishPendingRecordTap(new MotionEvent(action, x));
    }

    public static void main(String[] args) {
        RecordModeCycleTest t = new RecordModeCycleTest();
        t.tap(); assert t.dictHold() && !t.isInVideoMode();
        t.tap(); assert t.isInVideoMode() && !t.dictHold();
        t.tap(); assert t.recordMode == RecordMode.VOICE;
        t.finish(MotionEvent.ACTION_CANCEL, 0);
        t.finish(MotionEvent.ACTION_UP, 9);
        t.recordCircle.locked = true;
        t.tap();
        t.recordCircle.locked = false;
        t.recordedAudioPanel = new Button();
        t.recordedAudioPanel.visibility = VISIBLE;
        t.tap();
        t.recordedAudioPanel = null;
        assert t.recordMode == RecordMode.VOICE && t.delegate.switches == 3;
        assert t.audioVideoButtonContainer.clicks == 3 && t.audioVideoButtonContainer.haptics == 3;

        Dictation.enabled = false;
        t.tap(); assert t.isInVideoMode();
        t.tap(); assert t.recordMode == RecordMode.VOICE;
        Dictation.enabled = true;
        t.hasRecordVideo = false;
        t.tap(); assert t.dictHold();
        t.tap(); assert t.recordMode == RecordMode.VOICE;
        t.hasRecordVideo = true;
        t.sendRoundEnabled = false;
        t.tap(); assert t.dictHold();
        t.tap(); assert t.recordMode == RecordMode.VOICE;
        t.sendPlainEnabled = false;
        t.tap(); assert t.recordMode == RecordMode.VOICE && t.delegate.banHints == 1;
        t.sendPlainEnabled = true;
        assert t.canSelectDictation();
        NekoConfig.useChatAttachMediaMenu.value = true;
        assert !t.canSelectDictation();
        NekoConfig.useChatAttachMediaMenu.value = false;
        t.isLiveComment = true;
        assert !t.canSelectDictation();
        t.isLiveComment = false;

        t.sendVoiceEnabled = false;
        t.refreshRecordMode(); assert t.dictHold();
        t.tap(); assert t.dictHold(); // dictation only
        t.sendRoundEnabled = true;
        t.tap(); assert t.isInVideoMode();
        t.tap(); assert t.dictHold();
        t.recordingAudioVideo = true;
        Dictation.keyboardModel = false;
        t.refreshRecordMode(); assert t.dictHold(); // don't reinterpret an active dictation as a video
        t.recordingAudioVideo = false;
        t.refreshRecordMode(); assert t.isInVideoMode();
        t.sendRoundEnabled = false;
        t.refreshRecordMode(); assert t.audioVideoButtonContainerForbidden && t.audioVideoButtonContainer.alpha == 0.5f;
    }
}
""".replace("METHODS", methods))


def test_selected_dictation_holds_and_releases_into_draft_not_media():
    composer = "ui/Components/ChatActivityEnterView.java"
    start = members(composer, "private Runnable recordAudioVideoRunnable = new Runnable()")
    touch = members(composer, "audioVideoButtonContainer = new FrameLayout(context)")
    assert start.index("Manifest.permission.RECORD_AUDIO}, 3") < start.index("startDictRecording();")
    assert "if (dictHold())" in start and start.index("startDictRecording();") < start.index(".startRecording(")
    assert "if (hasRecordVideo || dictHold() || canSelectDictation())" in touch
    assert "if (finishPendingRecordTap(motionEvent))" in touch and "dictRecordingStop();" in touch
    assert "ensureDictation().startEmbedded();" in members(composer, "private void startDictRecording(")
    stop = members(composer, "private void dictRecordingStop(")
    assert "stopEmbedded();" in stop and "sendMessage" not in stop and "MediaController" not in stop


def test_animated_record_icon_crossfades_to_and_from_dictation(tmp_path):
    methods = members(
        "ui/Components/ChatActivityEnterViewAnimatedIconView.java", "public enum State {",
        "private enum TransitState {", "private static int staticResourceFor(", "public void setState(",
        "private void setDictationIcon(", "private void updateContentDescription(",
        "private TransitState getAnyState(", "private TransitState getState(",
    )
    run_java(tmp_path, "RecordButtonCrossfadeTest", """
import java.util.HashMap;
import java.util.Map;

class RecordButtonCrossfadeTest {
    static class R {
        static class drawable {
            static final int input_mic_pressed = 1, input_dictation = 2, input_video_pressed = 3,
                msg_sticker = 4, input_keyboard = 5, msg_gif = 6, ic_ab_other = 7, input_smile = 8;
        }
        static class raw {
            static final int voice_and_video = 9, sticker_to_keyboard = 10, smile_to_keyboard = 11,
                keyboard_to_sticker = 12, keyboard_to_gif = 13, keyboard_to_smile = 14,
                gif_to_keyboard = 15, gif_to_smile = 16, smile_to_gif = 17, smile_to_sticker = 18, sticker_to_smile = 19;
        }
        static class string {
            static final int AccDescrVoiceMessage = 20, AccDescrHoldToDictate = 21, AccDescrVideoMessage = 22;
        }
    }
    static class Drawable {
        final int resource;
        Drawable(int resource) { this.resource = resource; }
        Drawable mutate() { return this; }
    }
    static class TransitionDrawable extends Drawable {
        final Drawable[] layers;
        boolean crossFade;
        int duration;
        TransitionDrawable(Drawable[] layers) { super(0); this.layers = layers; }
        void setCrossFadeEnabled(boolean value) { crossFade = value; }
        void startTransition(int ms) { duration = ms; }
    }
    static class RLottieDrawable extends Drawable {
        boolean started;
        RLottieDrawable(int resource) { super(resource); }
        void stop() { started = false; }
        void start() { started = true; }
        void setProgress(float value, boolean async) {}
        void setCustomEndFrame(int frame) {}
        void setAutoRepeat(int value) {}
        void setOnAnimationEndListener(Runnable end) {}
    }
    static class AndroidUtilities {
        static Runnable pending;
        static void runOnUIThread(Runnable start) { pending = start; }
    }
    static class LocaleController { static int getString(int res) { return res; } }
    static class Resources { Drawable getDrawable(int resource) { return new Drawable(resource); } }
    final Map<TransitState, RLottieDrawable> stateMap = new HashMap<>();
    State currentState;
    TransitState animatingState;
    Drawable icon;
    int description;
    RecordButtonCrossfadeTest() {
        for (TransitState state : TransitState.values()) stateMap.put(state, new RLottieDrawable(state.resource));
    }
    void setContentDescription(int resource) { description = resource; }
    Resources getResources() { return new Resources(); }
    boolean useStaticIcons() { return false; }
    Drawable getDrawable() { return icon; }
    void setImageResource(int resource) { icon = new Drawable(resource); }
    void setImageDrawable(Drawable drawable) { icon = drawable; }
    void setAnimation(RLottieDrawable drawable) { icon = drawable; }
    void stopAnimation() { if (icon instanceof RLottieDrawable) ((RLottieDrawable) icon).stop(); }
    void clearAnimationDrawable() { stopAnimation(); icon = null; }
    METHODS

    void checkFade(int from, int to) {
        assert icon instanceof TransitionDrawable;
        TransitionDrawable fade = (TransitionDrawable) icon;
        assert fade.crossFade && fade.duration > 0;
        assert fade.layers.length == 2 && fade.layers[0].resource == from && fade.layers[1].resource == to;
    }

    public static void main(String[] args) {
        RecordButtonCrossfadeTest t = new RecordButtonCrossfadeTest();
        t.setState(State.VOICE, false);
        t.setState(State.DICTATION, true);
        t.checkFade(R.drawable.input_mic_pressed, R.drawable.input_dictation);
        assert t.description == R.string.AccDescrHoldToDictate;
        Drawable fade = t.icon;
        t.setState(State.DICTATION, true); // a recording-interface refresh must not reset the fade
        assert t.icon == fade;
        t.setState(State.VIDEO, true); // even before the mic-to-dictation fade ends
        t.checkFade(R.drawable.input_dictation, R.drawable.input_video_pressed);

        t.setState(State.VOICE, true);
        assert t.animatingState == TransitState.VIDEO_TO_VOICE && t.icon instanceof RLottieDrawable;
        RLottieDrawable morph = (RLottieDrawable) t.icon;
        Runnable start = AndroidUtilities.pending;
        t.setState(State.DICTATION, true);
        start.run();
        assert !morph.started; // a queued morph from a previous tap can't restart now
        t.checkFade(R.drawable.input_mic_pressed, R.drawable.input_dictation);
        t.setState(State.VOICE, true);
        t.checkFade(R.drawable.input_dictation, R.drawable.input_mic_pressed);
        t.setState(State.DICTATION, false);
        assert t.icon.resource == R.drawable.input_dictation && !(t.icon instanceof TransitionDrawable);
    }
}
""".replace("METHODS", methods))


def test_static_record_icon_replaces_interrupted_fade_without_showing_mic(tmp_path):
    composer = "ui/Components/ChatActivityEnterView.java"
    routing = members(composer, "private void updateRecordButtonIcon(")
    assert "updateRecordButtonIcon(animated);" in members(composer, "private void setRecordMode(")
    assert "drawDictHoldIcon" not in (JAVA / composer).read_text(encoding="utf-8")
    animated_state = members("ui/Components/ChatActivityEnterViewAnimatedIconView.java", "public enum State {")
    static_methods = members(
        JAVA.parents[1] / "app/exteraless/components/ChatActivityEnterViewStaticIconView.java",
        "public enum State {", "public static State fromAnimatedState(",
        "public static ChatActivityEnterViewAnimatedIconView.State toAnimatedState(", "public void setState(",
    )
    run_java(tmp_path, "StaticRecordButtonIconsTest", """
class StaticRecordButtonIconsTest {
    static class R {
        static class drawable {
            static final int input_mic_pressed = 1, input_dictation = 2, input_video_pressed = 3,
                msg_sticker = 4, input_keyboard = 5, msg_gif = 6, ic_ab_other = 7, input_smile = 8;
        }
        static class string {
            static final int AccDescrVoiceMessage = 9, AccDescrHoldToDictate = 10, AccDescrVideoMessage = 11;
        }
    }
    static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;
    static class View { static final int SCALE_X = 1, SCALE_Y = 2, ALPHA = 3; }
    static class ImageView {
        int resource, visibility;
        float alpha;
        void setImageResource(int value) { resource = value; }
        void setVisibility(int value) { visibility = value; }
        void setAlpha(float value) { alpha = value; }
        void setScaleX(float value) {}
        void setScaleY(float value) {}
    }
    static class Animator {}
    static class AnimatorListenerAdapter { public void onAnimationEnd(Animator animation) {} }
    static class ObjectAnimator {
        static ObjectAnimator ofFloat(ImageView view, int property, float value) { return new ObjectAnimator(); }
    }
    static class AnimatorSet extends Animator {
        AnimatorListenerAdapter listener;
        long duration;
        void setDuration(long ms) { duration = ms; }
        void playTogether(ObjectAnimator... animators) {}
        void addListener(AnimatorListenerAdapter value) { listener = value; }
        void start() {}
        void cancel() { listener.onAnimationEnd(this); }
    }
    static class NekoConfig {
        static final NekoConfig useChatAttachMediaMenu = new NekoConfig();
        boolean enabled;
        boolean Bool() { return enabled; }
    }
    static class LocaleController { static int getString(int res) { return res; } }
    static class ChatActivityEnterViewAnimatedIconView {
        ANIMATED_STATE
        void setState(State state, boolean animate) { throw new AssertionError("expected static icon view"); }
    }
    static class ChatActivityEnterViewStaticIconView {
        private static final int TRANSITION_DURATION = 200;
        private static final float HIDDEN_SCALE = 0.1f;
        final ImageView[] buttonViews = {new ImageView(), new ImageView()};
        State currentState;
        AnimatorSet buttonsAnimation;
        int description;
        void setContentDescription(int resource) { description = resource; }
        STATIC_METHODS
    }

    Object audioVideoSendButton;
    boolean dictation, video, isStories;
    boolean dictHold() { return dictation; }
    boolean isInVideoMode() { return video; }
    ROUTING

    public static void main(String[] args) {
        StaticRecordButtonIconsTest t = new StaticRecordButtonIconsTest();
        ChatActivityEnterViewStaticIconView view = new ChatActivityEnterViewStaticIconView();
        t.audioVideoSendButton = view;
        t.updateRecordButtonIcon(false);
        assert view.buttonViews[0].resource == R.drawable.input_mic_pressed && view.buttonsAnimation == null;
        t.dictation = true;
        t.updateRecordButtonIcon(true);
        assert view.description == R.string.AccDescrHoldToDictate && view.buttonsAnimation.duration > 0;
        assert view.buttonViews[0].resource == R.drawable.input_mic_pressed && view.buttonViews[0].alpha == 1;
        assert view.buttonViews[1].resource == R.drawable.input_dictation && view.buttonViews[1].alpha == 0;
        assert ChatActivityEnterViewStaticIconView.toAnimatedState(view.currentState)
            == ChatActivityEnterViewAnimatedIconView.State.DICTATION;
        AnimatorSet fade = view.buttonsAnimation;
        t.updateRecordButtonIcon(true);
        assert view.buttonsAnimation == fade;

        t.dictation = false;
        t.video = true;
        t.updateRecordButtonIcon(true); // interrupt with the next tap before the animation ends
        assert view.buttonsAnimation != fade;
        assert view.buttonViews[0].resource == R.drawable.input_dictation && view.buttonViews[0].alpha == 1;
        assert view.buttonViews[1].resource == R.drawable.input_video_pressed && view.buttonViews[1].alpha == 0;
        view.buttonsAnimation.cancel();
        assert view.buttonViews[0].resource == R.drawable.input_video_pressed && view.buttonViews[1].visibility == INVISIBLE;

        NekoConfig.useChatAttachMediaMenu.enabled = true;
        t.updateRecordButtonIcon(false);
        assert view.buttonViews[0].resource == R.drawable.ic_ab_other;
        t.isStories = true;
        t.updateRecordButtonIcon(false);
        assert view.buttonViews[0].resource == R.drawable.input_video_pressed;
    }
}
""".replace("ANIMATED_STATE", animated_state).replace("STATIC_METHODS", static_methods).replace("ROUTING", routing))
