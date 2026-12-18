package app.buildloft.identity.web;

import static app.buildloft.identity.web.RealServerClient.cookieValue;
import static app.buildloft.identity.web.RealServerClient.setCookie;
import static app.buildloft.identity.web.RealServerClient.setCookies;
import static org.assertj.core.api.Assertions.assertThat;

import app.buildloft.common.error.ApiError;
import app.buildloft.common.security.EndpointRule;
import app.buildloft.common.security.EndpointRules;
import app.buildloft.support.PostgresTestConfig;
import jakarta.servlet.http.HttpServletRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.catalina.Context;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Identity subtask 1 on the real embedded server: deny by default, the error contract, CSRF, security headers, no
 * cross-origin access, no anonymous session, and client addresses through the trusted-proxy rule (FR-ID-035,
 * FR-ID-038, FR-ID-060, FR-ID-061, FR-ID-066, FR-ID-067, FR-ID-076). The probe endpoints exist only in this test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "buildloft.jobs.enabled=false",
        "buildloft.identity.network.trusted-proxies=127.0.0.1,::1",
        "spring.web.resources.static-locations=classpath:/security-test-static/"
})
@Import({PostgresTestConfig.class, SecurityFoundationTest.Probe.class})
class SecurityFoundationTest {

    static final String CSP = "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            + "font-src 'self'; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; "
            + "frame-ancestors 'none'";

    @Autowired WebServerApplicationContext context;
    @Autowired JsonMapper json;

    RealServerClient http;

    @RestController
    static class Probe {
        static final AtomicInteger undeclaredCalls = new AtomicInteger();

        @GetMapping("/api/test/undeclared")
        String undeclaredGet() {
            undeclaredCalls.incrementAndGet();
            return "reached";
        }

        @PostMapping("/api/test/undeclared")
        String undeclaredPost() {
            undeclaredCalls.incrementAndGet();
            return "reached";
        }

        @GetMapping("/api/test/private")
        String privateEndpoint() {
            return "private";
        }

        @PostMapping("/api/test/echo")
        String echo(@RequestBody String body) {
            return "echo:" + body;
        }

        /** Resolving the token writes the cookie, as GET /api/v1/session will do in subtask 6. */
        @GetMapping("/api/test/csrf")
        String csrf(CsrfToken token) {
            return token.getToken().isEmpty() ? "none" : "ok";
        }

        @GetMapping("/api/test/client")
        String client(HttpServletRequest request) {
            return request.getRemoteAddr() + "|" + request.isSecure();
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ProbeRules {
        @Bean
        EndpointRules securityFoundationProbeRules() {
            return () -> List.of(
                    new EndpointRule(HttpMethod.GET, "/api/test/private", EndpointRule.Access.AUTHENTICATED),
                    EndpointRule.publicEndpoint(HttpMethod.POST, "/api/test/echo"),
                    EndpointRule.publicEndpoint(HttpMethod.GET, "/api/test/csrf"),
                    EndpointRule.publicEndpoint(HttpMethod.GET, "/api/test/client"));
        }
    }

    @BeforeEach
    void client() {
        http = new RealServerClient("127.0.0.1", context.getWebServer().getPort());
    }

    // --- deny by default and the error contract

    @Test
    void healthFeatureFlagsAndStaticFilesStayPublic() {
        assertThat(http.get("/api/v1/features").statusCode()).isEqualTo(200);
        assertThat(http.get("/actuator/health").statusCode()).isEqualTo(200);
        HttpResponse<String> index = http.get("/index.html");
        assertThat(index.statusCode()).isEqualTo(200);
        assertThat(index.body()).contains("static probe");
        assertThat(http.get("/").body()).contains("static probe");
        assertThat(http.get("/assets/app.js").body()).contains("static asset");
    }

    @Test
    void anUndeclaredEndpointIsRefusedLikeAnUnknownRouteAndNeverReached() {
        int before = Probe.undeclaredCalls.get();
        String token = csrfToken();

        HttpResponse<String> get = http.get("/api/test/undeclared");
        HttpResponse<String> post = http.send("POST", "/api/test/undeclared", "{}", "Content-Type", "application/json",
                "X-XSRF-TOKEN", token, "Cookie", "XSRF-TOKEN=" + token);
        HttpResponse<String> unknown = http.get("/api/v1/does-not-exist");

        for (HttpResponse<String> response : List.of(get, post, unknown)) {
            assertThat(response.statusCode()).isEqualTo(404);
            assertThat(error(response).code()).isEqualTo("NOT_FOUND");
            assertThat(response.headers().firstValue("content-type")).hasValueSatisfying(
                    v -> assertThat(v).startsWith("application/json"));
        }
        assertThat(Probe.undeclaredCalls.get()).isEqualTo(before);
        // The actuator links page and every other actuator endpoint stay unreachable.
        assertThat(http.get("/actuator").statusCode()).isEqualTo(404);
        assertThat(http.get("/actuator/env").statusCode()).isEqualTo(404);
    }

    @Test
    void anEndpointForSignedInAccountsAnswers401InTheErrorContractWithoutARedirect() {
        HttpResponse<String> response = http.get("/api/test/private", "Accept", "text/html");

        assertThat(response.statusCode()).isEqualTo(401);
        ApiError error = error(response);
        assertThat(error.code()).isEqualTo("SESSION_REQUIRED");
        assertThat(error.status()).isEqualTo(401);
        assertThat(error.path()).isEqualTo("/api/test/private");
        assertThat(response.headers().firstValue("location")).isEmpty();
        assertThat(response.headers().firstValue("www-authenticate")).isEmpty();
    }

    // --- CSRF

    @Test
    void aStateChangingRequestNeedsTheCsrfCookieAndAMatchingHeader() {
        String token = csrfToken();

        HttpResponse<String> none = http.send("POST", "/api/test/echo", "hi", "Content-Type", "text/plain");
        HttpResponse<String> cookieOnly = http.send("POST", "/api/test/echo", "hi", "Content-Type", "text/plain",
                "Cookie", "XSRF-TOKEN=" + token);
        HttpResponse<String> headerOnly = http.send("POST", "/api/test/echo", "hi", "Content-Type", "text/plain",
                "X-XSRF-TOKEN", token);
        HttpResponse<String> wrong = http.send("POST", "/api/test/echo", "hi", "Content-Type", "text/plain",
                "Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token + "x");
        for (HttpResponse<String> refused : List.of(none, cookieOnly, headerOnly, wrong)) {
            assertThat(refused.statusCode()).isEqualTo(403);
            assertThat(error(refused).code()).isEqualTo("CSRF_INVALID");
        }

        HttpResponse<String> accepted = http.send("POST", "/api/test/echo", "hi", "Content-Type", "text/plain",
                "Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token);
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(accepted.body()).isEqualTo("echo:hi");
    }

    @Test
    void theCsrfCookieIsReadableBySameSiteStrictAndHasPathRoot() {
        HttpResponse<String> response = http.get("/api/test/csrf");

        String cookie = setCookie(response, "XSRF-TOKEN").orElseThrow();
        assertThat(cookie).contains("Path=/").contains("SameSite=Strict").doesNotContain("HttpOnly")
                .doesNotContain("Domain=");
        // The local profile runs over plain http; Secure and the __Host- prefix are covered in CsrfCookieTest.
        assertThat(cookie).doesNotContain("Secure");
    }

    // --- headers, caching and cross-origin access

    @Test
    void securityHeadersAreOnApiStaticAndRefusedResponses() {
        for (HttpResponse<String> response : List.of(http.get("/api/v1/features"), http.get("/index.html"),
                http.get("/api/test/undeclared"), http.send("POST", "/api/test/echo", "x"))) {
            assertThat(response.headers().firstValue("content-security-policy")).hasValue(CSP);
            assertThat(response.headers().firstValue("x-frame-options")).hasValue("DENY");
            assertThat(response.headers().firstValue("x-content-type-options")).hasValue("nosniff");
            assertThat(response.headers().firstValue("referrer-policy")).hasValue("no-referrer");
        }
    }

    @Test
    void apiAndActuatorResponsesAreNotCacheableAndStaticFilesKeepTheirCaching() {
        assertThat(http.get("/api/v1/features").headers().firstValue("cache-control")).hasValueSatisfying(
                v -> assertThat(v).contains("no-store"));
        assertThat(http.get("/actuator/health").headers().firstValue("cache-control")).hasValueSatisfying(
                v -> assertThat(v).contains("no-store"));
        assertThat(http.get("/api/test/private").headers().firstValue("cache-control")).hasValueSatisfying(
                v -> assertThat(v).contains("no-store"));
        assertThat(http.get("/assets/app.js").headers().firstValue("cache-control")).isEmpty();
    }

    @Test
    void noCrossOriginAccessIsGranted() {
        HttpResponse<String> preflight = http.send("OPTIONS", "/api/test/echo", null, "Origin", "https://evil.example",
                "Access-Control-Request-Method", "POST");
        HttpResponse<String> simple = http.get("/api/v1/features", "Origin", "https://evil.example");

        assertThat(preflight.headers().firstValue("access-control-allow-origin")).isEmpty();
        assertThat(simple.headers().firstValue("access-control-allow-origin")).isEmpty();
        assertThat(simple.headers().firstValue("access-control-allow-credentials")).isEmpty();
    }

    // --- sessions

    @Test
    void anonymousRequestsCreateNoSession() {
        String token = csrfToken();
        List<HttpResponse<String>> responses = List.of(
                http.get("/api/v1/features"), http.get("/actuator/health"), http.get("/"), http.get("/assets/app.js"),
                http.get("/api/test/undeclared"), http.get("/api/test/private"), http.get("/api/v1/does-not-exist"),
                http.send("POST", "/api/test/echo", "x"),
                http.send("POST", "/api/test/echo", "x", "Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", "wrong"),
                http.send("POST", "/api/test/echo", "x", "Cookie", "XSRF-TOKEN=" + token, "X-XSRF-TOKEN", token),
                http.send("DELETE", "/api/v1/features", null), http.get("/api/test/csrf"));

        for (HttpResponse<String> response : responses) {
            assertThat(setCookies(response)).noneMatch(c -> c.toUpperCase().startsWith("JSESSIONID")
                    || c.toUpperCase().startsWith("SESSION"));
        }
        Context webapp = (Context) ((TomcatWebServer) context.getWebServer()).getTomcat().getHost().findChildren()[0];
        assertThat(webapp.getManager().findSessions()).isEmpty();
    }

    // --- client address (FR-ID-076): the connection comes from a configured proxy here

    @Test
    void aTrustedIpv4ProxySetsTheClientAddressAndScheme() {
        assertThat(http.get("/api/test/client", "X-Forwarded-For", "203.0.113.7", "X-Forwarded-Proto", "https").body())
                .isEqualTo("203.0.113.7|true");
        assertThat(http.get("/api/test/client").body()).isEqualTo("127.0.0.1|false");
    }

    @Test
    void anIpv6ClientBehindATrustedProxyIsKept() {
        assertThat(http.get("/api/test/client", "X-Forwarded-For", "2001:db8::7").body()).isEqualTo("2001:db8::7|false");
    }

    @Test
    void aTrustedIpv6ProxyIsRecognized() {
        RealServerClient overIpv6 = new RealServerClient("[::1]", context.getWebServer().getPort());

        assertThat(overIpv6.get("/api/test/client", "X-Forwarded-For", "198.51.100.4").body())
                .isEqualTo("198.51.100.4|false");
    }

    @Test
    void addressesAClientPrependsBeforeTheProxyEntryAreIgnored() {
        // Caddy appends the address it saw; whatever the client put in front of it is not trusted (one hop).
        assertThat(http.get("/api/test/client", "X-Forwarded-For", "10.0.0.1, 1.1.1.1, 203.0.113.9").body())
                .isEqualTo("203.0.113.9|false");
    }

    private String csrfToken() {
        return cookieValue(setCookie(http.get("/api/test/csrf"), "XSRF-TOKEN").orElseThrow());
    }

    private ApiError error(HttpResponse<String> response) {
        return json.readValue(response.body(), ApiError.class);
    }
}
