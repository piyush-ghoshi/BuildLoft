package app.buildloft.jobs;

import static app.buildloft.jobs.JobsTestSupport.await;
import static app.buildloft.jobs.JobsTestSupport.props;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.Status;
import org.springframework.jdbc.core.simple.JdbcClient;

/** OBS-003: DOWN only when the poller thread has died; a backlog is never a health failure. */
@JobsIntegrationTest
class JobsHealthIndicatorTest {

    @Autowired JdbcJobRepository repo;
    @Autowired JdbcClient jdbc;
    @Autowired JobMetrics metrics;

    private final JobsProperties props = props(1, Duration.ofSeconds(4), Duration.ofSeconds(1));

    @Test
    void upBeforeStartAndWhileRunning() {
        JobWorker w = JobsTestSupport.worker(repo, props, metrics);
        JobsHealthIndicator health = new JobsHealthIndicator(w);
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
        w.start();
        try {
            assertThat(health.health().getStatus()).isEqualTo(Status.UP);
        } finally {
            w.stop();
        }
        assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    }

    @Test
    void aBacklogOfJobsDoesNotMakeTheApplicationUnhealthy() {
        jdbc.sql("TRUNCATE job RESTART IDENTITY").update();
        jdbc.sql("INSERT INTO job (type, max_attempts, run_at) SELECT 'h.nohandler', 3, now() - interval '1 hour' FROM generate_series(1, 50)").update();
        JobWorker w = JobsTestSupport.worker(repo, props, metrics);
        w.start();
        try {
            assertThat(new JobsHealthIndicator(w).health().getStatus()).isEqualTo(Status.UP);
        } finally {
            w.stop();
        }
    }

    @Test
    void downWhenThePollerThreadHasDied() throws Exception {
        // An Error (not an Exception) escapes the poll loop's handler and ends the poller thread.
        JdbcJobRepository exploding = new JdbcJobRepository(null, props, metrics) {
            @Override
            public List<ClaimedJob> claim(java.util.Collection<String> types, int limit) {
                throw new AssertionError("simulated fatal error in the poller");
            }

            @Override
            public List<ClaimedJob> reapExhausted() {
                return List.of();
            }
        };
        JobsTestSupport.ScriptedHandler handler = new JobsTestSupport.ScriptedHandler("h.any");
        JobWorker w = new JobWorker(exploding, List.of(handler), props, JobsTestSupport.fastBackoff(props), metrics, List.of());
        JobsHealthIndicator health = new JobsHealthIndicator(w);
        w.start();
        try {
            assertThat(await(Duration.ofSeconds(5), () -> health.health().getStatus().equals(Status.DOWN))).isTrue();
            assertThat(w.isPollerAlive()).isFalse();
        } finally {
            w.stop();
        }
    }
}