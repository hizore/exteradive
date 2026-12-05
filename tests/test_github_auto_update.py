"""The visible update controls and foreground entry points use the same GitHub updater."""

from pathlib import Path


MAIN = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"


def source(path):
    return (MAIN / path).read_text(encoding="utf-8")


def test_version_menus_use_the_same_opt_in_as_exteradive_settings():
    for screen in ("SettingsActivity", "ProfileActivity"):
        screen_code = source(f"org/telegram/ui/{screen}.java")
        assert "OpenExteraSettingsActivity.addUpdateMenuItems(builder, this)" in screen_code
        assert "getAutoUpdateChannel()" not in screen_code

    settings = source("app/exteraless/settings/OpenExteraSettingsActivity.java")
    version_menu = settings.split("public static void addUpdateMenuItems(", 1)[1].split("private class ListAdapter", 1)[0]
    assert "activity.checkAppUpdate(true, null)" in version_menu
    assert settings.count("activity.setAppUpdateAutoCheckEnabled(enabled)") == 2
    controller = source("app/exteraless/update/GithubUpdateController.java")
    assert "getBoolean(AUTO_CHECK, false)" in controller
    assert '!manual && !isAutoCheckEnabled(activity)' in controller


def test_launch_wires_foreground_and_passcode_events():
    launch = source("org/telegram/ui/LaunchActivity.java")
    for hook in ("onResume", "onPause", "onAppLocked", "destroy"):
        assert f"githubUpdates.{hook}();" in launch
    unlock = launch.split("PasscodeView.PasscodeViewDelegate delegate", 1)[1].split("passcodeDialog.passcodeView.setDelegate", 1)[0]
    assert "checkAppUpdate(false, null);" in unlock
    assert "githubUpdates.check(force);" in launch
