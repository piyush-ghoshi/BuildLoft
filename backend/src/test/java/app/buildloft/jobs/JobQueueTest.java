package app.buildloft.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;

/** FR-JOB-001, FR-JOB-002, FR-JOB-012 and requeue (FR-JOB-008) on a real PostgreSQL. */
@JobsIntegrationTest
class JobQueueTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repository;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactions);
    }

    private long count() {
        return jdbc.sql("SELECT count(*) FROM job").query(Long.class).single();
    }

    @Test
    void enqueueWithoutATransactionIsRejected() {
        assertThatThrownBy(() -> queue.enqueue(NewJob.of("test.job", "{}")))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count()).isZero();
    }

    @Test
    void rolledBackTransactionLeavesNoJob() {
        tx().executeWithoutResult(status -> {
            queue.enqueue(NewJob.of("test.job", "{\"n\":1}"));
            status.setRollbackOnly();
        });
        assertThat(count()).isZero();
    }

    @Test
    void committedTransactionLeavesExactlyOneJob() {
        Long id = tx().execute(status -> queue.enqueue(NewJob.of("test.job", "{\"n\":1}")));
        assertThat(id).isNotNull();
        assertThat(count()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT status FROM job WHERE id = :id").param("id", id).query(String.class).single())
                .isEqualTo("PENDING");
    }

    @Test
    void sameDedupeKeyFromManyConcurrentTransactionsCreatesOneJob() throws Exception {
        int threads = 32;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Long>> calls = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                calls.add(() -> tx().execute(s -> queue.enqueue(NewJob.of("test.job", "{}").withDedupeKey("same"))));
            }
            Set<Long> ids = new java.util.HashSet<>();
            for (Future<Long> f : pool.invokeAll(calls)) {
                ids.add(f.get());
            }
            assertThat(ids).hasSize(1);
            assertThat(count()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void sameKeyForDifferentTypesAreDifferentJobs() {
        tx().executeWithoutResult(s -> {
            queue.enqueue(NewJob.of("test.a", "{}").withDedupeKey("k"));
            queue.enqueue(NewJob.of("test.b", "{}").withDedupeKey("k"));
        });
        assertThat(count()).isEqualTo(2);
    }

    @Test
    void jobWithoutKeyIsNeverDeduplicated() {
        tx().executeWithoutResult(s -> {
            queue.enqueue(NewJob.of("test.job", "{}"));
            queue.enqueue(NewJob.of("test.job", "{}"));
        });
        assertThat(count()).isEqualTo(2);
    }

    @Test
    void futureRunTimeIsRespectedOnTheDatabaseClock() throws Exception {
        tx().executeWithoutResult(s -> queue.enqueue(NewJob.of("test.job", "{}").withDelay(Duration.ofMillis(700))));
        assertThat(repository.claim(List.of("test.job"), 5)).isEmpty();
        assertThat(JobsTestSupport.await(Duration.ofSeconds(3), () -> !repository.claim(List.of("test.job"), 5).isEmpty()))
                .isTrue();
    }

    @Test
    void invalidTypeIsRejectedByTheDatabase() {
        assertThatThrownBy(() -> tx().executeWithoutResult(s -> queue.enqueue(NewJob.of("Bad Type!", "{}"))))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    @Test
    void requeueMovesOnlyDeadJobsBackToPending() {
        Long pendingId = tx().execute(s -> queue.enqueue(NewJob.of("test.job", "{}")));
        assertThat(queue.requeue(pendingId)).isFalse();

        Long deadId = tx().execute(s -> queue.enqueue(NewJob.of("test.dead", "{\"n\":2}")));
        jdbc.sql("UPDATE job SET status='DEAD', attempts=3, finished_at=now(), last_error='x' WHERE id=:id")
                .param("id", deadId).update();
        assertThat(queue.requeue(deadId)).isTrue();
        assertThat(jdbc.sql("SELECT status || ':' || attempts FROM job WHERE id=:id").param("id", deadId)
                        .query(String.class).single())
                .isEqualTo("PENDING:0");
        assertThat(queue.requeue(deadId)).isFalse();
    }
}