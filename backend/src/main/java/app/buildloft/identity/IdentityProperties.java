package app.buildloft.identity;

import app.buildloft.identity.policy.PolicyKind;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Identity settings ({@code buildloft.identity.*}). Only the values that the implemented identity subtasks need exist
 * so far; the later subtasks add theirs. Checked at startup by {@link IdentityProductionGuard}.
 *
 * @param cookie attributes shared by every identity cookie (CSRF now; session and recovery grant later)
 * @param network how the client address is determined
 * @param policies current versions of the documents an account holder accepts (FR-ID-114, FR-ID-115)
 * @param events security event retention (FR-ID-111, D-11)
 * @param password the password rule and its guessability candidates (FR-ID-020 to FR-ID-023)
 * @param hash Argon2id parameters and the hashing permit pool (FR-ID-024, FR-ID-025, FR-ID-027)
 */
@Validated
@ConfigurationProperties(prefix = "buildloft.identity")
public record IdentityProperties(
        @DefaultValue Cookie cookie,
        @DefaultValue Network network,
        @DefaultValue Policies policies,
        @DefaultValue Events events,
        @DefaultValue Password password,
        @DefaultValue Hash hash) {

    /**
     * @param secure send cookies only over HTTPS and give them the {@code __Host-} prefix (FR-ID-032). Default true;
     *     only the local profile turns it off. Production refuses false.
     */
    public record Cookie(@DefaultValue("true") boolean secure) {

        /** {@code __Host-} requires Secure, path / and no Domain, so the prefix is used exactly when Secure is on. */
        public String name(String base) {
            return secure ? "__Host-" + base : base;
        }
    }

    /**
     * @param trustedProxies exact IPv4 or IPv6 addresses of the reverse proxies whose {@code X-Forwarded-For} and
     *     {@code X-Forwarded-Proto} headers are honored (one hop, FR-ID-076, FR-ID-077). Empty: forwarded headers are
     *     ignored and the socket address is the client address. Production requires at least one.
     */
    public record Network(@DefaultValue List<String> trustedProxies) {}

    /**
     * The terms, the privacy notice and the age-eligibility statement, each versioned separately. Until legal review a
     * document is a draft ({@code approved=false}) and must be labelled as such (FR-ID-115). Registration is gated on
     * approved versions in production by a later subtask (FR-ID-005).
     */
    public record Policies(@DefaultValue Document terms, @DefaultValue Document privacy, @DefaultValue Document age) {

        public Document document(PolicyKind kind) {
            return switch (kind) {
                case TERMS_ACCEPTED -> terms;
                case PRIVACY_NOTICE_ACKNOWLEDGED -> privacy;
                case AGE_ELIGIBILITY_CONFIRMED -> age;
            };
        }
    }

    /**
     * @param version the current version identifier, recorded with every acceptance (letters, digits, dot, dash,
     *     underscore; at most 64 characters, as the {@code policy_record.version} check)
     * @param approved true only after the founder's legal review; false means draft wording
     */
    public record Document(@DefaultValue(Document.PLACEHOLDER) String version, @DefaultValue("false") boolean approved) {

        /** Placeholder version used until real documents exist. Never approved. */
        public static final String PLACEHOLDER = "draft-placeholder";
        private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

        public Document {
            require(version != null && VERSION.matcher(version).matches(),
                    "buildloft.identity.policies.*.version must be 1 to 64 letters, digits, '.', '_' or '-'");
            require(!(approved && PLACEHOLDER.equals(version)),
                    "buildloft.identity.policies.*: the placeholder version cannot be approved");
        }

        public boolean draft() {
            return !approved;
        }
    }

    /**
     * @param retention how long security events are kept (90 days, D-11)
     * @param networkKeyRetention how long an event keeps its network key (7 days, D-11); at most {@code retention}
     * @param batchSize rows removed or cleared per retention batch
     */
    public record Events(
            @DefaultValue("90d") Duration retention,
            @DefaultValue("7d") Duration networkKeyRetention,
            @DefaultValue("5000") int batchSize) {

        public Events {
            require(retention != null && retention.compareTo(Duration.ofDays(1)) >= 0,
                    "buildloft.identity.events.retention must be at least 1 day");
            require(networkKeyRetention != null && networkKeyRetention.compareTo(Duration.ofHours(1)) >= 0
                            && networkKeyRetention.compareTo(retention) <= 0,
                    "buildloft.identity.events.network-key-retention must be at least 1 hour and at most the event retention");
            require(batchSize >= 1 && batchSize <= 50_000, "buildloft.identity.events.batch-size must be 1 to 50000");
        }
    }

    /**
     * The password rule (D-03, FR-ID-020 to FR-ID-023). Lengths count Unicode code points after NFKC normalization.
     *
     * @param minLength fewest code points (15, D-03); never below 15
     * @param maxLength most code points (128, D-03); never above 128, the limit the frontend shares
     * @param blocklist location of the bundled or operator-supplied blocklist (one entry per line, UTF-8). Optional: a
     *     missing resource means no list, and the generated and context candidates still apply. See
     *     {@code docs/engineering/password-blocklist.md}
     * @param serviceNames names of the service a password must not be exactly (after normalization and case folding);
     *     the host of {@code buildloft.public-base-url} is added automatically
     */
    public record Password(
            @DefaultValue("15") int minLength,
            @DefaultValue("128") int maxLength,
            @DefaultValue(Password.DEFAULT_BLOCKLIST) String blocklist,
            @DefaultValue({"buildloft", "build loft", "buildloft account", "buildloft password", "my buildloft password"})
                    List<String> serviceNames) {

        public static final int FLOOR_MIN_LENGTH = 15;
        public static final int CEILING_MAX_LENGTH = 128;
        public static final String DEFAULT_BLOCKLIST = "classpath:identity/password-blocklist.txt";

        public Password {
            require(minLength >= FLOOR_MIN_LENGTH && minLength <= maxLength,
                    "buildloft.identity.password.min-length must be at least 15 and at most max-length");
            require(maxLength <= CEILING_MAX_LENGTH, "buildloft.identity.password.max-length must be at most 128");
            require(blocklist != null && !blocklist.isBlank(), "buildloft.identity.password.blocklist must be set");
            serviceNames = serviceNames == null ? List.of() : List.copyOf(serviceNames);
        }
    }

    /**
     * Argon2id parameters (D-02, FR-ID-024) and the bounded hashing pool (FR-ID-025). The approved floor is
     * 19456 KiB, 2 iterations, parallelism 1, a 16-byte salt and a 32-byte hash; every environment refuses less
     * ({@link IdentityProductionGuard}, DEC-027). The pool values were chosen from the benchmark of FR-ID-027
     * ({@code docs/engineering/password-hashing.md}).
     *
     * @param memoryKib Argon2 memory in KiB
     * @param iterations Argon2 passes
     * @param parallelism Argon2 lanes
     * @param saltLength salt bytes
     * @param hashLength hash bytes
     * @param permits hashes that may run at once (N)
     * @param maxWaiting requests that may wait for a permit (M); one more is refused at once
     * @param maxWait longest wait for a permit (W); a longer wait is refused
     * @param retryAfter the retry-after value sent with a refusal
     */
    public record Hash(
            @DefaultValue("19456") int memoryKib,
            @DefaultValue("2") int iterations,
            @DefaultValue("1") int parallelism,
            @DefaultValue("16") int saltLength,
            @DefaultValue("32") int hashLength,
            @DefaultValue("2") int permits,
            @DefaultValue("4") int maxWaiting,
            @DefaultValue("2s") Duration maxWait,
            @DefaultValue("5s") Duration retryAfter) {

        public static final int MIN_MEMORY_KIB = 19456;
        public static final int MIN_ITERATIONS = 2;
        public static final int MIN_PARALLELISM = 1;
        public static final int MIN_SALT_LENGTH = 16;
        public static final int MIN_HASH_LENGTH = 32;

        public Hash {
            require(memoryKib >= 8 && memoryKib <= 1_048_576, "buildloft.identity.hash.memory-kib must be 8 to 1048576");
            require(iterations >= 1 && iterations <= 100, "buildloft.identity.hash.iterations must be 1 to 100");
            require(parallelism >= 1 && parallelism <= 64, "buildloft.identity.hash.parallelism must be 1 to 64");
            require(saltLength >= 8 && saltLength <= 64, "buildloft.identity.hash.salt-length must be 8 to 64");
            require(hashLength >= 16 && hashLength <= 64, "buildloft.identity.hash.hash-length must be 16 to 64");
            require(permits >= 1 && permits <= 64, "buildloft.identity.hash.permits must be 1 to 64");
            require(maxWaiting >= 0 && maxWaiting <= 1024, "buildloft.identity.hash.max-waiting must be 0 to 1024");
            require(maxWait != null && !maxWait.isNegative() && maxWait.compareTo(Duration.ofSeconds(30)) <= 0,
                    "buildloft.identity.hash.max-wait must be 0 to 30 seconds");
            require(retryAfter != null && retryAfter.compareTo(Duration.ofSeconds(1)) >= 0
                            && retryAfter.compareTo(Duration.ofMinutes(10)) <= 0,
                    "buildloft.identity.hash.retry-after must be 1 second to 10 minutes");
        }

        /** True when every Argon2 parameter is at or above the approved floor (D-02). */
        public boolean meetsFloor() {
            return memoryKib >= MIN_MEMORY_KIB && iterations >= MIN_ITERATIONS && parallelism >= MIN_PARALLELISM
                    && saltLength >= MIN_SALT_LENGTH && hashLength >= MIN_HASH_LENGTH;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
