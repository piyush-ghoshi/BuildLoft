package app.buildloft.jobs;

import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.jobs.JobsTestSupport.ScriptedHandler;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** FR-JOB-005, FR-JOB-013, NFR-REL-002 and Properties 2, 3 and 4: abandoned jobs, stale workers. */
@JobsIntegrationTest
class JobRecoveryTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired JobMetrics metrics;
    @Autowired PlatformTransactionManager transactions;
    @Autowired io.micrometer.core.instrument.MeterRegistry registry;

    private final JobsProperties props = props(2, Duration.ofSeconds(4), Duration.ofSeconds(1));

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private long enqueue(String type, int maxAttempts) {
        return new TransactionTemplate(transactions)
                .execute(s -> queue.enqueue(new NewJob(type, null, "{}", null, maxAttempts)));
    }

    private String state(long id) {
        return jdbc.sql("SELECT status || ':' || attempts FROM job WHERE id=:id").param("id", id).query(String.class).single();
    }

    private void expireLease(long id) {
        jdbc.sql("UPDATE job SET locked_until = now() - interval '1 second' WHERE id=:id").param("id", id).update();
    }

    @Test
    void aJobAbandonedByACrashedWorkerCompletesAfterItsLeaseExpires() throws Exception {
        long id = enqueue("r.job", 3);
        ClaimedJob abandoned = repo.claim(List.of("r.job"), 1).get(0); // a worker took it, then the process died
        assertThat(abandoned.attempt()).isEqualTo(1);

        ScriptedHandler handler = new ScriptedHandler("r.job");
        JobWorker w = JobsTestSupport.worker(repo, props, metrics, handler);
        w.start();
        try {
            // Before the lease expires nothing runs it.
            Thread.sleep(400);
            assertThat(handler.calls.get()).isZero();
            expireLease(id);
            assertThat(await(Duration.ofSeconds(10), () -> state(id).equals("SUCCEEDED:2"))).isTrue();
        } finally {
            w.stop();
        }
        assertThat(handler.calls.get()).isEqualTo(1);
    }

    @Test
    void aJobThatCrashesTheWorkerEveryTimeEndsDeadAndIsNeverRunAgain() throws Exception {
        long id = enqueue("r.poison", 3);
        for (int attempt = 1; attempt <= 3; attempt++) {
            assertThat(repo.claim(List.of("r.poison"), 1).get(0).attempt()).isEqualTo(attempt);
            expireLease(id);
        }
        ScriptedHandler handler = new ScriptedHandler("r.poison");
        AtomicDead dead = new AtomicDead();
        JobWorker w = new JobWorker(repo, List.of(handler), props, JobsTestSupport.fastBackoff(props), metrics, List.of(dead));
        assertThat(w.reapNow()).isEqualTo(1);
        w.start();
        try {
            Thread.sleep(500);
        } finally {
            w.stop();
        }
        assertThat(state(id)).isEqualTo("DEAD:3");
        assertThat(handler.calls.get()).isZero();
        assertThat(dead.ids).containsExactly(id);
    }

    @Test
    void aStaleWorkersLateResultIsRejectedAndTheCurrentHolderWins() throws Exception {
        ScriptedHandler slow = new ScriptedHandler("r.stale");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        slow.action.set(c -> {
            if (c.attempt() == 1) {
                started.countDown();
                release.await(20, TimeUnit.SECONDS);
            }
        });
        // Worker A keeps the lease long enough for the test to take the job away from it.
        JobsProperties longLease = props(1, Duration.ofSeconds(60), Duration.ofSeconds(1));
        JobWorker a = JobsTestSupport.worker(repo, longLease, metrics, slow);
        long id = enqueue("r.stale", 5);
        a.start();
        double lostBefore = lostLeaseCount();
        try {
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            expireLease(id);
            // Worker B (a second node) takes over and finishes the job.
            ScriptedHandler fast = new ScriptedHandler("r.stale");
            JobWorker b = JobsTestSupport.worker(repo, props(1, Duration.ofSeconds(60), Duration.ofSeconds(1)), metrics, fast);
            b.start();
            try {
                assertThat(await(Duration.ofSeconds(10), () -> state(id).equals("SUCCEEDED:2"))).isTrue();
            } finally {
                b.stop();
            }
            release.countDown(); // worker A now finishes and tries to record its own success
            assertThat(await(Duration.ofSeconds(10), () -> lostLeaseCount() > lostBefore)).isTrue();
        } finally {
            release.countDown();
            a.stop();
        }
        assertThat(state(id)).isEqualTo("SUCCEEDED:2");
    }

    private double lostLeaseCount() {
        var counter = registry.find("buildloft.jobs.lease.lost").tag("type", "r.stale").counter();
        return counter == null ? 0 : counter.count();
    }

    private static final class AtomicDead implements DeadJobListener {
        final java.util.List<Long> ids = new java.util.concurrent.CopyOnWriteArrayList<>();

        @Override
        public void onDead(long jobId, String type, String payloadJson) {
            ids.add(jobId);
        }
    }
}