package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static app.buildloft.jobs.JobsTestSupport.await;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.support.PostgresTestConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole path with a real SMTP server: enqueue, real job worker, real SMTP sender, Mailpit (FR-EMAIL-001,
 * 003, 007, 013, NFR-DEV-001). Mailpit delivers nothing anywhere; it only keeps what it receives, so this is
 * the nearest thing to a real send that needs no provider, no domain and no network.
 */
@SpringBootTest(properties = {
        "buildloft.email.provider=smtp",
        "buildloft.email.from-address=noreply@example.test",
        "buildloft.email.from-name=BuildLoft",
        "buildloft.email.smtp.starttls=false",
        "buildloft.email.hash-secret=integration-test-secret-0123456789abcdef",
        "buildloft.jobs.poll-interval=200ms"
})
@Import(PostgresTestConfig.class)
class MailpitEndToEndTest {

    /** Keep in sync with docker-compose.yml. */
    private static final String MAILPIT_IMAGE = "axllent/mailpit:v1.35.1";

    private static final GenericContainer<?> MAILPIT = new GenericContainer<>(MAILPIT_IMAGE)
            .withExposedPorts(1025, 8025)
            .withEnv("MP_DISABLE_VERSION_CHECK", "true")
            .waitingFor(Wait.forHttp("/readyz").forPort(8025).forStatusCode(200));

    static {
        MAILPIT.start();
    }

    @DynamicPropertySource
    static void smtp(DynamicPropertyRegistry registry) {
        registry.add("buildloft.email.smtp.host", MAILPIT::getHost);
        registry.add("buildloft.email.smtp.port", () -> MAILPIT.getMappedPort(1025));
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired EmailService service;
    @Autowired JdbcClient jdbc;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() throws Exception {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
        send(HttpRequest.newBuilder(api("/api/v1/messages")).DELETE().build());
    }

    private URI api(String path) {
        return URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path);
    }

    private String send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }

    private JsonNode inbox() throws Exception {
        return JSON.readTree(send(HttpRequest.newBuilder(api("/api/v1/messages")).GET().build()));
    }

    private long enqueue(String key, MessageType type, String to) {
        return new TransactionTemplate(transactions).execute(s -> service.enqueue(request(key, type, to))).messageId();
    }

    private String status(long id) {
        return jdbc.sql("SELECT status FROM email_message WHERE id = :id").param("id", id).query(String.class).single();
    }

    private boolean finished(long id) {
        return !status(id).equals("PENDING");
    }

    @Test
    void aQueuedMessageReachesTheSmtpServerWithTheRightEnvelopeAndContent() throws Exception {
        long id = enqueue("e2e:ok", MessageType.VERIFICATION, "student@example.com");
        assertThat(await(Duration.ofSeconds(30), () -> finished(id))).as("message finished").isTrue();

        assertThat(status(id)).isEqualTo("SENT");
        JsonNode box = inbox();
        assertThat(box.get("total").asInt()).isEqualTo(1);
        JsonNode summary = box.get("messages").get(0);
        assertThat(summary.get("From").get("Address").asString()).isEqualTo("noreply@example.test");
        assertThat(summary.get("To").get(0).get("Address").asString()).isEqualTo("student@example.com");
        assertThat(summary.get("Subject").asString()).isEqualTo("BuildLoft system test");

        String messageId = summary.get("ID").asString();
        JsonNode full = JSON.readTree(send(HttpRequest.newBuilder(api("/api/v1/message/" + messageId)).GET().build()));
        assertThat(full.get("Text").asString()).contains("Student");
        assertThat(full.get("HTML").asString()).contains("Student");
        String headers = send(HttpRequest.newBuilder(api("/api/v1/message/" + messageId + "/headers")).GET().build());
        assertThat(headers.toLowerCase(java.util.Locale.ROOT)).contains("x-buildloft-message-id").contains("\"" + id + "\"");

        // The address is gone from our database as soon as the message is sent.
        assertThat(jdbc.sql("SELECT (recipient IS NULL) AND (params IS NULL) FROM email_message WHERE id = :id")
                .param("id", id).query(Boolean.class).single()).isTrue();
    }

    @Test
    void aRecipientOutsideTheAllowListNeverReachesTheSmtpServer() throws Exception {
        long blocked = enqueue("e2e:blocked", MessageType.VERIFICATION, "real.person@gmail.com");
        // A second, allowed message acts as a marker: once it has arrived, the worker has processed the blocked one too.
        long marker = enqueue("e2e:marker", MessageType.VERIFICATION, "marker@example.org");
        assertThat(await(Duration.ofSeconds(30), () -> finished(blocked) && finished(marker))).isTrue();

        assertThat(status(blocked)).isEqualTo("BLOCKED");
        assertThat(status(marker)).isEqualTo("SENT");
        JsonNode box = inbox();
        assertThat(box.get("total").asInt()).as("only the allowed message arrived").isEqualTo(1);
        assertThat(box.get("messages").get(0).get("To").get(0).get("Address").asString()).isEqualTo("marker@example.org");
        assertThat(box.toString()).doesNotContain("gmail.com");
    }

    @Test
    void aRepeatedRequestWithTheSameKeyIsSentOnce() throws Exception {
        long first = enqueue("e2e:dup", MessageType.VERIFICATION, "student@example.com");
        long second = enqueue("e2e:dup", MessageType.VERIFICATION, "student@example.com");
        assertThat(second).isEqualTo(first);
        assertThat(await(Duration.ofSeconds(30), () -> finished(first))).isTrue();
        // Wait for any (wrongly) queued extra to show up before counting.
        Thread.sleep(1500);
        assertThat(inbox().get("total").asInt()).isEqualTo(1);
    }

    @Test
    void aRefusedConnectionIsATemporaryFailureAndTheErrorTextHasNoAddress() {
        // A real connection to a closed local port (the unit tests only classify exceptions built by hand).
        EmailProperties base = new EmailProperties(EmailProperties.Provider.SMTP, "noreply@example.test", "BuildLoft", null,
                new EmailProperties.Smtp("localhost", 1, null, null, false, Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1)),
                java.util.List.of("example.com"), new EmailProperties.Throttle(null, null, null, null), null,
                new EmailProperties.Retention(Duration.ofDays(14), Duration.ofHours(24), 5000),
                new EmailProperties.Breaker(5, Duration.ofMinutes(5)));
        SmtpEmailSender sender = new SmtpEmailSender(base);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> sender.send(new OutgoingEmail(1, "noreply@example.test", "BuildLoft",
                        "student@example.com", "subject", "text", "<p>html</p>")))
                .isInstanceOf(EmailSendException.Temporary.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("student@example.com"));
    }
}
