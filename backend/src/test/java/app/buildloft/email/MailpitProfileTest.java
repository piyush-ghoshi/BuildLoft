package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.config.BuildloftProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;

/** The shipped {@code mailpit} profile is local-only: it works for development and is refused in production (NFR-DEV-001). */
class MailpitProfileTest {

    @Configuration
    @EnableConfigurationProperties(EmailProperties.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withPropertyValues("spring.profiles.active=mailpit");

    @Test
    void theProfilePointsAtALoopbackSmtpServerWithoutTlsAndAReservedSenderDomain() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            EmailProperties p = ctx.getBean(EmailProperties.class);
            assertThat(p.provider()).isEqualTo(EmailProperties.Provider.SMTP);
            assertThat(p.smtp().host()).isEqualTo("localhost");
            assertThat(p.smtp().port()).isEqualTo(1025);
            assertThat(p.smtp().starttls()).isFalse();
            assertThat(p.fromAddress()).endsWith(".test");
            assertThat(p.smtp().username()).as("no credentials in the profile").isNull();
            assertThat(p.hashSecret()).as("no secret in the profile").isNull();
        });
    }

    @Test
    void theGuardRefusesTheProfileInProductionAndAcceptsItLocally() {
        runner.run(ctx -> {
            EmailProperties p = ctx.getBean(EmailProperties.class);
            BuildloftProperties local = new BuildloftProperties(BuildloftProperties.Environment.LOCAL,
                    "http://localhost:5173", new BuildloftProperties.Features(false, true));
            BuildloftProperties production = new BuildloftProperties(BuildloftProperties.Environment.PRODUCTION,
                    "https://app.example.org", new BuildloftProperties.Features(false, true));
            assertThat(EmailProductionGuard.violations(local, p)).isEmpty();
            assertThat(EmailProductionGuard.violations(production, p)).anyMatch(v -> v.contains("loopback, private or mail-catcher"))
                    .anyMatch(v -> v.contains("starttls"))
                    .anyMatch(v -> v.contains("hash-secret"));
        });
    }
}
