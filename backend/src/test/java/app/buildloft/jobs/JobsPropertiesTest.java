package app.buildloft.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** FR-JOB-003: configuration is validated at startup and fails with the property name. */
class JobsPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(JobsProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void defaultsMatchTheApprovedRetentionAndLimits() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            JobsProperties p = ctx.getBean(JobsProperties.class);
            assertThat(p.retention().succeeded()).isEqualTo(Duration.ofDays(7));
            assertThat(p.retention().dead()).isEqualTo(Duration.ofDays(30));
            assertThat(p.workerThreads()).isEqualTo(2);
            assertThat(p.retry().maxAttempts()).isEqualTo(8);
            assertThat(p.effectiveClaimBatchSize()).isEqualTo(2);
        });
    }

    @Test
    void retentionIsConfigurable() {
        runner.withPropertyValues("buildloft.jobs.retention.succeeded=2d", "buildloft.jobs.retention.dead=10d")
                .run(ctx -> {
                    JobsProperties p = ctx.getBean(JobsProperties.class);
                    assertThat(p.retention().succeeded()).isEqualTo(Duration.ofDays(2));
                    assertThat(p.retention().dead()).isEqualTo(Duration.ofDays(10));
                });
    }

    @Test
    void invalidValuesFailStartupAndNameTheProperty() {
        String[][] bad = {
            {"buildloft.jobs.worker-threads=0", "worker-threads"},
            {"buildloft.jobs.worker-threads=9", "worker-threads"},
            {"buildloft.jobs.poll-interval=1ms", "poll-interval"},
            {"buildloft.jobs.lease=1s", "lease"},
            {"buildloft.jobs.retry.max-attempts=21", "max-attempts"},
            {"buildloft.jobs.retry.max-delay=1s", "max-delay"},
            {"buildloft.jobs.retention.batch-size=0", "batch-size"},
            {"buildloft.jobs.retention.succeeded=0s", "succeeded"},
        };
        for (String[] b : bad) {
            runner.withPropertyValues(b[0]).run(ctx -> {
                assertThat(ctx).hasFailed();
                assertThat(rootMessage(ctx.getStartupFailure())).contains(b[1]);
            });
        }
    }

    @Test
    void constructorRejectsANullDuration() {
        assertThatThrownBy(() -> new JobsProperties.Retry(null, Duration.ofSeconds(1), Duration.ZERO, 3))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String rootMessage(Throwable t) {
        Throwable root = t;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getMessage();
    }
}