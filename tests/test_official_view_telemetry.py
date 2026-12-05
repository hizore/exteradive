"""The official view telemetry must not collect data, even without a network connection."""
import re
from pathlib import Path


SOURCE = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main"
WIRE_SCHEMA = SOURCE / "java/org/telegram/tgnet/TLRPC.java"
VIEW_TELEMETRY = re.compile(
    rb"\b(?:ChatActivityMessageMetricsView|FeedReports|FeedTelemetry|debugViewMetrics|listViewTick|"
    rb"TL_messages_reportReadMetrics|TL_messages_reportFeedEvents)\b"
)


def test_official_view_telemetry_not_wired_into_app():
    uses = []
    for folder in ("java", "kotlin"):
        for pattern in ("*.java", "*.kt"):
            for source in (SOURCE / folder).rglob(pattern):
                # Protocol declarations alone do not collect data or send requests.
                if source != WIRE_SCHEMA and VIEW_TELEMETRY.search(source.read_bytes()):
                    uses.append(source.relative_to(SOURCE).as_posix())
    assert not uses, f"Official view telemetry found in: {', '.join(sorted(uses))}"
