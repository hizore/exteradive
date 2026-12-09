package app.exteraless.update;

final class GithubLaunchCheck {
    static final long WINDOW_MILLIS = 30_000;

    private boolean pending;
    private long offerDeadline = -1;

    void prepare(boolean restoringState, boolean launchedInProcess, boolean enabled) {
        // Restoring in the same process is not a new launch. A new task or process is.
        pending = enabled && (!restoringState || !launchedInProcess);
    }

    boolean startIfReady(boolean ready, long now) {
        if (!pending || !ready) {
            return false;
        }
        pending = false;
        offerDeadline = now + WINDOW_MILLIS;
        return true;
    }

    boolean takeOffer(boolean available, long now) {
        boolean offer = available && offerDeadline >= 0 && now < offerDeadline;
        discard();
        return offer;
    }

    void discard() {
        pending = false;
        offerDeadline = -1;
    }
}
