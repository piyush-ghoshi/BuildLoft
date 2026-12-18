package app.buildloft.jobs;

/** A temporary failure: retry with exponential backoff and jitter until attempts run out. */
public class RetryableJobException extends RuntimeException {

    public RetryableJobException(String message) {
        super(message);
    }

    public RetryableJobException(String message, Throwable cause) {
        super(message, cause);
    }
}