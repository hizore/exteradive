package app.exteraless.update;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;

public class GithubAutoCheckScheduleTest {
    private static final long NOW = 1_700_000_000_000L;

    @Test
    public void firstCheckAndExpiredDeadlineAreDueImmediately() {
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW, 0));
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW, NOW - 1));
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW, NOW));
    }

    @Test
    public void completedCheckSchedulesTheNextOneEvenWithoutARelaunch() {
        long deadline = GithubAutoCheckSchedule.nextCheck(NOW, true);
        assertEquals(TimeUnit.HOURS.toMillis(1), GithubAutoCheckSchedule.delay(NOW, deadline));
        assertEquals(1, GithubAutoCheckSchedule.delay(deadline - 1, deadline));
        assertEquals(0, GithubAutoCheckSchedule.delay(deadline, deadline));
    }

    @Test
    public void failedCheckRetriesSoonerInsteadOfWaitingTheNormalInterval() {
        long deadline = GithubAutoCheckSchedule.nextCheck(NOW, false);
        assertEquals(TimeUnit.MINUTES.toMillis(15), GithubAutoCheckSchedule.delay(NOW, deadline));
        assertEquals(0, GithubAutoCheckSchedule.delay(deadline, deadline));
    }

    @Test
    public void movingTheClockBackDoesNotBlockChecksForDays() {
        long deadline = GithubAutoCheckSchedule.nextCheck(NOW, true);
        assertEquals(0, GithubAutoCheckSchedule.delay(NOW - TimeUnit.DAYS.toMillis(1), deadline));
    }
}
