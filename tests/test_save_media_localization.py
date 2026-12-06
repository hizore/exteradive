from pathlib import Path
from xml.etree import ElementTree


RES = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/res"


def test_english_save_media_labels_start_with_an_ellipsis():
    strings = ElementTree.parse(RES / "values/strings_nax.xml")
    for category in ("PrivateChats", "PublicChannels", "PrivateChannels", "PublicGroups", "PrivateGroups"):
        text = strings.findtext(f"string[@name='MessageSavingSaveMediaIn{category}']")
        assert text.startswith("… in ")
