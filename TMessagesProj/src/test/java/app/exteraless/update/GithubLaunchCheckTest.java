package app.exteraless.update;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class GithubLaunchCheckTest {
    private static final long NOW = 42_000;

    @Test
    public void newTaskInExistingProcessAndColdProcessWithStateBothCheck() {
        assertTrue(prepare(false, true, true).startIfReady(true, NOW));
        assertTrue(prepare(true, false, true).startIfReady(true, NOW));
        assertFalse(prepare(true, true, true).startIfReady(true, NOW));
        assertFalse(prepare(false, false, false).startIfReady(true, NOW));
    }

    @Test
    public void openingCanWaitForPasscodeButOfferAndCheckAreOneShot() {
        GithubLaunchCheck check = prepare(false, false, true);
        assertFalse(check.startIfReady(false, NOW));
        assertTrue(check.startIfReady(true, NOW + 10_000));
        assertFalse(check.startIfReady(true, NOW + 10_001));
        assertTrue(check.takeOffer(true, NOW + 10_010));
        assertFalse(check.takeOffer(true, NOW + 10_011));
        assertFalse(check.startIfReady(true, NOW + 100_000));
    }

    @Test
    public void pauseOrDisablingDiscardsUnstartedAndRunningChecks() {
        GithubLaunchCheck pending = prepare(false, true, true);
        pending.discard();
        assertFalse(pending.startIfReady(true, NOW));

        GithubLaunchCheck running = prepare(false, true, true);
        assertTrue(running.startIfReady(true, NOW));
        running.discard();
        assertFalse(running.takeOffer(true, NOW + 1));
        assertFalse(running.startIfReady(true, NOW + 2));
    }

    @Test
    public void lateResultOrFailureDoesNotShowOrReschedule() {
        GithubLaunchCheck completed = prepare(false, true, true);
        assertTrue(completed.startIfReady(true, NOW));
        assertTrue(completed.takeOffer(true, NOW + 15_000));
        assertFalse(completed.startIfReady(true, NOW + 15_001));

        GithubLaunchCheck slow = prepare(false, true, true);
        assertTrue(slow.startIfReady(true, NOW));
        assertFalse(slow.takeOffer(true, NOW + GithubLaunchCheck.WINDOW_MILLIS));

        GithubLaunchCheck failed = prepare(false, true, true);
        assertTrue(failed.startIfReady(true, NOW));
        assertFalse(failed.takeOffer(false, NOW + 1));
        assertFalse(failed.startIfReady(true, NOW + 60_000));
        assertTrue(prepare(false, true, true).startIfReady(true, NOW + 60_000));
    }

    private static GithubLaunchCheck prepare(boolean restoring, boolean launchedInProcess, boolean enabled) {
        GithubLaunchCheck check = new GithubLaunchCheck();
        check.prepare(restoring, launchedInProcess, enabled);
        return check;
    }
}
