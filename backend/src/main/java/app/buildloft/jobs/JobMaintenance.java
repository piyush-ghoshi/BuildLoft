package app.buildloft.jobs;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Housekeeping thread: removes expired rows in bounded batches and refreshes the queue gauges. It never
 * deletes more than {@link #MAX_BATCHES_PER_RUN} batches per task per run, so cleanup cannot monopolize the
 * database after a long outage.
 */
public class JobMaintenance implements SmartLifecycle {

    static final int MAX_BATCHES_PER_RUN = 20;
    private static final long METRICS_REFRESH_SECONDS = 10;

    private static final Logger log = LoggerFactory.getLogger(JobMaintenance.class);

    private final JdbcJobRepository repository;
    private final JobWorker worker;
    private final JobMetrics metrics;
    private final JobsProperties properties;
    private final List<RetentionTask> tasks;
    private volatile ScheduledExecutorService scheduler;

    public JobMaintenance(
            JdbcJobRepository repository,
            JobWorker worker,
            JobMetrics metrics,
            JobsProperties properties,
            List<RetentionTask> tasks) {
        this.repository = repository;
        this.worker = worker;
        this.metrics = metrics;
        this.properties = properties;
        this.tasks = List.copyOf(tasks);
    }

    @Override
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        ScheduledExecutorService s = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "job-maintenance");
            t.setDaemon(true);
            return t;
        });
        s.scheduleWithFixedDelay(this::refreshMetricsSafely, 1, METRICS_REFRESH_SECONDS, TimeUnit.SECONDS);
        s.scheduleWithFixedDelay(
                this::purgeSafely, 30, properties.retention().cleanupInterval().toSeconds(), TimeUnit.SECONDS);
        scheduler = s;
    }

    @Override
    public synchronized void stop() {
        ScheduledExecutorService s = scheduler;
        if (s != null) {
            s.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public boolean isRunning() {
        return scheduler != null;
    }

    @Override
    public boolean isAutoStartup() {
        return properties.enabled();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 1000;
    }

    /** Runs every retention task once, in bounded batches. Returns total rows affected. Public for tests. */
    public int purgeNow() {
        int total = 0;
        for (RetentionTask task : tasks) {
            for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
                int n = task.purgeBatch();
                total += n;
                if (n < task.batchSize()) {
                    break;
                }
            }
        }
        return total;
    }

    /** Reads queue state, updates the gauges, and warns when the queue is stuck. Public for tests. */
    public void refreshMetrics() {
        Map<String, Long> depth = repository.countByRunnableStatus();
        double oldest = repository.oldestRunnableAgeSeconds();
        metrics.refresh(
                depth.getOrDefault("PENDING", 0L),
                depth.getOrDefault("RUNNING", 0L),
                repository.countDead(),
                repository.countUnhandled(worker.handledTypes()),
                oldest);
        if (oldest > properties.alert().oldestRunnableAge().toSeconds()) {
            log.warn("Oldest runnable job has waited {} s (threshold {} s)",
                    (long) oldest, properties.alert().oldestRunnableAge().toSeconds());
        }
    }

    private void purgeSafely() {
        try {
            int n = purgeNow();
            if (n > 0) {
                log.info("Retention removed {} rows", n);
            }
        } catch (Exception e) {
            log.warn("Retention run failed: {}", ErrorSanitizer.summarize(e));
        }
    }

    private void refreshMetricsSafely() {
        try {
            refreshMetrics();
        } catch (Exception e) {
            log.warn("Metrics refresh failed: {}", ErrorSanitizer.summarize(e));
        }
    }
}
