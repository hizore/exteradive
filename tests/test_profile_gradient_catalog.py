"""The Pages delivery can publish only confirmed, well-formed gradient records."""

import json
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
TOOLS = ROOT / "Tools/profile-gradients"
OWNER = "5123456789"
POINTS = "112233:0:1000;445566:1000:0;661144:500:500"


def run_catalog(action, source, result, *args):
    return subprocess.run(
        [sys.executable, "-I", str(TOOLS / "catalog.py"), action, str(source), str(result), *args],
        capture_output=True, text=True, timeout=10,
    )


def test_add_snapshot_and_revoke_are_for_a_single_confirmed_owner(tmp_path):
    source = tmp_path / "private.json"
    entry = tmp_path / "entry.json"
    merged = tmp_path / "merged.json"
    snapshot = tmp_path / "snapshot.json"
    source.write_text('{"schema":1,"profiles":{}}', encoding="utf-8")
    entry.write_text(json.dumps({"schema": 1, "profiles": {OWNER: POINTS}}), encoding="utf-8")

    rejected = run_catalog("add", source, merged, "--verified-user-id", "1", "--export", str(entry))
    assert rejected.returncode != 0
    assert not merged.exists()
    assert OWNER not in rejected.stderr

    assert run_catalog("add", source, merged, "--verified-user-id", OWNER, "--export", str(entry)).returncode == 0
    assert run_catalog("snapshot", merged, snapshot).returncode == 0
    assert json.loads(snapshot.read_text(encoding="utf-8")) == {"profiles": {OWNER: POINTS}, "schema": 1}
    assert run_catalog("remove", merged, snapshot, "--verified-user-id", OWNER).returncode == 0
    assert json.loads(snapshot.read_text(encoding="utf-8")) == {"profiles": {}, "schema": 1}


def test_snapshot_never_copies_extra_fields_duplicate_ids_or_bad_points(tmp_path):
    source, result = tmp_path / "private.json", tmp_path / "pages.json"
    for content in (
        '{"schema":1,"profiles":{},"private":"never-publish"}',
        f'{{"schema":1,"profiles":{{"1":"{POINTS}","1":"{POINTS}"}}}}',
        '{"schema":1,"profiles":{"1":"112233:01:0;445566:1:2"}}',
        '{"schema":1,"profiles":{"1":"112233:1:2;445566:1:2"}}',
        '{"schema":1,"profiles":{"1":"112233:1:2;445566:1001:1"}}',
        '{"schema":1,"profiles":{}}' + " " * (256 * 1024),
    ):
        source.write_text(content, encoding="utf-8")
        rejected = run_catalog("snapshot", source, result)
        assert rejected.returncode != 0
        assert not result.exists()
        assert "never-publish" not in rejected.stderr


def test_profile_open_only_reads_the_cache():
    main = ROOT / "TMessagesProj/src/main/java"
    profile = (main / "org/telegram/ui/ProfileActivity.java").read_text(encoding="utf-8")
    launch = (main / "org/telegram/ui/LaunchActivity.java").read_text(encoding="utf-8")
    catalog = (main / "app/exteraless/appearance/ProfileGradientCatalog.java").read_text(encoding="utf-8")
    assert "ProfileGradientCatalog.get(id)" in profile
    assert "ProfileGradientCatalog.startRefreshing(" not in profile
    assert "ProfileGradientCatalog.startRefreshing(this)" in launch
    assert "https://hizore.github.io/exteradive-profile-catalog/gradients.json" in catalog
    assert "Authorization" not in catalog


def test_publication_requests_stay_in_the_owners_profile_editor():
    editor = (ROOT / "TMessagesProj/src/main/java/app/exteraless/appearance/GradientColorSheet.java").read_text(encoding="utf-8")
    actions = editor.split("if (target == Target.PROFILE && profileId > 0", 1)[1].split("} else {", 1)[0]
    assert "profileId == UserConfig.getInstance(currentAccount).getClientUserId()" in actions
    assert "ProfileGradientCatalogData.exportEntry(profileId, draft, base, foreground)" in actions
    assert "R.string.OEProfileGradientRevokeRequest" in actions
    assert "AndroidUtilities.addToClipboard(value)" in editor
