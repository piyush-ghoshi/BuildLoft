package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.jobs.JobQueue;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Enqueue path: FR-EMAIL-001, 004, 006, 007, 008, 014 to 017, SEC-EMAIL-002 (constraint), NFR-PERF-001, Properties 6 and 10.
 */
@EmailIntegrationTest
class EmailEnqueueTest {

    @Autowired EmailService service;
    @Autowired EmailRepository repository;
    @Autowired JobQueue jobs;
    @Autowired EmailProperties properties;
    @Autowired BuildloftProperties app;
    @Autowired EmailTemplates templates;
    @Autowired EmailMetrics metrics;
    @Autowired EmailSender sender;
    @Autowired JdbcClient jdbc;
    @Autowired MeterRegistry registry;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
        ((RecordingEmailSender) sender).reset();
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(transactions);
    }

    private EnqueueResult enqueue(EmailRequest r) {
        return tx().execute(s -> service.enqueue(r));
    }

    private EmailService custom(EmailProperties props, boolean notificationsEnabled) {
        BuildloftProperties custom = new BuildloftProperties(app.environment(), app.publicBaseUrl(),
                new BuildloftProperties.Features(app.features().aiAnalyzer(), notificationsEnabled));
        return new EmailService(repository, jobs, props, custom, new EmailHasher("custom-secret-0123456789abcdef0123456789"), templates, metrics);
    }

    private EmailProperties withThrottle(EmailProperties.Throttle throttle) {
        return new EmailProperties(properties.provider(), properties.fromAddress(), properties.fromName(), properties.linkBaseUrl(),
                properties.smtp(), properties.allowedRecipientDomains(), throttle, properties.hashSecret(),
                properties.retention(), properties.breaker());
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    // ---- FR-EMAIL-001, 004: record, one job, ids only ----

    @Test
    void aQueuedMessageCreatesOneMessageAndOneJobWhosePayloadHoldsOnlyTheMessageId() {
        EnqueueResult r = enqueue(request("verify:1", MessageType.VERIFICATION, "alice@example.com"));
        assertThat(r.outcome()).isEqualTo(EnqueueResult.Outcome.QUEUED);
        assertThat(r.willBeSent()).isTrue();
        assertThat(count("SELECT count(*) FROM email_message")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM job WHERE type = 'email.send'")).isEqualTo(1);
        String payload = jdbc.sql("SELECT payload::text FROM job").query(String.class).single();
        assertThat(payload.replace(" ", "")).isEqualTo("{\"messageId\":" + r.messageId() + "}");
        assertThat(payload).doesNotContain("alice").doesNotContain("example.com").doesNotContain("Student");
        assertThat(jdbc.sql("SELECT status FROM email_message").query(String.class).single()).isEqualTo("PENDING");
    }

    @Test
    void theProviderIsNeverCalledWhileEnqueueingEvenWhenItIsSlow() {
        RecordingEmailSender slow = (RecordingEmailSender) sender;
        slow.delay(Duration.ofSeconds(2));
        long begin = System.nanoTime();
        enqueue(request("slow:1", MessageType.VERIFICATION, "alice@example.com"));
        Duration took = Duration.ofNanos(System.nanoTime() - begin);
        assertThat(slow.calls()).isZero();
        assertThat(took).as("enqueue must not wait for the provider").isLessThan(Duration.ofMillis(500));
    }

    @Test
    void enqueueMeetsTheLatencyTarget() {
        // Two paths: the cheapest (one address lock, no requester) and the production sign-up path (address lock,
        // requester lock, three counts). Each is warmed up, then 300 enqueues are timed, each in its own transaction.
        double[] simple = measureEnqueue("lat", false);
        double[] full = measureEnqueue("latreq", true);
        System.out.printf("MEASUREMENT NFR-PERF-001: email enqueue incl. its own transaction commit, 300 runs, no requester key: p50 %.2f ms, p95 %.2f ms, p99 %.2f ms%n", simple[0], simple[1], simple[2]);
        System.out.printf("MEASUREMENT NFR-PERF-001: email enqueue incl. its own transaction commit, 300 runs, with requester key (two locks, three counts): p50 %.2f ms, p95 %.2f ms, p99 %.2f ms%n", full[0], full[1], full[2]);
        assertThat(simple[1]).as("FR-EMAIL-001 bound: 50 ms at p95, no requester key").isLessThan(50.0);
        assertThat(full[1]).as("FR-EMAIL-001 bound: 50 ms at p95, with requester key").isLessThan(50.0);
    }

    /** Returns p50, p95 and p99 in milliseconds. */
    private double[] measureEnqueue(String prefix, boolean withRequester) {
        for (int i = 0; i < 50; i++) {
            enqueue(withRequester ? request(prefix + "w:" + i, MessageType.SYSTEM, prefix + "w" + i + "@example.com", "net-" + prefix + "w" + i)
                    : request(prefix + "w:" + i, MessageType.SYSTEM, prefix + "w" + i + "@example.com"));
        }
        long[] nanos = new long[300];
        for (int i = 0; i < nanos.length; i++) {
            EmailRequest r = withRequester ? request(prefix + ":" + i, MessageType.SYSTEM, prefix + i + "@example.com", "net-" + prefix + i)
                    : request(prefix + ":" + i, MessageType.SYSTEM, prefix + i + "@example.com");
            long begin = System.nanoTime();
            enqueue(r);
            nanos[i] = System.nanoTime() - begin;
        }
        Arrays.sort(nanos);
        return new double[] {nanos[nanos.length / 2] / 1e6, nanos[(int) (nanos.length * 0.95)] / 1e6, nanos[(int) (nanos.length * 0.99)] / 1e6};
    }

    @Test
    void enqueueWithoutATransactionIsRejected() {
        assertThatThrownBy(() -> service.enqueue(request("k", MessageType.VERIFICATION, "a@example.com")))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(count("SELECT count(*) FROM email_message")).isZero();
    }

    @Test
    void aRolledBackTransactionLeavesNoMessageAndNoJob() {
        tx().executeWithoutResult(s -> {
            service.enqueue(request("rb:1", MessageType.VERIFICATION, "a@example.com"));
            s.setRollbackOnly();
        });
        assertThat(count("SELECT count(*) FROM email_message")).isZero();
        assertThat(count("SELECT count(*) FROM job")).isZero();
    }

    @Test
    void theSameIdempotencyKeyCreatesOneMessageAndOneJob() {
        EnqueueResult first = enqueue(request("dup:1", MessageType.VERIFICATION, "a@example.com"));
        EnqueueResult second = enqueue(request("dup:1", MessageType.VERIFICATION, "a@example.com"));
        assertThat(second.outcome()).isEqualTo(EnqueueResult.Outcome.DUPLICATE);
        assertThat(second.messageId()).isEqualTo(first.messageId());
        assertThat(count("SELECT count(*) FROM email_message")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM job")).isEqualTo(1);
    }

    @Test
    void sixteenConcurrentRequestsWithOneKeyCreateOneMessageAndOneJob() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Callable<EnqueueResult>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                calls.add(() -> enqueue(request("race:1", MessageType.VERIFICATION, "a@example.com")));
            }
            List<Long> ids = new ArrayList<>();
            for (Future<EnqueueResult> f : pool.invokeAll(calls)) {
                ids.add(f.get().messageId());
            }
            assertThat(ids).containsOnly(ids.get(0));
            assertThat(count("SELECT count(*) FROM email_message")).isEqualTo(1);
            assertThat(count("SELECT count(*) FROM job")).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- FR-EMAIL-006 ----

    @Test
    void notificationsAreSuppressedWhileTheFlagIsOffAndSecurityMessagesStillSend() {
        EmailService flagOff = custom(properties, false);
        EnqueueResult notification = tx().execute(s -> flagOff.enqueue(request("n:1", MessageType.NOTIFICATION, "a@example.com")));
        EnqueueResult security = tx().execute(s -> flagOff.enqueue(request("s:1", MessageType.VERIFICATION, "a@example.com")));
        EnqueueResult reset = tx().execute(s -> flagOff.enqueue(request("s:2", MessageType.PASSWORD_RESET, "a@example.com")));
        assertThat(notification.outcome()).isEqualTo(EnqueueResult.Outcome.SUPPRESSED);
        assertThat(notification.willBeSent()).isFalse();
        assertThat(security.outcome()).isEqualTo(EnqueueResult.Outcome.QUEUED);
        assertThat(reset.outcome()).isEqualTo(EnqueueResult.Outcome.QUEUED);
        assertThat(count("SELECT count(*) FROM job")).as("no job for the suppressed notification").isEqualTo(2);
        assertThat(jdbc.sql("SELECT status FROM email_message WHERE id = :id").param("id", notification.messageId())
                        .query(String.class).single()).isEqualTo("SUPPRESSED");
    }

    @Test
    void notificationsAreQueuedWhileTheFlagIsOn() {
        EmailService flagOn = custom(properties, true);
        assertThat(tx().execute(s -> flagOn.enqueue(request("n:2", MessageType.NOTIFICATION, "a@example.com"))).outcome())
                .isEqualTo(EnqueueResult.Outcome.QUEUED);
    }

    // ---- FR-EMAIL-007 ----

    @Test
    void invalidRequestsAreRejectedBeforeAnythingIsRecordedAndTheErrorNeverContainsTheAddress() {
        String[] badAddresses = {"a@b.com\r\nBcc: victim@example.com", "a@b.com,c@d.com", "not-an-address", "a@b.com\u0000", "<a@b.com>"};
        for (String bad : badAddresses) {
            assertThatThrownBy(() -> enqueue(request("bad:" + bad.hashCode(), MessageType.VERIFICATION, bad)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("victim").doesNotContain("not-an-address").doesNotContain("@"));
        }
        for (String badValue : new String[] {"Eve\r\nBcc: x@y.com", "Eve\nX: y", "Eve\u0000"}) {
            assertThatThrownBy(() -> enqueue(new EmailRequest("p:" + badValue.hashCode(), MessageType.SYSTEM, SystemTestTemplate.ID,
                            "a@example.com", Map.of("name", badValue))))
                    .isInstanceOf(IllegalArgumentException.class)
                    .satisfies(e -> assertThat(e.getMessage()).doesNotContain("Bcc").doesNotContain("Eve"));
        }
        assertThatThrownBy(() -> enqueue(new EmailRequest("k1", MessageType.SYSTEM, SystemTestTemplate.ID, "a@example.com", Map.of())))
                .hasMessageContaining("parameter missing: name");
        assertThatThrownBy(() -> enqueue(new EmailRequest("k2", MessageType.SYSTEM, "no.such.template", "a@example.com", Map.of("name", "x"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enqueue(request("k".repeat(201), MessageType.SYSTEM, "a@example.com")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enqueue(request("", MessageType.SYSTEM, "a@example.com"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> enqueue(request("k3", MessageType.SYSTEM, "a@example.com", "x\ny"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(count("SELECT count(*) FROM email_message")).isZero();
    }

    // ---- FR-EMAIL-008, 014, 015, 016, 017 ----

    @Test
    void theSixthMessageToOneAddressInAnHourIsThrottledAndThrottledRowsHoldNoPersonalData() {
        List<EnqueueResult> results = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            results.add(enqueue(request("t:" + i, MessageType.VERIFICATION, "alice@example.com")));
        }
        assertThat(results.subList(0, 5)).extracting(EnqueueResult::outcome).containsOnly(EnqueueResult.Outcome.QUEUED);
        assertThat(results.get(5).outcome()).isEqualTo(EnqueueResult.Outcome.THROTTLED);
        assertThat(results.get(5).willBeSent()).isFalse();
        assertThat(count("SELECT count(*) FROM job")).isEqualTo(5);
        assertThat(count("SELECT count(*) FROM email_message WHERE status = 'THROTTLED' AND recipient IS NULL AND params IS NULL"
                        + " AND recipient_hash IS NULL AND requester_hash IS NULL AND finished_at IS NOT NULL"))
                .isEqualTo(1);
    }

    @Test
    void theLimitIsPerMessageTypeSoOneFloodNeverUsesUpAnotherAllowance() {
        for (int i = 1; i <= 8; i++) {
            enqueue(request("flood:" + i, MessageType.VERIFICATION, "victim@example.com"));
        }
        assertThat(enqueue(request("reset:1", MessageType.PASSWORD_RESET, "victim@example.com")).outcome())
                .as("verification spam must not block the victim's password reset")
                .isEqualTo(EnqueueResult.Outcome.QUEUED);
        for (int i = 2; i <= 5; i++) {
            assertThat(enqueue(request("reset:" + i, MessageType.PASSWORD_RESET, "victim@example.com")).outcome()).isEqualTo(EnqueueResult.Outcome.QUEUED);
        }
        assertThat(enqueue(request("reset:6", MessageType.PASSWORD_RESET, "victim@example.com")).outcome()).isEqualTo(EnqueueResult.Outcome.THROTTLED);
    }

    @Test
    void throttledAttemptsDoNotExtendTheLockOut() {
        for (int i = 1; i <= 5; i++) {
            enqueue(request("w:" + i, MessageType.PASSWORD_RESET, "victim@example.com"));
        }
        for (int i = 6; i <= 30; i++) {
            assertThat(enqueue(request("w:" + i, MessageType.PASSWORD_RESET, "victim@example.com")).outcome())
                    .isEqualTo(EnqueueResult.Outcome.THROTTLED);
        }
        // An hour later the five accepted messages have left the window. If throttled rows counted, this would still be blocked.
        jdbc.sql("UPDATE email_message SET created_at = now() - interval '61 minutes'").update();
        assertThat(enqueue(request("w:after", MessageType.PASSWORD_RESET, "victim@example.com")).outcome())
                .isEqualTo(EnqueueResult.Outcome.QUEUED);
    }

    @Test
    void addressesAreCountedAfterNormalizationOfTheDomain() {
        for (int i = 1; i <= 3; i++) {
            enqueue(request("c:a" + i, MessageType.VERIFICATION, "Bob@EXAMPLE.com"));
        }
        for (int i = 1; i <= 2; i++) {
            enqueue(request("c:b" + i, MessageType.VERIFICATION, "Bob@example.com"));
        }
        assertThat(enqueue(request("c:c", MessageType.VERIFICATION, "Bob@Example.COM")).outcome()).isEqualTo(EnqueueResult.Outcome.THROTTLED);
        assertThat(enqueue(request("c:d", MessageType.VERIFICATION, "bob@example.com")).outcome())
                .as("the local part is case sensitive and counts separately").isEqualTo(EnqueueResult.Outcome.QUEUED);
    }

    @Test
    void oneRequesterCannotSpreadAFloodOverManyRecipients() {
        EmailProperties tight = withThrottle(new EmailProperties.Throttle(new EmailProperties.Limits(5, 3, 500), null, null, null));
        EmailService svc = custom(tight, true);
        List<EnqueueResult.Outcome> outcomes = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            int n = i;
            outcomes.add(tx().execute(s -> svc.enqueue(request("rq:" + n, MessageType.VERIFICATION, "u" + n + "@example.com", "203.0.113.7"))).outcome());
        }
        assertThat(outcomes).containsExactly(EnqueueResult.Outcome.QUEUED, EnqueueResult.Outcome.QUEUED, EnqueueResult.Outcome.QUEUED,
                EnqueueResult.Outcome.THROTTLED, EnqueueResult.Outcome.THROTTLED);
        assertThat(tx().execute(s -> svc.enqueue(request("rq:other", MessageType.VERIFICATION, "z@example.com", "198.51.100.9"))).outcome())
                .as("a different requester is unaffected").isEqualTo(EnqueueResult.Outcome.QUEUED);
        assertThat(count("SELECT count(*) FROM email_message WHERE requester_hash IS NOT NULL")).isEqualTo(4);
    }

    @Test
    void theGlobalCapLimitsProviderUseAndNeverBlocksSecurityMessagesWhenTheNotificationCapIsReached() {
        EmailProperties tight = withThrottle(new EmailProperties.Throttle(null, null, new EmailProperties.Limits(5, 20, 3), null));
        EmailService svc = custom(tight, true);
        for (int i = 1; i <= 3; i++) {
            int n = i;
            assertThat(tx().execute(s -> svc.enqueue(request("g:" + n, MessageType.NOTIFICATION, "n" + n + "@example.com"))).outcome())
                    .isEqualTo(EnqueueResult.Outcome.QUEUED);
        }
        assertThat(tx().execute(s -> svc.enqueue(request("g:4", MessageType.NOTIFICATION, "n4@example.com"))).outcome())
                .isEqualTo(EnqueueResult.Outcome.THROTTLED);
        assertThat(tx().execute(s -> svc.enqueue(request("g:v", MessageType.VERIFICATION, "n5@example.com"))).outcome())
                .as("the notification cap must not stop a verification email").isEqualTo(EnqueueResult.Outcome.QUEUED);
    }

    @Test
    void twentyConcurrentRequestsForOneAddressNeverExceedTheLimit() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(20);
        try {
            List<Callable<EnqueueResult>> calls = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                int n = i;
                calls.add(() -> enqueue(request("cc:" + n, MessageType.PASSWORD_RESET, "victim@example.com")));
            }
            AtomicInteger queued = new AtomicInteger();
            AtomicInteger throttled = new AtomicInteger();
            for (Future<EnqueueResult> f : pool.invokeAll(calls)) {
                EnqueueResult.Outcome o = f.get().outcome();
                (o == EnqueueResult.Outcome.QUEUED ? queued : throttled).incrementAndGet();
            }
            assertThat(queued.get()).isEqualTo(5);
            assertThat(throttled.get()).isEqualTo(15);
            assertThat(count("SELECT count(*) FROM job")).isEqualTo(5);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void everyOutcomeTakesTheSameKindOfWorkSoACallerCanAnswerIdentically() {
        // Throttled and queued requests both insert exactly one row and return normally: nothing throws, nothing differs in shape.
        for (int i = 1; i <= 7; i++) {
            EnqueueResult r = enqueue(request("same:" + i, MessageType.PASSWORD_RESET, "x@example.com"));
            assertThat(r.messageId()).isPositive();
        }
        assertThat(count("SELECT count(*) FROM email_message")).isEqualTo(7);
    }

    // ---- SEC-EMAIL-002: the database itself refuses a terminal row that still holds personal data ----

    @Test
    void theDatabaseRefusesToFinishAMessageThatStillHoldsAnAddressOrParameters() {
        EnqueueResult r = enqueue(request("con:1", MessageType.VERIFICATION, "a@example.com"));
        assertThatThrownBy(() -> jdbc.sql("UPDATE email_message SET status = 'SENT', finished_at = now() WHERE id = :id")
                        .param("id", r.messageId()).update())
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE email_message SET status = 'FAILED', recipient = NULL, finished_at = now() WHERE id = :id")
                        .param("id", r.messageId()).update())
                .as("parameters are still there").isInstanceOf(DataIntegrityViolationException.class);
        assertThat(repository.finish(r.messageId(), "SENT", "p-1")).isTrue();
        assertThat(repository.finish(r.messageId(), "SENT", "p-1")).as("finishing twice is a no-op").isFalse();
    }

    // ---- metrics ----

    @Test
    void outcomeCountersAreIncrementedOnlyWhenTheTransactionCommits() {
        double queuedBefore = outcome("queued");
        tx().executeWithoutResult(s -> {
            service.enqueue(request("m:1", MessageType.VERIFICATION, "a@example.com"));
            s.setRollbackOnly();
        });
        assertThat(outcome("queued")).isEqualTo(queuedBefore);
        enqueue(request("m:2", MessageType.VERIFICATION, "a@example.com"));
        enqueue(request("m:2", MessageType.VERIFICATION, "a@example.com"));
        assertThat(outcome("queued")).isEqualTo(queuedBefore + 1);
        assertThat(outcome("duplicate")).isGreaterThanOrEqualTo(1);
    }

    private double outcome(String name) {
        var c = registry.find("buildloft.email.outcome").tag("outcome", name).counter();
        return c == null ? 0 : c.count();
    }
}
