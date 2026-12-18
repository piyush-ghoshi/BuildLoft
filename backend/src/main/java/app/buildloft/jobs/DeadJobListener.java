package app.buildloft.jobs;

/**
 * Called after a job has been moved to DEAD, whether by a handler failure or by the reaper. Used by the
 * email module to scrub personal data when a message can no longer be sent. Implementations must be
 * idempotent and must not throw.
 */
public interface DeadJobListener {

    void onDead(long jobId, String type, String payloadJson);
}