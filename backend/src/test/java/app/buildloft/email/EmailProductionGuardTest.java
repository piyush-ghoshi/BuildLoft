package app.buildloft.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.config.BuildloftProperties.Environment;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** SEC-EMAIL-008, FR-EMAIL-013, FR-CONF-001 and FR-CONF-002: unsafe production settings stop startup. */
class EmailProductionGuardTest {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    private static BuildloftProperties app(Environment env, String url) {
        return new BuildloftProperties(env, url, new BuildloftProperties.Features(false, true));
    }

    private static EmailProperties email(EmailProperties.Provider provider, String from, String host, boolean starttls,
            String linkBase, String secret) {
        EmailProperties.Smtp smtp = new EmailProperties.Smtp(host, 587, null, null, starttls,
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(10));
        return new EmailProperties(provider, from, "BuildLoft", linkBase, smtp, List.of("example.com"),
                new EmailProperties.Throttle(null, null, null, null),
                secret, new EmailProperties.Retention(Duration.ofDays(14), Duration.ofHours(24), 5000),
                new EmailProperties.Breaker(5, Duration.ofMinutes(5)));
    }

    private static List<String> violations(Environment env, String url, EmailProperties email) {
        return EmailProductionGuard.violations(app(env, url), email);
    }

    @Test
    void aSafeProductionConfigurationHasNoViolations() {
        EmailProperties ok = email(EmailProperties.Provider.SMTP, "no-reply@mail.example.org", "smtp.provider.example.org", true,
                "https://app.example.org", SECRET);
        assertThat(violations(Environment.PRODUCTION, "https://app.example.org", ok)).isEmpty();
    }

    @Test
    void productionRefusesTheLoggingAndRecordingProviders() {
        for (EmailProperties.Provider p : new EmailProperties.Provider[] {EmailProperties.Provider.LOG, EmailProperties.Provider.RECORDING}) {
            assertThat(violations(Environment.PRODUCTION, "https://app.example.org",
                    email(p, "a@example.org", null, true, null, SECRET)))
                    .anyMatch(v -> v.contains("provider must not be"));
        }
    }

    @Test
    void productionRequiresALongHashSecret() {
        assertThat(violations(Environment.PRODUCTION, "https://app.example.org", email(EmailProperties.Provider.NONE, null, null, true, null, null)))
                .anyMatch(v -> v.contains("hash-secret"));
        assertThat(violations(Environment.PRODUCTION, "https://app.example.org", email(EmailProperties.Provider.NONE, null, null, true, null, "too-short")))
                .anyMatch(v -> v.contains("hash-secret"));
    }

    @Test
    void productionRequiresStarttlsAndRefusesLoopbackPrivateAndMailpitHosts() {
        String url = "https://app.example.org";
        assertThat(violations(Environment.PRODUCTION, url, email(EmailProperties.Provider.SMTP, "a@example.org", "smtp.example.org", false, null, SECRET)))
                .anyMatch(v -> v.contains("starttls"));
        for (String host : new String[] {"localhost", "127.0.0.1", "::1", "mailpit", "10.1.2.3", "192.168.0.5", "172.20.0.1", "mail.local", "intranet"}) {
            assertThat(violations(Environment.PRODUCTION, url, email(EmailProperties.Provider.SMTP, "a@example.org", host, true, null, SECRET)))
                    .as(host).anyMatch(v -> v.contains("smtp.host must not be"));
        }
    }

    @Test
    void productionRequiresHttpsPublicBaseAndLinkUrls() {
        EmailProperties base = email(EmailProperties.Provider.NONE, null, null, true, null, SECRET);
        assertThat(violations(Environment.PRODUCTION, "http://app.example.org", base)).anyMatch(v -> v.contains("public-base-url") && v.contains("https"));
        assertThat(violations(Environment.PRODUCTION, "https://localhost:5173", base)).anyMatch(v -> v.contains("public-base-url") && v.contains("loopback"));
        EmailProperties badLink = email(EmailProperties.Provider.NONE, null, null, true, "http://app.example.org", SECRET);
        assertThat(violations(Environment.PRODUCTION, "https://app.example.org", badLink)).anyMatch(v -> v.contains("link-base-url") && v.contains("https"));
    }

    @Test
    void anyEnvironmentRequiresASenderIdentityAndAHostForSmtp() {
        assertThat(violations(Environment.LOCAL, "http://localhost:5173", email(EmailProperties.Provider.SMTP, null, null, true, null, null)))
                .anyMatch(v -> v.contains("from-address")).anyMatch(v -> v.contains("smtp.host"));
        assertThat(violations(Environment.LOCAL, "http://localhost:5173", email(EmailProperties.Provider.NONE, null, null, true, null, null))).isEmpty();
    }

    @Test
    void localAndStagingMayUseLoopbackMailpitAndHttp() {
        EmailProperties mailpit = email(EmailProperties.Provider.SMTP, "noreply@example.test", "127.0.0.1", false, "http://localhost:5173", null);
        assertThat(violations(Environment.LOCAL, "http://localhost:5173", mailpit)).isEmpty();
        assertThat(violations(Environment.STAGING, "http://localhost:5173", mailpit)).isEmpty();
    }

    @Test
    void checkThrowsOneExceptionListingEveryProblemWithoutSecrets() {
        EmailProperties bad = email(EmailProperties.Provider.LOG, null, null, true, null, "short-secret-value");
        assertThatThrownBy(() -> EmailProductionGuard.check(app(Environment.PRODUCTION, "http://localhost"), bad))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("provider must not be log")
                .hasMessageContaining("hash-secret")
                .hasMessageContaining("public-base-url")
                .hasMessageNotContaining("short-secret-value");
    }
}