"""Проверка пинга датацентров после перехода на Rust-движок Telegram."""
from test_folder_tabs_and_dictation import members, run_java


def test_datacenter_ping_routes_request_and_completes_once(tmp_path):
    method = members("tgnet/ConnectionsManager.java", "private long checkDatacenter(")
    run_java(tmp_path, "DatacenterPingTest", """
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
class DatacenterPingTest {
    interface RequestTimeDelegate { void run(long value); }
    interface Callback { void run(Object response, Object error); }
    static class TLMethod_help_getConfig {}
    static class SystemClock { static long now = 100; static long elapsedRealtime() { return now; } }
    static class AndroidUtilities {
        static Runnable timeout;
        static void runOnUIThread(Runnable r, long delay) { assert delay == 10000; timeout = r; }
        static void cancelRunOnUIThread(Runnable r) { if (timeout == r) timeout = null; }
    }
    static final int RequestFlagEnableUnauthorized = 1, RequestFlagWithoutLogin = 2, ConnectionTypeGeneric = 1;
    Callback callback;
    int cancelled;
    int sendRequest(TLMethod_help_getConfig request, Callback done, Object ack, Object write, int flags, int dc, int type, boolean immediate) {
        assert flags == 3 && dc == 4 && type == 1 && immediate;
        callback = done;
        return 7;
    }
    void cancelRequest(int token, boolean notify) { assert token == 7 && !notify; cancelled++; }
    METHOD
    public static void main(String[] args) {
        var test = new DatacenterPingTest();
        var results = new ArrayList<Long>();
        assert test.checkDatacenter(4, results::add) == 7;
        SystemClock.now = 128;
        test.callback.run(new Object(), null);
        assert results.equals(List.of(28L)) && AndroidUtilities.timeout == null;
        test.callback.run(null, new Object());
        assert results.size() == 1;
        results.clear();
        test.checkDatacenter(4, results::add);
        Runnable timeout = AndroidUtilities.timeout;
        timeout.run();
        timeout.run();
        test.callback.run(new Object(), null);
        assert results.equals(List.of(-1L)) && test.cancelled == 1;
        results.clear();
        test.checkDatacenter(4, results::add);
        test.callback.run(null, new Object());
        assert results.equals(List.of(-1L));
    }
}
""".replace("METHOD", method))
