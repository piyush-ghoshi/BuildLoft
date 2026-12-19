package app.buildloft.identity.password;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.IdentityProperties;
import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * The only way to hash with reduced Argon2id parameters (DEC-027). It exists in test sources only, so it is not in the
 * application jar and no property, profile or command-line value can enable it in a running application; the
 * configured parameters stay at the approved floor in every environment ({@code IdentityProductionGuard}).
 *
 * <p>Use it only in an isolated automated test that needs many hashes and does not test hashing itself, and say why
 * next to the use. A test opts in explicitly by importing {@link Override} (Spring tests) or calling
 * {@link #hasher(BuildloftProperties.Environment)}. Both refuse any environment other than LOCAL. Tests of hashing,
 * rehash detection and the benchmark use the approved configuration, never this class.
 */
public final class IsolatedWeakHashing {

    /** Far below the floor on purpose: about 64 KiB and one pass, so a test can hash thousands of times quickly. */
    public static final IdentityProperties.Hash PARAMETERS =
            new IdentityProperties.Hash(64, 1, 1, 16, 32, 4, 16, Duration.ofSeconds(2), Duration.ofSeconds(5));

    private IsolatedWeakHashing() {}

    /** A hasher with {@link #PARAMETERS}; refused unless the environment is LOCAL. */
    public static PasswordHasher hasher(BuildloftProperties.Environment environment) {
        if (environment != BuildloftProperties.Environment.LOCAL) {
            throw new IllegalStateException("Reduced Argon2id parameters are refused in " + environment
                    + ": they exist only for isolated automated tests in the LOCAL environment (DEC-027)");
        }
        return new PasswordHasher(PARAMETERS, new HashPermits(PARAMETERS.permits(), PARAMETERS.maxWaiting(),
                PARAMETERS.maxWait(), PARAMETERS.retryAfter()));
    }

    /**
     * Explicit opt-in for a Spring test: {@code @Import(IsolatedWeakHashing.Override.class)}. Replaces the application's
     * hasher (which is still built, at the approved parameters) and fails the context outside LOCAL.
     */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Override {

        @Bean
        @Primary
        PasswordHasher isolatedWeakPasswordHasher(BuildloftProperties app) {
            return hasher(app.environment());
        }
    }
}
