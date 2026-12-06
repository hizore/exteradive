"""The update menus, foreground lifecycle and version cards use the GitHub updater."""

from pathlib import Path


MAIN = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"


def source(path):
    return (MAIN / path).read_text(encoding="utf-8")


def test_version_menus_and_exteradive_share_the_same_opt_in():
    for screen in ("SettingsActivity", "ProfileActivity"):
        code = source(f"org/telegram/ui/{screen}.java")
        assert "OpenExteraSettingsActivity.addUpdateMenuItems(builder, getParentActivity());" in code
        assert "getAutoUpdateChannel()" not in code

    settings = source("app/exteraless/settings/OpenExteraSettingsActivity.java")
    menu = settings.split("public static void addUpdateMenuItems(", 1)[1].split("private class ListAdapter", 1)[0]
    assert "activity.checkAppUpdate(true, null)" in menu
    assert "GithubUpdateController.isAutoCheckEnabled(activity)" in menu
    assert settings.count("activity.setAppUpdateAutoCheckEnabled(enabled)") == 2
    controller = source("app/exteraless/update/GithubUpdateController.java")
    assert "getBoolean(AUTO_CHECK, false)" in controller
    assert "!manual && !isAutoCheckEnabled(activity)" in controller


def test_foreground_and_passcode_events_control_automatic_checks():
    launch = source("org/telegram/ui/LaunchActivity.java")
    for hook in ("onResume", "onPause", "onAppLocked", "destroy"):
        assert f"githubUpdates.{hook}();" in launch
    unlock = launch.split("PasscodeView.PasscodeViewDelegate delegate", 1)[1].split("passcodeDialog.passcodeView.setDelegate", 1)[0]
    assert "checkAppUpdate(false, null);" in unlock
    assert "githubUpdates.check(force);" in launch
    assert "githubUpdates.setAutoCheckEnabled(enabled);" in launch


def test_version_cards_have_independent_heights_and_data_sources():
    sheet = source("app/exteraless/update/GithubUpdateSheet.java")
    comparison = sheet.split("class VersionComparison", 1)[1]
    installed, target = comparison.split("void setTarget(GithubRelease release)", 1)
    assert "getPackageInfo(context.getPackageName(), 0)" in installed
    assert "version = info.versionName;" in installed
    assert "build = PackageInfoCompat.getLongVersionCode(info);" in installed
    assert "currentBuild.setText(formatString(R.string.OEUpdateBuildLabel, build));" in installed
    assert "targetVersion.setText(release.version);" in target
    assert "targetBuild.setText(formatString(R.string.OEUpdateBuildLabel, release.versionCode));" in target
    assert "target.setVisibility(visibility);" in target
    arrange = target.split("void arrange(boolean vertical)", 1)[1].split("private LinearLayout versionCard", 1)[0]
    # A wrap-content row must measure both cards' text, not just the fixed-height arrow.
    assert arrange.count("LayoutHelper.createLinear(0, WRAP_CONTENT, 1f)") == 2
    assert "LayoutHelper.createLinear(0, MATCH_PARENT, 1f)" not in arrange
