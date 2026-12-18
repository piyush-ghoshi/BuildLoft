package app.buildloft.jobs;

/**
 * Runs one job type. Processing is at least once, so a handler MUST be idempotent: running it twice for
 * the same job must be harmless. It runs on a worker thread with no transaction and no database
 * connection held by the framework.
 *
 * <p>Throw {@link PermanentJobException} for failures that will never succeed, {@link
 * JobDeferredException} to postpone without using an attempt, and anything else to retry with backoff.
 */
public interface JobHandler {

    /** Job type this handler runs, for example {@code email.send}. */
    String type();

    void handle(JobContext context) throws Exception;
}