package app.buildloft.jobs;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;

/** Helpers shared by the job tests. */
public final class JobsTestSupport {

    private JobsTestSupport() {}

    /** Properties with short timings so tests run quickly. */
    public static JobsProperties props(int threads, Duration lease, Duration grace) {
        return new JobsProperties(
                true,
                threads,
                0,
                Duration.ofMillis(100),
                Duration.ofSeconds(1),
                lease,
                grace,
                false,
                new JobsProperties.Retry(Duration.ofMillis(200), Duration.ofSeconds(2), Duration.ofMillis(10), 3),
                new JobsProperties.Retention(Duration.ofDays(7), Duration.ofDays(30), 5000, Duration.ofMinutes(10)),
                new JobsProperties.Alert(Duration.ofMinutes(10)));
    }

    public static BackoffPolicy fastBackoff(JobsProperties p) {
        return new BackoffPolicy(p.retry(), () -> RandomGenerator.getDefault());
    }

    public static JobWorker worker(JdbcJobRepository repo, JobsProperties p, JobMetrics metrics, JobHandler... handlers) {
        return new JobWorker(repo, List.of(handlers), p, fastBackoff(p), metrics, List.of());
    }

    /** A handler whose behavior each test sets. */
    static final class ScriptedHandler implements JobHandler {
        interface Action {
            void run(JobContext context) throws Exception;
        }

        private final String type;
        final AtomicReference<Action> action = new AtomicReference<>(c -> {});
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();

        ScriptedHandler(String type) {
            this.type = type;
        }

        @Override
        public String type() {
            return type;
        }

        @Override
        public void handle(JobContext context) throws Exception {
            calls.incrementAndGet();
            action.get().run(context);
        }
    }

    /** Polls until the condition holds or the timeout passes. */
    public static boolean await(Duration timeout, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(25);
        }
        return condition.getAsBoolean();
    }
}