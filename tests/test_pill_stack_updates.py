"""The Pill Stack shortcut uses the existing update sheet, without polling."""
import re
from pathlib import Path


MAIN = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main"
PILLS = MAIN / "java/app/exteraless/pillstack"


def test_updates_pill_is_registered_and_part_of_the_default_layout():
    types = (PILLS / "PillType.java").read_text(encoding="utf-8")
    ids = dict(re.findall(r"([A-Z_]+)\((\d+)\)", types))
    assert ids["UPDATES"] == "16"
    assert len(set(ids.values())) == len(ids)

    registry = (PILLS / "PillRegistry.java").read_text(encoding="utf-8")
    assert re.search(
        r"PillType\.UPDATES\.id,\s*LocaleController\.getString\(R\.string\.OEUpdates\),"
        r"[^;]*UpdatesPill::new",
        registry,
    )

    config = (MAIN / "kotlin/app/exteraless/pillstack/PillStackConfig.kt").read_text(encoding="utf-8")
    assert "listOf(PillType.CACHE.id, PillType.PROXY.id, PillType.UPDATES.id)" in config
    assert "serializeList(defaultActive)" in config
    assert "activePills.addAll(defaultActive)" in config


def test_updates_pill_reuses_the_manual_check_without_a_refresh_timer():
    pill = (PILLS / "pills/UpdatesPill.java").read_text(encoding="utf-8")
    assert re.search(r"getRefreshInterval\(\)\s*\{\s*return 0;\s*\}", pill)
    assert re.search(r"onUpdateData\(boolean force\)\s*\{\s*\}", pill)
    assert pill.count("checkAppUpdate(") == 1
    click = pill.split("void onPillClicked()", 1)[1].split("@Override", 1)[0]
    assert "activity.checkAppUpdate(true, null);" in click
