package app.buildloft.identity.password;

import app.buildloft.common.error.RetryLaterException;
import java.time.Duration;
import org.springframework.http.HttpStatus;

/**
 * No hashing permit was available: the waiting queue was full, the wait ran out, or the waiting thread was
 * interrupted (FR-ID-025). Answered 503 {@code TEMPORARILY_BUSY} with {@code Retry-After}; it is not a failed login and
 * must not be counted as one.
 */
public final class PasswordHashingBusyException extends RetryLaterException {

    /** Why the request was refused; for metrics and tests, never shown to the client. */
    public enum Reason {
        QUEUE_FULL,
        WAIT_TIMEOUT,
        INTERRUPTED
    }

    private final Reason reason;

    public PasswordHashingBusyException(Reason reason, Duration retryAfter) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "TEMPORARILY_BUSY",
                "The service is busy. Please try again in a few seconds.", retryAfter);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
