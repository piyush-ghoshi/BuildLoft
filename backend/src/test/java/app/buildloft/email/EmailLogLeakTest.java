package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.jobs.DeadJobListener;
import app.buildloft.jobs.JdbcJobRepository;
import app.buildloft.jobs.JobHandler;
import app.buildloft.jobs.JobMetrics;
import app.buildloft.jobs.JobWorker;
import app.buildloft.jobs.JobsProperties;
import app.buildloft.jobs.JobsTestSupport;
import app.buildloft.support.LogCapture;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An address, a link token or a template parameter must not reach logs, error columns or metric tags, even when
 * a provider or library echoes them in its error text (SEC-EMAIL-002, 004, 005). Captures the root logger.
 */
@EmailIntegrationTest
class EmailLogLeakTest {

    private static final String ADDRESS = "secret.person@example.com";
    private static final String TOKEN = "tK3n_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String LINK = "https://links.example.test/verify?token=" + TOKEN;

    @Autowired EmailService service;
    @Autowired EmailRepository repository;
    @Autowired EmailProperties properties;
    @Autowired BuildloftProperties app;
    @Autowired EmailTemplates templates;
    @Autowired EmailMetrics emailMetrics;
    @Autowired JdbcJobRepository jobRepository;
    @Autowired JobMetrics jobMetrics;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired io.micrometer.core.instrument.MeterRegistry registry;

    private final JobsProperties jobProps = props(1, Duration.ofSeconds(10), Duration.ofSeconds(1));

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
    }

    /** A provider that behaves badly: its error text echoes the address and the link, the way real servers do. */
    private static EmailSender echoing(java.util.function.Supplier<? extends Exception> failure) {
        return email -> {
            Exception e = failure.get();
            if (e instanceof EmailSendException send) {
                throw send;
            }
            if (e instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e);
        };
    }

    private void run(EmailSender sender, long messageId) throws Exception {
        RecipientPolicy policy = new RecipientPolicy(app.environment(), properties.allowedRecipientDomains());
        JobHandler handler = new SendEmailHandler(repository, sender, templates, policy,
                new CircuitBreaker(50, Duration.ofMinutes(5), Clock.systemUTC()), properties, app, emailMetrics);
        JobWorker w = new JobWorker(jobRepository, List.of(handler), jobProps, JobsTestSupport.fastBackoff(jobProps), jobMetrics,
                List.<DeadJobListener>of(new EmailDeadJobListener(repository, emailMetrics)));
        w.start();
        try {
            await(Duration.ofSeconds(20), () -> jdbc.sql("SELECT count(*) FROM job WHERE status IN ('PENDING','RUNNING')")
                    .query(Long.class).single() == 0);
        } finally {
            w.stop();
        }
    }

    private long enqueue(String key) {
        return new TransactionTemplate(transactions)
                .execute(s -> service.enqueue(request(key, MessageType.VERIFICATION, ADDRESS))).messageId();
    }

    private void assertClean(String where, String text) {
        assertThat(text).as(where).doesNotContain(ADDRESS).doesNotContain("secret.person").doesNotContain(TOKEN)
                .doesNotContain("links.example.test");
    }

    private String allStoredText() {
        return jdbc.sql("""
                        SELECT coalesce(string_agg(coalesce(last_error, '') || coalesce(CAST(payload AS text), '') || coalesce(dedupe_key, ''), ' '), '')
                          FROM job""").query(String.class).single()
                + jdbc.sql("""
                        SELECT coalesce(string_agg(coalesce(recipient, '') || coalesce(CAST(params AS text), '') || coalesce(provider_message_id, '')
                                                   || idempotency_key, ' '), '')
                          FROM email_message WHERE status <> 'PENDING'""").query(String.class).single();
    }

    @Test
    void aTemporaryProviderErrorThatEchoesTheAddressAndLinkNeverReachesLogsOrColumns() throws Exception {
        long id = enqueue("leak:temp");
        try (LogCapture logs = LogCapture.of("")) {
            run(echoing(() -> new EmailSendException.Temporary("421 cannot reach " + ADDRESS + " via " + LINK, null)), id);
            assertClean("logs", logs.text());
        }
        assertClean("stored text", allStoredText());
    }

    @Test
    void aPermanentRejectionThatEchoesTheAddressNeverReachesLogsOrColumns() throws Exception {
        long id = enqueue("leak:perm");
        try (LogCapture logs = LogCapture.of("")) {
            run(echoing(() -> new EmailSendException.Permanent("550 <" + ADDRESS + "> unknown, see " + LINK, null)), id);
            assertClean("logs", logs.text());
            assertThat(logs.has(ch.qos.logback.classic.Level.WARN, "rejected permanently")).isTrue();
        }
        assertClean("stored text", allStoredText());
    }

    @Test
    void anUnexpectedExceptionThatEchoesTheAddressNeverReachesLogsOrColumns() throws Exception {
        long id = enqueue("leak:runtime");
        try (LogCapture logs = LogCapture.of("")) {
            run(echoing(() -> new IllegalStateException("socket failed for " + ADDRESS + " " + LINK)), id);
            assertClean("logs", logs.text());
        }
        assertClean("stored text", allStoredText());
    }

    @Test
    void theSuccessPathLogsOnlyTheMessageIdAndOutcome() throws Exception {
        long id = enqueue("leak:ok");
        try (LogCapture logs = LogCapture.of("")) {
            run(new RecordingEmailSender(), id);
            assertClean("logs", logs.text());
            assertThat(logs.has(ch.qos.logback.classic.Level.INFO, "Email finished: messageId=" + id + " outcome=SENT")).isTrue();
        }
    }

    @Test
    void enqueueingNeverLogsTheAddressAndMetricTagsCarryNoAddress() {
        try (LogCapture logs = LogCapture.of("")) {
            enqueue("leak:enqueue");
            assertClean("logs", logs.text());
        }
        StringBuilder tags = new StringBuilder();
        registry.getMeters().forEach(m -> {
            tags.append(m.getId().getName());
            m.getId().getTags().forEach(t -> tags.append(' ').append(t.getKey()).append('=').append(t.getValue()));
            tags.append('\n');
        });
        assertClean("metric names and tags", tags.toString());
    }

    @Test
    void printingTheRequestOrTheStoredMessageHidesPersonalData() {
        EmailRequest req = request("leak:print", MessageType.VERIFICATION, ADDRESS);
        assertClean("EmailRequest.toString", req.toString());
        long id = enqueue("leak:print2");
        assertClean("Stored.toString", repository.find(id).orElseThrow().toString());
    }

    @Test
    void anIdempotencyKeyThatContainsAnAddressIsRefused() {
        assertThatThrownBy(() -> enqueue("verify:" + ADDRESS))
                .isInstanceOf(IllegalArgumentException.class)
                .satisfies(e -> assertClean("exception text", e.getMessage()));
    }
}
