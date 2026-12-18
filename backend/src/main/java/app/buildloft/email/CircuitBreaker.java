package app.buildloft.email;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Pauses sending after a run of temporary provider failures, so an outage does not burn the retries of every
 * queued message. In memory and per process, which is correct while there is one application node. After the
 * pause one call is allowed through as a probe; success closes the breaker, failure opens it again.
 */
public final class CircuitBreaker {

    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;
    private int consecutiveFailures;
    private Instant openUntil;
    private boolean probeInFlight;

    public CircuitBreaker(int failureThreshold, Duration openDuration, Clock clock) {
        this.failureThreshold = failureThreshold;
        this.openDuration = openDuration;
        this.clock = clock;
    }

    /** Returns the time left to wait, or Duration.ZERO if a call may go ahead (possibly as the probe). */
    public synchronized Duration remainingPause() {
        if (openUntil == null) {
            return Duration.ZERO;
        }
        Instant now = clock.instant();
        if (now.isBefore(openUntil)) {
            return Duration.between(now, openUntil);
        }
        if (probeInFlight) {
            return Duration.ofSeconds(1); // another call is already probing; wait for its result
        }
        probeInFlight = true;
        return Duration.ZERO;
    }

    public synchronized void recordSuccess() {
        consecutiveFailures = 0;
        openUntil = null;
        probeInFlight = false;
    }

    public synchronized void recordTemporaryFailure() {
        probeInFlight = false;
        consecutiveFailures++;
        if (consecutiveFailures >= failureThreshold) {
            openUntil = clock.instant().plus(openDuration);
        }
    }

    /** Gives up a probe slot without counting a success or a failure (for example after an unexpected error). */
    public synchronized void releaseProbe() {
        probeInFlight = false;
    }

    public synchronized boolean isOpen() {
        return openUntil != null;
    }
}