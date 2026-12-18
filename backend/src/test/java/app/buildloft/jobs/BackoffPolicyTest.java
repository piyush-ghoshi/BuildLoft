package app.buildloft.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.Test;

/** FR-JOB-006 and Property 5: every delay lies between the floor and the exponential bound. */
class BackoffPolicyTest {

    private static final JobsProperties.Retry RETRY =
            new JobsProperties.Retry(Duration.ofSeconds(30), Duration.ofHours(1), Duration.ofSeconds(1), 8);

    @Test
    void theBoundDoublesEachAttemptAndStopsAtTheCap() {
        BackoffPolicy policy = new BackoffPolicy(RETRY, RandomGenerator::getDefault);
        assertThat(policy.bound(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.bound(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(policy.bound(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(policy.bound(7)).isEqualTo(Duration.ofSeconds(1920));
        assertThat(policy.bound(8)).isEqualTo(Duration.ofHours(1));
        assertThat(policy.bound(500)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void everyRandomDelayLiesInsideTheBounds() {
        BackoffPolicy policy = new BackoffPolicy(RETRY, RandomGenerator::getDefault);
        for (int attempt = 1; attempt <= 20; attempt++) {
            for (int i = 0; i < 2_000; i++) {
                Duration d = policy.delay(attempt);
                assertThat(d).isGreaterThanOrEqualTo(policy.floor(attempt));
                assertThat(d).isLessThanOrEqualTo(policy.bound(attempt));
            }
        }
    }

    @Test
    void theFloorStopsADrawNearZero() {
        RandomGenerator alwaysLowest = new FixedRandom(0);
        BackoffPolicy policy = new BackoffPolicy(RETRY, () -> alwaysLowest);
        assertThat(policy.delay(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(policy.delay(5)).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void theHighestDrawEqualsTheBound() {
        RandomGenerator alwaysHighest = new FixedRandom(Long.MAX_VALUE);
        BackoffPolicy policy = new BackoffPolicy(RETRY, () -> alwaysHighest);
        assertThat(policy.delay(3)).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void theDelaysAreSpreadNotIdentical() {
        BackoffPolicy policy = new BackoffPolicy(RETRY, RandomGenerator::getDefault);
        long distinct = java.util.stream.IntStream.range(0, 200).mapToObj(i -> policy.delay(4)).distinct().count();
        assertThat(distinct).isGreaterThan(150);
    }

    @Test
    void aFloorAboveTheBoundIsClampedToTheBound() {
        JobsProperties.Retry retry =
                new JobsProperties.Retry(Duration.ofMillis(100), Duration.ofSeconds(10), Duration.ofSeconds(5), 3);
        BackoffPolicy policy = new BackoffPolicy(retry, RandomGenerator::getDefault);
        assertThat(policy.floor(1)).isEqualTo(Duration.ofMillis(100));
        assertThat(policy.delay(1)).isEqualTo(Duration.ofMillis(100));
    }

    /** Returns the lowest or highest value of any requested range, to test the bounds exactly. */
    private static final class FixedRandom implements RandomGenerator {
        private final long raw;

        FixedRandom(long raw) {
            this.raw = raw;
        }

        @Override
        public long nextLong() {
            return raw;
        }

        @Override
        public long nextLong(long origin, long bound) {
            return raw == 0 ? origin : bound - 1;
        }
    }
}