"""Exercise the transition geometry on the JVM without starting an Android device."""
import subprocess
from pathlib import Path


UI = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram/ui"


def spring_source():
    menu = (UI / "ActionBar/ContextMenuMotion.java").read_text(encoding="utf-8")
    curves = menu[menu.index("    public static final TimeInterpolator OPEN ="):menu.index("    public static final TimeInterpolator OPACITY_IN")]
    factory = menu[menu.index("    private static TimeInterpolator spring("):menu.index("    @FunctionalInterface")]
    return "interface TimeInterpolator { float getInterpolation(float t); }\n" + curves + factory


def run_java(tmp_path, name, source):
    path = tmp_path / f"{name}.java"
    path.write_text(source, encoding="utf-8")
    for command in (["javac", str(path)], ["java", "-cp", str(tmp_path), name]):
        result = subprocess.run(command, capture_output=True, text=True)
        assert result.returncode == 0, result.stdout + result.stderr


def test_chat_close_transforms_the_outgoing_container_and_cleans_up(tmp_path):
    source = (UI / "ActionBar/ActionBarLayout.java").read_text(encoding="utf-8")
    assert "CHAT_TRANSITION_DURATION = 235" in source
    assert "chatTransition = !preview && !predictiveBackInProgress && currentFragment instanceof ChatActivity" in source
    assert "if (!USE_ACTIONBAR_CROSSFADE || slidingChatContainer != null)" in source
    frames = source[source.index("    private void prepareChatSlide("):source.index("    private void startChatTransition(")]
    reset = source[source.index("    private void resetChatTransition("):source.index("    private void startLayoutAnimation(")]
    run_java(tmp_path, "ChatTransitionTest", """
class ChatTransitionTest {
    static class BaseFragment {}
    static class ChatActivity extends BaseFragment {
        final int account;
        final long dialog;
        ChatActivity(int account, long dialog) { this.account = account; this.dialog = dialog; }
        int getCurrentAccount() { return account; }
        long getDialogId() { return dialog; }
    }
    static class View {
        float alpha = 1, sx = 1, sy = 1, x, y;
        void setAlpha(float v) { alpha = v; }
        void setScaleX(float v) { sx = v; }
        void setScaleY(float v) { sy = v; }
        void setTranslationX(float v) { x = v; }
        void setTranslationY(float v) { y = v; }
        void checkClean() { require(alpha == 1 && sx == 1 && sy == 1 && x == 0 && y == 0); }
    }
    class LayoutContainer extends View {
        float getX() { return getPaddingLeft() + x; }
        int getWidth() { return ChatTransitionTest.this.getWidth() - getPaddingLeft() - getPaddingRight(); }
    }
    static class Canvas {
        float left, right;
        boolean clipRect(float left, float top, float right, float bottom) {
            this.left = left;
            this.right = right;
            require(top == 0 && bottom == 800);
            return left < right;
        }
    }
    static class MathUtils {
        static float clamp(float x, float min, float max) { return Math.min(max, Math.max(min, x)); }
    }
    static class ContextMenuMotion {
        interface Curve { float getInterpolation(float f); }
        static Curve OPACITY_IN = f -> 1 - (float)Math.pow(1 - f, 3);
        SPRING
    }
    static class LocaleController { static boolean isRTL; }
    boolean chatTransition;
    static final boolean USE_ACTIONBAR_CROSSFADE = true;
    float swipeProgress;
    int width = 399;
    int getWidth() { return width; }
    int getHeight() { return 800; }
    int getPaddingLeft() { return 11; }
    int getPaddingRight() { return 23; }
    void invalidateActionBars() {}
    void invalidate() {}
    final LayoutContainer containerView = new LayoutContainer(), containerViewBack = new LayoutContainer();
    LayoutContainer slidingChatContainer;
    static float dp(int value) { return value; }
    static float lerp(float a, float b, float f) { return a + (b - a) * f; }
    static void require(boolean result) { if (!result) throw new AssertionError(); }
    FRAMES
    RESET
    void checkSlide(boolean open, boolean rtl) {
        LocaleController.isRTL = rtl;
        chatTransition = true;
        prepareChatSlide(new ChatActivity(0, -1), new ChatActivity(0, 2), open);
        LayoutContainer moving = open ? containerView : containerViewBack;
        LayoutContainer still = open ? containerViewBack : containerView;
        require(slidingChatContainer == moving);
        Canvas movingClip = new Canvas(), stillClip = new Canvas();
        int paneWidth = moving.getWidth();
        float prevSize = open ? 0 : paneWidth;
        for (int i = 0; i <= 100; i++) {
            applyChatTransitionFrame(open, i / 100f);
            still.checkClean();
            require(moving.alpha == 1 && moving.sx == 1 && moving.sy == 1 && moving.y == 0);
            boolean movingVisible = clipChatSlidePane(movingClip, true);
            boolean stillVisible = clipChatSlidePane(stillClip, false);
            Canvas left = rtl ? movingClip : stillClip;
            Canvas right = rtl ? stillClip : movingClip;
            require(left.left == getPaddingLeft() && right.right == getWidth() - getPaddingRight());
            require(left.right == right.left);
            float size = movingClip.right - movingClip.left;
            require(size >= 0 && size <= paneWidth);
            require(open ? size >= prevSize : size <= prevSize);
            require(movingVisible == (size > 0) && stillVisible == (size < paneWidth));
            prevSize = size;
        }
        require(prevSize == (open ? paneWidth : 0));
        applyChatTransitionFrame(open, .2f);
        resetChatTransition();
        containerView.checkClean();
        containerViewBack.checkClean();
        require(!chatTransition && slidingChatContainer == null);
    }

    public static void main(String[] args) {
        ChatTransitionTest test = new ChatTransitionTest();
        test.chatTransition = true;
        test.prepareChatSlide(new BaseFragment(), new ChatActivity(0, 1), true);
        require(test.slidingChatContainer == null);
        test.prepareChatSlide(new ChatActivity(0, 1), new ChatActivity(0, 1), true);
        require(test.slidingChatContainer == null);
        test.applyChatTransitionFrame(true, 0);
        require(test.containerView.alpha == 0 && test.containerView.x == 32);
        test.applyChatTransitionFrame(true, 1);
        test.containerView.checkClean();
        test.resetChatTransition();
        test.containerViewBack.checkClean();

        test.chatTransition = true;
        LocaleController.isRTL = true;
        test.applyChatTransitionFrame(false, 0);
        float previous = test.containerView.alpha, chat = test.containerViewBack.alpha;
        for (int i = 1; i <= 100; i++) {
            test.applyChatTransitionFrame(false, i / 100f);
            require(test.containerViewBack.x < 0 && test.containerViewBack.sx < 1);
            require(test.containerView.x == 0 && test.containerView.sx == 1);
            require(test.containerView.alpha >= previous && test.containerView.alpha <= 1);
            require(test.containerViewBack.alpha >= 0 && test.containerViewBack.alpha <= chat);
            previous = test.containerView.alpha;
            chat = test.containerViewBack.alpha;
        }
        require(previous == 1 && chat == 0 && test.containerViewBack.x == -32);

        test.applyChatTransitionFrame(false, .3f);
        test.resetChatTransition();
        test.containerView.checkClean();
        test.containerViewBack.checkClean();
        require(!test.chatTransition && test.swipeProgress == 0);
        for (boolean rtl : new boolean[]{false, true}) {
            test.checkSlide(true, rtl);
            test.checkSlide(false, rtl);
        }
        test.chatTransition = true;
        test.prepareChatSlide(new ChatActivity(0, 1), new ChatActivity(1, 1), true);
        require(test.slidingChatContainer == test.containerView);
        test.resetChatTransition();
    }
}
""".replace("FRAMES", frames).replace("RESET", reset).replace("SPRING", spring_source()))


def test_chat_header_remeasures_text_and_centered_avatar_against_menu(tmp_path):
    source = (UI / "Components/ChatAvatarContainer.java").read_text(encoding="utf-8")
    geometry = source[source.index("    private void measureHeaderPositions("):source.index("    private boolean glassMode;")]
    assert "fadeOutToLessWidth" not in source
    assert "canvas.clipRect(headerTextLeft, 0, getHeaderTextClipRight(), getHeight())" in source
    action_bar = (UI / "ActionBar/ActionBar.java").read_text(encoding="utf-8")
    measure = action_bar[action_bar.index("    protected void onMeasure("):action_bar.index("    public void setMenuOffsetSuppressed(")]
    handoff = measure.index("chatHeader.setMeasuredHeaderMenuWidth(headerMenuWidth)")
    assert measure.rindex("menu.measure(") < handoff < measure.index("measureChildWithMargins(child,")
    run_java(tmp_path, "ChatHeaderWidthTest", """
class ChatHeaderWidthTest {
    static final int VISIBLE = 0;
    static class Avatar {
        int visibility;
        int getVisibility() { return visibility; }
    }
    static class MarginLayoutParams { int rightMargin; }
    static class AndroidUtilities { static boolean isTablet() { return false; } }
    static class ChatHeaderUiHelper {
        static boolean material3;
        static boolean isMaterial3ChatHeaderStyle() { return material3; }
        static int getAvatarInsetPx() { return material3 ? 0 : 1; }
    }
    final Avatar avatarImageView = new Avatar();
    final MarginLayoutParams params = new MarginLayoutParams();
    boolean centered, preview, glassMode;
    int headerMenuWidth, headerTextLeft, headerTextWidth, headerTextRightLimit, headerAvatarLeft;
    float translationX;
    int avatarSizeInDp = 42, leftPadding = 4, rightAvatarPadding = 0;
    static int dp(float f) { return (int) Math.ceil(f); }
    boolean isCentered() { return centered; }
    boolean isPreviewMode() { return preview; }
    float getTranslationX() { return translationX; }
    Object getLayoutParams() { return params; }
    void measure(int width) { measureHeaderPositions(width, avatarSizeInDp - 2 * ChatHeaderUiHelper.getAvatarInsetPx()); }
    GEOMETRY
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        for (boolean material3 : new boolean[]{false, true}) {
            ChatHeaderUiHelper.material3 = material3;
            ChatHeaderWidthTest test = new ChatHeaderWidthTest();
            test.avatarSizeInDp = material3 ? 46 : 42;
            test.glassMode = material3;
            test.params.rightMargin = 52;
            int width = 268;
            test.headerMenuWidth = 46;
            test.measure(width);
            int avatar = test.headerAvatarLeft;
            int titleLeft = test.headerTextLeft;
            int titleWidth = test.headerTextWidth;
            check(titleWidth > 0);
            for (int menu : new int[]{88, 130, 170}) {
                test.headerMenuWidth = menu;
                test.measure(width);
                check(test.headerAvatarLeft == avatar && test.headerTextLeft == titleLeft);
                check(test.headerTextWidth < titleWidth && test.headerTextWidth >= 0);
                check(titleLeft + test.headerTextWidth <= width + 52 - menu - 6);
                test.translationX = 18f;
                check(test.getHeaderTextClipRight() + test.translationX <= width + 52 - menu - 6);
                test.translationX = 0;
            }
            test.headerMenuWidth = 46;
            test.measure(width);
            check(test.headerTextWidth == titleWidth);
            test.avatarImageView.visibility = 8;
            test.measure(width);
            check(test.headerTextLeft < titleLeft && test.headerTextWidth > titleWidth);

            test.avatarImageView.visibility = VISIBLE;
            test.params.rightMargin = 0;
            test.centered = true;
            test.headerMenuWidth = 130;
            test.measure(width);
            check(test.headerAvatarLeft + test.avatarSizeInDp <= width - test.headerMenuWidth - 5);
            check(test.headerTextLeft + test.headerTextWidth <= test.headerAvatarLeft - 6);
            int ordinary = test.headerTextWidth;
            test.preview = true;
            test.measure(width);
            check(test.headerTextWidth < ordinary);
            test.measure(80);
            check(test.headerAvatarLeft == 0 && test.headerTextWidth == 0);
        }
    }
}
""".replace("GEOMETRY", geometry))


def test_late_call_button_reserves_space_once_and_cleans_up_when_hidden(tmp_path):
    source = (UI / "ChatActivity.java").read_text(encoding="utf-8")
    update = source[source.index("    private void updateHeaderCallActions("):source.index("    private void checkActionBarMenu(")]
    run_java(tmp_path, "CallButtonRevealTest", """
class CallButtonRevealTest {
    static class View {
        static final int VISIBLE = 0, GONE = 8;
        float alpha = 1, x = 1, y = 1;
        int starts, cancels;
        boolean isAttachedToWindow() { return true; }
        void setAlpha(float value) { alpha = value; }
        void setScaleX(float value) { x = value; }
        void setScaleY(float value) { y = value; }
        View animate() { return this; }
        View alpha(float v) { return this; }
        View scaleX(float v) { return this; }
        View scaleY(float v) { return this; }
        View setStartDelay(int delay) { return this; }
        View setDuration(int duration) { return this; }
        View setInterpolator(Object curve) { return this; }
        void start() { starts++; }
        void cancel() { cancels++; }
    }
    static class Item {
        int visibility = View.GONE;
        View view;
        void setVisibility(int value) { visibility = value; if (value == View.VISIBLE && view == null) view = new View(); }
        int getVisibility() { return visibility; }
        View getView() { return view; }
        boolean audio, video, hidden;
        void setForceHidden(boolean value) { hidden = value; }
        void setSubItemShown(int item, boolean value) { if (item == call) audio = value; else video = value; }
    }
    static class TLGen_UserFull { boolean video_calls_available = true; }
    static class ContextMenuMotion {
        static boolean enabled = true;
        static boolean enabled() { return enabled; }
        static final float OPEN_SCALE = .86f;
        static final Object CLOSE = new Object();
    }
    static class ChatsConfig {
        static final ChatsConfig hideCallButton = new ChatsConfig();
        boolean Bool() { return false; }
    }
    static final int call = 1, video_call = 2;
    final Item audioCallIconItem = new Item(), headerItem = new Item();
    boolean inPreviewMode, searching, searchItemVisible, centered;
    TLGen_UserFull full;
    TLGen_UserFull getPrivateCallInfo() { return full; }
    boolean isTitleCentered() { return centered; }
    UPDATE
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) {
        CallButtonRevealTest test = new CallButtonRevealTest();
        test.updateHeaderCallActions(true);
        check(test.audioCallIconItem.view == null && !test.headerItem.audio);
        test.full = new TLGen_UserFull();
        test.updateHeaderCallActions(true);
        View view = test.audioCallIconItem.view;
        check(test.audioCallIconItem.visibility == View.VISIBLE && view.alpha > 0f && view.alpha < 1f && view.x < 1f && view.y < 1f);
        check(!test.headerItem.audio && test.headerItem.video && view.starts == 1);
        test.updateHeaderCallActions(true);
        check(view.starts == 1 && view.cancels == 1);
        test.searching = true;
        test.updateHeaderCallActions(true);
        check(test.audioCallIconItem.visibility == View.GONE && test.headerItem.audio);
        check(view.cancels == 2 && view.alpha == 1f && view.x == 1f && view.y == 1f);
        test.searching = false;
        ContextMenuMotion.enabled = false;
        test.updateHeaderCallActions(true);
        check(test.audioCallIconItem.visibility == View.VISIBLE && view.starts == 1 && view.alpha == 1f);
        test.centered = true;
        test.updateHeaderCallActions(true);
        check(test.headerItem.hidden && test.headerItem.audio && test.audioCallIconItem.visibility == View.GONE);
    }
}
""".replace("UPDATE", update))


def test_raised_message_exit_starts_at_current_lift_and_releases_the_backdrop(tmp_path):
    source = (UI / "ChatActivity.java").read_text(encoding="utf-8")
    close = source[source.index("    private void dismissRaisedMessage(boolean animated)"):]
    frame = close[close.index("            float spring ="):close.index("            if (!raised.message.isRoundVideo()")]
    bezier = (UI / "Components/CubicBezierInterpolator.java").read_text(encoding="utf-8")
    easing = bezier[bezier.index("    protected PointF start;"):bezier.rindex("}")].replace("@Override", "")
    run_java(tmp_path, "RaisedMessageExitTest", """
class RaisedMessageExitTest {
    static class ContextMenuMotion {
        SPRING
    }
    static class PointF {
        float x, y;
        PointF() {}
        PointF(float x, float y) { this.x = x; this.y = y; }
    }
    static class CubicBezierInterpolator {
        static final CubicBezierInterpolator EASE_BOTH = new CubicBezierInterpolator(.42, 0, .58, 1);
        EASING
    }
    static class AndroidUtilities {
        static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    }
    static class View {
        float alpha, scaleX, scaleY;
        void setAlpha(float v) { alpha = v; }
        void setScaleX(float v) { scaleX = v; }
        void setScaleY(float v) { scaleY = v; }
        void setTranslationY(float v) {}
    }
    static class Raised {
        final View cell = new View(), container = new View(), sender = new View();
        float lift, closeOffset;
    }
    final Raised raised = new Raised();
    final View sideControlsButtonsLayout = new View();
    final float startLift = -23f, startScale = .95f, startPanelAlpha = .6f, startSenderAlpha = .5f;
    final float startDim = .15f, startBlur = .7f, startControlsAlpha = .25f;
    float scrimPaintAlpha, scrimViewProgress;
    Object scrimAnimatorSet;
    View scrimView = raised.cell;
    static int dp(int x) { return x; }
    void frame(float t, boolean fadeBackdrop) {
        FRAME
    }
    static void check(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) {
        RaisedMessageExitTest test = new RaisedMessageExitTest();
        test.frame(0, true);
        check(test.raised.lift == test.startLift && test.raised.container.alpha == test.startPanelAlpha);
        check(test.raised.container.scaleX == test.startScale && test.scrimViewProgress == test.startBlur);
        for (int i = 1; i <= 100; i++) {
            float lift = test.raised.lift, alpha = test.raised.container.alpha, blur = test.scrimViewProgress;
            test.frame(i / 100f, true);
            check(test.raised.lift >= lift && test.raised.lift <= 0);
            check(test.raised.container.alpha >= 0 && test.raised.container.alpha <= alpha);
            check(test.scrimViewProgress >= 0 && test.scrimViewProgress <= blur);
        }
        check(test.raised.lift == 0 && test.raised.container.alpha == 0 && test.raised.sender.alpha == 0);
        check(test.scrimViewProgress == 0 && test.scrimPaintAlpha == 0 && test.sideControlsButtonsLayout.alpha == 1);
        test.scrimViewProgress = .45f;
        test.frame(1, false);
        check(test.scrimViewProgress == .45f);
        test.scrimAnimatorSet = new Object();
        test.frame(1, true);
        check(test.scrimViewProgress == .45f);
    }
}
""".replace("FRAME", frame).replace("EASING", easing).replace("SPRING", spring_source()))


def test_profile_titles_keep_the_resting_geometry_while_fading(tmp_path):
    source = (UI / "ProfileActivity.java").read_text(encoding="utf-8")
    geometry = source[source.index("    private static int getHeaderTitleWidthLimit("):source.index("    private void fixLayout(")]
    alpha = source[source.index("    private void setProfileTitleAlpha("):source.index("    @Override\n    public AnimatorSet onCustomTransitionAnimation(")]
    run_java(tmp_path, "ProfileHeaderTest", """
class ProfileHeaderTest {
    static class FrameLayout {
        static class LayoutParams { int width, leftMargin; }
    }
    static class View {
        final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams();
        float exactWidth, alpha = 1, x, y, sx, sy, pivot;
        int measuredWidth, height = dp(24), bottom = dp(22);
        FrameLayout.LayoutParams getLayoutParams() { return params; }
        float getScaleX() { return sx; }
        float getTranslationX() { return x; }
        int getLeft() { return params.leftMargin; }
        int getHeight() { return height; }
        int getMeasuredHeight() { return height; }
        int getMeasuredWidth() { return measuredWidth; }
        int getBottom() { return bottom; }
        int getPaddingLeft() { return dp(4); }
        int getPaddingRight() { return dp(4); }
        float getExactWidth() { return exactWidth; }
        void setScaleX(float n) { sx = n; }
        void setScaleY(float n) { sy = n; }
        void setTranslationX(float n) { x = n; }
        void setTranslationY(float n) { y = n; }
        void setPivotY(float n) { pivot = n; }
        void setAlpha(float n) { alpha = n; }
        void requestLayout() {}
        float[] geometry() { return new float[]{x, y, sx, sy, pivot, params.width}; }
    }
    static class AndroidUtilities {
        static float density = 1;
        static int statusBarHeight = dp(24);
        static int lerp(int a, int b, float f) { return (int) (a + (b-a) * f); }
    }
    static class ActionBar {
        static int getCurrentActionBarHeight() { return dp(56); }
        boolean getOccupyStatusBar() { return true; }
        float getTranslationY() { return 0; }
        ActionBar createMenu() { return this; }
        float getTargetPillWidth() { return dp(46); }
    }
    static class CubicBezierInterpolator {
        static final CubicBezierInterpolator EASE_IN = new CubicBezierInterpolator();
        float getInterpolation(float f) { return f * f; }
    }
    static class Animator { boolean isRunning() { return false; } }
    final View nameTextView = new View(), onlineTextView = new View(), avatarContainer = new View(), listView = new View();
    final View animatedStatusView = new View(), ratingView = new View(), showStatusButton = null;
    final ActionBar actionBar = new ActionBar(), simpleActionBar = null;
    final Animator expandAnimator = null;
    int playProfileAnimation, initialAnimationExtraHeight, extraHeight;
    float nameX, nameY, onlineX, onlineY, onlineTextRatingPadding;
    float[] profileTitleRestingAlphas = {1f, .7f, 1f, 0f};
    boolean profileTransitionInProgress, hasFallbackPhoto;
    static int dp(float n) { return (int) Math.ceil(dpf2(n)); }
    static float dpf2(float n) { return n * AndroidUtilities.density; }
    int getProfileHeaderWidth() { return listView.measuredWidth; }
    int getHeaderExtraHeight() { return dp(220); }
    int getActionsExtraHeight() { return dp(56); }
    float getOnlineTextViewTranslationXWithOffsets(float x, float ratingPadding) { return x + ratingPadding; }
    float getOnlineTextViewTranslationYWithOffsets(float y) { return y; }
    void updateCollectibleHint() {}
    GEOMETRY
    ALPHA
    static void closeEnough(float[] a, float[] b) {
        for (int i = 0; i < a.length; i++) {
            if (Math.abs(a[i] - b[i]) > 1.001f) throw new AssertionError("geometry " + i + ": " + a[i] + " != " + b[i]);
        }
    }
    public static void main(String[] args) {
        for (float density : new float[] {1f, 1.75f, 2.625f}) {
            AndroidUtilities.density = density;
            AndroidUtilities.statusBarHeight = dp(24);
            for (int mode : new int[] {1, 2}) for (int width : new int[] {270, 360, 490, 712}) {
                for (int title : new int[] {76, 330, 600}) {
                    ProfileHeaderTest t = new ProfileHeaderTest();
                    t.playProfileAnimation = mode;
                    t.profileTransitionInProgress = true;
                    t.listView.measuredWidth = dp(width);
                    t.avatarContainer.height = dp(100);
                    t.nameTextView.params.leftMargin = dp(109);
                    t.onlineTextView.params.leftMargin = dp(105);
                    t.nameTextView.exactWidth = dp(title);
                    t.onlineTextView.exactWidth = dp(title / 2f);
                    t.initialAnimationExtraHeight = t.extraHeight = mode == 1 ? t.getHeaderExtraHeight() : dp(width + 56 - 80);
                    t.layoutOpeningHeader(dp(width));
                    t.layoutOpeningHeaderText();
                    float[] name = t.nameTextView.geometry(), online = t.onlineTextView.geometry();
                    if (name[5] <= 0 || online[5] != dp(width) - 2 * dp(18)) throw new AssertionError("width");
                    // Even layout requests during navigation cannot replace the title's layout.
                    for (int i = 0; i <= 200; i++) {
                        float alpha = i <= 100 ? i / 100f : (200 - i) / 100f;
                        t.setProfileTitleAlpha(alpha);
                        t.needLayoutText(alpha, true);
                        if (t.nameTextView.alpha != alpha || t.onlineTextView.alpha != .7f * alpha || t.ratingView.alpha != 0f) throw new AssertionError("fade");
                        if (!java.util.Arrays.equals(name, t.nameTextView.geometry()) || !java.util.Arrays.equals(online, t.onlineTextView.geometry())) throw new AssertionError("reflow");
                    }
                    t.profileTransitionInProgress = false;
                    if (mode == 1) {
                        t.layoutCompactHeaderText(1f, t.getCompactHeaderBaseY(1f), .96f);
                    } else {
                        t.layoutPhotoHeaderText(dp(56) + dp(24) + t.extraHeight - t.getActionsExtraHeight());
                        t.needLayoutText(1f, true);
                    }
                    closeEnough(name, t.nameTextView.geometry());
                    closeEnough(online, t.onlineTextView.geometry());
                }
            }
        }
    }
}
""".replace("GEOMETRY", geometry).replace("ALPHA", alpha))


def test_profile_exit_does_not_substitute_chat_text_or_relayout_the_profile_text():
    profile = (UI / "ProfileActivity.java").read_text(encoding="utf-8")
    backward = profile[profile.index("    private void backwardAnimationLayout("):profile.index("    private void updateWriteButtonLayout(")]
    assert "nameTextView" not in backward and "onlineTextView" not in backward and "needLayoutText" not in backward
    assert "transitionOnlineText" not in profile
    assert "previousHeader.setProfileTransitionTitleAlpha(1f - progress)" in profile
    assert "previousHeader.setProfileTransitionTitleAlpha(-1f)" in profile
    assert "profileTransitionPreDraw.removeListener()" in profile


def test_profile_interruption_finishes_opening_but_does_not_animate_a_removed_profile(tmp_path):
    profile = (UI / "ProfileActivity.java").read_text(encoding="utf-8")
    pending = profile[profile.index("        pendingProfileTransitionEnd = () ->"):profile.index("        profileTransitionPreDraw = OneShotPreDrawListener.add")]
    run_java(tmp_path, "ProfilePreDrawTest", """
class ProfilePreDrawTest {
    Runnable pendingProfileTransitionEnd;
    Object fragmentView;
    int finished;
    static class AnimatorSet {
        final Runnable finish;
        int starts;
        boolean started;
        AnimatorSet(Runnable finish) { this.finish = finish; }
        boolean isStarted() { return started; }
        void start() { starts++; started = true; }
        void end() {
            if (!started) throw new AssertionError("end before start");
            started = false;
            finish.run();
        }
    }
    void test(boolean isOpen, boolean hasView) {
        fragmentView = hasView ? new Object() : null;
        final Runnable finishTransition = () -> finished++;
        final AnimatorSet animatorSet = new AnimatorSet(finishTransition);
        PENDING
        pendingProfileTransitionEnd.run();
        if (finished != 1 || animatorSet.isStarted() || animatorSet.starts != (isOpen && hasView ? 1 : 0)) throw new AssertionError();
    }
    public static void main(String[] args) {
        for (boolean isOpen : new boolean[] {true, false}) {
            for (boolean hasView : new boolean[] {true, false}) new ProfilePreDrawTest().test(isOpen, hasView);
        }
    }
}
""".replace("PENDING", pending))


def test_profile_photo_subtitle_keeps_its_content_and_inset_during_navigation(tmp_path):
    profile = (UI / "ProfileActivity.java").read_text(encoding="utf-8")
    description = profile[profile.index("    private void checkPhotoDescriptionAlpha("):profile.index("    /** The status from the profile data")]
    run_java(tmp_path, "ProfilePhotoSubtitleTest", """
class ProfilePhotoSubtitleTest {
    static class UserConfig {
        long clientUserId = 1;
        static UserConfig getInstance(int account) { return new UserConfig(); }
    }
    static class View {
        float x;
        void setTranslationX(float value) { x = value; }
        void setAlpha2(float value) {}
        void invalidate() {}
    }
    final int currentAccount = 0;
    final long userId = 1;
    final View onlineTextView = new View(), avatarContainer2 = new View(), showStatusButton = new View();
    float currentExpandAnimatorValue, photoDescriptionProgress, customAvatarProgress, customPhotoOffset;
    float lastOnlineTextViewX = 14, lastOnlineTextRatingPadding;
    boolean fragmentOpened, openingHeaderLayout, profileTransitionInProgress, showPhotoDescription;
    boolean hasFallbackPhoto = true, hasCustomPhoto;
    int playProfileAnimation = 1, updates;
    static int dp(int value) { return value; }
    float getOnlineTextViewTranslationXWithOffsets(float x, float r) { return x + customPhotoOffset; }
    void updateOnlineText(boolean animated) { updates++; }
    DESCRIPTION
    void assertSubtitle(boolean photo) {
        if (showPhotoDescription != photo || onlineTextView.x != (photo ? 42f : 14f)) throw new AssertionError();
    }
    public static void main(String[] args) {
        ProfilePhotoSubtitleTest t = new ProfilePhotoSubtitleTest();
        t.openingHeaderLayout = true;
        t.checkPhotoDescriptionAlpha();
        t.assertSubtitle(false);
        t.playProfileAnimation = 2;
        t.checkPhotoDescriptionAlpha();
        t.assertSubtitle(true);
        t.playProfileAnimation = 1;
        t.openingHeaderLayout = false;
        t.fragmentOpened = true;
        t.currentExpandAnimatorValue = 1f;
        t.checkPhotoDescriptionAlpha();
        t.assertSubtitle(true);
        t.profileTransitionInProgress = true;
        for (int frame = 7; frame >= 0; frame--) {
            t.currentExpandAnimatorValue = frame / 8f;
            t.checkPhotoDescriptionAlpha();
            t.assertSubtitle(true);
        }
        if (t.updates != 3) throw new AssertionError("subtitle updated mid-transition");
    }
}
""".replace("DESCRIPTION", description))


def test_emoji_segments_share_profile_buttons_and_follow_pager_progress(tmp_path):
    components = UI / "Components"
    pager = (components / "PagerSlidingTabStrip.java").read_text(encoding="utf-8")
    profile = (components / "ScrollSlidingTextTabStrip.java").read_text(encoding="utf-8")
    emoji = (components / "EmojiView.java").read_text(encoding="utf-8")
    for source in (pager, profile):
        assert "new Material3SegmentDrawable(2)" in source
        assert "Material3SegmentDrawable.styleLabel(tab)" in source
    assert "canScrollToTab(position)" in pager and "stickerSettingsButton.setOnClickListener" in emoji
    assert "typeTabs.setBackground(" not in emoji and "Color.alpha(Theme.getColor(Theme.key_chat_emojiPanelBackground" in pager
    selection = pager[pager.index("    private static float segmentSelection("):pager.index("    private class PageListener")]
    run_java(tmp_path, "EmojiSegmentsTest", """
class EmojiSegmentsTest {
    SELECTION
    public static void main(String[] args) {
        for (int f = 0; f <= 32; f++) {
            float page = f / 16f;
            float sum = 0;
            for (int tab = 0; tab < 3; tab++) {
                float selected = segmentSelection(tab, page);
                if (selected < 0 || selected > 1 || (Math.abs(tab - page) >= 1 && selected != 0)) throw new AssertionError();
                sum += selected;
            }
            if (sum != 1) throw new AssertionError();
        }
    }
}
""".replace("SELECTION", selection))


def test_emoji_segment_surfaces_preserve_theme_alpha_at_every_selection_progress(tmp_path):
    drawable = (UI / "Components/Material3SegmentDrawable.java").read_text(encoding="utf-8")
    styling = drawable[drawable.index("    void setPalette("):drawable.rindex("}")]
    run_java(tmp_path, "EmojiSegmentAlphaTest", """
class EmojiSegmentAlphaTest {
    static class PlayerColors {
        int onSurface = 0xffab1200, surfaceLow = 0xff323232, primaryContainer = 0xff303050;
        int outlineVariant = 0xff563200, primary = 0xff000056, onSurfaceVariant = 0xffaffead, onPrimaryContainer = 0xffacddee;
    }
    static class ColorUtils {
        static int setAlphaComponent(int color, int alpha) { return (color & 0x00ffffff) | (alpha << 24); }
        static int blendARGB(int from, int to, float mix) { return mix < .5f ? from : to; }
    }
    static class Theme {
        static int multAlpha(int color, float scale) { return ColorUtils.setAlphaComponent(color, (int) ((color >>> 24) * scale)); }
    }
    static class ColorStateList { static int valueOf(int color) { return color; } }
    static class Fill {
        int color, stroke;
        void setColor(int color) { this.color = color; }
        void setStroke(int width, int color) { stroke = color; }
        void setCornerRadius(float radius) {}
    }
    static class Ripple {
        int color;
        void setColor(int color) { this.color = color; }
    }
    static int dp(int value) { return value; }
    static float dpf2(float value) { return value; }
    PlayerColors palette;
    final Fill fill = new Fill();
    final Ripple ripple = new Ripple();
    int surfaceAlpha;
    float lastProgress = -1f;
    STYLING
    public static void main(String[] args) {
        EmojiSegmentAlphaTest segment = new EmojiSegmentAlphaTest();
        PlayerColors palette = new PlayerColors();
        for (int alpha = 0; alpha <= 255; alpha++) {
            segment.setPalette(palette, alpha);
            for (int frame = 0; frame <= 16; frame++) {
                int text = segment.setSelection(Math.min(frame, 16 - frame) / 8f);
                if (segment.fill.color >>> 24 != alpha || segment.fill.stroke >>> 24 != alpha) throw new AssertionError("surface opacity");
                if (segment.ripple.color >>> 24 > alpha || text >>> 24 != 255) throw new AssertionError("ripple or label opacity");
            }
        }
    }
}
""".replace("STYLING", styling))
