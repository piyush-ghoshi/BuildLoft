package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** FR-EMAIL-002, FR-CONF-001, DEC-016 retention and the five-per-hour start; secrets never printed. */
class EmailPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(EmailProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Test
    void defaultsAreSafeAndMatchTheApprovedValues() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            EmailProperties p = ctx.getBean(EmailProperties.class);
            assertThat(p.provider()).isEqualTo(EmailProperties.Provider.NONE);
            assertThat(p.fromAddress()).as("no sender domain is baked in").isNull();
            assertThat(p.linkBaseUrl()).isNull();
            assertThat(p.retention().finished()).isEqualTo(Duration.ofDays(14));
            assertThat(p.retention().hashRetention()).isEqualTo(Duration.ofHours(24));
            assertThat(p.allowedRecipientDomains()).containsExactly("*.test", "example.com", "example.org", "example.net", "localhost");
            for (MessageType type : MessageType.values()) {
                assertThat(p.throttle().forType(type).recipientPerHour()).as(type + " per address per hour").isEqualTo(5);
            }
            assertThat(p.throttle().forType(MessageType.PASSWORD_RESET).requesterPerHour()).isEqualTo(10);
            assertThat(p.throttle().forType(MessageType.VERIFICATION).globalPerHour()).isEqualTo(500);
            assertThat(p.smtp().connectTimeout()).isEqualTo(Duration.ofSeconds(5));
            assertThat(p.smtp().starttls()).isTrue();
        });
    }

    @Test
    void everyProviderIsSelectableByConfigurationOnly() {
        for (String name : new String[] {"none", "log", "smtp", "recording"}) {
            runner.withPropertyValues("buildloft.email.provider=" + name).run(ctx ->
                    assertThat(ctx.getBean(EmailProperties.class).provider().name()).isEqualToIgnoringCase(name));
        }
    }

    @Test
    void throttleAndRetentionAreConfigurable() {
        runner.withPropertyValues(
                        "buildloft.email.throttle.password-reset.recipient-per-hour=3",
                        "buildloft.email.throttle.password-reset.requester-per-hour=7",
                        "buildloft.email.throttle.password-reset.global-per-hour=40",
                        "buildloft.email.retention.finished=3d")
                .run(ctx -> {
                    EmailProperties p = ctx.getBean(EmailProperties.class);
                    assertThat(p.throttle().forType(MessageType.PASSWORD_RESET)).isEqualTo(new EmailProperties.Limits(3, 7, 40));
                    assertThat(p.throttle().forType(MessageType.VERIFICATION).recipientPerHour()).isEqualTo(5);
                    assertThat(p.retention().finished()).isEqualTo(Duration.ofDays(3));
                });
    }

    @Test
    void invalidValuesFailStartupWithThePropertyName() {
        String[][] bad = {
            {"buildloft.email.provider=carrier-pigeon", "provider"},
            {"buildloft.email.from-address=not-an-address", "from-address"},
            {"buildloft.email.smtp.port=70000", "smtp.port"},
            {"buildloft.email.smtp.read-timeout=0s", "read-timeout"},
            {"buildloft.email.throttle.system.recipient-per-hour=0", "recipient-per-hour"},
            {"buildloft.email.retention.finished=1h", "retention.finished"},
            {"buildloft.email.retention.hash-retention=30m", "hash-retention"},
            {"buildloft.email.breaker.failure-threshold=0", "failure-threshold"},
        };
        for (String[] b : bad) {
            runner.withPropertyValues(b[0]).run(ctx -> {
                assertThat(ctx).as(b[0]).hasFailed();
                StringBuilder chain = new StringBuilder();
                for (Throwable t = ctx.getStartupFailure(); t != null; t = t.getCause()) {
                    chain.append(t.getMessage()).append('\n');
                }
                assertThat(chain.toString()).contains(b[1]);
            });
        }
    }

    @Test
    void aSenderAddressWithALineBreakIsRejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new EmailProperties(EmailProperties.Provider.NONE, "a@b.com\r\nBcc: x@y.com", null, null,
                        new EmailProperties.Smtp(null, 587, null, null, true, Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(10)),
                        java.util.List.of(), new EmailProperties.Throttle(null, null, null, null), null,
                        new EmailProperties.Retention(Duration.ofDays(14), Duration.ofHours(24), 5000),
                        new EmailProperties.Breaker(5, Duration.ofMinutes(5))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("from-address");
    }

    @Test
    void secretsNeverAppearWhenThePropertiesArePrinted() {
        runner.withPropertyValues("buildloft.email.hash-secret=super-secret-hash-key-0123456789abcdef",
                        "buildloft.email.smtp.username=smtp-user-name", "buildloft.email.smtp.password=smtp-pass-word!")
                .run(ctx -> {
                    EmailProperties p = ctx.getBean(EmailProperties.class);
                    String printed = p + " " + p.smtp();
                    assertThat(printed).doesNotContain("super-secret").doesNotContain("smtp-pass-word").doesNotContain("smtp-user-name");
                });
    }

    @Test
    void theSendTimeoutIsTheSumOfTheThreeSmtpTimeouts() {
        runner.run(ctx -> assertThat(ctx.getBean(EmailProperties.class).totalSendTimeout()).isEqualTo(Duration.ofSeconds(25)));
    }
}