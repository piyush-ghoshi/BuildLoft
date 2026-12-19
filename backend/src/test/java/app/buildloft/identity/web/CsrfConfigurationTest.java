package app.buildloft.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.buildloft.identity.IdentityProperties;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfLogoutHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;

class CsrfConfigurationTest {

    @Test
    void withSecureCookiesTheCsrfCookieIsSecureAndHostPrefixed() {
        Cookie cookie = writtenCookie(new IdentityProperties.Cookie(true));

        assertThat(cookie.getName()).isEqualTo("__Host-XSRF-TOKEN");
        assertThat(cookie.getSecure()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/");
        assertThat(cookie.getDomain()).isNull();
        assertThat(cookie.isHttpOnly()).isFalse();
        assertThat(cookie.getAttribute("SameSite")).isEqualTo("Strict");
    }

    @Test
    void locallyTheCsrfCookieHasNoPrefixAndNoSecureFlag() {
        Cookie cookie = writtenCookie(new IdentityProperties.Cookie(false));

        assertThat(cookie.getName()).isEqualTo("XSRF-TOKEN");
        assertThat(cookie.getSecure()).isFalse();
        assertThat(cookie.getPath()).isEqualTo("/");
    }

    @Test
    void startupIsRefusedWhenAFilterChainHasNoCsrfProtection() {
        SecurityConfiguration configuration = new SecurityConfiguration();
        DefaultSecurityFilterChain withCsrf = new DefaultSecurityFilterChain(AnyRequestMatcher.INSTANCE,
                new CsrfFilter(new CookieCsrfTokenRepository()));
        DefaultSecurityFilterChain withoutCsrf = new DefaultSecurityFilterChain(AnyRequestMatcher.INSTANCE);

        assertThat(configuration.csrfEnforced(List.of(withCsrf))).isNotNull();
        assertThatThrownBy(() -> configuration.csrfEnforced(List.of(withCsrf, withoutCsrf)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("CSRF");
    }

    /**
     * Login contract (DEC-027): Spring Security 7's {@link CsrfAuthenticationStrategy}, which runs on authentication,
     * clears the presented token and issues a new one in the same response, so the SPA must re-read the cookie after
     * login. The handler is configured as {@code csrf.spa()} configures it (token loaded eagerly). The end-to-end check
     * with the real login endpoint belongs to subtask 6.
     */
    @Test
    void authenticationReplacesThePresentedTokenWithANewOneInTheSameResponse() {
        CookieCsrfTokenRepository repository = SecurityConfiguration.csrfTokenRepository(identity(new IdentityProperties.Cookie(false)));
        XorCsrfTokenRequestAttributeHandler spaHandler = new XorCsrfTokenRequestAttributeHandler();
        spaHandler.setCsrfRequestAttributeName(null);
        CsrfAuthenticationStrategy strategy = new CsrfAuthenticationStrategy(repository);
        strategy.setRequestHandler(spaHandler);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setCookies(new Cookie("XSRF-TOKEN", "before-login"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        strategy.onAuthentication(null, request, response);

        Cookie[] cookies = response.getCookies();
        assertThat(cookies).extracting(Cookie::getName).containsOnly("XSRF-TOKEN");
        assertThat(cookies[0].getValue()).isEmpty();
        assertThat(cookies[0].getMaxAge()).isZero();
        Cookie issued = cookies[cookies.length - 1];
        assertThat(issued.getValue()).isNotBlank().isNotEqualTo("before-login");
        assertThat(issued.getMaxAge()).isNegative();
        assertThat(issued.getAttribute("SameSite")).isEqualTo("Strict");
    }

    /** Logout contract: the token is cleared; the next request without the cookie is issued a new one. */
    @Test
    void logoutClearsTheToken() {
        CookieCsrfTokenRepository repository = SecurityConfiguration.csrfTokenRepository(identity(new IdentityProperties.Cookie(false)));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        request.setCookies(new Cookie("XSRF-TOKEN", "before-logout"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        new CsrfLogoutHandler(repository).logout(request, response, null);

        assertThat(response.getCookies()).hasSize(1);
        assertThat(response.getCookies()[0].getValue()).isEmpty();
        assertThat(response.getCookies()[0].getMaxAge()).isZero();
        assertThat(repository.loadToken(request)).isNull();
    }

    private static IdentityProperties identity(IdentityProperties.Cookie cookie) {
        IdentityProperties.Document draft = new IdentityProperties.Document(IdentityProperties.Document.PLACEHOLDER, false);
        return new IdentityProperties(cookie, new IdentityProperties.Network(List.of(), null),
                new IdentityProperties.Policies(draft, draft, draft),
                new IdentityProperties.Events(Duration.ofDays(90), Duration.ofDays(7), 5000),
                new IdentityProperties.Password(15, 128, IdentityProperties.Password.DEFAULT_BLOCKLIST, List.of()),
                new IdentityProperties.Hash(19456, 2, 1, 16, 32, 2, 4, Duration.ofSeconds(2), Duration.ofSeconds(5)), null, null);
    }

    private static Cookie writtenCookie(IdentityProperties.Cookie cookie) {
        IdentityProperties.Document draft = new IdentityProperties.Document(IdentityProperties.Document.PLACEHOLDER, false);
        IdentityProperties identity = new IdentityProperties(cookie, new IdentityProperties.Network(List.of(), null),
                new IdentityProperties.Policies(draft, draft, draft),
                new IdentityProperties.Events(Duration.ofDays(90), Duration.ofDays(7), 5000),
                new IdentityProperties.Password(15, 128, IdentityProperties.Password.DEFAULT_BLOCKLIST, List.of()),
                new IdentityProperties.Hash(19456, 2, 1, 16, 32, 2, 4, Duration.ofSeconds(2), Duration.ofSeconds(5)), null, null);
        CookieCsrfTokenRepository repository = SecurityConfiguration.csrfTokenRepository(identity);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        repository.saveToken(repository.generateToken(request), request, response);
        assertThat(response.getCookies()).hasSize(1);
        return response.getCookies()[0];
    }
}
