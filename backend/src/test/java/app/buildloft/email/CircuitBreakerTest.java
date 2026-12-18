package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** FR-EMAIL-010: pause after repeated temporary failures, let one probe through, resume on success. */
class CircuitBreakerTest {

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-19T00:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @Test
    void staysClosedBelowTheThreshold() {
        CircuitBreaker b = new CircuitBreaker(3, Duration.ofMinutes(5), new MutableClock());
        b.recordTemporaryFailure();
        b.recordTemporaryFailure();
        assertThat(b.isOpen()).isFalse();
        assertThat(b.remainingPause()).isEqualTo(Duration.ZERO);
    }

    @Test
    void aSuccessResetsTheFailureCount() {
        CircuitBreaker b = new CircuitBreaker(3, Duration.ofMinutes(5), new MutableClock());
        b.recordTemporaryFailure();
        b.recordTemporaryFailure();
        b.recordSuccess();
        b.recordTemporaryFailure();
        b.recordTemporaryFailure();
        assertThat(b.isOpen()).isFalse();
    }

    @Test
    void opensAtTheThresholdAndReportsTheRemainingPause() {
        MutableClock clock = new MutableClock();
        CircuitBreaker b = new CircuitBreaker(2, Duration.ofMinutes(5), clock);
        b.recordTemporaryFailure();
        b.recordTemporaryFailure();
        assertThat(b.isOpen()).isTrue();
        assertThat(b.remainingPause()).isEqualTo(Duration.ofMinutes(5));
        clock.now = clock.now.plusSeconds(120);
        assertThat(b.remainingPause()).isEqualTo(Duration.ofMinutes(3));
    }

    @Test
    void afterThePauseExactlyOneProbeIsAllowedAndSuccessCloses() {
        MutableClock clock = new MutableClock();
        CircuitBreaker b = new CircuitBreaker(1, Duration.ofSeconds(30), clock);
        b.recordTemporaryFailure();
        clock.now = clock.now.plusSeconds(31);
        assertThat(b.remainingPause()).as("first caller is the probe").isEqualTo(Duration.ZERO);
        assertThat(b.remainingPause()).as("second caller waits for the probe").isGreaterThan(Duration.ZERO);
        b.recordSuccess();
        assertThat(b.isOpen()).isFalse();
        assertThat(b.remainingPause()).isEqualTo(Duration.ZERO);
    }

    @Test
    void aFailedProbeOpensItAgainForAFullPause() {
        MutableClock clock = new MutableClock();
        CircuitBreaker b = new CircuitBreaker(1, Duration.ofSeconds(30), clock);
        b.recordTemporaryFailure();
        clock.now = clock.now.plusSeconds(31);
        assertThat(b.remainingPause()).isEqualTo(Duration.ZERO);
        b.recordTemporaryFailure();
        assertThat(b.remainingPause()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void releasingAProbeWithoutAResultLetsTheNextCallerProbe() {
        MutableClock clock = new MutableClock();
        CircuitBreaker b = new CircuitBreaker(1, Duration.ofSeconds(30), clock);
        b.recordTemporaryFailure();
        clock.now = clock.now.plusSeconds(31);
        assertThat(b.remainingPause()).isEqualTo(Duration.ZERO);
        b.releaseProbe();
        assertThat(b.remainingPause()).isEqualTo(Duration.ZERO);
    }
}