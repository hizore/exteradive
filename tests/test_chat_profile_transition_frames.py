"""Exercise the transition geometry on the JVM without starting an Android device."""
import subprocess
from pathlib import Path


UI = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram/ui"


def spring_source():
    menu = (UI / "ActionBar/ContextMenuMotion.java").read_text(encoding="utf-8")
    return menu[menu.index("    static float spring("):menu.index("    @FunctionalInterface")]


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
    frames = source[source.index("    private void applyChatTransitionFrame("):source.index("    private void startChatTransition(")]
    reset = source[source.index("    private void resetChatTransition("):source.index("    private void startLayoutAnimation(")]
    run_java(tmp_path, "ChatTransitionTest", """
class ChatTransitionTest {
    static class View {
        float alpha = 1, sx = 1, sy = 1, x, y;
        void setAlpha(float v) { alpha = v; }
        void setScaleX(float v) { sx = v; }
        void setScaleY(float v) { sy = v; }
        void setTranslationX(float v) { x = v; }
        void setTranslationY(float v) { y = v; }
        void checkClean() { require(alpha == 1 && sx == 1 && sy == 1 && x == 0 && y == 0); }
    }
    static class LayoutContainer extends View {}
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
    void invalidateActionBars() {}
    final LayoutContainer containerView = new LayoutContainer(), containerViewBack = new LayoutContainer();
    static float dp(int value) { return value; }
    static float lerp(float a, float b, float f) { return a + (b - a) * f; }
    static void require(boolean result) { if (!result) throw new AssertionError(); }
    FRAMES
    RESET
    public static void main(String[] args) {
        ChatTransitionTest test = new ChatTransitionTest();
        test.chatTransition = true;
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
    }
}
""".replace("FRAMES", frames).replace("RESET", reset).replace("SPRING", spring_source()))


def test_raised_message_exit_starts_at_current_lift_and_releases_the_backdrop(tmp_path):
    source = (UI / "ChatActivity.java").read_text(encoding="utf-8")
    close = source[source.index("    private void dismissRaisedMessage(boolean animated)"):]
    frame = close[close.index("            float spring ="):close.index("            if (!raised.message.isRoundVideo()")]
    bezier = (UI / "Components/CubicBezierInterpolator.java").read_text(encoding="utf-8")
    easing = bezier[bezier.index("    protected PointF start;"):bezier.rindex("}")].replace("@Override", "")
    run_java(tmp_path, "RaisedMessageExitTest", """
class RaisedMessageExitTest {
    interface Curve { float getInterpolation(float t); }
    static class ContextMenuMotion {
        static Curve CLOSE = t -> spring(t, 1, 7);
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
