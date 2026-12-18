package app.buildloft.jobs;

import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static app.buildloft.jobs.JobsTestSupport.worker;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.jobs.JobsTestSupport.ScriptedHandler;
import app.buildloft.support.LogCapture;
import ch.qos.logback.classic.Level;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Worker behavior: FR-JOB-003, 006, 007, 010, OBS-002 and the no-transaction rule (FR-EMAIL-012). */
@JobsIntegrationTest
class JobWorkerTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired JobMetrics metrics;
    @Autowired PlatformTransactionManager transactions;

    private final JobsProperties props = props(2, Duration.ofSeconds(4), Duration.ofSeconds(1));

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private long enqueue(String type, Integer maxAttempts) {
        return new TransactionTemplate(transactions)
                .execute(s -> queue.enqueue(new NewJob(type, null, "{\"k\":\"v\"}", null, maxAttempts)));
    }

    private String status(long id) {
        return jdbc.sql("SELECT status FROM job WHERE id=:id").param("id", id).query(String.class).single();
    }

    private int attempts(long id) {
        return jdbc.sql("SELECT attempts FROM job WHERE id=:id").param("id", id).query(Integer.class).single();
    }

    @Test
    void runsAJobAndMarksItSucceeded() throws Exception {
        ScriptedHandler handler = new ScriptedHandler("w.ok");
        AtomicReference<JobContext> seen = new AtomicReference<>();
        handler.action.set(seen::set);
        JobWorker w = worker(repo, props, metrics, handler);
        long id = enqueue("w.ok", 3);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(10), () -> status(id).equals("SUCCEEDED"))).isTrue();
        } finally {
            w.stop();
        }
        assertThat(seen.get().jobId()).isEqualTo(id);
        assertThat(seen.get().attempt()).isEqualTo(1);
        assertThat(seen.get().payloadJson()).contains("\"k\"");
        assertThat(handler.calls.get()).isEqualTo(1);
    }

    @Test
    void handlersRunWithNoTransactionOpen() throws Exception {
        ScriptedHandler handler = new ScriptedHandler("w.tx");
        AtomicBoolean inTransaction = new AtomicBoolean(true);
        handler.action.set(c -> inTransaction.set(TransactionSynchronizationManager.isActualTransactionActive()));
        JobWorker w = worker(repo, props, metrics, handler);
        long id = enqueue("w.tx", 3);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(10), () -> status(id).equals("SUCCEEDED"))).isTrue();
        } finally {
            w.stop();
        }
        assertThat(inTransaction.get()).isFalse();
    }

    @Test
    void jobsOfUnhandledTypesAreLeftUntouched() throws Exception {
        ScriptedHandler handler = new ScriptedHandler("w.known");
        JobWorker w = worker(repo, props, metrics, handler);
        long known = enqueue("w.known", 3);
        long unknown = enqueue("w.unknown", 3);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(10), () -> status(known).equals("SUCCEEDED"))).isTrue();
            Thread.sleep(500);
        } finally {
            w.stop();
        }
        assertThat(status(unknown)).isEqualTo("PENDING");
        assertThat(attempts(unknown)).isZero();
        assertThat(repo.countUnhandled(w.handledTypes())).isEqualTo(1);
    }

    @Test
    void strictModeRefusesToStartWhenUnhandledJobsExist() {
        JobsProperties strict = new JobsProperties(true, 2, 0, Duration.ofMillis(100), Duration.ofSeconds(1),
                Duration.ofSeconds(4), Duration.ofSeconds(1), true, props.retry(), props.retention(), props.alert());
        enqueue("w.unknown", 3);
        JobWorker w = new JobWorker(repo, List.of(new ScriptedHandler("w.known")), strict,
                JobsTestSupport.fastBackoff(strict), metrics, List.of());
        assertThatThrownBy(w::start).isInstanceOf(IllegalStateException.class).hasMessageContaining("no registered handler");
        assertThat(w.isRunning()).isFalse();
    }

    @Test
    void twoHandlersForOneTypeFailConstruction() {
        assertThatThrownBy(() -> worker(repo, props, metrics, new ScriptedHandler("dup"), new ScriptedHandler("dup")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("dup");
    }

    @Test
    void anUnclassifiedFailureRetriesWithBackoffAndEndsDeadAtTheAttemptCap() throws Exception {
        ScriptedHandler handler = new ScriptedHandler("w.fail");
        handler.action.set(c -> {
            throw new IllegalStateException("provider said no for someone@example.com");
        });
        AtomicReference<String> deadPayload = new AtomicReference<>();
        DeadJobListener listener = (id, type, payload) -> deadPayload.set(type + payload);
        JobWorker w = new JobWorker(repo, List.of(handler), props, JobsTestSupport.fastBackoff(props), metrics, List.of(listener));
        long id = enqueue("w.fail", 3);
        try (LogCapture logs = LogCapture.of("app.buildloft.jobs")) {
            w.start();
            try {
                assertThat(await(Duration.ofSeconds(20), () -> status(id).equals("DEAD"))).isTrue();
            } finally {
                w.stop();
            }
            assertThat(logs.has(Level.WARN, "outcome=RETRY")).isTrue();
            assertThat(logs.has(Level.ERROR, "outcome=DEAD")).isTrue();
            assertThat(logs.text()).doesNotContain("someone@example.com").contains("jobId=" + id);
        }
        assertThat(handler.calls.get()).isEqualTo(3);
        assertThat(attempts(id)).isEqualTo(3);
        String error = jdbc.sql("SELECT last_error FROM job WHERE id=:id").param("id", id).query(String.class).single();
        assertThat(error).startsWith("IllegalStateException").doesNotContain("someone@example.com").contains("[email]");
        assertThat(deadPayload.get()).startsWith("w.fail");
    }

    @Test
    void aPermanentFailureGoesDeadAtOnceWithoutRetry() throws Exception {
        ScriptedHandler handler = new ScriptedHandler("w.perm");
        handler.action.set(c -> {
            throw new PermanentJobException("invalid recipient");
        });
        JobWorker w = worker(repo, props, metrics, handler);
        long id = enqueue("w.perm", 5);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(10), () -> status(id).equals("DEAD"))).isTrue();
        } finally {
            w.stop();
        }
        assertThat(handler.calls.get()).isEqualTo(1);
        assertThat(attempts(id)).isEqualTo(1);
    }

    @Test
    void aDeferralDoesNotUseAnAttempt() throws Exception {
        ScriptedHandler handler = new ScriptedHandler("w.defer");
        AtomicInteger n = new AtomicInteger();
        handler.action.set(c -> {
            if (n.incrementAndGet() <= 2) {
                throw new JobDeferredException("breaker open", Duration.ofMillis(50));
            }
        });
        JobWorker w = worker(repo, props, metrics, handler);
        long id = enqueue("w.defer", 1);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(10), () -> status(id).equals("SUCCEEDED"))).isTrue();
        } finally {
            w.stop();
        }
        assertThat(handler.calls.get()).isEqualTo(3);
        assertThat(attempts(id)).isEqualTo(1);
    }

    @Test
    void aHandlerThatHangsIsInterruptedBeforeItsLeaseEndsAndTheJobIsRetried() throws Exception {
        JobsProperties shortLease = props(2, Duration.ofSeconds(2), Duration.ofSeconds(1));
        ScriptedHandler handler = new ScriptedHandler("w.hang");
        AtomicBoolean interrupted = new AtomicBoolean();
        handler.action.set(c -> {
            if (c.attempt() == 1) {
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException e) {
                    interrupted.set(true);
                    throw e;
                }
            }
        });
        JobWorker w = worker(repo, shortLease, metrics, handler);
        long id = enqueue("w.hang", 3);
        long begin = System.nanoTime();
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(15), () -> status(id).equals("SUCCEEDED"))).isTrue();
        } finally {
            w.stop();
        }
        assertThat(interrupted.get()).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isLessThan(Duration.ofSeconds(12));
        assertThat(attempts(id)).isEqualTo(2);
    }
}