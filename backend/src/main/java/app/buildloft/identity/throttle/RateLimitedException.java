package app.buildloft.identity.throttle;

import app.buildloft.common.error.RetryLaterException;
import java.time.Duration;
import org.springframework.http.HttpStatus;

/**
 * A throttle refused the request (FR-ID-072). Answered {@code 429 RATE_LIMITED} with {@code Retry-After} through the
 * shared {@link RetryLaterException} mechanism, distinct from the {@code 503 TEMPORARILY_BUSY} of the hashing pool. The
 * status, body and retry-after never depend on whether an address has an account: every limit counts unknown
 * addresses exactly as known ones. The request is refused at once; nothing waits.
 */
public final class RateLimitedException extends RetryLaterException {

    private final String scope;

    public RateLimitedException(String scope, Duration retryAfter) {
        super(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests. Please try again later.", retryAfter);
        this.scope = scope;
    }

    /** Which limit refused, for events, metrics and tests; never shown to the client. */
    public String scope() {
        return scope;
    }
}
