package app.buildloft.jobs;

import java.time.Duration;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;

/**
 * Exponential backoff with full jitter. The delay after failed attempt n (1-based) is drawn uniformly from
 * [floor, bound] with {@code bound = min(maxDelay, baseDelay * 2^(n-1))} and {@code floor = min(minDelay, bound)}.
 * Full jitter spreads retries so that many jobs failing together do not retry together. The floor stops a
 * draw near zero from hammering a failing provider. The random source is injectable for tests.
 */
public final class BackoffPolicy {

    private final Duration baseDelay;
    private final Duration maxDelay;
    private final Duration minDelay;
    private final Supplier<RandomGenerator> random;

    public BackoffPolicy(JobsProperties.Retry retry, Supplier<RandomGenerator> random) {
        this.baseDelay = retry.baseDelay();
        this.maxDelay = retry.maxDelay();
        this.minDelay = retry.minDelay();
        this.random = random;
    }

    /** The upper limit for the delay after the given failed attempt. */
    public Duration bound(int failedAttempt) {
        int shift = Math.min(Math.max(failedAttempt - 1, 0), 30);
        long baseNanos = baseDelay.toNanos();
        long maxNanos = maxDelay.toNanos();
        long scaled = baseNanos > maxNanos >> shift ? maxNanos : baseNanos << shift;
        return Duration.ofNanos(Math.min(scaled, maxNanos));
    }

    /** The lower limit for the delay after the given failed attempt. */
    public Duration floor(int failedAttempt) {
        Duration bound = bound(failedAttempt);
        return minDelay.compareTo(bound) < 0 ? minDelay : bound;
    }

    public Duration delay(int failedAttempt) {
        long low = floor(failedAttempt).toNanos();
        long high = bound(failedAttempt).toNanos();
        if (high <= low) {
            return Duration.ofNanos(high);
        }
        return Duration.ofNanos(random.get().nextLong(low, high + 1));
    }
}