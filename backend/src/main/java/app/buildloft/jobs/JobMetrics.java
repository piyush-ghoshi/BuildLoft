package app.buildloft.jobs;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Micrometer meters for the queue. Tags are job types (code-defined, a small fixed set) and states,
 * never anything user-supplied, so no personal data can reach a metric label.
 */
public class JobMetrics {

    private final MeterRegistry registry;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong running = new AtomicLong();
    private final AtomicLong dead = new AtomicLong();
    private final AtomicLong unhandled = new AtomicLong();
    private final AtomicLong oldestRunnableAgeMillis = new AtomicLong();
    private final Timer claimTimer;

    public JobMetrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("buildloft.jobs.queue.depth", pending, AtomicLong::get).tag("status", "PENDING").register(registry);
        Gauge.builder("buildloft.jobs.queue.depth", running, AtomicLong::get).tag("status", "RUNNING").register(registry);
        Gauge.builder("buildloft.jobs.queue.depth", dead, AtomicLong::get).tag("status", "DEAD").register(registry);
        Gauge.builder("buildloft.jobs.unhandled.depth", unhandled, AtomicLong::get).register(registry);
        Gauge.builder("buildloft.jobs.oldest.runnable.age.seconds", oldestRunnableAgeMillis, v -> v.get() / 1000.0)
                .register(registry);
        this.claimTimer = Timer.builder("buildloft.jobs.claim.duration").register(registry);
    }

    /** Counts an enqueue only if the surrounding transaction commits, so a rollback is not counted. */
    void enqueuedAfterCommit(String type) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    count("enqueued", type);
                }
            });
        } else {
            count("enqueued", type);
        }
    }

    void started(String type) {
        count("started", type);
    }

    void succeeded(String type) {
        count("succeeded", type);
    }

    void retried(String type) {
        count("retried", type);
    }

    void deferred(String type) {
        count("deferred", type);
    }

    void dead(String type) {
        count("dead", type);
    }

    void leaseLost(String type) {
        count("lease.lost", type);
    }

    Timer claimTimer() {
        return claimTimer;
    }

    Timer runTimer(String type) {
        return Timer.builder("buildloft.jobs.run.duration").tag("type", type).register(registry);
    }

    /** Called by the maintenance thread; gauges are refreshed there, not on every scrape. */
    void refresh(long pendingCount, long runningCount, long deadCount, long unhandledCount, double oldestAgeSeconds) {
        pending.set(pendingCount);
        running.set(runningCount);
        dead.set(deadCount);
        unhandled.set(unhandledCount);
        oldestRunnableAgeMillis.set((long) (oldestAgeSeconds * 1000));
    }

    double oldestRunnableAgeSeconds() {
        return oldestRunnableAgeMillis.get() / 1000.0;
    }

    private void count(String name, String type) {
        registry.counter("buildloft.jobs." + name, "type", type).increment();
    }
}
