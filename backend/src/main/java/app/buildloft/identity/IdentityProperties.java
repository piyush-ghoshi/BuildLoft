package app.buildloft.identity;

import app.buildloft.identity.policy.PolicyKind;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.convert.DurationStyle;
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
 * @param throttle the layered limits, known networks and protected mode (FR-ID-070 to FR-ID-079, FR-ID-174)
 * @param recovery the recovery grant created by a password reset (FR-ID-175)
 */
@Validated
@ConfigurationProperties(prefix = "buildloft.identity")
public record IdentityProperties(
        @DefaultValue Cookie cookie,
        @DefaultValue Network network,
        @DefaultValue Policies policies,
        @DefaultValue Events events,
        @DefaultValue Password password,
        @DefaultValue Hash hash,
        @DefaultValue Throttle throttle,
        @DefaultValue Recovery recovery) {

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
     * @param hashSecret the HMAC secret of the network and account keys (subtask 4), at least 32 bytes. Production and
     *     staging refuse to start without it; elsewhere a missing secret is replaced by a random one at startup
     */
    public record Network(@DefaultValue List<String> trustedProxies, String hashSecret) {

        /** Secret bytes a configured value must have (UTF-8), in every environment. */
        public static final int MIN_SECRET_BYTES = 32;

        // The secret must never appear in a log line or an exception that prints this record.
        @Override
        public String toString() {
            return "Network[trustedProxies=" + trustedProxies + ", hashSecret=" + (hashSecret == null ? null : "hidden") + "]";
        }
    }

    /**
     * One ceiling or failure limit: at most {@code limit} per {@code window}, written {@code limit/window} in
     * configuration (for example {@code 160/1h}). Counted with two fixed windows so that every interval of length
     * {@code window} holds at most {@code limit} (FR-ID-174).
     */
    public record Ceiling(int limit, Duration window) {

        public Ceiling {
            require(limit >= 1 && limit <= 1_000_000, "buildloft.identity.throttle.*: the limit must be 1 to 1000000");
            require(window != null && window.compareTo(Duration.ofSeconds(1)) >= 0 && window.compareTo(Duration.ofDays(1)) <= 0
                            && window.toNanosPart() == 0,
                    "buildloft.identity.throttle.*: the window must be whole seconds from 1 second to 1 day");
        }

        /** Parses {@code limit/window}, for example {@code 5/15m}. Used by configuration binding. */
        public static Ceiling valueOf(String text) {
            int slash = text == null ? -1 : text.indexOf('/');
            require(slash > 0, "buildloft.identity.throttle.*: expected limit/window, for example 160/1h");
            int limit;
            try {
                limit = Integer.parseInt(text.substring(0, slash).strip());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("buildloft.identity.throttle.*: the limit must be a whole number");
            }
            return new Ceiling(limit, DurationStyle.detectAndParse(text.substring(slash + 1).strip()));
        }

        /**
         * The most this ceiling can admit in any interval of one hour: {@code limit} when the window is an hour or
         * longer, otherwise {@code limit} for each window-length piece of the hour (rounded up). Used to compare
         * ceilings with the hourly email caps (FR-ID-177).
         */
        public long maxPerHour() {
            long hour = Duration.ofHours(1).toSeconds();
            long w = window.toSeconds();
            return w >= hour ? limit : (long) limit * ((hour + w - 1) / w);
        }

        @Override
        public String toString() {
            return limit + "/" + window;
        }
    }

    /**
     * The layered limits of design "Throttling" and their provisional values (design "Thresholds"; reasoning in
     * {@code docs/engineering/identity-throttling.md}). Values are revised from the measurements of subtask 12.
     *
     * @param verificationClassPerNetwork VERIFICATION email class per network key, shared by sign-up and verification
     *     resend (admitted requests); at most 80 % of the email requester cap (FR-ID-177)
     * @param signupPerAddress sign-ups per account key (admitted)
     * @param resendPerAddress verification resends per account key (admitted)
     * @param resetClassPerNetwork PASSWORD_RESET email class per network key: reset requests (admitted)
     * @param resetPerAddress reset requests per account key (admitted)
     * @param verifyPerNetwork verification completions per network key (admitted)
     * @param loginAttemptsPerNetwork login attempts per network key (admitted)
     * @param loginFailuresPerNetwork failed logins per network key (failures)
     * @param pairFailures failed password checks per account key and network key together (failures)
     * @param protectedMode failed logins per account key over every network; reaching it starts protected mode
     * @param credentialChangesPerAccount password resets and changes per account (admitted; ACCOUNT_NOTICE)
     * @param knownNetworksPerAccount most known networks kept per account; the oldest is dropped
     * @param knownNetworkRetention how long a network stays known after its last successful login (7 days)
     * @param batchSize rows removed per retention batch
     */
    public record Throttle(
            @DefaultValue("160/1h") Ceiling verificationClassPerNetwork,
            @DefaultValue("2/1h") Ceiling signupPerAddress,
            @DefaultValue("2/1h") Ceiling resendPerAddress,
            @DefaultValue("60/1h") Ceiling resetClassPerNetwork,
            @DefaultValue("4/1h") Ceiling resetPerAddress,
            @DefaultValue("300/1h") Ceiling verifyPerNetwork,
            @DefaultValue("600/10m") Ceiling loginAttemptsPerNetwork,
            @DefaultValue("100/10m") Ceiling loginFailuresPerNetwork,
            @DefaultValue("5/15m") Ceiling pairFailures,
            @DefaultValue("20/1h") Ceiling protectedMode,
            @DefaultValue("4/1h") Ceiling credentialChangesPerAccount,
            @DefaultValue("10") int knownNetworksPerAccount,
            @DefaultValue("7d") Duration knownNetworkRetention,
            @DefaultValue("5000") int batchSize) {

        public Throttle {
            require(verificationClassPerNetwork != null && signupPerAddress != null && resendPerAddress != null
                            && resetClassPerNetwork != null && resetPerAddress != null && verifyPerNetwork != null
                            && loginAttemptsPerNetwork != null && loginFailuresPerNetwork != null && pairFailures != null
                            && protectedMode != null && credentialChangesPerAccount != null,
                    "buildloft.identity.throttle.*: every limit must be set");
            require(knownNetworksPerAccount >= 1 && knownNetworksPerAccount <= 100,
                    "buildloft.identity.throttle.known-networks-per-account must be 1 to 100");
            require(knownNetworkRetention != null && knownNetworkRetention.compareTo(Duration.ofHours(1)) >= 0
                            && knownNetworkRetention.compareTo(Duration.ofDays(90)) <= 0,
                    "buildloft.identity.throttle.known-network-retention must be 1 hour to 90 days");
            require(batchSize >= 1 && batchSize <= 50_000, "buildloft.identity.throttle.batch-size must be 1 to 50000");
        }

        /** The longest window of any limit; a counter row is kept two of these (its window and the next one). */
        public Duration longestWindow() {
            return List.of(verificationClassPerNetwork, signupPerAddress, resendPerAddress, resetClassPerNetwork,
                            resetPerAddress, verifyPerNetwork, loginAttemptsPerNetwork, loginFailuresPerNetwork,
                            pairFailures, protectedMode, credentialChangesPerAccount).stream()
                    .map(Ceiling::window).max(Duration::compareTo).orElseThrow();
        }
    }

    /**
     * The recovery grant (FR-ID-175, design "Recovery after reset").
     *
     * @param ttl how long a grant can be used after the reset that created it (15 minutes)
     * @param maxFailures failed logins with one grant after which it is burned (3)
     * @param retention how long a grant row is kept after it expired (1 day)
     */
    public record Recovery(
            @DefaultValue("15m") Duration ttl,
            @DefaultValue("3") int maxFailures,
            @DefaultValue("1d") Duration retention) {

        public Recovery {
            require(ttl != null && ttl.compareTo(Duration.ofMinutes(1)) >= 0 && ttl.compareTo(Duration.ofHours(1)) <= 0
                            && ttl.toNanosPart() == 0,
                    "buildloft.identity.recovery.ttl must be whole seconds from 1 minute to 1 hour");
            require(maxFailures >= 1 && maxFailures <= 10, "buildloft.identity.recovery.max-failures must be 1 to 10");
            require(retention != null && !retention.isNegative() && retention.compareTo(Duration.ofDays(30)) <= 0,
                    "buildloft.identity.recovery.retention must be 0 to 30 days");
        }
    }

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
