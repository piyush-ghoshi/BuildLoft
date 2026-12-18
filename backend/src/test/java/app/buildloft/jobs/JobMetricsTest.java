package app.buildloft.jobs;

import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.jobs.JobsTestSupport.ScriptedHandler;
import app.buildloft.support.LogCapture;
import ch.qos.logback.classic.Level;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** OBS-001 and OBS-003: meters, gauges, warnings, and no personal data in meter tags. */
@JobsIntegrationTest
class JobMetricsTest {

    @Autowired JobQueue queue;
    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired JobMetrics metrics;
    @Autowired JobMaintenance maintenance;
    @Autowired JobWorker springWorker;
    @Autowired MeterRegistry registry;
    @Autowired PlatformTransactionManager transactions;

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
    }

    private double counter(String name, String type) {
        var c = registry.find("buildloft.jobs." + name).tag("type", type).counter();
        return c == null ? 0 : c.count();
    }

    private double gauge(String name, String... tags) {
        var g = registry.find(name).tags(tags).gauge();
        assertThat(g).as("gauge " + name).isNotNull();
        return g.value();
    }

    @Test
    void enqueuedIsCountedOnlyWhenTheTransactionCommits() {
        double before = counter("enqueued", "m.enq");
        new TransactionTemplate(transactions).executeWithoutResult(s -> {
            queue.enqueue(NewJob.of("m.enq", "{}"));
            s.setRollbackOnly();
        });
        assertThat(counter("enqueued", "m.enq")).isEqualTo(before);
        new TransactionTemplate(transactions).executeWithoutResult(s -> queue.enqueue(NewJob.of("m.enq", "{}")));
        assertThat(counter("enqueued", "m.enq")).isEqualTo(before + 1);
    }

    @Test
    void startedSucceededRetriedAndDeadAreCounted() throws Exception {
        JobsProperties p = props(2, Duration.ofSeconds(4), Duration.ofSeconds(1));
        ScriptedHandler ok = new ScriptedHandler("m.ok");
        ScriptedHandler bad = new ScriptedHandler("m.bad");
        bad.action.set(c -> {
            throw new RuntimeException("nope");
        });
        JobWorker w = JobsTestSupport.worker(repo, p, metrics, ok, bad);
        new TransactionTemplate(transactions).executeWithoutResult(s -> {
            queue.enqueue(new NewJob("m.ok", null, "{}", null, 3));
            queue.enqueue(new NewJob("m.bad", null, "{}", null, 2));
        });
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(15),
                            () -> jdbc.sql("SELECT count(*) FROM job WHERE status IN ('SUCCEEDED','DEAD')")
                                            .query(Long.class).single() == 2))
                    .isTrue();
        } finally {
            w.stop();
        }
        assertThat(counter("succeeded", "m.ok")).isGreaterThanOrEqualTo(1);
        assertThat(counter("started", "m.bad")).isGreaterThanOrEqualTo(2);
        assertThat(counter("retried", "m.bad")).isGreaterThanOrEqualTo(1);
        assertThat(counter("dead", "m.bad")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void queueDepthUnhandledAndOldestAgeGaugesReflectTheTable() throws Exception {
        new TransactionTemplate(transactions).executeWithoutResult(s -> {
            for (int i = 0; i < 3; i++) {
                queue.enqueue(new NewJob("m.pending", null, "{}", null, 3));
            }
        });
        Thread.sleep(1200);
        maintenance.refreshMetrics();
        assertThat(gauge("buildloft.jobs.queue.depth", "status", "PENDING")).isEqualTo(3);
        assertThat(gauge("buildloft.jobs.unhandled.depth")).isEqualTo(3);
        assertThat(gauge("buildloft.jobs.oldest.runnable.age.seconds")).isGreaterThanOrEqualTo(1.0);
    }

    @Test
    void aWarningIsLoggedWhenTheOldestRunnableJobExceedsTheThreshold() throws Exception {
        JobsProperties base = props(2, Duration.ofSeconds(4), Duration.ofSeconds(1));
        JobsProperties strictAlert = new JobsProperties(true, 2, 0, Duration.ofMillis(100), Duration.ofSeconds(1),
                Duration.ofSeconds(4), Duration.ofSeconds(1), false, base.retry(), base.retention(),
                new JobsProperties.Alert(Duration.ofSeconds(1)));
        JobMaintenance m = new JobMaintenance(repo, springWorker, metrics, strictAlert, List.of());
        new TransactionTemplate(transactions).executeWithoutResult(s -> queue.enqueue(NewJob.of("m.old", "{}")));
        Thread.sleep(1600);
        try (LogCapture logs = LogCapture.of("app.buildloft.jobs")) {
            m.refreshMetrics();
            assertThat(logs.has(Level.WARN, "Oldest runnable job has waited")).isTrue();
        }
    }

    @Test
    void noMeterCarriesAnythingButTypeAndStatusTags() {
        new TransactionTemplate(transactions).executeWithoutResult(s -> queue.enqueue(NewJob.of("m.tags", "{}")));
        Set<String> tagKeys = registry.getMeters().stream()
                .filter(m -> m.getId().getName().startsWith("buildloft."))
                .flatMap(m -> m.getId().getTags().stream())
                .map(t -> t.getKey())
                .collect(Collectors.toSet());
        assertThat(tagKeys).isSubsetOf("type", "status", "outcome");
        for (Meter meter : registry.getMeters()) {
            if (meter.getId().getName().startsWith("buildloft.")) {
                meter.getId().getTags().forEach(t -> assertThat(t.getValue()).doesNotContain("@"));
            }
        }
    }
}