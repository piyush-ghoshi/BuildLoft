package app.buildloft.jobs;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Validated settings for the job queue (prefix {@code buildloft.jobs}). Invalid values fail startup with
 * the property name, so a misconfigured deployment never starts. Defaults are documented in
 * .kiro/specs/email-and-jobs/design.md.
 */
@ConfigurationProperties(prefix = "buildloft.jobs")
public record JobsProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("2") int workerThreads,
        @DefaultValue("0") int claimBatchSize,
        @DefaultValue("2s") Duration pollInterval,
        @DefaultValue("15s") Duration reapInterval,
        @DefaultValue("120s") Duration lease,
        @DefaultValue("25s") Duration shutdownGrace,
        @DefaultValue("false") boolean strictHandlers,
        @DefaultValue Retry retry,
        @DefaultValue Retention retention,
        @DefaultValue Alert alert) {

    public JobsProperties {
        require(workerThreads >= 1 && workerThreads <= 8, "buildloft.jobs.worker-threads must be 1 to 8");
        require(claimBatchSize >= 0 && claimBatchSize <= 50, "buildloft.jobs.claim-batch-size must be 0 to 50");
        require(between(pollInterval, Duration.ofMillis(50), Duration.ofSeconds(60)),
                "buildloft.jobs.poll-interval must be 50 ms to 60 s");
        require(between(reapInterval, Duration.ofSeconds(1), Duration.ofMinutes(5)),
                "buildloft.jobs.reap-interval must be 1 s to 5 min");
        require(between(lease, Duration.ofSeconds(2), Duration.ofHours(1)), "buildloft.jobs.lease must be 2 s to 1 h");
        require(between(shutdownGrace, Duration.ZERO, Duration.ofMinutes(2)),
                "buildloft.jobs.shutdown-grace must be 0 to 2 min");
    }

    /** Jobs claimed per poll: the configured batch size, or the worker count when 0. */
    public int effectiveClaimBatchSize() {
        return claimBatchSize == 0 ? workerThreads : claimBatchSize;
    }

    public record Retry(
            @DefaultValue("30s") Duration baseDelay,
            @DefaultValue("1h") Duration maxDelay,
            @DefaultValue("1s") Duration minDelay,
            @DefaultValue("8") int maxAttempts) {

        public Retry {
            require(between(baseDelay, Duration.ofMillis(1), Duration.ofDays(1)),
                    "buildloft.jobs.retry.base-delay must be 1 ms to 1 day");
            require(between(maxDelay, baseDelay, Duration.ofDays(7)),
                    "buildloft.jobs.retry.max-delay must be at least base-delay and at most 7 days");
            require(between(minDelay, Duration.ZERO, maxDelay),
                    "buildloft.jobs.retry.min-delay must be between 0 and max-delay");
            require(maxAttempts >= 1 && maxAttempts <= 20, "buildloft.jobs.retry.max-attempts must be 1 to 20");
        }
    }

    public record Retention(
            @DefaultValue("7d") Duration succeeded,
            @DefaultValue("30d") Duration dead,
            @DefaultValue("5000") int batchSize,
            @DefaultValue("10m") Duration cleanupInterval) {

        public Retention {
            require(succeeded != null && succeeded.compareTo(Duration.ofSeconds(1)) >= 0,
                    "buildloft.jobs.retention.succeeded must be at least 1 s");
            require(dead != null && dead.compareTo(Duration.ofSeconds(1)) >= 0,
                    "buildloft.jobs.retention.dead must be at least 1 s");
            require(batchSize >= 1 && batchSize <= 50_000, "buildloft.jobs.retention.batch-size must be 1 to 50000");
            require(between(cleanupInterval, Duration.ofSeconds(1), Duration.ofDays(1)),
                    "buildloft.jobs.retention.cleanup-interval must be 1 s to 1 day");
        }
    }

    public record Alert(@DefaultValue("10m") Duration oldestRunnableAge) {

        public Alert {
            require(between(oldestRunnableAge, Duration.ofSeconds(1), Duration.ofDays(1)),
                    "buildloft.jobs.alert.oldest-runnable-age must be 1 s to 1 day");
        }
    }

    private static boolean between(Duration value, Duration min, Duration max) {
        return value != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}