"""Check the avatar-centred reveal and its attachment to the existing profile transitions."""
from test_chat_profile_transition_frames import UI, run_java


def test_profile_wash_starts_near_the_avatar_and_reaches_the_farthest_corner(tmp_path):
    backdrop = (UI.parents[2] / "app/exteraless/appearance/ProfileBackdrop.java").read_text(encoding="utf-8")
    radius = backdrop[backdrop.index("    static float openingRevealRadius("):backdrop.index("    private void setTones(")]
    inner = next(line for line in backdrop.splitlines() if "static final float REVEAL_INNER_RADIUS" in line)
    run_java(tmp_path, "ProfileWashTest", """
class ProfileWashTest {
    INNER
    RADIUS
    static void require(boolean result) { if (!result) throw new AssertionError(); }
    public static void main(String[] args) {
        for (float[] shape : new float[][]{{195f, 768f}, {460f, 440f}, {310f, 732f}}) {
            float farX = shape[0], farY = shape[1];
            float previous = 0;
            for (int i = 0; i <= 100; i++) {
                float radius = openingRevealRadius(i / 100f, farX, farY);
                require(radius >= previous && Float.isFinite(radius));
                previous = radius;
            }
            float halo = openingRevealRadius(.25f, farX, farY);
            require(halo > 36 && halo < farY / 2f);
            require(previous * REVEAL_INNER_RADIUS + .001f >= Math.hypot(farX, farY));
        }
    }
}
""".replace("INNER\n", inner + "\n").replace("RADIUS\n", radius))


def test_profile_header_rows_and_glass_use_one_opening_progress():
    profile = (UI / "ProfileActivity.java").read_text(encoding="utf-8")
    assert "computeRectInParent(avatarImage, fragmentView, revealAvatarRect)" in profile
    assert "portraitWash.drawOpeningReveal(canvas, base, x, y, gradientOpeningProgress, alpha);" in profile
    assert "topView.drawBehindRows(c);" in profile and "topView.drawForCapture(" in profile
    opening = profile.split("public void onTransitionAnimationStart(", 1)[1].split("public float getInternalTranslationX()", 1)[0]
    assert "!isInPreviewMode() && ContextMenuMotion.enabled()" in opening
    assert "getParentLayout().isTransitionAnimationInProgress()" in opening
    assert "gradientOpeningPending = true;\n            setGradientOpeningProgress(0f);" in opening
    end = profile.split("public void onTransitionAnimationEnd(", 1)[1].split("public float getAvatarAnimationProgress()", 1)[0]
    assert "if (isOpen && !backward && gradientOpeningPending) startGradientOpening();" in end
    reveal = profile.split("private void startGradientOpening()", 1)[1].split("public void onBeginSlide()", 1)[0]
    assert "animator.setStartDelay(70);" in reveal and "ValueAnimator.ofFloat(0f, 1f)" in reveal
    assert "if (fragmentView == null || !ContextMenuMotion.enabled())" in reveal
    assert "setGradientOpeningProgress(1f);" in reveal and "animator.cancel();" in reveal
