package app.buildloft.jobs;

/** Periodic cleanup, run in bounded batches by {@link JobMaintenance}. */
public interface RetentionTask {

    String name();

    /** Delete or scrub at most one batch of expired rows; return how many were affected. */
    int purgeBatch();

    /** The batch size, so the caller knows when to stop (fewer rows than a full batch). */
    int batchSize();
}