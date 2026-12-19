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
 */
@Validated
@ConfigurationProperties(prefix = "buildloft.identity")
public record IdentityProperties(
        @DefaultValue Cookie cookie,
        @DefaultValue Network network,
        @DefaultValue Policies policies,
        @DefaultValue Events events) {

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

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
