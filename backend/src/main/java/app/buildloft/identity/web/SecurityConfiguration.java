package app.buildloft.identity.web;

import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.identity.IdentityProperties;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.json.JsonMapper;

/**
 * The request pipeline's security layer (identity subtask 1; FR-ID-035, FR-ID-038, FR-ID-060, FR-ID-066, FR-ID-067).
 *
 * <ul>
 *   <li>Deny by default: every endpoint is declared through an {@link EndpointRules} bean of its module. Undeclared
 *       API and actuator paths are refused and answered like an unknown route (404). {@code GET} and {@code HEAD}
 *       outside {@code /api} and {@code /actuator} are public, because that is where the single-page application's
 *       static files are served; a controller mapped there still needs a declared rule (checked by a test).
 *   <li>CSRF for a same-origin single-page application through Spring Security's {@code spa()} support: the token is
 *       kept in a cookie readable by the application and returned in the {@code X-XSRF-TOKEN} header. No session is
 *       needed for it, so sign-up and login can stay sessionless.
 *   <li>No session is ever created here, the request cache is off, and form login, HTTP Basic and the default logout
 *       endpoint are off. Login and sessions arrive with identity subtasks 6 and 7.
 *   <li>Security headers on every response; API and actuator responses are not cacheable. No cross-origin access is
 *       configured.
 *   <li>A forwarded client address from a trusted proxy that is not an IP literal is refused with 400 before anything
 *       else runs ({@link ForwardedClientAddressFilter}).
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableConfigurationProperties(IdentityProperties.class)
public class SecurityConfiguration {

    /** Same-origin only. React applies styles through the DOM, which a style-src of 'self' does not block. */
    static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self'; "
            + "img-src 'self' data:; font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; "
            + "form-action 'self'; frame-ancestors 'none'";

    static final String CSRF_COOKIE = "XSRF-TOKEN";

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, IdentityProperties identity, List<EndpointRules> modules,
            JsonMapper json) throws Exception {
        List<EndpointRule> rules = modules.stream().flatMap(m -> m.rules().stream()).toList();
        SecurityErrorHandler errors = new SecurityErrorHandler(
                anyOf(rules.stream().filter(r -> r.access() == EndpointRule.Access.AUTHENTICATED).toList()),
                anyOf(rules), json);
        RequestMatcher apiAndActuator = new OrRequestMatcher(PATHS.matcher("/api/**"), PATHS.matcher("/actuator/**"));

        http
                // Before CSRF and authorization, after the header writer so the refusal carries the security headers.
                .addFilterAfter(new ForwardedClientAddressFilter(identity.network().trustedProxies(), json),
                        HeaderWriterFilter.class)
                .csrf(csrf -> csrf.spa().csrfTokenRepository(csrfTokenRepository(identity)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.NEVER))
                .requestCache(cache -> cache.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .logout(logout -> logout.disable())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                        // Not cacheable: API and actuator answers. Static files keep their current caching (open item).
                        .cacheControl(cache -> cache.disable())
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(apiAndActuator,
                                new CacheControlHeadersWriter())))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(errors)
                        .accessDeniedHandler(errors))
                .authorizeHttpRequests(authorize -> {
                    for (EndpointRule rule : rules) {
                        var declared = authorize.requestMatchers(rule.matcher());
                        switch (rule.access()) {
                            case PUBLIC -> declared.permitAll();
                            case AUTHENTICATED -> declared.authenticated();
                        }
                    }
                    authorize.requestMatchers(apiAndActuator).denyAll();
                    authorize.requestMatchers(PATHS.matcher(HttpMethod.GET, "/**"), PATHS.matcher(HttpMethod.HEAD, "/**"))
                            .permitAll();
                    authorize.anyRequest().denyAll();
                });
        return http.build();
    }

    /** Framework endpoints. Module endpoints are declared by their modules. */
    @Bean
    EndpointRules frameworkEndpointRules() {
        return () -> List.of(
                EndpointRule.publicEndpoint(HttpMethod.GET, "/actuator/health"),
                EndpointRule.publicEndpoint(HttpMethod.GET, "/actuator/health/**"),
                // Spring Boot's error page, reached by the error dispatch; it renders no data.
                new EndpointRule(null, "/error", EndpointRule.Access.PUBLIC));
    }

    /** Refuses to start if any filter chain runs without CSRF protection (FR-ID-154). */
    @Bean
    CsrfEnforced csrfEnforced(List<SecurityFilterChain> chains) {
        for (SecurityFilterChain chain : chains) {
            if (chain.getFilters().stream().noneMatch(CsrfFilter.class::isInstance)) {
                throw new IllegalStateException("Every security filter chain must apply CSRF protection: " + chain);
            }
        }
        return new CsrfEnforced();
    }

    static CookieCsrfTokenRepository csrfTokenRepository(IdentityProperties identity) {
        boolean secure = identity.cookie().secure();
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName(identity.cookie().name(CSRF_COOKIE));
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie.secure(secure).sameSite("Strict"));
        return repository;
    }

    private static RequestMatcher anyOf(List<EndpointRule> rules) {
        return rules.isEmpty() ? request -> false : new OrRequestMatcher(rules.stream().map(EndpointRule::matcher).toList());
    }

    /** Marker bean for the CSRF startup check. */
    static final class CsrfEnforced {}
}
