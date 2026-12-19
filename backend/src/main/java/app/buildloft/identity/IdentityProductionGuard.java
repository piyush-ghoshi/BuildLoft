package app.buildloft.identity;

import app.buildloft.config.BuildloftProperties;
import app.buildloft.identity.web.TrustedProxies;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;

/**
 * Startup checks for the identity settings that exist so far (FR-ID-154, FR-ID-067, FR-ID-077). Like the email guard
 * it reports every problem at once. Argon2id parameters below the approved floor are refused in every environment
 * (FR-ID-026, DEC-027): production, staging and local development, including the default profile and the benchmark.
 * Reduced parameters exist only in a test-source helper, never through configuration. The network-key secret is
 * required in production and staging and, when set, must be 32 bytes or more everywhere. Later identity subtasks add
 * their checks here (token keys, registration policies). The email allowances of FR-ID-177 need the email settings
 * too, so they are checked by {@code EmailAllowances} in the throttle package. CSRF being on is checked separately against the built
 * filter chains, because it is a property of the code, not of configuration.
 */
public final class IdentityProductionGuard {

    private IdentityProductionGuard() {}

    public static List<String> violations(BuildloftProperties app, IdentityProperties identity, Environment env) {
        List<String> problems = new ArrayList<>();
        boolean production = app.environment() == BuildloftProperties.Environment.PRODUCTION;

        // Everywhere: the proxy list is the only source of forwarded-header trust, and it never trusts everything.
        for (String value : identity.network().trustedProxies()) {
            try {
                InetAddress address = TrustedProxies.parse(value);
                if (address.isAnyLocalAddress()) {
                    problems.add("buildloft.identity.network.trusted-proxies must not contain the unspecified address '"
                            + value + "' (it would trust every client)");
                }
            } catch (IllegalArgumentException e) {
                problems.add("buildloft.identity.network.trusted-proxies: " + e.getMessage()
                        + " (exact proxy addresses only, no names, ranges or wildcards)");
            }
        }
        Binder binder = Binder.get(env);
        String strategy = binder.bind("server.forward-headers-strategy", String.class).orElse("none");
        if (!"none".equals(strategy.toLowerCase(Locale.ROOT))) {
            problems.add("server.forward-headers-strategy must be none: forwarded headers are honored only from"
                    + " buildloft.identity.network.trusted-proxies (the native and framework strategies trust private"
                    + " ranges or every client)");
        }
        for (String property : List.of("server.tomcat.remoteip.internal-proxies", "server.tomcat.remoteip.trusted-proxies",
                "server.tomcat.remoteip.remote-ip-header", "server.tomcat.remoteip.protocol-header")) {
            if (binder.bind(property, String.class).isBound()) {
                problems.add(property + " must not be set; configure buildloft.identity.network.trusted-proxies instead");
            }
        }

        // The network-key secret (subtask 4, FR-ID-154): a configured value is long enough everywhere; production and
        // staging need one, because a per-start random secret resets every counter and known network on restart.
        String secret = identity.network().hashSecret();
        boolean secretMissing = secret == null || secret.isEmpty();
        if (!secretMissing && secret.getBytes(StandardCharsets.UTF_8).length < IdentityProperties.Network.MIN_SECRET_BYTES) {
            problems.add("buildloft.identity.network.hash-secret must be at least "
                    + IdentityProperties.Network.MIN_SECRET_BYTES + " bytes");
        }
        if (secretMissing && app.environment() != BuildloftProperties.Environment.LOCAL) {
            problems.add("buildloft.identity.network.hash-secret is required in production and staging (at least "
                    + IdentityProperties.Network.MIN_SECRET_BYTES + " bytes)");
        }

        if (production) {
            if (!identity.cookie().secure()) {
                problems.add("buildloft.identity.cookie.secure must be true in production");
            }
            if (identity.network().trustedProxies().isEmpty()) {
                problems.add("buildloft.identity.network.trusted-proxies is required in production (the address of"
                        + " the reverse proxy in front of the backend)");
            }
        }

        // Everywhere (DEC-027): no environment, profile or command-line value may lower the Argon2id parameters.
        String floor = hashFloorViolation(identity.hash());
        if (floor != null) {
            problems.add(floor);
        }
        return problems;
    }

    /** The refusal message when any Argon2id parameter is below the approved floor (D-02), otherwise null. */
    public static String hashFloorViolation(IdentityProperties.Hash hash) {
        if (hash.meetsFloor()) {
            return null;
        }
        return "buildloft.identity.hash parameters are below the approved Argon2id floor, which every environment"
                + " enforces (memory-kib " + hash.memoryKib() + " of at least " + IdentityProperties.Hash.MIN_MEMORY_KIB
                + ", iterations " + hash.iterations() + " of at least " + IdentityProperties.Hash.MIN_ITERATIONS
                + ", parallelism " + hash.parallelism() + " of at least " + IdentityProperties.Hash.MIN_PARALLELISM
                + ", salt-length " + hash.saltLength() + " of at least " + IdentityProperties.Hash.MIN_SALT_LENGTH
                + ", hash-length " + hash.hashLength() + " of at least " + IdentityProperties.Hash.MIN_HASH_LENGTH
                + "); reduced parameters exist only in isolated automated tests";
    }

    /** Throws one exception listing every violation. */
    public static void check(BuildloftProperties app, IdentityProperties identity, Environment env) {
        List<String> problems = violations(app, identity, env);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("Unsafe or incomplete identity configuration: " + String.join("; ", problems));
        }
    }
}
