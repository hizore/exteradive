package app.exteraless.update;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;

public class GithubAutoCheckScheduleTest {
    private static final long NOW = 1_700_000_000_000L;

    @Test
    public void firstCheckAndExpiredDeadlineAreImmediatelyDue() {
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW, 0));
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW, NOW - 10));
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW, NOW));
    }

    @Test
    public void temporaryFailureDoesNotConsumeTheNormalInterval() {
        long failure = GithubAutoCheckSchedule.nextCheck(NOW, false);
        long success = GithubAutoCheckSchedule.nextCheck(NOW, true);
        assertEquals(TimeUnit.MINUTES.toMillis(15), GithubAutoCheckSchedule.delay(NOW, failure));
        assertEquals(TimeUnit.HOURS.toMillis(1), GithubAutoCheckSchedule.delay(NOW, success));
        assertEquals(0, GithubAutoCheckSchedule.delay(failure, failure));
    }

    @Test
    public void movingTheClockBackDoesNotPreventCheckingForDays() {
        long deadline = GithubAutoCheckSchedule.nextCheck(NOW, true);
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW - TimeUnit.DAYS.toMillis(1), deadline));
    }
}
