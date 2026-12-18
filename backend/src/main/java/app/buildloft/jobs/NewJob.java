package app.buildloft.jobs;

import java.time.Duration;

/**
 * A job to enqueue.
 *
 * @param type        lowercase job type, matched to a {@link JobHandler}
 * @param dedupeKey   optional; a second job with the same type and key is not created
 * @param payloadJson JSON text. Keep it to identifiers: payloads are stored and must not hold personal data
 * @param delay       run no earlier than this long after the database's current time; null means now
 * @param maxAttempts null uses the configured default
 */
public record NewJob(String type, String dedupeKey, String payloadJson, Duration delay, Integer maxAttempts) {

    public static NewJob of(String type, String payloadJson) {
        return new NewJob(type, null, payloadJson, null, null);
    }

    public NewJob withDedupeKey(String key) {
        return new NewJob(type, key, payloadJson, delay, maxAttempts);
    }

    public NewJob withDelay(Duration newDelay) {
        return new NewJob(type, dedupeKey, payloadJson, newDelay, maxAttempts);
    }
}