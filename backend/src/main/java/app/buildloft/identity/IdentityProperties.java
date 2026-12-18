package app.buildloft.identity;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Identity settings ({@code buildloft.identity.*}). Only the values that identity subtask 1 needs exist so far; the
 * later subtasks add theirs. Checked at startup by {@link IdentityProductionGuard}.
 *
 * @param cookie attributes shared by every identity cookie (CSRF now; session and recovery grant later)
 * @param network how the client address is determined
 */
@Validated
@ConfigurationProperties(prefix = "buildloft.identity")
public record IdentityProperties(@DefaultValue Cookie cookie, @DefaultValue Network network) {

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
}
