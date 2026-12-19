package app.buildloft.identity.throttle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.email.EmailProperties;
import app.buildloft.identity.IdentityProperties;
import app.buildloft.identity.IdentityProperties.Ceiling;
import app.buildloft.identity.event.SecurityEventRecorder;
import app.buildloft.identity.event.SecurityEventRepository;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Throttle configuration (FR-ID-079): the provisional values of design "Thresholds" as defaults, the {@code limit/window}
 * form, and the startup check of the email allowances (FR-ID-177) as {@link ThrottleConfiguration} runs it.
 */
class ThrottleSettingsTest {

    @Configuration
    @EnableConfigurationProperties({BuildloftProperties.class, IdentityProperties.class, EmailProperties.class})
    @Import(ThrottleConfiguration.class)
    static class Config {
        // Never connected: the startup check needs no database.
        @Bean
        JdbcClient jdbcClient() {
            return JdbcClient.create(new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:1/none"));
        }

        @Bean
        SecurityEventRecorder securityEventRecorder(JdbcClient jdbc) {
            return new SecurityEventRecorder(new SecurityEventRepository(jdbc));
        }
    }

    /** The approved email caps, as application.yml sets them. */
    private static final String[] APPROVED_EMAIL_CAPS = {
            "buildloft.email.throttle.verification.recipient-per-hour=5",
            "buildloft.email.throttle.verification.requester-per-hour=200",
            "buildloft.email.throttle.verification.global-per-hour=500",
            "buildloft.email.throttle.password-reset.recipient-per-hour=5",
            "buildloft.email.throttle.password-reset.requester-per-hour=75",
            "buildloft.email.throttle.password-reset.global-per-hour=300"};

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("buildloft.environment=local", "buildloft.public-base-url=http://localhost:5173",
                    "buildloft.features.ai-analyzer=false", "buildloft.features.email-notifications=true")
            .withPropertyValues(APPROVED_EMAIL_CAPS);

    @Test
    void theDefaultsAreTheProvisionalDesignValues() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            IdentityProperties identity = ctx.getBean(IdentityProperties.class);
            IdentityProperties.Throttle t = identity.throttle();
            assertThat(t.verificationClassPerNetwork()).isEqualTo(new Ceiling(160, Duration.ofHours(1)));
            assertThat(t.signupPerAddress()).isEqualTo(new Ceiling(2, Duration.ofHours(1)));
            assertThat(t.resendPerAddress()).isEqualTo(new Ceiling(2, Duration.ofHours(1)));
            assertThat(t.resetClassPerNetwork()).isEqualTo(new Ceiling(60, Duration.ofHours(1)));
            assertThat(t.resetPerAddress()).isEqualTo(new Ceiling(4, Duration.ofHours(1)));
            assertThat(t.verifyPerNetwork()).isEqualTo(new Ceiling(300, Duration.ofHours(1)));
            assertThat(t.loginAttemptsPerNetwork()).isEqualTo(new Ceiling(600, Duration.ofMinutes(10)));
            assertThat(t.loginFailuresPerNetwork()).isEqualTo(new Ceiling(100, Duration.ofMinutes(10)));
            assertThat(t.pairFailures()).isEqualTo(new Ceiling(5, Duration.ofMinutes(15)));
            assertThat(t.protectedMode()).isEqualTo(new Ceiling(20, Duration.ofHours(1)));
            assertThat(t.credentialChangesPerAccount()).isEqualTo(new Ceiling(4, Duration.ofHours(1)));
            assertThat(t.knownNetworksPerAccount()).isEqualTo(10);
            assertThat(t.knownNetworkRetention()).isEqualTo(Duration.ofDays(7));
            assertThat(t.longestWindow()).isEqualTo(Duration.ofHours(1));
            assertThat(identity.recovery().ttl()).isEqualTo(Duration.ofMinutes(15));
            assertThat(identity.recovery().maxFailures()).isEqualTo(3);
            assertThat(identity.recovery().retention()).isEqualTo(Duration.ofDays(1));
            assertThat(ctx).hasSingleBean(ThrottleService.class).hasSingleBean(RecoveryGrants.class);
        });
    }

    @Test
    void limitsAreConfiguredAsLimitSlashWindow() {
        runner.withPropertyValues("buildloft.identity.throttle.pair-failures=7/30m",
                "buildloft.identity.throttle.login-attempts-per-network=1200 / 1h",
                "buildloft.identity.recovery.ttl=10m").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            IdentityProperties identity = ctx.getBean(IdentityProperties.class);
            assertThat(identity.throttle().pairFailures()).isEqualTo(new Ceiling(7, Duration.ofMinutes(30)));
            assertThat(identity.throttle().loginAttemptsPerNetwork()).isEqualTo(new Ceiling(1200, Duration.ofHours(1)));
            assertThat(identity.recovery().ttl()).isEqualTo(Duration.ofMinutes(10));
        });
        for (String bad : new String[] {"buildloft.identity.throttle.pair-failures=7", "buildloft.identity.throttle.pair-failures=0/1h",
                "buildloft.identity.throttle.pair-failures=x/1h", "buildloft.identity.throttle.pair-failures=5/0s",
                "buildloft.identity.throttle.pair-failures=5/2d", "buildloft.identity.recovery.max-failures=0",
                "buildloft.identity.recovery.ttl=2h"}) {
            runner.withPropertyValues(bad).run(ctx -> assertThat(ctx).as(bad).hasFailed());
        }
    }

    @Test
    void theMostPerHourOfACeilingAccountsForShortWindows() {
        assertThat(new Ceiling(160, Duration.ofHours(1)).maxPerHour()).isEqualTo(160);
        assertThat(new Ceiling(160, Duration.ofHours(2)).maxPerHour()).isEqualTo(160);
        assertThat(new Ceiling(2, Duration.ofMinutes(30)).maxPerHour()).isEqualTo(4);
        assertThat(new Ceiling(2, Duration.ofMinutes(25)).maxPerHour()).as("rounded up").isEqualTo(6);
        assertThatThrownBy(() -> Ceiling.valueOf("10")).isInstanceOf(IllegalArgumentException.class);
    }

    // ----- FR-ID-177 -----

    @Test
    void theApprovedValuesFitTheEmailAllowances() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void aNetworkCeilingAboveEightyPercentOfTheRequesterCapDoesNotStart() {
        // 160 > 0.8 * 199
        runner.withPropertyValues("buildloft.email.throttle.verification.requester-per-hour=199").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("FR-ID-177")
                    .hasMessageContaining("verification-class-per-network (160/PT1H, up to 160 per hour) must be at most 80 %"
                            + " of the VERIFICATION email requester cap (199 per hour, so at most 159)");
        });
        // The Task 3 default reset requester cap (10) is far below the approved 75.
        runner.withPropertyValues("buildloft.email.throttle.password-reset.requester-per-hour=10").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("reset-class-per-network");
        });
        // A shorter window admits more per sliding hour: 60 per 30 minutes is up to 120 per hour.
        runner.withPropertyValues("buildloft.identity.throttle.reset-class-per-network=60/30m").run(ctx ->
                assertThat(ctx).hasFailed());
        // Exactly 80 % starts.
        runner.withPropertyValues("buildloft.email.throttle.password-reset.requester-per-hour=75",
                "buildloft.identity.throttle.reset-class-per-network=60/1h").run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void perAddressCeilingsThatLeaveNoRoomForSystemMessagesDoNotStart() {
        // VERIFICATION: 3 + 2 + 1 expiry warning > 5
        runner.withPropertyValues("buildloft.identity.throttle.signup-per-address=3/1h").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining(
                    "signup-per-address + resend-per-address (up to 5 per hour) plus 1 system message(s) per hour must be"
                            + " at most the VERIFICATION email per-recipient cap (5 per hour)");
        });
        // PASSWORD_RESET: 6 > 5
        runner.withPropertyValues("buildloft.identity.throttle.reset-per-address=6/1h").run(ctx -> assertThat(ctx).hasFailed());
        // 2 per 30 minutes is up to 4 per hour: with resend 2 and the warning that is 7
        runner.withPropertyValues("buildloft.identity.throttle.signup-per-address=2/30m").run(ctx -> assertThat(ctx).hasFailed());
        // A lower per-recipient cap breaks the approved per-address values
        runner.withPropertyValues("buildloft.email.throttle.password-reset.recipient-per-hour=3").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void everyAllowanceProblemIsReportedAtOnce() {
        assertThat(EmailAllowances.violations(new IdentityProperties.Throttle(Ceiling.valueOf("200/1h"), Ceiling.valueOf("5/1h"),
                        Ceiling.valueOf("2/1h"), Ceiling.valueOf("61/1h"), Ceiling.valueOf("4/1h"), Ceiling.valueOf("300/1h"),
                        Ceiling.valueOf("600/10m"), Ceiling.valueOf("100/10m"), Ceiling.valueOf("5/15m"), Ceiling.valueOf("20/1h"),
                        Ceiling.valueOf("4/1h"), 10, Duration.ofDays(7), 5000),
                new EmailProperties.Throttle(new EmailProperties.Limits(5, 200, 500), new EmailProperties.Limits(5, 75, 300), null, null)))
                .hasSize(3);
    }
}
