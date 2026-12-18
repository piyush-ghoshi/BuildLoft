package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static app.buildloft.jobs.JobsTestSupport.await;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The exceptional idempotency path (FR-EMAIL-004). The normal path looks the key up once, under the address lock.
 * That lock cannot protect a key that arrives with a different address, so the unique key is the real guard and
 * the INSERT may find that another open transaction owns the key. This test forces that interleaving
 * deterministically instead of hoping a race produces it.
 */
@EmailIntegrationTest
class EmailIdempotencyConflictTest {

    @Autowired EmailService service;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
    }

    @Test
    void aSecondTransactionWithTheSameKeyAndAnotherAddressWaitsForTheFirstThenReturnsItsMessage() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch firstHasInserted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        try {
            // Transaction A: enqueues and stays open (uncommitted) until released.
            Future<Long> a = pool.submit(() -> new TransactionTemplate(transactions).execute(s -> {
                EnqueueResult r = service.enqueue(request("conflict:key", MessageType.VERIFICATION, "first@example.com"));
                firstHasInserted.countDown();
                try {
                    assertThat(releaseFirst.await(30, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                assertThat(r.outcome()).isEqualTo(EnqueueResult.Outcome.QUEUED);
                return r.messageId();
            }));
            assertThat(firstHasInserted.await(30, TimeUnit.SECONDS)).isTrue();

            // Transaction B: same key, different address, so it takes a different address lock and cannot see A's row.
            Future<EnqueueResult> b = pool.submit(() -> new TransactionTemplate(transactions)
                    .execute(s -> service.enqueue(request("conflict:key", MessageType.VERIFICATION, "second@example.com"))));

            // B must be stuck inside its INSERT, waiting for A's transaction to finish (a lock on A's transaction id).
            assertThat(await(Duration.ofSeconds(15), () -> jdbc.sql(
                    "SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted").query(Long.class).single() >= 1))
                    .as("the second transaction reached its insert and is waiting on the first").isTrue();
            assertThat(b.isDone()).isFalse();

            releaseFirst.countDown();
            long firstId = a.get(30, TimeUnit.SECONDS);
            EnqueueResult second = b.get(30, TimeUnit.SECONDS);

            assertThat(second.outcome()).isEqualTo(EnqueueResult.Outcome.DUPLICATE);
            assertThat(second.messageId()).isEqualTo(firstId);
            assertThat(jdbc.sql("SELECT count(*) FROM email_message").query(Long.class).single()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT count(*) FROM job").query(Long.class).single()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT recipient FROM email_message").query(String.class).single())
                    .as("the first request's address is the one kept").isEqualTo("first@example.com");
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void ifTheFirstTransactionRollsBackTheSecondOneBecomesTheMessage() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch firstHasInserted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        try {
            Future<?> a = pool.submit(() -> {
                try {
                    new TransactionTemplate(transactions).executeWithoutResult(s -> {
                        service.enqueue(request("conflict:rollback", MessageType.VERIFICATION, "first@example.com"));
                        firstHasInserted.countDown();
                        try {
                            releaseFirst.await(30, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        s.setRollbackOnly();
                    });
                } catch (RuntimeException e) {
                    throw e;
                }
            });
            assertThat(firstHasInserted.await(30, TimeUnit.SECONDS)).isTrue();
            Future<EnqueueResult> b = pool.submit(() -> new TransactionTemplate(transactions)
                    .execute(s -> service.enqueue(request("conflict:rollback", MessageType.VERIFICATION, "second@example.com"))));
            assertThat(await(Duration.ofSeconds(15), () -> jdbc.sql(
                    "SELECT count(*) FROM pg_locks WHERE locktype = 'transactionid' AND NOT granted").query(Long.class).single() >= 1)).isTrue();

            releaseFirst.countDown();
            a.get(30, TimeUnit.SECONDS);
            EnqueueResult second = b.get(30, TimeUnit.SECONDS);

            assertThat(second.outcome()).as("the key was free once the first transaction rolled back").isEqualTo(EnqueueResult.Outcome.QUEUED);
            assertThat(jdbc.sql("SELECT count(*) FROM email_message").query(Long.class).single()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT count(*) FROM job").query(Long.class).single()).isEqualTo(1);
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }
}
