package app.buildloft.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** FR-JOB-011 (7 and 30 day retention, bounded batches) and NFR-PERF-003 (indexes at 100,000 rows). */
@JobsIntegrationTest
class JobCleanupTest {

    @Autowired JobMaintenance maintenance;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private void insert(String status, int ageDays, int rows) {
        jdbc.sql("""
                        INSERT INTO job (type, status, run_at, finished_at, attempts, max_attempts, last_error)
                        SELECT 'old.job', :status, now() - make_interval(days => :age), now() - make_interval(days => :age), 1, 3, NULL
                          FROM generate_series(1, :rows)""")
                .param("status", status).param("age", ageDays).param("rows", rows).update();
    }

    private long count(String status) {
        return jdbc.sql("SELECT count(*) FROM job WHERE status = :s").param("s", status).query(Long.class).single();
    }

    @Test
    void succeededJobsAreKeptSevenDaysAndDeadJobsThirtyDays() {
        insert("SUCCEEDED", 8, 10);
        insert("SUCCEEDED", 6, 10);
        insert("DEAD", 31, 5);
        insert("DEAD", 29, 5);
        jdbc.sql("INSERT INTO job (type, status, run_at, max_attempts) VALUES ('old.job', 'PENDING', now() - interval '90 days', 3)").update();

        assertThat(maintenance.purgeNow()).isEqualTo(15);

        assertThat(count("SUCCEEDED")).isEqualTo(10);
        assertThat(count("DEAD")).isEqualTo(5);
        assertThat(count("PENDING")).as("runnable jobs are never purged").isEqualTo(1);
    }

    @Test
    void cleanupRunsInBoundedBatchesAndNeverDeletesMoreThanTheCapPerRun() {
        insert("SUCCEEDED", 9, 120_000);
        int first = maintenance.purgeNow();
        assertThat(first).isEqualTo(JobMaintenance.MAX_BATCHES_PER_RUN * 5000);
        assertThat(count("SUCCEEDED")).isEqualTo(20_000);
        assertThat(maintenance.purgeNow()).isEqualTo(20_000);
        assertThat(count("SUCCEEDED")).isZero();
    }

    @Test
    void claimsKeepFlowingWhileAHundredThousandRowsArePurged() throws Exception {
        insert("SUCCEEDED", 9, 100_000);
        jdbc.sql("INSERT INTO job (type, max_attempts) SELECT 'live.job', 3 FROM generate_series(1, 300)").update();
        jdbc.sql("ANALYZE job").update();

        AtomicBoolean purging = new AtomicBoolean(true);
        AtomicInteger claims = new AtomicInteger();
        AtomicLong slowestClaimMs = new AtomicLong();
        Thread claimer = new Thread(() -> {
            while (purging.get() || claims.get() < 5) {
                long begin = System.nanoTime();
                List<ClaimedJob> got = repo.claim(List.of("live.job"), 10);
                slowestClaimMs.accumulateAndGet((System.nanoTime() - begin) / 1_000_000, Math::max);
                got.forEach(j -> repo.complete(j.id(), j.leaseToken()));
                claims.addAndGet(got.size());
                if (got.isEmpty()) {
                    break;
                }
            }
        });
        claimer.start();
        int deleted = maintenance.purgeNow();
        purging.set(false);
        claimer.join(30_000);

        assertThat(deleted).isEqualTo(100_000);
        assertThat(claims.get()).isGreaterThan(0);
        assertThat(slowestClaimMs.get()).as("a claim must not wait for the cleanup").isLessThan(2_000);
        System.out.printf("MEASUREMENT NFR-PERF-003: slowest claim while purging 100000 rows: %d ms, %d jobs claimed%n",
                slowestClaimMs.get(), claims.get());
    }

    @Test
    void theClaimQueryAndTheCleanupQueryUseIndexesAtOneHundredThousandRows() {
        // Realistic cleanup shape: most finished rows are still inside the retention window and a few have expired.
        // (When nearly every row has expired the planner correctly stops a sequential scan after 5,000 matches.)
        insert("SUCCEEDED", 1, 100_000);
        insert("SUCCEEDED", 9, 6_000);
        jdbc.sql("INSERT INTO job (type, max_attempts) SELECT 'live.job', 3 FROM generate_series(1, 250)").update();
        jdbc.sql("ANALYZE job").update();

        String claimPlan = String.join("\n", jdbc.sql("""
                        EXPLAIN (ANALYZE, BUFFERS)
                        SELECT id FROM job
                         WHERE status IN ('PENDING', 'RUNNING') AND run_at <= now()
                           AND (locked_until IS NULL OR locked_until < now()) AND type IN ('live.job')
                         ORDER BY run_at, id LIMIT 10 FOR UPDATE SKIP LOCKED""").query(String.class).list());
        assertThat(claimPlan).contains("job_runnable").doesNotContain("Seq Scan");

        String idlePlan = String.join("\n", jdbc.sql("""
                        EXPLAIN (ANALYZE, BUFFERS)
                        SELECT id FROM job
                         WHERE status IN ('PENDING', 'RUNNING') AND run_at <= now() - interval '1 day'
                         ORDER BY run_at, id LIMIT 10 FOR UPDATE SKIP LOCKED""").query(String.class).list());
        assertThat(idlePlan).contains("job_runnable").doesNotContain("Seq Scan");

        String cleanupPlan = String.join("\n", jdbc.sql("""
                        EXPLAIN (ANALYZE, BUFFERS)
                        SELECT id FROM job WHERE status = 'SUCCEEDED' AND finished_at < now() - interval '7 days' LIMIT 5000""")
                .query(String.class).list());
        assertThat(cleanupPlan).contains("job_finished").doesNotContain("Seq Scan");
        System.out.println("MEASUREMENT NFR-PERF-003 claim plan:\n" + claimPlan);
        System.out.println("MEASUREMENT NFR-PERF-003 idle poll plan:\n" + idlePlan);
        System.out.println("MEASUREMENT NFR-PERF-003 cleanup select plan:\n" + cleanupPlan);
    }
}