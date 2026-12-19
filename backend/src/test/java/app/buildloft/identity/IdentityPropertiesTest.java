package app.buildloft.identity;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.policy.PolicyKind;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** Policy-version and event-retention settings (FR-ID-111, FR-ID-114, FR-ID-115) as startup binds them. */
class IdentityPropertiesTest {

    @Configuration
    @EnableConfigurationProperties(BuildloftProperties.class)
    @Import(IdentityConfiguration.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("buildloft.environment=local", "buildloft.public-base-url=https://app.example.org",
                    "buildloft.features.ai-analyzer=false", "buildloft.features.email-notifications=true");

    @Test
    void configuredVersionsAndRetentionAreBound() {
        runner.withPropertyValues("buildloft.identity.policies.terms.version=terms-2027-01",
                "buildloft.identity.policies.terms.approved=true", "buildloft.identity.policies.privacy.version=privacy-2",
                "buildloft.identity.events.retention=30d", "buildloft.identity.events.network-key-retention=2d",
                "buildloft.identity.events.batch-size=100").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            IdentityProperties identity = ctx.getBean(IdentityProperties.class);
            assertThat(identity.policies().document(PolicyKind.TERMS_ACCEPTED).version()).isEqualTo("terms-2027-01");
            assertThat(identity.policies().document(PolicyKind.TERMS_ACCEPTED).draft()).isFalse();
            assertThat(identity.policies().document(PolicyKind.PRIVACY_NOTICE_ACKNOWLEDGED).draft()).isTrue();
            assertThat(identity.policies().document(PolicyKind.AGE_ELIGIBILITY_CONFIRMED).version())
                    .isEqualTo(IdentityProperties.Document.PLACEHOLDER);
            assertThat(identity.events().retention()).isEqualTo(Duration.ofDays(30));
            assertThat(identity.events().networkKeyRetention()).isEqualTo(Duration.ofDays(2));
            assertThat(identity.events().batchSize()).isEqualTo(100);
        });
    }

    @Test
    void passwordAndHashDefaultsAreTheApprovedValues() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            IdentityProperties identity = ctx.getBean(IdentityProperties.class);
            assertThat(identity.password().minLength()).isEqualTo(15);
            assertThat(identity.password().maxLength()).isEqualTo(128);
            assertThat(identity.password().blocklist()).isEqualTo("classpath:identity/password-blocklist.txt");
            assertThat(identity.password().serviceNames()).contains("buildloft");
            IdentityProperties.Hash hash = identity.hash();
            assertThat(hash.memoryKib()).isEqualTo(19456);
            assertThat(hash.iterations()).isEqualTo(2);
            assertThat(hash.parallelism()).isEqualTo(1);
            assertThat(hash.saltLength()).isEqualTo(16);
            assertThat(hash.hashLength()).isEqualTo(32);
            assertThat(hash.meetsFloor()).isTrue();
        });
        runner.withPropertyValues("buildloft.identity.hash.permits=3", "buildloft.identity.hash.max-waiting=6",
                "buildloft.identity.hash.max-wait=1500ms").run(ctx -> {
            IdentityProperties.Hash hash = ctx.getBean(IdentityProperties.class).hash();
            assertThat(hash.permits()).isEqualTo(3);
            assertThat(hash.maxWaiting()).isEqualTo(6);
            assertThat(hash.maxWait()).isEqualTo(Duration.ofMillis(1500));
        });
    }

    @Test
    void unsafeOrMalformedValuesStopStartup() {
        String[][] cases = {
                {"buildloft.identity.policies.terms.version=v 1", "version must be"},
                {"buildloft.identity.policies.age.version=" + "a".repeat(65), "version must be"},
                {"buildloft.identity.policies.privacy.approved=true", "placeholder version cannot be approved"},
                {"buildloft.identity.events.retention=12h", "retention must be at least 1 day"},
                {"buildloft.identity.events.network-key-retention=91d", "at most the event retention"},
                {"buildloft.identity.events.network-key-retention=10m", "at least 1 hour"},
                {"buildloft.identity.events.batch-size=0", "batch-size must be 1 to 50000"},
                {"buildloft.identity.password.min-length=14", "min-length must be at least 15"},
                {"buildloft.identity.password.max-length=129", "max-length must be at most 128"},
                {"buildloft.identity.password.blocklist= ", "blocklist must be set"},
                {"buildloft.identity.hash.permits=0", "permits must be 1 to 64"},
                {"buildloft.identity.hash.max-waiting=-1", "max-waiting must be 0 to 1024"},
                {"buildloft.identity.hash.max-wait=31s", "max-wait must be 0 to 30 seconds"},
                {"buildloft.identity.hash.retry-after=0s", "retry-after must be 1 second to 10 minutes"},
                {"buildloft.identity.hash.memory-kib=4", "memory-kib must be 8 to 1048576"},
                {"buildloft.identity.hash.iterations=0", "iterations must be 1 to 100"},
        };
        for (String[] c : cases) {
            runner.withPropertyValues(c[0]).run(ctx -> {
                assertThat(ctx).as(c[0]).hasFailed();
                assertThat(ctx.getStartupFailure()).as(c[0]).rootCause().hasMessageContaining(c[1]);
            });
        }
    }
}
