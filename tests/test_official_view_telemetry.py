"""Телеметрия exteraless требует включения настройки перед сохранением и отправкой."""
from pathlib import Path

from test_folder_tabs_and_dictation import members, run_java

JAVA = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram"


def test_feed_events_require_opt_in_even_when_disabled_after_queueing(tmp_path):
    methods = members("messenger/FeedReports.java",
        "public static boolean enabled(",
        "public static void event(int account, FeedTelemetry.Event event) {",
        "public static void event(int account, FeedTelemetry.Event event, Runnable answered) {",
        "private static void enqueue(")
    run_java(tmp_path, "FeedConsentTest", """
import java.util.*;
class FeedConsentTest {
    static class NekoConfig {
        static boolean optedIn;
        static NekoConfig getPreferences() { return new NekoConfig(); }
        boolean getBoolean(String key, boolean fallback) {
            assert key.equals("OEGeneralFeedReports");
            assert !fallback;
            return optedIn;
        }
    }
    static class FeedTelemetry { static class Event { long randomId = 1; } }
    static class AndroidUtilities { static void runOnUIThread(Runnable r) { r.run(); } }
    static class Queue {
        final ArrayList<Runnable> work = new ArrayList<>();
        void postRunnable(Runnable r) { work.add(r); }
        void drain() { var copy = new ArrayList<>(work); work.clear(); copy.forEach(Runnable::run); }
    }
    static class Outbox { void enqueue(FeedTelemetry.Event e) { saved++; } }
    static final Queue queue = new Queue();
    static final HashMap<Long, Runnable> answers = new HashMap<>();
    static int saved, callbacks;
    static String owner(int account) { return "user"; }
    static Outbox outbox(String owner) { return new Outbox(); }
    METHODS
    public static void main(String[] args) {
        var e = new FeedTelemetry.Event();
        assert !enabled();
        event(0, e);
        event(0, e, () -> callbacks++);
        assert callbacks == 1 && saved == 0 && queue.work.isEmpty() && answers.isEmpty();
        NekoConfig.optedIn = true;
        event(0, e);
        event(0, e, () -> callbacks++);
        assert queue.work.size() == 2;
        NekoConfig.optedIn = false;
        queue.drain();
        assert saved == 0 && answers.isEmpty() && callbacks == 2;
        NekoConfig.optedIn = true;
        event(0, e);
        queue.drain();
        assert saved == 1;
    }
}
""".replace("METHODS", methods))


def test_network_and_read_metrics_are_guarded_by_consent():
    source = (JAVA / "messenger/FeedReports.java").read_text(encoding="utf-8")
    send = members("messenger/FeedReports.java", "private static int sendAs(")
    assert send.index("!enabled()") < send.index("sendRequestSync(")
    add = members("messenger/FeedReports.java", "@Override public void add(FeedTelemetry.Metric metric)")
    assert add.index("!enabled()") < add.index("pending.add(metric)")
    flush = members("messenger/FeedReports.java", "private void flush()")
    assert flush.index("!enabled()") < flush.index("new TLMethod_messages_reportReadMetrics()")
    assert "pending.clear();" in flush
