package app.buildloft.common.security;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

/**
 * The declared access rule of one endpoint (FR-ID-035). Every controller mapping must be covered by a rule; a
 * request that matches no rule is denied and answered like an unknown route.
 *
 * @param method the HTTP method, or {@code null} for every method
 * @param pattern a Spring path pattern, for example {@code /api/v1/features}
 * @param access who may call it
 */
public record EndpointRule(@Nullable HttpMethod method, String pattern, Access access) {

    public enum Access {
        /** Anyone, without a session. State-changing methods still need the CSRF header. */
        PUBLIC,
        /**
         * A signed-in account. Identity subtask 6 splits this into restricted and unrestricted access; until then no
         * production endpoint uses it.
         */
        AUTHENTICATED
    }

    public EndpointRule {
        Objects.requireNonNull(pattern, "pattern");
        Objects.requireNonNull(access, "access");
        if (!pattern.startsWith("/")) {
            throw new IllegalArgumentException("pattern must start with /: " + pattern);
        }
    }

    public static EndpointRule publicEndpoint(HttpMethod method, String pattern) {
        return new EndpointRule(method, pattern, Access.PUBLIC);
    }

    public RequestMatcher matcher() {
        return PathPatternRequestMatcher.withDefaults().matcher(method, pattern);
    }
}
