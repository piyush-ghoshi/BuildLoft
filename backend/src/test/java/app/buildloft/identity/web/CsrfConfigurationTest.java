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
import org.springframework.security.web.csrf.CsrfFilter;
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

    private static Cookie writtenCookie(IdentityProperties.Cookie cookie) {
        IdentityProperties.Document draft = new IdentityProperties.Document(IdentityProperties.Document.PLACEHOLDER, false);
        IdentityProperties identity = new IdentityProperties(cookie, new IdentityProperties.Network(List.of()),
                new IdentityProperties.Policies(draft, draft, draft),
                new IdentityProperties.Events(Duration.ofDays(90), Duration.ofDays(7), 5000),
                new IdentityProperties.Password(15, 128, IdentityProperties.Password.DEFAULT_BLOCKLIST, List.of()),
                new IdentityProperties.Hash(19456, 2, 1, 16, 32, 2, 4, Duration.ofSeconds(2), Duration.ofSeconds(5)));
        CookieCsrfTokenRepository repository = SecurityConfiguration.csrfTokenRepository(identity);
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        repository.saveToken(repository.generateToken(request), request, response);
        assertThat(response.getCookies()).hasSize(1);
        return response.getCookies()[0];
    }
}
