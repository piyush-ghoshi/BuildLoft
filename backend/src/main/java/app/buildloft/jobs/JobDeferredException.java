package app.buildloft.jobs;

import java.time.Duration;

/** The handler deliberately did not try (for example a circuit breaker is open). The attempt is given back. */
public class JobDeferredException extends RuntimeException {

    private final Duration delay;

    public JobDeferredException(String message, Duration delay) {
        super(message);
        this.delay = delay;
    }

    public Duration delay() {
        return delay;
    }
}