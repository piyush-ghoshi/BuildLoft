package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.config.BuildloftProperties.Environment;
import app.buildloft.jobs.DeadJobListener;
import app.buildloft.jobs.JdbcJobRepository;
import app.buildloft.jobs.JobContext;
import app.buildloft.jobs.JobHandler;
import app.buildloft.jobs.JobMetrics;
import app.buildloft.jobs.JobQueue;
import app.buildloft.jobs.JobWorker;
import app.buildloft.jobs.JobsProperties;
import app.buildloft.jobs.JobsTestSupport;
import app.buildloft.jobs.NewJob;
import app.buildloft.jobs.PermanentJobException;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The send path: FR-EMAIL-003, 005, 006, 009, 010, 012, SEC-EMAIL-002 and 005, and Properties 3, 4, 7 and 8.
 * Every test runs the real job worker against a real PostgreSQL; only the provider is replaced.
 */
@EmailIntegrationTest
class SendEmailHandlerTest {

    @Autowired EmailService service;
    @Autowired EmailRepository repository;
    @Autowired EmailProperties properties;
    @Autowired BuildloftProperties app;
    @Autowired EmailTemplates templates;
    @Autowired EmailMetrics emailMetrics;
    @Autowired JdbcJobRepository jobRepository;
    @Autowired JobQueue jobQueue;
    @Autowired JobMetrics jobMetrics;
    @Autowired JdbcClient jdbc;
    @Autowired MeterRegistry registry;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;

    private final JobsProperties jobProps = props(1, Duration.ofSeconds(10), Duration.ofSeconds(1));

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
    }

    // ----- helpers -----

    private BuildloftProperties appWith(Environment env, boolean notifications) {
        return new BuildloftProperties(env, app.publicBaseUrl(), new BuildloftProperties.Features(false, notifications));
    }

    private SendEmailHandler handler(EmailSender sender, CircuitBreaker breaker, BuildloftProperties appProps) {
        RecipientPolicy policy = new RecipientPolicy(appProps.environment(), properties.allowedRecipientDomains());
        return new SendEmailHandler(repository, sender, templates, policy, breaker, properties, appProps, emailMetrics);
    }

    private CircuitBreaker closedBreaker() {
        return new CircuitBreaker(5, Duration.ofMinutes(5), Clock.systemUTC());
    }

    private EnqueueResult enqueue(String key, MessageType type, String to) {
        return new TransactionTemplate(transactions).execute(s -> service.enqueue(request(key, type, to)));
    }

    private JobWorker worker(JobHandler handler) {
        return new JobWorker(jobRepository, List.of(handler), jobProps, JobsTestSupport.fastBackoff(jobProps), jobMetrics,
                List.<DeadJobListener>of(new EmailDeadJobListener(repository, emailMetrics)));
    }

    private String message(long id) {
        return jdbc.sql("SELECT status || ':' || (recipient IS NULL) || ':' || (params IS NULL) FROM email_message WHERE id = :id")
                .param("id", id).query(String.class).single();
    }

    private String jobOf(long messageId) {
        // A finished job clears its payload, so the job is found through its dedupe key, which is the message's idempotency key.
        return jdbc.sql("""
                        SELECT j.status || ':' || j.attempts
                          FROM job j JOIN email_message m ON m.idempotency_key = j.dedupe_key
                         WHERE j.type = 'email.send' AND m.id = :id""")
                .param("id", messageId).query(String.class).single();
    }

    private boolean finished(long id) {
        return !jdbc.sql("SELECT status FROM email_message WHERE id = :id").param("id", id).query(String.class).single().equals("PENDING");
    }

    private void runUntilFinished(JobHandler handler, long... ids) throws Exception {
        JobWorker w = worker(handler);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(20), () -> {
                for (long id : ids) {
                    if (!finished(id)) {
                        return false;
                    }
                }
                return true;
            })).isTrue();
            // Let the worker record the job result too.
            await(Duration.ofSeconds(5), () -> jdbc.sql("SELECT count(*) FROM job WHERE status IN ('PENDING','RUNNING')").query(Long.class).single() == 0);
        } finally {
            w.stop();
        }
    }

    // ----- success, suppression, blocking -----

    @Test
    void aMessageIsSentTheAddressAndParametersAreRemovedAndTheJobSucceeds() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        EnqueueResult r = enqueue("send:1", MessageType.VERIFICATION, "student@example.com");
        runUntilFinished(handler(sender, closedBreaker(), appWith(Environment.LOCAL, true)), r.messageId());

        assertThat(sender.sent()).hasSize(1);
        OutgoingEmail out = sender.sent().get(0);
        assertThat(out.to()).isEqualTo("student@example.com");
        assertThat(out.fromAddress()).isEqualTo("noreply@example.test");
        assertThat(out.subject()).isEqualTo("BuildLoft system test");
        assertThat(out.text()).contains("Student");
        assertThat(message(r.messageId())).isEqualTo("SENT:true:true");
        assertThat(jdbc.sql("SELECT provider_message_id FROM email_message WHERE id = :id").param("id", r.messageId()).query(String.class).single())
                .isEqualTo("rec-" + r.messageId());
        assertThat(jobOf(r.messageId())).isEqualTo("SUCCEEDED:1");
    }

    @Test
    void theNoneProviderSendsNothingAndFinishesTheMessageAsSuppressed() throws Exception {
        EnqueueResult r = enqueue("none:1", MessageType.VERIFICATION, "student@example.com");
        runUntilFinished(handler(new NoEmailSender(), closedBreaker(), appWith(Environment.LOCAL, true)), r.messageId());
        assertThat(message(r.messageId())).isEqualTo("SUPPRESSED:true:true");
        assertThat(jobOf(r.messageId())).isEqualTo("SUCCEEDED:1");
    }

    @Test
    void aRecipientOutsideTheAllowListIsBlockedAndNeverReachesTheSenderOutsideProduction() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        for (Environment env : new Environment[] {Environment.LOCAL, Environment.STAGING}) {
            jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
            sender.reset();
            EnqueueResult blocked = enqueue("blk:a" + env, MessageType.VERIFICATION, "real.person@gmail.com");
            runUntilFinished(handler(sender, closedBreaker(), appWith(env, true)), blocked.messageId());
            assertThat(message(blocked.messageId())).as(env.name()).isEqualTo("BLOCKED:true:true");
            assertThat(sender.calls()).as("nothing reached the provider in " + env).isZero();
        }
    }

    @Test
    void productionSendsToAnyValidAddress() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        EnqueueResult r = enqueue("prod:1", MessageType.VERIFICATION, "someone@gmail.com");
        runUntilFinished(handler(sender, closedBreaker(), appWith(Environment.PRODUCTION, true)), r.messageId());
        assertThat(message(r.messageId())).isEqualTo("SENT:true:true");
        assertThat(sender.sent()).hasSize(1);
    }

    @Test
    void aNotificationQueuedWhileTheFlagWasOnIsNotSentAfterTheFlagIsSwitchedOff() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        EnqueueResult r = enqueue("flag:1", MessageType.NOTIFICATION, "student@example.com");
        runUntilFinished(handler(sender, closedBreaker(), appWith(Environment.LOCAL, false)), r.messageId());
        assertThat(message(r.messageId())).isEqualTo("SUPPRESSED:true:true");
        assertThat(sender.calls()).isZero();
    }

    // ----- failures -----

    @Test
    void aPermanentRejectionFailsTheMessageOnceWithoutRetry() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        sender.failPermanently(true);
        EnqueueResult r = enqueue("perm:1", MessageType.VERIFICATION, "student@example.com");
        runUntilFinished(handler(sender, closedBreaker(), appWith(Environment.LOCAL, true)), r.messageId());
        assertThat(message(r.messageId())).isEqualTo("FAILED:true:true");
        assertThat(sender.calls()).isEqualTo(1);
        assertThat(jobOf(r.messageId())).as("the job itself did its work").isEqualTo("SUCCEEDED:1");
    }

    @Test
    void temporaryFailuresAreRetriedWithBackoffUntilTheMessageIsSent() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        sender.failNextWithTemporary(2);
        EnqueueResult r = enqueue("tmp:1", MessageType.VERIFICATION, "student@example.com");
        runUntilFinished(handler(sender, closedBreaker(), appWith(Environment.LOCAL, true)), r.messageId());
        assertThat(message(r.messageId())).isEqualTo("SENT:true:true");
        assertThat(sender.calls()).isEqualTo(3);
        assertThat(jobOf(r.messageId())).isEqualTo("SUCCEEDED:3");
    }

    @Test
    void whenRetriesRunOutTheJobIsDeadAndTheMessageIsFailedAndScrubbed() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        sender.failNextWithTemporary(100);
        long id = new TransactionTemplate(transactions).execute(s -> {
            var inserted = repository.insertPending("dead:1", MessageType.VERIFICATION, SystemTestTemplate.ID,
                    "student@example.com", Map.of("name", "Student"), new byte[32], null);
            jobQueue.enqueue(new NewJob(EmailService.JOB_TYPE, "dead:1", "{\"messageId\":" + inserted.get() + "}", null, 2));
            return inserted.get();
        });
        runUntilFinished(handler(sender, closedBreaker(), appWith(Environment.LOCAL, true)), id);
        assertThat(message(id)).isEqualTo("FAILED:true:true");
        assertThat(jobOf(id)).isEqualTo("DEAD:2");
        assertThat(sender.calls()).isEqualTo(2);
    }

    @Test
    void aMissingMessageOrABadPayloadKillsTheJobAtOnce() throws Exception {
        SendEmailHandler handler = handler(new RecordingEmailSender(), closedBreaker(), appWith(Environment.LOCAL, true));
        for (String payload : new String[] {"{\"messageId\":999999}", "{}", "not json"}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> handler.handle(new JobContext(1, "email.send", 1, 3, payload)))
                    .isInstanceOf(PermanentJobException.class);
        }
    }

    @Test
    void runningTheSameJobTwiceSendsOnce() throws Exception {
        RecordingEmailSender sender = new RecordingEmailSender();
        SendEmailHandler handler = handler(sender, closedBreaker(), appWith(Environment.LOCAL, true));
        EnqueueResult r = enqueue("idem:1", MessageType.VERIFICATION, "student@example.com");
        JobContext ctx = new JobContext(1, "email.send", 1, 3, "{\"messageId\":" + r.messageId() + "}");
        handler.handle(ctx);
        handler.handle(ctx);
        assertThat(sender.calls()).isEqualTo(1);
        assertThat(message(r.messageId())).isEqualTo("SENT:true:true");
    }

    // ----- the documented duplicate window (FR-EMAIL-005) -----

    @Test
    void documentedDuplicateAFailureAfterTheProviderAcceptedTheMessageSendsItAgainOnRetry() throws Exception {
        List<String> delivered = new CopyOnWriteArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        EmailSender crashesAfterAcceptance = email -> {
            delivered.add("delivered #" + email.messageId());
            if (calls.incrementAndGet() == 1) {
                // The provider accepted the message, then the process died before SENT could be recorded.
                throw new IllegalStateException("simulated crash after the provider accepted the message");
            }
            return new SendResult("p-" + calls.get());
        };
        EnqueueResult r = enqueue("window:1", MessageType.VERIFICATION, "student@example.com");
        runUntilFinished(handler(crashesAfterAcceptance, closedBreaker(), appWith(Environment.LOCAL, true)), r.messageId());
        assertThat(message(r.messageId())).isEqualTo("SENT:true:true");
        assertThat(delivered).as("this is the at-least-once duplicate that verification and reset emails must tolerate")
                .hasSize(2);
    }

    // ----- FR-EMAIL-012: no transaction, no connection while talking to the provider -----

    @Test
    void theProviderIsCalledWithNoTransactionAndNoDatabaseConnectionHeld() throws Exception {
        AtomicReference<Boolean> transaction = new AtomicReference<>();
        AtomicInteger activeConnections = new AtomicInteger(-1);
        HikariDataSource hikari = (HikariDataSource) dataSource;
        EmailSender probe = email -> {
            transaction.set(TransactionSynchronizationManager.isActualTransactionActive());
            activeConnections.set(hikari.getHikariPoolMXBean().getActiveConnections());
            return new SendResult("p");
        };
        EnqueueResult r = enqueue("conn:1", MessageType.VERIFICATION, "student@example.com");
        runUntilFinished(handler(probe, closedBreaker(), appWith(Environment.LOCAL, true)), r.messageId());
        assertThat(transaction.get()).isFalse();
        assertThat(activeConnections.get()).as("connections checked out while the provider was being called").isZero();
    }

    // ----- FR-EMAIL-010: the circuit breaker -----

    @Test
    void afterRepeatedTemporaryFailuresSendingPausesWithoutUsingAttemptsThenResumes() throws Exception {
        List<Long> callTimes = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger calls = new AtomicInteger();
        EmailSender flaky = email -> {
            callTimes.add(System.nanoTime());
            if (calls.incrementAndGet() <= 2) {
                throw new EmailSendException.Temporary("421 try later", null);
            }
            return new SendResult("p-" + calls.get());
        };
        CircuitBreaker breaker = new CircuitBreaker(2, Duration.ofMillis(1500), Clock.systemUTC());
        long a = enqueue("brk:1", MessageType.VERIFICATION, "a@example.com").messageId();
        long b = enqueue("brk:2", MessageType.VERIFICATION, "b@example.com").messageId();
        long c = enqueue("brk:3", MessageType.VERIFICATION, "c@example.com").messageId();
        runUntilFinished(handler(flaky, breaker, appWith(Environment.LOCAL, true)), a, b, c);

        for (long id : new long[] {a, b, c}) {
            assertThat(message(id)).isEqualTo("SENT:true:true");
        }
        assertThat(calls.get()).isEqualTo(5);
        long pauseMillis = (callTimes.get(2) - callTimes.get(1)) / 1_000_000;
        assertThat(pauseMillis).as("no provider call while the breaker was open").isGreaterThanOrEqualTo(1300);
        assertThat(breaker.isOpen()).isFalse();
        int maxAttempts = jdbc.sql("SELECT max(attempts) FROM job").query(Integer.class).single();
        assertThat(maxAttempts).as("deferred jobs gave their attempts back").isLessThanOrEqualTo(2);
        var deferred = registry.find("buildloft.jobs.deferred").tag("type", "email.send").counter();
        assertThat(deferred).isNotNull();
        assertThat(deferred.count()).isGreaterThanOrEqualTo(1);
    }
}
