package app.buildloft.common.error;

import java.time.Duration;
import org.springframework.http.HttpStatus;

/**
 * An expected refusal that the client may retry later: answered in the standard error contract with a
 * {@code Retry-After} header (whole seconds, rounded up). Limits refuse at once; they never make a request wait
 * (FR-ID-072).
 */
public class RetryLaterException extends ApiException {

    private final Duration retryAfter;

    public RetryLaterException(HttpStatus status, String code, String message, Duration retryAfter) {
        super(status, code, message);
        this.retryAfter = retryAfter;
    }

    public Duration getRetryAfter() {
        return retryAfter;
    }

    /** The header value: whole seconds, at least 1. */
    public long retryAfterSeconds() {
        long seconds = retryAfter.toSeconds() + (retryAfter.toNanosPart() > 0 ? 1 : 0);
        return Math.max(1, seconds);
    }
}
