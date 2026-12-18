package app.buildloft.email;

import app.buildloft.jobs.RetentionTask;
import java.util.function.IntSupplier;

/** Retention tasks for the email table, run by the job maintenance thread in bounded batches. */
final class EmailRetention {

    private EmailRetention() {}

    static RetentionTask of(String name, int batchSize, IntSupplier action) {
        return new RetentionTask() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public int purgeBatch() {
                return action.getAsInt();
            }

            @Override
            public int batchSize() {
                return batchSize;
            }
        };
    }

    /** Messages stuck in PENDING (for example after a lost job) hold an address, so they are finished and scrubbed first. */
    static RetentionTask stalePending(EmailRepository repository, EmailProperties.Retention r) {
        return of("email-stale-pending", r.batchSize(), () -> repository.scrubStalePending(r.finished(), r.batchSize()));
    }

    /** The throttle hashes are only needed for the one-hour window; they are cleared after hash-retention. */
    static RetentionTask hashExpiry(EmailRepository repository, EmailProperties.Retention r) {
        return of("email-hash-expiry", r.batchSize(), () -> repository.clearExpiredHashes(r.hashRetention(), r.batchSize()));
    }

    /** Finished rows (metadata only, no address) are deleted after 14 days by default. */
    static RetentionTask finished(EmailRepository repository, EmailProperties.Retention r) {
        return of("email-finished", r.batchSize(), () -> repository.deleteFinished(r.finished(), r.batchSize()));
    }
}