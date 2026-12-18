package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.jobs.JobMaintenance;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Retention and privacy at rest: FR-EMAIL-010, 011, SEC-EMAIL-002 and Property 5. Runs the real maintenance
 * task list against PostgreSQL, so it also proves the three email tasks are wired into the maintenance thread.
 */
@EmailIntegrationTest
class EmailRetentionTest {

    @Autowired JobMaintenance maintenance;
    @Autowired EmailRepository repository;
    @Autowired EmailProperties properties;
    @Autowired JdbcClient jdbc;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
    }

    private long pending(String key, String age) {
        long id = repository.insertPending(key, MessageType.VERIFICATION, SystemTestTemplate.ID, "student@example.com",
                Map.of("name", "Student"), new byte[] {1, 2, 3}, new byte[] {4, 5, 6}).orElseThrow();
        jdbc.sql("UPDATE email_message SET created_at = now() - CAST(:age AS interval) WHERE id = :id")
                .param("age", age).param("id", id).update();
        return id;
    }

    private long finished(String key, String status, String finishedAge) {
        long id = repository.insertFinished(key, MessageType.NOTIFICATION, SystemTestTemplate.ID, status).orElseThrow();
        jdbc.sql("UPDATE email_message SET finished_at = now() - CAST(:age AS interval), created_at = now() - CAST(:age AS interval) WHERE id = :id")
                .param("age", finishedAge).param("id", id).update();
        return id;
    }

    private boolean exists(long id) {
        return jdbc.sql("SELECT count(*) FROM email_message WHERE id = :id").param("id", id).query(Long.class).single() == 1;
    }

    private String row(long id) {
        return jdbc.sql("""
                        SELECT status || ':recipient=' || coalesce(recipient, 'null') || ':params=' || coalesce(CAST(params AS text), 'null')
                               || ':hashes=' || (recipient_hash IS NOT NULL OR requester_hash IS NOT NULL)
                          FROM email_message WHERE id = :id""")
                .param("id", id).query(String.class).single();
    }

    @Test
    void finishedMessagesAreDeletedAfterTheRetentionPeriodAndNotBefore() {
        long old = finished("ret:old", "SUPPRESSED", "15 days");
        long recent = finished("ret:recent", "SUPPRESSED", "13 days");
        maintenance.purgeNow();
        assertThat(exists(old)).as("older than 14 days").isFalse();
        assertThat(exists(recent)).as("younger than 14 days").isTrue();
    }

    @Test
    void aMessageStuckInPendingIsFailedAndScrubbedBeforeItCanBeDeleted() {
        long stuck = pending("ret:stuck", "15 days");
        long fresh = pending("ret:fresh", "1 hour");
        maintenance.purgeNow();
        assertThat(exists(stuck)).isTrue();
        assertThat(row(stuck)).isEqualTo("FAILED:recipient=null:params=null:hashes=false");
        assertThat(row(fresh)).as("a young pending message is untouched").startsWith("PENDING:recipient=student@example.com");
    }

    @Test
    void throttleHashesAreClearedAfterTwentyFourHoursButTheMessageMetadataStays() {
        long id = pending("ret:hash-old", "25 hours");
        long young = pending("ret:hash-young", "23 hours");
        // Finish both so the hash is the only thing left to clear.
        repository.finish(id, "SENT", "p1");
        repository.finish(young, "SENT", "p2");
        maintenance.purgeNow();
        assertThat(row(id)).isEqualTo("SENT:recipient=null:params=null:hashes=false");
        assertThat(row(young)).as("inside the 24 hour window").isEqualTo("SENT:recipient=null:params=null:hashes=true");
    }

    @Test
    void retentionWorksInBatchesAndLeavesNothingBehind() {
        for (int i = 0; i < 25; i++) {
            finished("ret:batch" + i, "THROTTLED", "20 days");
        }
        int removed = maintenance.purgeNow();
        assertThat(removed).isGreaterThanOrEqualTo(25);
        assertThat(jdbc.sql("SELECT count(*) FROM email_message").query(Long.class).single()).isZero();
    }

    @Test
    void theDatabaseRefusesAFinishedRowThatStillHoldsAnAddressOrParameters() {
        long id = pending("ret:constraint", "1 minute");
        assertThatThrownBy(() -> jdbc.sql("UPDATE email_message SET status = 'SENT', finished_at = now() WHERE id = :id")
                .param("id", id).update())
                .as("terminal without scrubbing the address").isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE email_message SET status = 'FAILED', recipient = NULL, finished_at = now() WHERE id = :id")
                .param("id", id).update())
                .as("terminal without scrubbing the parameters").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(row(id)).startsWith("PENDING:");
    }

    @Test
    void everyFinishPathLeavesNoAddressAndNoParameters() {
        long sent = pending("ret:sent", "1 minute");
        long failed = pending("ret:failed", "1 minute");
        long blocked = pending("ret:blocked", "1 minute");
        assertThat(repository.finish(sent, "SENT", "p")).isTrue();
        assertThat(repository.finish(failed, "FAILED", null)).isTrue();
        assertThat(repository.finish(blocked, "BLOCKED", null)).isTrue();
        assertThat(repository.finish(sent, "FAILED", null)).as("a finished message cannot be finished again").isFalse();
        for (long id : new long[] {sent, failed, blocked}) {
            assertThat(row(id)).contains("recipient=null:params=null");
        }
        assertThat(row(sent)).startsWith("SENT:");
    }

    @Test
    void thePersistedRetentionDefaultsMatchTheFounderApprovedValues() {
        assertThat(properties.retention().finished()).isEqualTo(java.time.Duration.ofDays(14));
        assertThat(properties.retention().hashRetention()).isEqualTo(java.time.Duration.ofHours(24));
    }
}
