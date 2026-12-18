package app.buildloft.jobs;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * DOWN only when the worker was started and its poller thread has died, because then no job will ever run
 * again. A backlog or a failing provider is a metric and a warning, not a health failure: marking the whole
 * application unhealthy because email is slow would take the site out of rotation for no benefit.
 */
public class JobsHealthIndicator implements HealthIndicator {

    private final JobWorker worker;

    public JobsHealthIndicator(JobWorker worker) {
        this.worker = worker;
    }

    @Override
    public Health health() {
        if (worker.isRunning() && !worker.isPollerAlive()) {
            return Health.down().withDetail("reason", "job poller thread stopped").build();
        }
        return Health.up().build();
    }
}