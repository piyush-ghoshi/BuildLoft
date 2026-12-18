package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.jobs.JobQueue;
import app.buildloft.jobs.JobsProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The guard is only useful if the real email configuration actually calls it during startup (SEC-EMAIL-008,
 * FR-EMAIL-013). This starts the real {@link EmailConfiguration}; only the database-facing beans are stand-ins,
 * because nothing here touches the database.
 */
class EmailStartupGuardTest {

    @Configuration
    @EnableConfigurationProperties({BuildloftProperties.class, JobsProperties.class})
    @Import(EmailConfiguration.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
            .withBean(JobQueue.class, () -> mock(JobQueue.class))
            .withPropertyValues("buildloft.public-base-url=https://app.example.org",
                    "buildloft.features.ai-analyzer=false", "buildloft.features.email-notifications=true");

    private static final String SECRET = "buildloft.email.hash-secret=0123456789abcdef0123456789abcdef";

    @Test
    void productionWithTheLoggingProviderDoesNotStart() {
        runner.withPropertyValues("buildloft.environment=production", "buildloft.email.provider=log",
                "buildloft.email.from-address=noreply@mail.example.org", SECRET).run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("must not be log in production");
        });
    }

    @Test
    void productionWithoutAHashSecretDoesNotStart() {
        runner.withPropertyValues("buildloft.environment=production", "buildloft.email.provider=none").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("hash-secret");
        });
    }

    @Test
    void productionSmtpPointingAtALoopbackOrMailCatcherHostDoesNotStart() {
        for (String host : new String[] {"localhost", "127.0.0.1", "mailpit", "10.0.0.5"}) {
            runner.withPropertyValues("buildloft.environment=production", "buildloft.email.provider=smtp",
                    "buildloft.email.from-address=noreply@mail.example.org", "buildloft.email.smtp.host=" + host,
                    "buildloft.jobs.lease=5m", SECRET).run(ctx -> {
                assertThat(ctx).as(host).hasFailed();
                assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("loopback, private or mail-catcher");
            });
        }
    }

    @Test
    void aSenderProviderWithoutASenderAddressDoesNotStartInAnyEnvironment() {
        runner.withPropertyValues("buildloft.environment=local", "buildloft.email.provider=log").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("from-address is required");
        });
    }

    @Test
    void anSmtpLeaseShorterThanTheSendTimeoutsDoesNotStart() {
        runner.withPropertyValues("buildloft.environment=local", "buildloft.email.provider=smtp",
                "buildloft.email.from-address=noreply@example.test", "buildloft.email.smtp.host=localhost",
                "buildloft.jobs.lease=20s").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("buildloft.jobs.lease must be at least");
        });
    }

    @Test
    void theSafeDefaultStartsAndSendsNothing() {
        runner.withPropertyValues("buildloft.environment=local").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(EmailSender.class)).isInstanceOf(NoEmailSender.class);
        });
    }

    @Test
    void aCompleteProductionConfigurationStarts() {
        runner.withPropertyValues("buildloft.environment=production", "buildloft.email.provider=smtp",
                "buildloft.email.from-address=noreply@mail.example.org", "buildloft.email.smtp.host=smtp.provider.example.org",
                "buildloft.jobs.lease=5m", SECRET).run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(EmailSender.class)).isInstanceOf(SmtpEmailSender.class);
        });
    }
}
