package app.buildloft.jobs;

/** What feature code uses to schedule background work. */
public interface JobQueue {

    /**
     * Persists the job in the caller's transaction, so it exists if and only if that transaction commits.
     * Fails with an exception when called without an active transaction.
     *
     * @return the job id, or the id of the existing job when the dedupe key already exists
     */
    long enqueue(NewJob job);

    /** Moves a DEAD job back to PENDING with its attempts reset. Returns false if it was not DEAD. */
    boolean requeue(long jobId);
}