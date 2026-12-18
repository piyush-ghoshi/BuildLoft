package app.buildloft.jobs;

import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.jobs.JobsTestSupport.ScriptedHandler;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** FR-JOB-009: graceful shutdown waits, then interrupts, and returns leases without using an attempt. */
@JobsIntegrationTest
class JobShutdownTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired JobMetrics metrics;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private long enqueue(String type) {
        return new TransactionTemplate(transactions).execute(s -> queue.enqueue(new NewJob(type, null, "{}", null, 3)));
    }

    private String row(long id) {
        return jdbc.sql("""
                        SELECT status || ':' || attempts || ':' || (lease_token IS NULL) || ':' || (locked_until IS NULL)
                          FROM job WHERE id=:id""").param("id", id).query(String.class).single();
    }

    @Test
    void aJobThatFinishesWithinTheGracePeriodCompletesNormally() throws Exception {
        JobsProperties p = props(1, Duration.ofSeconds(30), Duration.ofSeconds(5));
        ScriptedHandler handler = new ScriptedHandler("s.slowish");
        CountDownLatch started = new CountDownLatch(1);
        handler.action.set(c -> {
            started.countDown();
            Thread.sleep(700);
        });
        JobWorker w = JobsTestSupport.worker(repo, p, metrics, handler);
        long id = enqueue("s.slowish");
        w.start();
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        w.stop();
        assertThat(row(id)).isEqualTo("SUCCEEDED:1:true:true");
        assertThat(w.isRunning()).isFalse();
    }

    @Test
    void aJobThatOutlastsTheGracePeriodIsInterruptedAndItsLeaseReturnedWithoutAnAttempt() throws Exception {
        JobsProperties p = props(1, Duration.ofSeconds(60), Duration.ofMillis(300));
        ScriptedHandler handler = new ScriptedHandler("s.stuck");
        CountDownLatch started = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean();
        handler.action.set(c -> {
            started.countDown();
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                interrupted.set(true);
                throw e;
            }
        });
        JobWorker w = JobsTestSupport.worker(repo, p, metrics, handler);
        long id = enqueue("s.stuck");
        w.start();
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
        long begin = System.nanoTime();
        w.stop();
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(8));

        assertThat(interrupted.get()).isTrue();
        // PENDING, zero attempts used, lease cleared: nothing is left locked.
        assertThat(row(id)).isEqualTo("PENDING:0:true:true");

        // A new process picks it up immediately.
        ScriptedHandler next = new ScriptedHandler("s.stuck");
        JobWorker w2 = JobsTestSupport.worker(repo, p, metrics, next);
        w2.start();
        try {
            assertThat(await(Duration.ofSeconds(10), () -> row(id).startsWith("SUCCEEDED:1"))).isTrue();
        } finally {
            w2.stop();
        }
    }

    @Test
    void stoppingAWorkerThatNeverStartedDoesNothing() {
        JobWorker w = JobsTestSupport.worker(repo, props(1, Duration.ofSeconds(30), Duration.ofSeconds(1)), metrics);
        w.stop();
        assertThat(w.isRunning()).isFalse();
    }
}