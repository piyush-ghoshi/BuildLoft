package app.buildloft.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Lease, fencing and state-transition rules of the store (FR-JOB-004, 005, 013). */
@JobsIntegrationTest
class JobRepositoryTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private long enqueue(String type, int maxAttempts) {
        Long id = new TransactionTemplate(transactions)
                .execute(s -> queue.enqueue(new NewJob(type, null, "{\"id\":1}", null, maxAttempts)));
        return id;
    }

    private String row(long id) {
        return jdbc.sql("SELECT status || ':' || attempts || ':' || coalesce(last_error, '-') FROM job WHERE id = :id")
                .param("id", id).query(String.class).single();
    }

    private void expireLease(long id) {
        jdbc.sql("UPDATE job SET locked_until = now() - interval '1 second' WHERE id = :id").param("id", id).update();
    }

    @Test
    void aJobIsClaimedByExactlyOneCaller() {
        long id = enqueue("t.a", 3);
        List<ClaimedJob> first = repo.claim(List.of("t.a"), 5);
        List<ClaimedJob> second = repo.claim(List.of("t.a"), 5);
        assertThat(first).hasSize(1);
        assertThat(first.get(0).id()).isEqualTo(id);
        assertThat(first.get(0).attempt()).isEqualTo(1);
        assertThat(first.get(0).leaseToken()).isNotNull();
        assertThat(second).isEmpty();
    }

    @Test
    void onlyHandledTypesAreClaimed() {
        enqueue("t.unhandled", 3);
        assertThat(repo.claim(List.of("t.other"), 5)).isEmpty();
        assertThat(repo.countUnhandled(List.of("t.other"))).isEqualTo(1);
        assertThat(repo.countUnhandled(List.of("t.unhandled"))).isZero();
    }

    @Test
    void claimRespectsTheLimit() {
        for (int i = 0; i < 5; i++) {
            enqueue("t.a", 3);
        }
        assertThat(repo.claim(List.of("t.a"), 2)).hasSize(2);
        assertThat(repo.claim(List.of("t.a"), 10)).hasSize(3);
    }

    @Test
    void completeClearsThePayloadAndTheLease() {
        long id = enqueue("t.a", 3);
        ClaimedJob job = repo.claim(List.of("t.a"), 1).get(0);
        assertThat(repo.complete(id, job.leaseToken())).isTrue();
        assertThat(row(id)).isEqualTo("SUCCEEDED:1:-");
        assertThat(jdbc.sql("SELECT payload::text FROM job WHERE id=:id").param("id", id).query(String.class).single())
                .isEqualTo("{}");
    }

    @Test
    void aStaleWorkerCannotChangeAJobThatAnotherWorkerNowHolds() {
        long id = enqueue("t.a", 5);
        ClaimedJob stale = repo.claim(List.of("t.a"), 1).get(0);
        expireLease(id);
        ClaimedJob current = repo.claim(List.of("t.a"), 1).get(0);
        assertThat(current.attempt()).isEqualTo(2);
        assertThat(current.leaseToken()).isNotEqualTo(stale.leaseToken());

        assertThat(repo.complete(id, stale.leaseToken())).isFalse();
        assertThat(repo.dead(id, stale.leaseToken(), "x")).isFalse();
        assertThat(repo.retry(id, stale.leaseToken(), Duration.ZERO, "x")).isFalse();
        assertThat(repo.defer(id, stale.leaseToken(), Duration.ZERO)).isFalse();
        assertThat(repo.complete(id, UUID.randomUUID())).isFalse();
        assertThat(row(id)).startsWith("RUNNING:2");

        assertThat(repo.complete(id, current.leaseToken())).isTrue();
    }

    @Test
    void retryReturnsTheJobToPendingAndKeepsTheAttemptCount() {
        long id = enqueue("t.a", 5);
        ClaimedJob job = repo.claim(List.of("t.a"), 1).get(0);
        assertThat(repo.retry(id, job.leaseToken(), Duration.ZERO, "temporary")).isTrue();
        assertThat(row(id)).isEqualTo("PENDING:1:temporary");
        assertThat(repo.claim(List.of("t.a"), 1).get(0).attempt()).isEqualTo(2);
    }

    @Test
    void deferGivesTheAttemptBackAndReleaseDoesToo() {
        long id = enqueue("t.a", 5);
        ClaimedJob job = repo.claim(List.of("t.a"), 1).get(0);
        assertThat(repo.defer(id, job.leaseToken(), Duration.ZERO)).isTrue();
        assertThat(row(id)).startsWith("PENDING:0");

        ClaimedJob again = repo.claim(List.of("t.a"), 1).get(0);
        assertThat(again.attempt()).isEqualTo(1);
        assertThat(repo.release(id, again.leaseToken())).isTrue();
        assertThat(row(id)).startsWith("PENDING:0");
    }

    @Test
    void deadKeepsThePayloadSoAnOperatorCanRequeue() {
        long id = enqueue("t.a", 1);
        ClaimedJob job = repo.claim(List.of("t.a"), 1).get(0);
        assertThat(repo.dead(id, job.leaseToken(), "permanent")).isTrue();
        assertThat(row(id)).isEqualTo("DEAD:1:permanent");
        assertThat(jdbc.sql("SELECT payload::text FROM job WHERE id=:id").param("id", id).query(String.class).single())
                .contains("\"id\"");
        assertThat(queue.requeue(id)).isTrue();
    }

    @Test
    void aJobWhoseLeaseExpiredAfterItsLastAttemptIsParkedNotRunAgain() {
        long id = enqueue("t.a", 2);
        for (int i = 1; i <= 2; i++) {
            ClaimedJob job = repo.claim(List.of("t.a"), 1).get(0);
            assertThat(job.attempt()).isEqualTo(i);
            expireLease(id); // simulates a worker that crashed while holding the job
        }
        List<ClaimedJob> parked = repo.reapExhausted();
        assertThat(parked).extracting(ClaimedJob::id).containsExactly(id);
        assertThat(row(id)).isEqualTo("DEAD:2:lease expired after the last attempt");
        assertThat(repo.claim(List.of("t.a"), 5)).isEmpty();
    }

    @Test
    void reaperLeavesJobsWithAttemptsRemainingAlone() {
        long id = enqueue("t.a", 3);
        repo.claim(List.of("t.a"), 1);
        expireLease(id);
        assertThat(repo.reapExhausted()).isEmpty();
        assertThat(repo.claim(List.of("t.a"), 1)).hasSize(1);
    }
}