package app.buildloft.email;

/**
 * Outcome of {@link EmailService#enqueue}. Throttling and suppression are normal outcomes, not exceptions, so
 * a caller can answer in exactly the same way whether or not the address belongs to an account. Callers that
 * handle sign-up, resend or password recovery MUST return the same response and take similar time for every
 * outcome, otherwise the response reveals which addresses are registered.
 */
public record EnqueueResult(Outcome outcome, long messageId) {

    public enum Outcome {
        /** Recorded and a send job created. */
        QUEUED,
        /** The idempotency key already existed; nothing new was created. */
        DUPLICATE,
        /** A notification while the notification flag is off. Nothing will be sent. */
        SUPPRESSED,
        /** A limit was reached. Nothing will be sent. */
        THROTTLED
    }

    public boolean willBeSent() {
        return outcome == Outcome.QUEUED || outcome == Outcome.DUPLICATE;
    }
}