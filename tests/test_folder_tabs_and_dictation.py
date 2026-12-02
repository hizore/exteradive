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


def test_news_waits_for_the_pager_to_settle(tmp_path):
    method = members("ui/NewsActivity.java", "private void syncTabs(")
    run_java(tmp_path, "NewsTabsTest", """
class NewsTabsTest {
    static class Tabs {
        boolean animating;
        int selected, target = -1;
        boolean isAnimatingIndicator() { return animating; }
        void selectTabWithId(int id, float progress) { assert progress == 1f; selected = id; }
        void setSwipeProgress(int id, float progress) { assert progress > 0f; target = id; }
    }
    static class Pager {
        int current;
        float position;
        int getCurrentPosition() { return current; }
        float getPositionAnimated() { return position; }
    }
    final Tabs tabs = new Tabs();
    final Pager pager = new Pager();
    METHOD
    public static void main(String[] args) {
        NewsTabsTest test = new NewsTabsTest();
        test.pager.position = 1f;
        test.tabs.animating = true;
        test.syncTabs();
        assert test.tabs.target == -1;
        test.tabs.animating = false;
        test.syncTabs();
        assert test.tabs.target == 1 && test.tabs.selected == 0;
        test.pager.current = 1;
        test.syncTabs();
        assert test.tabs.selected == 1;
    }
}
""".replace("METHOD", method))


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
