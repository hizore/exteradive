package app.exteraless.update;

import java.util.concurrent.TimeUnit;

final class GithubAutoCheckSchedule {
    private static final long NORMAL_INTERVAL = TimeUnit.HOURS.toMillis(1);
    private static final long RETRY_INTERVAL = TimeUnit.MINUTES.toMillis(15);

    private GithubAutoCheckSchedule() {}

    static long nextCheck(long now, boolean successful) {
        return now + (successful ? NORMAL_INTERVAL : RETRY_INTERVAL);
    }

    static long delay(long now, long nextCheck) {
        // A deadline far in the future means the wall clock moved back, not that we should wait days.
        long remaining = nextCheck - now;
        return remaining > 0 && remaining <= NORMAL_INTERVAL ? remaining : 0;
    }
}
