package app.buildloft.identity;

import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.config.BuildloftProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * The identity guard as the real {@link IdentityConfiguration} runs it at startup (FR-ID-154, FR-ID-067, FR-ID-077).
 * The real-server refusal is in {@code UntrustedProxyTest}.
 */
class IdentityStartupGuardTest {

    @Configuration
    @EnableConfigurationProperties(BuildloftProperties.class)
    @Import(IdentityConfiguration.class)
    static class Config {}

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Config.class)
            .withPropertyValues("buildloft.public-base-url=https://app.example.org",
                    "buildloft.features.ai-analyzer=false", "buildloft.features.email-notifications=true");

    private static final String[] COMPLETE_PRODUCTION = {"buildloft.environment=production",
            "buildloft.identity.cookie.secure=true", "buildloft.identity.network.trusted-proxies=172.30.0.2"};

    @Test
    void theDefaultsStartLocallyWithSecureCookiesAndNoTrustedProxy() {
        runner.withPropertyValues("buildloft.environment=local").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            IdentityProperties identity = ctx.getBean(IdentityProperties.class);
            assertThat(identity.cookie().secure()).isTrue();
            assertThat(identity.network().trustedProxies()).isEmpty();
        });
    }

    @Test
    void aCompleteProductionConfigurationStarts() {
        runner.withPropertyValues(COMPLETE_PRODUCTION).run(ctx -> assertThat(ctx).hasNotFailed());
        runner.withPropertyValues(COMPLETE_PRODUCTION)
                .withPropertyValues("buildloft.identity.network.trusted-proxies=172.30.0.2,fd00:30::2")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void productionWithoutSecureCookiesDoesNotStart() {
        runner.withPropertyValues(COMPLETE_PRODUCTION).withPropertyValues("buildloft.identity.cookie.secure=false")
                .run(ctx -> {
                    assertThat(ctx).hasFailed();
                    assertThat(ctx.getStartupFailure()).rootCause()
                            .hasMessageContaining("buildloft.identity.cookie.secure must be true in production");
                });
    }

    @Test
    void productionWithoutATrustedProxyDoesNotStart() {
        runner.withPropertyValues("buildloft.environment=production").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause()
                    .hasMessageContaining("trusted-proxies is required in production");
        });
    }

    @Test
    void aProxySettingThatTrustsEveryAddressOrIsNotAnExactAddressDoesNotStartAnywhere() {
        String[][] cases = {
                {"0.0.0.0", "unspecified address"}, {"::", "unspecified address"},
                {"0:0:0:0:0:0:0:0", "unspecified address"},
                {"*", "not an IPv4 or IPv6 address literal"}, {".*", "not an IPv4 or IPv6 address literal"},
                {"0.0.0.0/0", "not an IPv4 or IPv6 address literal"}, {"::/0", "not an IPv4 or IPv6 address literal"},
                {"10.0.0.0/8", "not an IPv4 or IPv6 address literal"}, {"caddy", "not an IPv4 or IPv6 address literal"},
                {"localhost", "not an IPv4 or IPv6 address literal"}, {"256.1.1.1", "not an IPv4 or IPv6 address literal"},
                {"127.1", "not an IPv4 or IPv6 address literal"}, {"fe80::1%eth0", "not an IPv4 or IPv6 address literal"},
                {"1:2:3", "not an IPv4 or IPv6 address literal"},
        };
        for (String environment : new String[] {"local", "staging"}) {
            for (String[] c : cases) {
                runner.withPropertyValues("buildloft.environment=" + environment,
                        "buildloft.identity.network.trusted-proxies=" + c[0]).run(ctx -> {
                    assertThat(ctx).as(environment + " " + c[0]).hasFailed();
                    assertThat(ctx.getStartupFailure()).as(c[0]).rootCause().hasMessageContaining(c[1]);
                });
            }
        }
    }

    @Test
    void anotherForwardedHeaderMechanismDoesNotStart() {
        for (String strategy : new String[] {"native", "framework", "NATIVE"}) {
            runner.withPropertyValues("buildloft.environment=local", "server.forward-headers-strategy=" + strategy)
                    .run(ctx -> {
                        assertThat(ctx).as(strategy).hasFailed();
                        assertThat(ctx.getStartupFailure()).rootCause()
                                .hasMessageContaining("server.forward-headers-strategy must be none");
                    });
        }
        runner.withPropertyValues("buildloft.environment=local", "server.forward-headers-strategy=none")
                .run(ctx -> assertThat(ctx).hasNotFailed());
        for (String property : new String[] {"server.tomcat.remoteip.internal-proxies=10.0.0.0/8",
                "server.tomcat.remoteip.trusted-proxies=.*", "server.tomcat.remoteip.remote-ip-header=X-Real-IP",
                "server.tomcat.remoteip.protocol-header=X-Forwarded-Proto"}) {
            runner.withPropertyValues("buildloft.environment=local", property).run(ctx -> {
                assertThat(ctx).as(property).hasFailed();
                assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("must not be set");
            });
        }
    }

    @Test
    void productionRefusesArgon2idParametersBelowTheApprovedFloor() {
        String[] weak = {"buildloft.identity.hash.memory-kib=16384", "buildloft.identity.hash.memory-kib=19455",
                "buildloft.identity.hash.iterations=1", "buildloft.identity.hash.salt-length=8",
                "buildloft.identity.hash.hash-length=16"};
        for (String property : weak) {
            runner.withPropertyValues(COMPLETE_PRODUCTION).withPropertyValues(property).run(ctx -> {
                assertThat(ctx).as(property).hasFailed();
                assertThat(ctx.getStartupFailure()).as(property).rootCause()
                        .hasMessageContaining("below the approved Argon2id floor in production");
            });
            // outside production the value is allowed (with a warning) for experiments
            runner.withPropertyValues("buildloft.environment=local", property)
                    .run(ctx -> assertThat(ctx).as(property).hasNotFailed());
        }
        // stronger than the floor is fine in production
        runner.withPropertyValues(COMPLETE_PRODUCTION).withPropertyValues("buildloft.identity.hash.memory-kib=65536",
                "buildloft.identity.hash.iterations=3").run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        runner.withPropertyValues("buildloft.environment=production", "buildloft.identity.cookie.secure=false",
                "server.forward-headers-strategy=native").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause()
                    .hasMessageContaining("cookie.secure must be true")
                    .hasMessageContaining("trusted-proxies is required")
                    .hasMessageContaining("forward-headers-strategy must be none");
        });
    }
}
