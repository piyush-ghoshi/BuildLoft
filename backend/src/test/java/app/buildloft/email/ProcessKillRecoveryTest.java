package app.buildloft.email;

import static app.buildloft.email.EmailTestSupport.request;
import static app.buildloft.jobs.JobsTestSupport.await;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.support.PostgresTestConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Real process kill (NFR-REL-002, FR-JOB-005). A child copy of the application takes a send job, the provider
 * stand-in accepts the message, and the operating system process is then killed with no chance to clean up.
 * A second child starts and must finish everything on its own after the lease expires.
 *
 * <p>Isolation: both children use this test's own throwaway PostgreSQL container and a temporary directory.
 * Only the two process handles this test created are ever killed. No other process and no real data is involved.
 */
@SpringBootTest(properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.email.provider=recording",
        "buildloft.email.from-address=noreply@example.test",
        "buildloft.email.hash-secret=integration-test-secret-0123456789abcdef"
})
@Import(PostgresTestConfig.class)
class ProcessKillRecoveryTest {

    @Autowired EmailService service;
    @Autowired JdbcClient jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager transactions;

    private Process start(String mode, Path acceptedFile, Path log) throws Exception {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        String java = Path.of(System.getProperty("java.home"), "bin", File.separatorChar == '\\' ? "java.exe" : "java").toString();
        List<String> cmd = new ArrayList<>(List.of(java, "-Xmx256m", "-XX:+UseSerialGC",
                "-Dkilltest.mode=" + mode, "-Dkilltest.acceptedFile=" + acceptedFile,
                "-cp", System.getProperty("java.class.path"), "app.buildloft.email.KillTestChild",
                "--spring.profiles.active=killtest",
                "--spring.main.web-application-type=none", "--spring.main.banner-mode=off",
                "--spring.datasource.url=" + hikari.getJdbcUrl(),
                "--spring.datasource.username=" + hikari.getUsername(),
                "--spring.datasource.password=" + hikari.getPassword(),
                "--buildloft.environment=LOCAL", "--buildloft.public-base-url=http://localhost:5173",
                "--buildloft.features.ai-analyzer=false", "--buildloft.features.email-notifications=true",
                "--buildloft.email.provider=recording", "--buildloft.email.from-address=noreply@example.test",
                "--buildloft.email.hash-secret=integration-test-secret-0123456789abcdef",
                "--buildloft.jobs.enabled=true", "--buildloft.jobs.worker-threads=1", "--buildloft.jobs.lease=6s",
                "--buildloft.jobs.poll-interval=100ms", "--buildloft.jobs.reap-interval=1s", "--buildloft.jobs.shutdown-grace=0s",
                "--buildloft.jobs.retry.base-delay=1s", "--buildloft.jobs.retry.max-delay=2s", "--buildloft.jobs.retry.min-delay=10ms",
                "--buildloft.jobs.retry.max-attempts=5"));
        return new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    }

    private List<Long> accepted(Path file) throws Exception {
        if (!Files.exists(file)) {
            return List.of();
        }
        return Files.readAllLines(file).stream().filter(s -> !s.isBlank()).map(Long::parseLong).toList();
    }

    private List<Long> acceptedQuietly(Path file) {
        try {
            return accepted(file);
        } catch (Exception e) {
            return List.of(); // the file may be mid-write; the next poll reads it again
        }
    }

    @Test
    void aKilledProcessLeavesAJobThatTheNextProcessFinishesAfterTheLeaseExpires() throws Exception {
        jdbc.sql("TRUNCATE email_message, job RESTART IDENTITY").update();
        Path dir = Files.createTempDirectory("killtest");
        Path acceptedFile = dir.resolve("accepted.txt");
        List<Long> ids = new ArrayList<>();
        for (String name : List.of("alpha", "beta", "gamma")) {
            ids.add(new TransactionTemplate(transactions)
                    .execute(s -> service.enqueue(request("kill:" + name, MessageType.VERIFICATION, name + "@example.com"))).messageId());
        }

        Process first = null;
        Process second = null;
        try {
            // 1. The first process takes one job; the provider stand-in accepts it; the process is killed in the middle of that send.
            first = start("hang", acceptedFile, dir.resolve("child1.log"));
            Process p1 = first;
            assertThat(await(Duration.ofSeconds(120), () -> !acceptedQuietly(acceptedFile).isEmpty() || !p1.isAlive()))
                    .as("the first process should accept a message (see " + dir.resolve("child1.log") + ")").isTrue();
            assertThat(first.isAlive()).as("the first process must still be running when it is killed").isTrue();
            long inFlight = accepted(acceptedFile).get(0);
            first.destroyForcibly();
            assertThat(first.waitFor(30, TimeUnit.SECONDS)).as("the killed process is gone").isTrue();

            // State left behind by the kill: the job is still RUNNING under a lease nobody renews, and the message still holds its address.
            Map<String, Object> job = jdbc.sql("SELECT status, attempts FROM job WHERE payload->>'messageId' = :id")
                    .param("id", Long.toString(inFlight)).query().singleRow();
            assertThat(job.get("status")).isEqualTo("RUNNING");
            assertThat(job.get("attempts")).isEqualTo(1);
            assertThat(jdbc.sql("SELECT status FROM email_message WHERE id = :id").param("id", inFlight).query(String.class).single())
                    .isEqualTo("PENDING");

            // 2. A fresh process starts with no memory of the first. It must finish all three without any manual action.
            second = start("ok", acceptedFile, dir.resolve("child2.log"));
            Process p2 = second;
            boolean done = await(Duration.ofSeconds(150), () -> !p2.isAlive()
                    || jdbc.sql("SELECT count(*) FROM email_message WHERE status = 'SENT'").query(Long.class).single() == 3
                    && jdbc.sql("SELECT count(*) FROM job WHERE status = 'SUCCEEDED'").query(Long.class).single() == 3);
            assertThat(second.isAlive()).as("the second process should still be running (see " + dir.resolve("child2.log") + ")").isTrue();
            assertThat(done).isTrue();

            // Everything sent, nothing dead, the address and parameters gone.
            assertThat(jdbc.sql("SELECT count(*) FROM email_message WHERE status = 'SENT' AND recipient IS NULL AND params IS NULL")
                    .query(Long.class).single()).isEqualTo(3);
            assertThat(jdbc.sql("SELECT count(*) FROM job WHERE status = 'DEAD'").query(Long.class).single()).isZero();
            assertThat(jdbc.sql("SELECT attempts FROM job WHERE dedupe_key = :k").param("k", "kill:" + keyOf(inFlight))
                    .query(Integer.class).single()).as("the interrupted job needed a second attempt").isEqualTo(2);

            // The documented duplicate window, observed for real: the killed send had already been accepted, so it was accepted again.
            List<Long> all = accepted(acceptedFile);
            assertThat(all.stream().filter(id -> id == inFlight).count()).as("accepted twice: before the kill and after the restart").isEqualTo(2);
            for (long id : ids) {
                if (id != inFlight) {
                    assertThat(all.stream().filter(x -> x == id).count()).as("message " + id + " accepted once").isEqualTo(1);
                }
            }
        } finally {
            for (Process p : new Process[] {first, second}) {
                if (p != null && p.isAlive()) {
                    p.destroyForcibly();
                }
            }
        }
    }

    private String keyOf(long messageId) {
        return jdbc.sql("SELECT substring(idempotency_key from 6) FROM email_message WHERE id = :id").param("id", messageId)
                .query(String.class).single();
    }
}
