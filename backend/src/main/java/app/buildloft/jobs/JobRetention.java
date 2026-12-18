package app.buildloft.jobs;

import java.time.Duration;

/** Retention tasks for the job table: succeeded jobs (7 days by default) and dead jobs (30 days). */
final class JobRetention {

    private JobRetention() {}

    static RetentionTask of(String status, Duration age, JdbcJobRepository repository, int batchSize) {
        return new RetentionTask() {
            @Override
            public String name() {
                return "jobs-" + status.toLowerCase();
            }

            @Override
            public int purgeBatch() {
                return repository.deleteFinished(status, age, batchSize);
            }

            @Override
            public int batchSize() {
                return batchSize;
            }
        };
    }
}