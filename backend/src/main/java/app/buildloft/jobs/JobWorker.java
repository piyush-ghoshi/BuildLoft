package app.buildloft.jobs;

import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Claims jobs and runs them on a bounded pool.
 *
 * <p>One poller thread asks the database for as many jobs as there are free worker slots, hands each to the
 * pool, and sleeps until the poll interval passes or a worker finishes (so a busy queue drains without
 * waiting). Handlers run with no transaction and no connection held. A watchdog interrupts a handler shortly
 * before its lease ends, so a hung handler cannot run beside its own re-claim.
 *
 * <p>Processing is at least once: a crash after the work but before the result is recorded runs the job
 * again. Handlers must be idempotent.
 */
public class JobWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(JobWorker.class);

    private final JdbcJobRepository repository;
    private final Map<String, JobHandler> handlers;
    private final JobsProperties properties;
    private final BackoffPolicy backoff;
    private final JobMetrics metrics;
    private final List<DeadJobListener> deadListeners;

    private final AtomicInteger running = new AtomicInteger();
    private final Semaphore wake = new Semaphore(0);
    private final ConcurrentMap<Long, InFlight> inFlight = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor;
    private final ScheduledExecutorService watchdog;

    private volatile boolean started;
    private volatile boolean accepting;
    private volatile boolean stopping;
    private volatile Thread poller;
    private long lastReapNanos;

    private record InFlight(ClaimedJob job, Thread thread) {}

    public JobWorker(
            JdbcJobRepository repository,
            List<JobHandler> handlerList,
            JobsProperties properties,
            BackoffPolicy backoff,
            JobMetrics metrics,
            List<DeadJobListener> deadListeners) {
        this.repository = repository;
        this.handlers = indexByType(handlerList);
        this.properties = properties;
        this.backoff = backoff;
        this.metrics = metrics;
        this.deadListeners = List.copyOf(deadListeners);
        int n = properties.workerThreads();
        this.executor = new ThreadPoolExecutor(
                n, n, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(n), namedThreads("job-worker-"));
        this.watchdog = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(namedThreads("job-watchdog-"));
    }

    // ----- lifecycle -----

    @Override
    public synchronized void start() {
        if (started) {
            return;
        }
        if (properties.strictHandlers()) {
            long unhandled = repository.countUnhandled(handlers.keySet());
            if (unhandled > 0) {
                throw new IllegalStateException(
                        unhandled + " runnable job(s) have no registered handler and buildloft.jobs.strict-handlers is true");
            }
        }
        accepting = true;
        started = true;
        Thread t = new Thread(this::pollLoop, "job-poller");
        t.setDaemon(false);
        poller = t;
        t.start();
        log.info("Job worker started: threads={} types={}", properties.workerThreads(), handlers.keySet());
    }

    @Override
    public synchronized void stop() {
        if (!started) {
            return;
        }
        started = false;
        accepting = false;
        wake.release();
        Thread t = poller;
        if (t != null) {
            try {
                t.join(Duration.ofSeconds(5).toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(properties.shutdownGrace().toMillis(), TimeUnit.MILLISECONDS)) {
                // Grace period over: interrupt what is left. run() sees `stopping` and returns the lease
                // without using an attempt instead of recording a failure.
                stopping = true;
                executor.shutdownNow();
                executor.awaitTermination(5, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            stopping = true;
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        for (InFlight f : inFlight.values()) {
            safely(() -> repository.release(f.job().id(), f.job().leaseToken()), "release lease at shutdown");
        }
        inFlight.clear();
        watchdog.shutdownNow();
        log.info("Job worker stopped");
    }

    @Override
    public boolean isRunning() {
        return started;
    }

    @Override
    public boolean isAutoStartup() {
        return properties.enabled();
    }

    @Override
    public int getPhase() {
        // Start late (after the application is ready to serve) and stop early (before the database pool closes).
        return Integer.MAX_VALUE - 1000;
    }

    /** False when the poller thread has died; used by the health indicator. */
    public boolean isPollerAlive() {
        Thread t = poller;
        return t != null && t.isAlive();
    }

    public int runningJobs() {
        return running.get();
    }

    public java.util.Set<String> handledTypes() {
        return handlers.keySet();
    }

    // ----- polling -----

    private void pollLoop() {
        while (accepting) {
            int claimed = 0;
            try {
                reapIfDue();
                claimed = pollOnce();
            } catch (Exception e) {
                log.warn("Job poll failed, will retry: {}", ErrorSanitizer.summarize(e));
            }
            if (claimed > 0 && running.get() < properties.workerThreads()) {
                continue; // there was work and there is room: ask again immediately
            }
            try {
                wake.tryAcquire(properties.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
                wake.drainPermits();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Claims and submits up to the number of free slots. Returns how many jobs were claimed. */
    int pollOnce() {
        int free = properties.workerThreads() - running.get();
        int limit = Math.min(free, properties.effectiveClaimBatchSize());
        if (limit <= 0) {
            return 0;
        }
        List<ClaimedJob> claimed = metrics.claimTimer().record(() -> repository.claim(handlers.keySet(), limit));
        if (claimed == null) {
            return 0;
        }
        for (ClaimedJob job : claimed) {
            running.incrementAndGet();
            try {
                executor.execute(() -> run(job));
            } catch (RejectedExecutionException e) {
                running.decrementAndGet();
                safely(() -> repository.release(job.id(), job.leaseToken()), "release rejected job");
            }
        }
        return claimed.size();
    }

    private void reapIfDue() {
        long now = System.nanoTime();
        if (lastReapNanos != 0 && now - lastReapNanos < properties.reapInterval().toNanos()) {
            return;
        }
        lastReapNanos = now;
        reapNow();
    }

    /** Parks jobs whose lease expired after their last attempt. Public for tests. */
    public int reapNow() {
        List<ClaimedJob> parked = repository.reapExhausted();
        for (ClaimedJob job : parked) {
            metrics.dead(job.type());
            log.error("Job dead: jobId={} type={} attempt={} outcome=DEAD reason=lease-expired-after-last-attempt",
                    job.id(), job.type(), job.attempt());
            notifyDead(job);
        }
        return parked.size();
    }

    // ----- running one job -----

    private void run(ClaimedJob job) {
        InFlight self = new InFlight(job, Thread.currentThread());
        inFlight.put(job.id(), self);
        long leaseMillis = properties.lease().toMillis();
        long interruptAfter = Math.max(1, leaseMillis - Math.min(10_000, leaseMillis / 10));
        ScheduledFuture<?> guard =
                watchdog.schedule(() -> self.thread().interrupt(), interruptAfter, TimeUnit.MILLISECONDS);
        Timer.Sample sample = Timer.start();
        metrics.started(job.type());
        try {
            JobHandler handler = handlers.get(job.type());
            handler.handle(new JobContext(job.id(), job.type(), job.attempt(), job.maxAttempts(), job.payloadJson()));
            guard.cancel(false);
            Thread.interrupted();
            recordSuccess(job);
        } catch (JobDeferredException e) {
            guard.cancel(false);
            Thread.interrupted();
            recordDeferred(job, e.delay());
        } catch (PermanentJobException e) {
            guard.cancel(false);
            Thread.interrupted();
            recordDead(job, ErrorSanitizer.summarize(e));
        } catch (Throwable t) {
            guard.cancel(false);
            Thread.interrupted();
            if (stopping) {
                safely(() -> repository.release(job.id(), job.leaseToken()), "release lease at shutdown");
            } else if (job.attempt() >= job.maxAttempts()) {
                recordDead(job, ErrorSanitizer.summarize(t));
            } else {
                recordRetry(job, ErrorSanitizer.summarize(t));
            }
            if (t instanceof VirtualMachineError error) {
                throw error;
            }
        } finally {
            sample.stop(metrics.runTimer(job.type()));
            inFlight.remove(job.id());
            running.decrementAndGet();
            wake.release();
        }
    }

    private void recordSuccess(ClaimedJob job) {
        safely(
                () -> {
                    if (repository.complete(job.id(), job.leaseToken())) {
                        metrics.succeeded(job.type());
                        log.info("Job finished: jobId={} type={} attempt={} outcome=SUCCEEDED",
                                job.id(), job.type(), job.attempt());
                    } else {
                        lostLease(job);
                    }
                },
                "record success");
    }

    private void recordRetry(ClaimedJob job, String error) {
        Duration delay = backoff.delay(job.attempt());
        safely(
                () -> {
                    if (repository.retry(job.id(), job.leaseToken(), delay, error)) {
                        metrics.retried(job.type());
                        log.warn("Job will retry: jobId={} type={} attempt={}/{} outcome=RETRY delayMs={} error={}",
                                job.id(), job.type(), job.attempt(), job.maxAttempts(), delay.toMillis(), error);
                    } else {
                        lostLease(job);
                    }
                },
                "record retry");
    }

    private void recordDeferred(ClaimedJob job, Duration delay) {
        safely(
                () -> {
                    if (repository.defer(job.id(), job.leaseToken(), delay)) {
                        metrics.deferred(job.type());
                        log.info("Job deferred: jobId={} type={} outcome=DEFERRED delayMs={}",
                                job.id(), job.type(), delay.toMillis());
                    } else {
                        lostLease(job);
                    }
                },
                "record deferral");
    }

    private void recordDead(ClaimedJob job, String error) {
        safely(
                () -> {
                    if (repository.dead(job.id(), job.leaseToken(), error)) {
                        metrics.dead(job.type());
                        log.error("Job dead: jobId={} type={} attempt={}/{} outcome=DEAD error={}",
                                job.id(), job.type(), job.attempt(), job.maxAttempts(), error);
                        notifyDead(job);
                    } else {
                        lostLease(job);
                    }
                },
                "record dead");
    }

    private void lostLease(ClaimedJob job) {
        metrics.leaseLost(job.type());
        log.warn("Job result discarded, lease lost: jobId={} type={} attempt={} outcome=LEASE_LOST",
                job.id(), job.type(), job.attempt());
    }

    private void notifyDead(ClaimedJob job) {
        for (DeadJobListener listener : deadListeners) {
            safely(() -> listener.onDead(job.id(), job.type(), job.payloadJson()), "dead job listener");
        }
    }

    // ----- helpers -----

    private static Map<String, JobHandler> indexByType(List<JobHandler> list) {
        Map<String, JobHandler> map = new ConcurrentHashMap<>();
        List<String> duplicates = new ArrayList<>();
        for (JobHandler handler : list) {
            if (map.putIfAbsent(handler.type(), handler) != null) {
                duplicates.add(handler.type());
            }
        }
        if (!duplicates.isEmpty()) {
            throw new IllegalStateException("More than one JobHandler registered for type(s): " + duplicates);
        }
        return Map.copyOf(map);
    }

    private static ThreadFactory namedThreads(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + counter.incrementAndGet());
            t.setDaemon(false);
            return t;
        };
    }

    private void safely(Runnable action, String what) {
        try {
            action.run();
        } catch (Exception e) {
            // A database failure while recording leaves the job RUNNING; its lease expires and it is retried.
            log.warn("Could not {}: {}", what, ErrorSanitizer.summarize(e));
        }
    }
}
