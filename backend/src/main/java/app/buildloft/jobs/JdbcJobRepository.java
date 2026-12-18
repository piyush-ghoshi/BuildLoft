package app.buildloft.jobs;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * All SQL for the job queue. Every state change after a claim carries the lease token, so a worker whose
 * lease expired cannot overwrite the state set by whoever holds the job now. Time comes from the database
 * clock ({@code now()}), never from the application, so clock skew between nodes cannot break leases.
 */
public class JdbcJobRepository implements JobQueue {

    private final JdbcClient jdbc;
    private final JobsProperties properties;
    private final JobMetrics metrics;

    public JdbcJobRepository(JdbcClient jdbc, JobsProperties properties, JobMetrics metrics) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.metrics = metrics;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long enqueue(NewJob job) {
        int maxAttempts = job.maxAttempts() != null ? job.maxAttempts() : properties.retry().maxAttempts();
        double delaySeconds = job.delay() == null ? 0 : job.delay().toMillis() / 1000.0;
        Long id = jdbc.sql("""
                        INSERT INTO job (type, dedupe_key, payload, run_at, max_attempts)
                        VALUES (:type, CAST(:dedupe AS text), CAST(:payload AS jsonb),
                                now() + make_interval(secs => :delay), :maxAttempts)
                        ON CONFLICT (type, dedupe_key) WHERE dedupe_key IS NOT NULL DO NOTHING
                        RETURNING id""")
                .param("type", job.type())
                .param("dedupe", job.dedupeKey())
                .param("payload", job.payloadJson() == null ? "{}" : job.payloadJson())
                .param("delay", delaySeconds)
                .param("maxAttempts", maxAttempts)
                .query(Long.class)
                .optional()
                .orElse(null);
        if (id != null) {
            metrics.enqueuedAfterCommit(job.type());
            return id;
        }
        return jdbc.sql("SELECT id FROM job WHERE type = :type AND dedupe_key = :dedupe")
                .param("type", job.type())
                .param("dedupe", job.dedupeKey())
                .query(Long.class)
                .single();
    }

    @Override
    public boolean requeue(long jobId) {
        return jdbc.sql("""
                        UPDATE job SET status = 'PENDING', attempts = 0, run_at = now(), finished_at = NULL,
                                       last_error = NULL, locked_until = NULL, lease_token = NULL
                         WHERE id = :id AND status = 'DEAD'""")
                .param("id", jobId)
                .update() == 1;
    }

    /**
     * Claims up to {@code limit} runnable jobs of the given types in one statement. Each claim counts as an
     * attempt, so a job that kills the process every time still reaches its attempt cap.
     */
    public List<ClaimedJob> claim(Collection<String> types, int limit) {
        if (types.isEmpty() || limit <= 0) {
            return List.of();
        }
        return jdbc.sql("""
                        WITH picked AS (
                          SELECT id FROM job
                           WHERE status IN ('PENDING', 'RUNNING') AND run_at <= now()
                             AND (locked_until IS NULL OR locked_until < now())
                             AND type IN (:types)
                           ORDER BY run_at, id
                           LIMIT :limit
                           FOR UPDATE SKIP LOCKED)
                        UPDATE job j SET status = 'RUNNING', attempts = j.attempts + 1,
                               locked_until = now() + make_interval(secs => :leaseSeconds),
                               lease_token = gen_random_uuid()
                          FROM picked WHERE j.id = picked.id
                        RETURNING j.id, j.type, CAST(j.payload AS text) AS payload, j.attempts, j.max_attempts, j.lease_token""")
                .param("types", types)
                .param("limit", limit)
                .param("leaseSeconds", properties.lease().toMillis() / 1000.0)
                .query((rs, n) -> new ClaimedJob(
                        rs.getLong("id"),
                        rs.getString("type"),
                        rs.getString("payload"),
                        rs.getInt("attempts"),
                        rs.getInt("max_attempts"),
                        rs.getObject("lease_token", UUID.class)))
                .list();
    }

    /** Marks success and clears the payload. Returns false when the lease was lost. */
    public boolean complete(long id, UUID token) {
        return jdbc.sql("""
                        UPDATE job SET status = 'SUCCEEDED', finished_at = now(), locked_until = NULL,
                                       lease_token = NULL, payload = '{}'::jsonb, last_error = NULL
                         WHERE id = :id AND lease_token = :token AND status = 'RUNNING'""")
                .param("id", id)
                .param("token", token)
                .update() == 1;
    }

    /** Schedules a retry. {@code error} must already be sanitized. */
    public boolean retry(long id, UUID token, Duration delay, String error) {
        return jdbc.sql("""
                        UPDATE job SET status = 'PENDING', run_at = now() + make_interval(secs => :delay),
                                       locked_until = NULL, lease_token = NULL, last_error = :error
                         WHERE id = :id AND lease_token = :token AND status = 'RUNNING'""")
                .param("id", id)
                .param("token", token)
                .param("delay", delay.toMillis() / 1000.0)
                .param("error", error)
                .update() == 1;
    }

    /** Parks the job as DEAD. The payload stays so an operator can requeue it. */
    public boolean dead(long id, UUID token, String error) {
        return jdbc.sql("""
                        UPDATE job SET status = 'DEAD', finished_at = now(), locked_until = NULL,
                                       lease_token = NULL, last_error = :error
                         WHERE id = :id AND lease_token = :token AND status = 'RUNNING'""")
                .param("id", id)
                .param("token", token)
                .param("error", error)
                .update() == 1;
    }

    /** Postpones without using an attempt (the handler deliberately did not try). */
    public boolean defer(long id, UUID token, Duration delay) {
        return jdbc.sql("""
                        UPDATE job SET status = 'PENDING', run_at = now() + make_interval(secs => :delay),
                                       attempts = GREATEST(attempts - 1, 0), locked_until = NULL, lease_token = NULL
                         WHERE id = :id AND lease_token = :token AND status = 'RUNNING'""")
                .param("id", id)
                .param("token", token)
                .param("delay", delay.toMillis() / 1000.0)
                .update() == 1;
    }

    /** Returns a lease at shutdown without using an attempt. */
    public boolean release(long id, UUID token) {
        return defer(id, token, Duration.ZERO);
    }

    /**
     * Moves RUNNING jobs whose lease expired and whose attempts are used up to DEAD, so a job that crashes
     * the process every time cannot run again. Returns the jobs it parked.
     */
    public List<ClaimedJob> reapExhausted() {
        return jdbc.sql("""
                        UPDATE job SET status = 'DEAD', finished_at = now(), locked_until = NULL, lease_token = NULL,
                                       last_error = 'lease expired after the last attempt'
                         WHERE status = 'RUNNING' AND locked_until < now() AND attempts >= max_attempts
                        RETURNING id, type, CAST(payload AS text) AS payload, attempts, max_attempts""")
                .query((rs, n) -> new ClaimedJob(
                        rs.getLong("id"), rs.getString("type"), rs.getString("payload"),
                        rs.getInt("attempts"), rs.getInt("max_attempts"), null))
                .list();
    }

    // ----- visibility -----

    public Map<String, Long> countByRunnableStatus() {
        return jdbc.sql("SELECT status, count(*) AS n FROM job WHERE status IN ('PENDING', 'RUNNING') GROUP BY status")
                .query((rs, n) -> Map.entry(rs.getString("status"), rs.getLong("n")))
                .list()
                .stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public long countDead() {
        return jdbc.sql("SELECT count(*) FROM job WHERE status = 'DEAD'").query(Long.class).single();
    }

    /** Age in seconds of the oldest job that is due but not running, or 0. */
    public double oldestRunnableAgeSeconds() {
        Double age = jdbc.sql("""
                        SELECT EXTRACT(EPOCH FROM now() - min(run_at))::float8 FROM job
                         WHERE status = 'PENDING' AND run_at <= now()""")
                .query(Double.class)
                .optional()
                .orElse(null);
        return age == null ? 0 : Math.max(age, 0);
    }

    public long countUnhandled(Collection<String> handledTypes) {
        if (handledTypes.isEmpty()) {
            return jdbc.sql("SELECT count(*) FROM job WHERE status IN ('PENDING', 'RUNNING')")
                    .query(Long.class)
                    .single();
        }
        return jdbc.sql("""
                        SELECT count(*) FROM job
                         WHERE status IN ('PENDING', 'RUNNING') AND type NOT IN (:types)""")
                .param("types", handledTypes)
                .query(Long.class)
                .single();
    }

    // ----- retention -----

    /** Deletes up to {@code batch} finished jobs older than {@code age}, by primary key so the table is not locked for long. */
    public int deleteFinished(String status, Duration age, int batch) {
        return jdbc.sql("""
                        DELETE FROM job WHERE id = ANY(ARRAY(
                          SELECT id FROM job
                           WHERE status = :status AND finished_at < now() - make_interval(secs => :age)
                           LIMIT :batch))""")
                .param("status", status)
                .param("age", age.toMillis() / 1000.0)
                .param("batch", batch)
                .update();
    }
}