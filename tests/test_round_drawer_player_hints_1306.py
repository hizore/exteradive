"""1306: black playing rounds, the profile's mini-player transition, the drawer's edge and the record-mode tips."""
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"
UI = SRC / "org/telegram/ui"


def read(path):
    return path.read_text(encoding="utf-8")


def body(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]


def test_playing_round_hides_its_thumbnail_only_over_a_drawn_frame():
    media = read(SRC / "org/telegram/messenger/MediaController.java")
    ready = body(media, "public boolean isVideoDrawingReady()", "public ArrayList<MessageObject> getPlaylist()")
    # the old flag alone is not enough: it outlives the surface the chat shows
    assert "currentAspectRatioFrameLayout.isDrawingReady()" in ready
    assert "return roundPip != null || roundFrameView != null || hasChatVideoFrame();" in ready
    frame = body(ready, "private boolean hasChatVideoFrame()", "\n    }\n")
    assert "currentTextureView.isAvailable()" in frame
    assert "surfaceTexture.getTimestamp() != 0" in frame

    # the round's shadow is an opaque black circle: it is drawn only where the cell gave up its thumbnail
    chat = read(UI / "ChatActivity.java")
    shadow = body(chat, "if (messageObject != null && messageObject.type == MessageObject.TYPE_ROUND_VIDEO) {",
                  "result = super.drawChild(canvas, child, drawingTime);")
    assert "MediaController.getInstance().isVideoDrawingReady()" in shadow

    cell = read(UI / "Cells/ChatMessageCell.java")
    # a raised round draws the surface itself: it keeps the flag alone, or it would never get a frame
    assert "(drawingRoundVideoInScrim ? MediaController.getInstance().isVideoDrawingFlagReady() : MediaController.getInstance().isVideoDrawingReady()) &&" in cell


def test_profile_mini_player_fades_with_the_profile_transition():
    mini = read(SRC / "app/exteraless/player/PlayerMiniView.java")
    transform = body(mini, "private void applyTransform() {", "private void notifyOffset()")
    assert "float p = showProgress * visibility() * transitionFactor;" in transform
    # insets keep their own progress: the transition does not relayout the profile every frame
    offsets = body(mini, "public float getVisibleOffset() {", "public int getTargetTopOffset(")
    assert "transitionFactor" not in offsets

    animate = body(mini, "public void animateTransition(boolean in, boolean fromHidden) {", "private void setTransitionFactor(")
    assert "if (inline || preview || !shown || !isAttachedToWindow() || from == target) {" in animate
    detached = body(mini, "protected void onDetachedFromWindow() {", "public void didReceivedNotification(")
    assert "transitionFactor = 1f;" in detached

    profile = read(UI / "ProfileActivity.java")
    start = body(profile, "public void onTransitionAnimationStart(boolean isOpen, boolean backward) {", "public float getInternalTranslationX()")
    assert "if (isOpen) {\n                miniPlayer.animateTransition(true, !backward);\n            } else if (backward) {\n                miniPlayer.animateTransition(false, false);" in start
    # a swipe back sends no transition start: resuming must bring the player back
    resume = body(profile, "public void onResume() {", "pendingInterfaceUpdateMask != 0")
    assert "miniPlayer.animateTransition(true, false);" in resume


def test_drawer_frost_keeps_only_its_right_edge():
    drawer = read(SRC / "app/exteraless/drawer/DrawerContainer.java")
    create = body(drawer, ".frostPanel(this, drawerBg, 0, factor)", ".setBitmap(lastSnapshot);")
    assert ".setStroke(0, 0)" in create
    edge = body(drawer, "private void drawDrawerEdge(Canvas canvas) {", "\n    }\n")
    assert "canvas.drawLine(x, drawerPanel.getY(), x, drawerPanel.getY() + drawerPanel.getMeasuredHeight(), drawerEdgePaint);" in edge
    assert "drawRect" not in edge and "addRoundRect" not in edge
    frost = body(drawer, "private void drawDrawerFrost(Canvas canvas) {", "private void drawDrawerEdge(")
    assert "drawerFrost.draw(canvas);\n        drawDrawerEdge(canvas);" in frost

    # other frost panels (message menus, chips) keep their stroke
    helper = read(SRC / "app/exteraless/appearance/GlassMenuHelper.java")
    assert ".setStroke(dark ? 0x1FFFFFFF : 0x14000000, AndroidUtilities.dpf2(0.8f));" in helper


def test_record_mode_tips_are_never_shown():
    chat = read(UI / "ChatActivity.java")
    assert "private static final boolean SHOW_RECORD_MODE_HINTS = false;" in chat
    hint = body(chat, "private void showVoiceHint(boolean hide, boolean video) {", "public boolean checkSlowMode(")
    assert hint.lstrip().startswith("if (!hide && !SHOW_RECORD_MODE_HINTS) {\n            return;\n        }")
    # the hide path still reaches a tip that is already on screen
    assert "voiceHintTextView.hide();" in hint
    # the one-time onboarding tip is not consumed either
    assert "if (SHOW_RECORD_MODE_HINTS && !hintShown && chatActivityEnterView.hasRecordVideo()" in chat
